package com.streamhub.anime

import android.util.Log
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * A fonte é mesmo o filme (ou episódio) escolhido? Alguns addons devolvem outro vídeo com o nome do título pedido (o
 * "Corra!" de 2017 que era outro filme, com quase a mesma duração). Trechos de 20 s do áudio da fonte são procurados
 * numa fonte de nome conferido ({@link DubMatch}): o mesmo filme tem picos nítidos (4 a 7 entre arquivos do mesmo
 * idioma; perto de 3 nas cenas de música e ação entre dublado e original), outro filme fica no ruído (até ~1,3).
 *
 * As mesmas regras do servidor (backend/.../addon/SameVideo.java). Roda no player, em segundo plano.
 */
object SourceVerify {
    private const val TAG = "SourceVerify"
    const val WINDOW_S = 20.0
    const val SEARCH_S = 45.0
    /** Onde ficam os trechos, em fração da duração (o resultado costuma sair no primeiro). */
    val SPOTS = doubleArrayOf(0.22, 0.52, 0.8, 0.37, 0.66)
    const val SURE = 2.0
    const val AGREE = 1.4
    const val NOISE = 1.35

    enum class State { CHECKING, SAME, DIFFERENT, UNSURE }

    class Hit(val t: Double, val offset: Double, val sharpness: Double) {
        override fun toString() = String.format(Locale.ROOT, "(t=%.0f %+.2fs nit=%.2f)", t, offset, sharpness)
    }

    /** Fonte de referência: link direto, cabeçalhos e o nome que aparece no aviso. */
    class Ref(val url: String, val headers: Map<String, String>, val name: String)

    class Result(val state: State, val message: String?)

    /** Velocidade entre as versões pelas durações: 1, ou a das cópias PAL (25 / 23,976 quadros) quando bate. */
    fun speed(main: Double, ref: Double): Double {
        if (main <= 0 || ref <= 0) return 1.0
        val r = ref / main
        for (c in doubleArrayOf(1.0, 25 / 23.976, 23.976 / 25)) if (abs(r / c - 1) < 0.006) return c
        return 1.0
    }

    fun decide(hits: List<Hit>, planned: Int): State {
        if (hits.any { it.sharpness >= SURE }) return State.SAME
        for (i in hits.indices) for (j in i + 1 until hits.size) {
            val a = hits[i]
            val b = hits[j]
            if (a.sharpness >= AGREE && b.sharpness >= AGREE && abs(a.offset - b.offset) <= 0.5) return State.SAME
        }
        if (hits.size < planned) return State.CHECKING
        if (hits.size >= 4 && hits.all { it.sharpness < NOISE }) return State.DIFFERENT
        return State.UNSURE
    }

    fun stretch(a: FloatArray, r: Double): FloatArray {
        if (r == 1.0 || a.size < 2) return a
        val n = (a.size * r).toInt()
        return FloatArray(n) { i ->
            val x = i / r
            val k = x.toInt()
            val f = x - k
            if (k + 1 < a.size) (a[k] * (1 - f) + a[k + 1] * f).toFloat() else a[a.size - 1]
        }
    }

    /**
     * A duração do vídeo contra a do título: filme com mais de 10 min e 15% de diferença, ou episódio com menos da
     * metade ou mais que o dobro, não é o vídeo certo. Nulo quando bate (ou não há com o que comparar).
     */
    fun durationMismatch(seconds: Double, expectedMin: Int, movie: Boolean): String? {
        if (expectedMin <= 0 || seconds <= 0) return null
        val exp = expectedMin * 60.0
        val diff = abs(seconds - exp)
        val wrong = if (movie) diff > 600 && diff > exp * 0.15 else seconds < exp * 0.5 || seconds > exp * 2.3
        return if (wrong) "O vídeo tem ${minutes(seconds)}, e ${if (movie) "o filme" else "o episódio"} tem ${minutes(exp)}." else null
    }

    fun minutes(s: Double): String {
        val m = (s / 60).roundToLong()
        return if (m >= 60) "${m / 60} h ${String.format(Locale.ROOT, "%02d", m % 60)} min" else "$m min"
    }

    /**
     * Compara o áudio da fonte ({@code url}, com {@code duration} s) com as referências, na ordem, até uma dar resposta.
     * Bloqueia: chamar fora da thread principal. {@code cancelled}: para a leitura (CancellationException).
     */
    fun run(url: String, headers: Map<String, String>, duration: Double, refs: List<Ref>, cancelled: () -> Boolean): Result {
        if (refs.isEmpty() || duration < 120) return Result(State.UNSURE, null)
        val mainPt = runCatching { AudioReader.probe(url, headers, portuguese = true, withDuration = false) }.getOrNull()
            ?: return Result(State.UNSURE, null)
        for (ref in refs) {
            if (cancelled()) throw CancellationException()
            try {
                val refPt = AudioReader.probe(ref.url, ref.headers, portuguese = true) ?: continue
                // dublado com dublado bate muito melhor que dublado com o original: o mesmo idioma quando as duas têm
                val both = mainPt.portuguese && refPt.portuguese
                val mt = if (both) mainPt.track else AudioReader.probe(url, headers, portuguese = false, withDuration = false)?.track ?: continue
                val rt = if (both) refPt.track else AudioReader.probe(ref.url, ref.headers, portuguese = false, withDuration = false)?.track ?: continue
                val r = speed(duration, refPt.duration)
                val hits = ArrayList<Hit>()
                var planned = SPOTS.size
                var st = State.CHECKING
                for (f in SPOTS) {
                    val t = max(30.0, f * duration)
                    try {
                        val a = stretch(AudioReader.decode(url, headers, mt, t, WINDOW_S, cancelled), r)
                        val from = max(0.0, r * t - SEARCH_S)
                        val w = AudioReader.decode(ref.url, ref.headers, rt, from, 2 * SEARCH_S + WINDOW_S * r, cancelled)
                        val hit = DubMatch.locate(a, w, 0, w.size)
                        hits += Hit(t, from + hit[0] / DubMatch.FPS - r * t, hit[1])
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        planned--   // trecho que não chegou: decide com os outros
                        Log.i(TAG, "trecho em ${t.toInt()} s: ${e.message}")
                    }
                    st = decide(hits, planned)
                    if (st != State.CHECKING) break
                }
                Log.i(TAG, "com ${ref.name}: $st $hits")
                if (st == State.SAME) return Result(st, "O áudio bate com o de ${ref.name}.")
                if (st == State.DIFFERENT) return Result(st, "O áudio não bate com o de ${ref.name}, uma fonte com o nome do título.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "referência ${ref.name}: ${e.message}")
            }
        }
        return Result(State.UNSURE, null)
    }
}
