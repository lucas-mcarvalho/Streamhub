package com.streamhub.hub

import android.util.Log
import com.streamhub.anime.AudioReader
import com.streamhub.anime.DubMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/**
 * Dublagem sincronizada na TV: a imagem de uma fonte (a melhor) com o áudio em português de outra. Lê o áudio das duas
 * pelo decodificador do aparelho, acha o atraso de cada parte do episódio ({@link DubMatch}) e devolve o que o player
 * precisa para tocar o dublado junto com o vídeo.
 */
object DubAnalyzer {
    private const val TAG = "DubAnalyzer"
    private const val WINDOWS = 7
    private const val WINDOW_S = 40.0
    private const val SEARCH_S = 180.0
    private const val GAP_S = 70.0
    private const val REFINE_S = 30.0
    private const val ROUNDS = 4
    private const val MAX_PARTS = 6

    /** Uma fonte de áudio: link direto e cabeçalhos. */
    class Input(val url: String, val headers: Map<String, String>, val name: String)

    class Result(val dub: Input, val r: Double, val a: Double, val plan: List<DubMatch.Segment>) {
        /** Para o player: {"url","headers","name","r","plan":[{"from","to"?,"c"?}]} (sem "to": até o fim; sem "c": silêncio). */
        fun toJson(): JSONObject = JSONObject().put("url", dub.url).put("headers", JSONObject(dub.headers as Map<*, *>)).put("name", dub.name)
            .put("r", r).put("plan", JSONArray(plan.map { s ->
                JSONObject().put("from", if (s.from.isInfinite()) -1e9 else s.from).apply {
                    if (!s.to.isInfinite()) put("to", s.to)
                    if (!s.silence) put("c", s.c)
                }
            }))
    }

    class Failed(message: String) : Exception(message)

    private val HLS = Regex("\\.m3u8($|[?&#])", RegexOption.IGNORE_CASE)

    /** Fonte que dá para usar como imagem do dublado sincronizado: sem dublagem, link direto (ou TorBox), sem HLS. */
    fun syncable(s: Source, instant: Boolean) = !s.dub && (instant || s.kind == "HTTP" && !s.url.isNullOrBlank() && !HLS.containsMatchIn(s.url))

    /** As fontes dubladas que servem: link direto; as sem tamanho (streaming) e as menores primeiro (leem mais rápido). */
    fun candidates(all: List<Source>): List<Source> = all.filter { it.dub && it.kind == "HTTP" && !it.url.isNullOrBlank() && !HLS.containsMatchIn(it.url) }
        .sortedWith(compareBy<Source> { if (it.sizeBytes == null) 0 else 1 }.thenBy { it.sizeBytes ?: 0L })
        .distinctBy { it.url }
        .take(3)

