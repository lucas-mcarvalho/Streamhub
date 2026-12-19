package com.streamhub.hub

import android.util.Log
import com.streamhub.anime.AudioReader
import com.streamhub.anime.DubMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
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
    data class Input(val url: String, val headers: Map<String, String>, val name: String)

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

    // Apenas planos concluídos. Mesmo episódio, URLs e cabeçalhos idênticos, nunca gravados no disco.
    private data class Key(val episode: String, val main: Input, val dub: Input)
    private val cache = LinkedHashMap<Key, Pair<Long, Result>>()

    @Synchronized private fun cached(key: Key): Result? {
        val (time, result) = cache[key] ?: return null
        if (android.os.SystemClock.elapsedRealtime() - time < 15 * 60_000L) return result
        cache.remove(key)
        return null
    }

    @Synchronized private fun save(key: Key, result: Result) {
        cache[key] = android.os.SystemClock.elapsedRealtime() to result
        if (cache.size > 12) cache.remove(cache.keys.first())
    }

    class Preview(val result: Result, val start: Double)

    /** onPreview(null) retira a oferta antes de tentar outra fonte. Se o player já abriu,
     * não podemos aplicar um plano de outro arquivo a um áudio em reprodução. */
    suspend fun run(main: Input, dubs: List<Input>, episode: String, position: Double,
                    onPreview: suspend (Preview?) -> Boolean,
                    report: (String, Float) -> Unit): Result = withContext(Dispatchers.IO) {
        if (dubs.isEmpty()) throw Failed("Nenhuma fonte dublada com link direto para sincronizar.")
        for (d in dubs) cached(Key(episode, main, d))?.let { return@withContext it }
        report("Analisando as faixas de áudio…", 0f)
        val first = async { runCatching { probe(dubs.first().url, dubs.first().headers, false) } }
        val a = runCatching { probe(main.url, main.headers, preferEnglish = true) }.getOrElse {
            coroutineContext.ensureActive()
            throw Failed("Não deu para ler o áudio desta fonte (${Http.friendly(it)}).")
        } ?: throw Failed("A TV não decodifica o áudio desta fonte. Escolha uma com áudio AAC.")
        val reasons = ArrayList<String>()
        for ((index, d) in dubs.withIndex()) {
            try {
                val b = (if (index == 0) first.await().getOrThrow() else probe(d.url, d.headers, false))
                    ?: throw Failed("áudio que a TV não decodifica")
                val result = align(main, a, d, b, position, onPreview, report)
                coroutineContext.ensureActive()
                save(Key(episode, main, d), result)
                return@withContext result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reasons += "${d.name}: " + if (e is Failed) e.message else Http.friendly(e)
                if (!onPreview(null)) break
            }
        }
        throw Failed("Não deu para sincronizar com segurança. " + reasons.joinToString(" · "))
    }

    private suspend fun align(main: Input, a: AudioReader.Probe, d: Input, b: AudioReader.Probe, position: Double,
                              onPreview: suspend (Preview?) -> Boolean, report: (String, Float) -> Unit): Result = coroutineScope {
        val ratio = if (a.duration > 0 && b.duration > 0) b.duration / a.duration else 1.0
        val duration = if (ratio in 0.85..1.15) a.duration else max(a.duration, b.duration)
        if (!duration.isFinite() || duration < 120) throw Failed("não deu para saber a duração do vídeo")

        // Duas leituras por vez, uma por arquivo. Só aprova o caminho rápido com duração e
        // deslocamento compatíveis; arquivos sem índice ou com cortes passam ao método completo.
        suspend fun measure(t: Double, center: Double, seed: Boolean): Double? {
            val length = (if (seed) DubWindows.SEED else DubWindows.CHECK).toDouble()
            val margin = if (seed) DubWindows.MARGIN else DubWindows.RADIUS
            val from = max(0.0, t + center - margin)
            val end = t + center + length + margin
            return try {
                coroutineScope {
                    val x = async { decode(main.url, main.headers, a.track, t, length) }
                    val y = decode(d.url, d.headers, b.track, from, end - from)
                    DubWindows.match(x.await(), y, t, from, seed)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }

        if (position in 0.0..duration && abs(a.duration - b.duration) <= DubWindows.MARGIN) {
            val start = DubWindows.seedStart(position, duration)
            report("Conferindo o trecho inicial…", .02f)
            val offset = measure(start, 0.0, true)
            if (offset != null && abs(offset) < DubWindows.MARGIN - .5) {
                val result = Result(d, 1.0, offset, DubMatch.plan(listOf(offset), emptyList(), 1.0))
                if (position < start + DubWindows.SEED - 2) onPreview(Preview(result, start))
                if (duration >= 360 && abs(b.duration - a.duration - offset) < 2) {
                    val samples = ArrayList<Double>()
                    for ((i, t) in DubWindows.checks(duration).withIndex()) {
                        report("Conferindo a dublagem · ${i + 1} de 7", .12f + i * .10f)
                        val hit = if (t >= start && t + DubWindows.CHECK <= start + DubWindows.SEED) offset
                            else measure(t, offset, false) ?: break
                        if (abs(hit - offset) > DubWindows.MAX_ERROR) break
                        samples += hit
                    }
                    if (DubWindows.consistent(offset, samples)) return@coroutineScope result
                }
            }
        }
        report("Verificando cortes e diferenças de velocidade…", 0f)
        val total = AtomicInteger(WINDOWS)
        val done = AtomicInteger()
        val bShare = AtomicInteger()
        fun progress() {
            val share = bShare.get()
            val p = .006f * share + 0.4f * done.get() / total.get()
            report(if (share < 100) "Lendo a dublagem de ${d.name}… $share%" else "Comparando os áudios…", p.coerceIn(0f, 1f))
        }
        // o áudio dublado inteiro (só o som, 8 mil amostras por segundo) e trechos do vídeo, ao mesmo tempo
        val whole = async(Dispatchers.IO) {
            decode(d.url, d.headers, b.track, 0.0, 0.0) { t -> bShare.set((100 * t / duration).toInt().coerceIn(0, 99)); progress() }
                .also { bShare.set(100); progress() }
        }
        val slots = Semaphore(2)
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
        for (round in 0 until ROUNDS) {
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
            if (more.isEmpty()) break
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
