package com.streamhub.hub

import com.streamhub.anime.DubMatch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Medidas em segundos. Pedaços curtos do vídeo (o arquivo de imagem é o mais pesado) procurados num trecho da dublagem
 * em volta do atraso esperado ({@code tempo_dublado = c + r · tempo}). Só vale quando todos os pedaços concordam.
 */
internal object DubWindows {
    const val BLOCK = 8
    /** o trecho inicial: três pedaços */
    const val SEED = 3 * BLOCK
    /** cada conferência: dois pedaços */
    const val CHECK = 2 * BLOCK
    /** busca do trecho inicial em volta do mesmo tempo */
    const val MARGIN = 16
    /** busca em volta de um atraso já conhecido */
    const val RADIUS = 6
    const val MAX_ERROR = .035

    fun seedStart(position: Double, duration: Double) =
        (position - 1.0).coerceIn(0.0, max(0.0, duration - SEED - 1.0))

    /** Busca larga do trecho inicial: a diferença de duração (abertura, resumo ou cenas a mais) com folga. */
    fun wide(main: Double, dub: Double, r: Double): Double =
        if (main <= 0 || dub <= 0) 90.0 else (abs(dub - r * main) + 20).coerceIn(60.0, 240.0)

    /**
     * A velocidade da dublagem em relação ao vídeo pelas durações: 1 quando a diferença é de poucos segundos por minuto
     * (vêm de cortes) ou uma conversão de quadros conhecida (25 qps, 24 qps).
     */
    fun speed(main: Double, dub: Double): Double {
        if (main <= 0 || dub <= 0) return 1.0
        val ratio = dub / main
        if (abs(ratio - 1) < .012) return 1.0
        val film = 24000.0 / 1001
        return listOf(25 / film, film / 25, 25.0 / 24, 24.0 / 25).firstOrNull { abs(ratio - it) < .004 } ?: 1.0
    }

    /**
     * Onde conferir o resto do episódio: primeiro logo à frente de onde a pessoa está assistindo, cada vez mais
     * espaçado; depois o que ficou para trás, do mais perto ao começo. O fim do vídeo sempre entra.
     */
    fun schedule(start: Double, duration: Double): List<Double> {
        val last = duration - CHECK - 15
        val out = ArrayList<Double>()
        var t = start + SEED + 25
        var gap = 60.0
        while (t < last) {
            out += t
            t += gap
            gap = min(gap * 1.6, 360.0)
        }
        if (last > start + SEED && out.none { abs(it - last) < 90 }) out += last
        t = start - CHECK - 40
        gap = 120.0
        while (t > 10) {
            out += t
            t -= gap
            gap = min(gap * 1.6, 360.0)
        }
        if (start > 90 && out.none { it < 60 }) out += 15.0
        return out
    }

    /** A curva do vídeo no tempo da dublagem (r ≠ 1: a dublagem corre mais rápido ou mais devagar). */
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
     * Procura os pedaços do vídeo ({@code main}: curva a partir de {@code start}, no tempo do vídeo) na curva da dublagem
     * que começa em {@code dubStart}. Picos isolados, silêncio, falas sem trilha comum ou um corte no meio não bastam:
     * cada pedaço precisa de nitidez, energia e correlação, e todos têm de dar o mesmo atraso. Devolve {@code c}.
     */
    fun match(main: FloatArray, dub: FloatArray, start: Double, dubStart: Double, blocks: Int, r: Double = 1.0): Double? {
        val fps = DubMatch.FPS
        val x = stretch(main, r)
        val size = (BLOCK * fps * r).toInt()
        if (x.size < size * blocks - 10 || dub.size < size) return null
        val offsets = DoubleArray(blocks)
        for (part in 0 until blocks) {
            val at = part * size
            val slice = x.copyOfRange(at, min(x.size, at + size - 10))
            val hit = DubMatch.locate(slice, dub, 0, dub.size)
            if (hit[1] < DubMatch.LONE) return null
            val index = Math.round(hit[0]).toInt()
            if (index < 0 || index + slice.size > dub.size) return null
            var xx = 0.0
            var yy = 0.0
            var xy = 0.0
            for (i in slice.indices) {
                val a = slice[i].toDouble()
                val b = dub[index + i].toDouble()
                xx += a * a
                yy += b * b
                xy += a * b
            }
            if (xx < 1 || yy < 1 || xy < .22 * sqrt(xx * yy)) return null
            offsets[part] = dubStart + hit[0] / fps - r * start - at.toDouble() / fps
        }
        if (offsets.max() - offsets.min() > MAX_ERROR) return null
        return offsets.average()
    }
}