    /** {@code report}: texto e andamento (0..1). Tenta as fontes dubladas na ordem até uma alinhar com segurança. */
    suspend fun run(main: Input, dubs: List<Input>, report: (String, Float) -> Unit): Result = withContext(Dispatchers.IO) {
        if (dubs.isEmpty()) throw Failed("Nenhuma fonte dublada com link direto para sincronizar.")
        report("Analisando o vídeo…", 0f)
        val a = runCatching { probe(main.url, main.headers, preferEnglish = true) }.getOrElse { throw Failed("Não deu para ler o áudio desta fonte (${Http.friendly(it)}).") }
            ?: throw Failed("A TV não decodifica o áudio desta fonte (DD+, DTS ou TrueHD). Escolha uma com áudio AAC (\"AAC\" no nome).")
        val reasons = ArrayList<String>()
        for (d in dubs) {
            try {
                return@withContext align(main, a, d, report)
            } catch (e: Failed) {
                reasons += "${d.name}: ${e.message}"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "falhou com ${d.name}", e)
                reasons += "${d.name}: ${Http.friendly(e)}"
            }
        }
        throw Failed("Não deu para sincronizar com segurança. " + reasons.joinToString(" · "))
    }

    private suspend fun align(main: Input, a: AudioReader.Probe, d: Input, report: (String, Float) -> Unit): Result = coroutineScope {
        val b = probe(d.url, d.headers, preferEnglish = false) ?: throw Failed("áudio que a TV não decodifica")
        // alguns arquivos (MKV por link) não informam a duração certa: sendo o mesmo episódio, vale a do dublado; se as
        // versões forem mesmo diferentes, a comparação do som recusa adiante
        val ratio = if (a.duration > 0 && b.duration > 0) b.duration / a.duration else 1.0
        val duration = if (ratio in 0.85..1.15) a.duration else max(a.duration, b.duration)
        if (duration < 120) throw Failed("não deu para saber a duração do vídeo")
        val total = AtomicInteger(WINDOWS)
        val done = AtomicInteger()
        var bShare = 0f
        fun progress() {
            val p = 0.6f * bShare + 0.4f * done.get() / total.get()
            report(if (bShare < 1f) "Lendo a dublagem de ${d.name}… ${(bShare * 100).toInt()}%" else "Comparando os áudios…", p.coerceIn(0f, 1f))
        }
        // o áudio dublado inteiro (só o som, 8 mil amostras por segundo) e trechos do vídeo, ao mesmo tempo
        val whole = async(Dispatchers.IO) {
            decode(d.url, d.headers, b.track, 0.0, 0.0) { t -> bShare = (t / duration).toFloat().coerceIn(0f, 0.99f); progress() }
                .also { bShare = 1f; progress() }
        }
        val slots = Semaphore(3)
        val span = duration - WINDOW_S - 10
        val first = (0 until WINDOWS).map { i ->
            val t = max(0.0, 5 + span * (0.04 + 0.92 * i / (WINDOWS - 1)))
            async(Dispatchers.IO) {
                val w = slots.withPermit { decode(main.url, main.headers, a.track, t, WINDOW_S) }
                done.incrementAndGet(); progress()
                val curve = whole.await()
                val hit = DubMatch.locate(w, curve, ((t - SEARCH_S) * DubMatch.FPS).toInt(), ((t + SEARCH_S) * DubMatch.FPS).toInt())
                DubMatch.Point(t, hit[0] / DubMatch.FPS - t, hit[1])
            }
        }
        val points = ArrayList(first.awaitAll())
        val curve = whole.await()
        val r = DubMatch.speed(points)
        if (r.isNaN()) throw Failed("poucos trechos parecidos (talvez outra edição ou outro áudio)")

        // partes com atrasos diferentes: mede trechos entre as que discordam, até achar onde muda
        val tried = HashSet<Long>()
        repeat(ROUNDS) {
            val g = DubMatch.groups(points, r)
            val more = ArrayList<kotlinx.coroutines.Deferred<DubMatch.Point>>()
            for (i in 0 until g.size - 1) {
                val p = g[i].last()
                val q = g[i + 1].first()
                if (q.t - p.t <= GAP_S) continue
                val mid = (p.t + q.t) / 2
                val lo = min(DubMatch.base(p, r), DubMatch.base(q, r))
                val hi = max(DubMatch.base(p, r), DubMatch.base(q, r))
                val t = listOf(mid, mid - 25, mid + 25).firstOrNull { tried.add(Math.round(it)) } ?: continue
                total.incrementAndGet()
                more += async(Dispatchers.IO) {
                    val w = slots.withPermit { decode(main.url, main.headers, a.track, t, REFINE_S) }
                    done.incrementAndGet(); progress()
                    val hit = DubMatch.locate(w, curve, ((lo + r * t - 60) * DubMatch.FPS).toInt(), ((hi + r * t + 60) * DubMatch.FPS).toInt())
                    DubMatch.Point(t, hit[0] / DubMatch.FPS - t, hit[1])
                }
            }
            if (more.isEmpty()) return@repeat
            points.addAll(more.awaitAll())
        }
        val g = DubMatch.groups(points, r)
        val confident = g.sumOf { it.size }
        if (g.isEmpty() || confident < 3 && !(confident == 2 && g.size == 1)) throw Failed("poucos trechos parecidos (talvez outra edição ou outro áudio)")
        if (g.size > MAX_PARTS) throw Failed("as versões têm cenas muito diferentes")

        // o ponto exato de cada mudança
        report("Acertando os pontos de mudança…", 0.97f)
        val c = g.map { DubMatch.mean(it, r) }
        val cuts = (0 until g.size - 1).map { i ->
            val p = g[i].last()
            val q = g[i + 1].first()
            val from = max(p.t, (p.t + q.t + WINDOW_S) / 2 - 150)
            val to = min(q.t + REFINE_S, from + 300)
            async(Dispatchers.IO) { DubMatch.cut(slots.withPermit { decode(main.url, main.headers, a.track, from, to - from) }, from, curve, r, c[i], c[i + 1]) }
        }.awaitAll()
        val plan = DubMatch.plan(c, cuts, r)
        Log.i(TAG, "${d.name}: velocidade $r, partes $plan")
        Result(d, r, DubMatch.mean(g.maxBy { it.size }, r), plan)
    }

    // ------------------------------------------------------------------ leitura do áudio (AudioReader, compartilhado)

    private fun probe(url: String, headers: Map<String, String>, preferEnglish: Boolean) = AudioReader.probe(url, headers, portuguese = !preferEnglish)

    private suspend fun decode(url: String, headers: Map<String, String>, track: Int, from: Double, length: Double,
                               onTime: ((Double) -> Unit)? = null): FloatArray {
        val ctx = coroutineContext
        return AudioReader.decode(url, headers, track, from, length, { !ctx.isActive }, onTime)
    }
}
