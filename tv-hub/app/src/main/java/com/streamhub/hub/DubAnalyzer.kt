package com.streamhub.hub

import android.util.Log
import com.streamhub.anime.AudioReader
import com.streamhub.anime.DubMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Dublagem sincronizada na TV: a imagem de uma fonte (a melhor) com o áudio em português de outra. Lê o áudio das duas
 * pelo decodificador do aparelho e acha o atraso de cada parte do episódio ({@link DubMatch}).
 *
 * O caminho rápido acha o atraso no ponto em que a pessoa vai começar (24 s do vídeo) e já abre o player dublado; o
 * resto do episódio é conferido enquanto ela assiste, com pedaços curtos (16 s) do vídeo, primeiro os logo à frente.
 * Quando uma parte tem outro atraso (cena a mais ou a menos), o ponto exato da mudança é achado por bisseção e o plano
 * novo vai para o player na hora. Sem achar o ponto inicial, sobra o método completo, que lê a dublagem inteira.
 */
object DubAnalyzer {
    private const val TAG = "DubAnalyzer"
    // método completo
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

    /**
     * Quem recebe a dublagem antes do fim: {@code start} abre o player com o plano do trecho inicial (false: a pessoa
     * já desistiu) e {@code plan} troca o plano enquanto ela assiste.
     */
    class Live(val start: suspend (Result) -> Boolean, val plan: (Double, List<DubMatch.Segment>) -> Unit)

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

    suspend fun run(main: Input, dubs: List<Input>, episode: String, position: Double, live: Live,
                    report: (String, Float) -> Unit): Result = withContext(Dispatchers.IO) {
        if (dubs.isEmpty()) throw Failed("Nenhuma fonte dublada com link direto para sincronizar.")
        for (d in dubs) cached(Key(episode, main, d))?.let { return@withContext it }
        report("Lendo as faixas de áudio…", .02f)
        val mainFiles = AudioReader.Files(main.url, main.headers)
        val dubFiles = dubs.map { AudioReader.Files(it.url, it.headers) }
        try {
            // as faixas das fontes dubladas ao mesmo tempo que a do vídeo
            val probes = dubs.indices.map { i -> async { runCatching { AudioReader.probe(dubFiles[i], portuguese = true) } } }
            val a = runCatching { AudioReader.probe(mainFiles, portuguese = false) }.getOrElse {
                coroutineContext.ensureActive()
                throw Failed("Não deu para ler o áudio desta fonte (${Http.friendly(it)}).")
            } ?: throw Failed("A TV não decodifica o áudio desta fonte. Escolha uma com áudio AAC.")
            if (!a.duration.isFinite() || a.duration < 120) throw Failed("Não deu para saber a duração do vídeo.")
            val reasons = ArrayList<String>()
            val usable = ArrayList<Pair<Int, AudioReader.Probe>>()
            for ((i, d) in dubs.withIndex()) {
                val probed = probes[i].await()
                probed.exceptionOrNull()?.let { e ->
                    if (e is CancellationException) throw e
                    reasons += "${d.name}: ${Http.friendly(e)}"
                }
                if (probed.isFailure) continue
                val b = probed.getOrNull()
                if (b == null) { reasons += "${d.name}: áudio que a TV não decodifica"; continue }
                usable += i to b
                val tracker = DubTracker(a.duration, b.duration, d.name,
                    mainRead = { from, length -> decode(mainFiles, a.track, from, length) },
                    dubRead = { from, length -> decode(dubFiles[i], b.track, from, length) },
                    report = report, log = { Log.i(TAG, it) })
                val c0 = tracker.seed(position)
                if (c0 == null) { reasons += "${d.name}: o começo não bateu"; continue }
                coroutineContext.ensureActive()
                if (!live.start(Result(d, tracker.r, c0, DubMatch.plan(listOf(c0), emptyList(), tracker.r)))) throw CancellationException("a pessoa desistiu")
                // o começo do vídeo carrega primeiro; a conferência vem logo depois
                delay(4000)
                val result = try {
                    val done = tracker.follow { r, plan -> live.plan(r, plan) }
                    Result(d, done.r, done.c, done.plan)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // a conferência rápida não fechou: o método completo, enquanto a pessoa assiste
                    Log.i(TAG, "${d.name}: conferência rápida falhou (${e.message}); método completo")
                    full(mainFiles, a, d, dubFiles[i], b, report).also { live.plan(it.r, it.plan) }
                }
                save(Key(episode, main, d), result)
                return@withContext result
            }
            // nenhuma fonte bateu no ponto inicial: o método completo, uma de cada vez
            for ((i, b) in usable) {
                val d = dubs[i]
                try {
                    val result = full(mainFiles, a, d, dubFiles[i], b, report)
                    coroutineContext.ensureActive()
                    save(Key(episode, main, d), result)
                    return@withContext result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reasons += "${d.name}: " + if (e is Failed) e.message else Http.friendly(e)
                }
            }
            throw Failed("Não deu para sincronizar com segurança. " + reasons.distinct().joinToString(" · "))
        } finally {
            mainFiles.close()
            dubFiles.forEach { it.close() }
        }
    }

    /** O método completo: o áudio dublado inteiro, trechos do vídeo espalhados, velocidade e cortes. */
    private suspend fun full(mainFiles: AudioReader.Files, a: AudioReader.Probe, d: Input, dubFiles: AudioReader.Files,
                             b: AudioReader.Probe, report: (String, Float) -> Unit): Result = coroutineScope {
        val ratio = if (a.duration > 0 && b.duration > 0) b.duration / a.duration else 1.0
        val duration = if (ratio in 0.85..1.15) a.duration else max(a.duration, b.duration)
        if (!duration.isFinite() || duration < 120) throw Failed("não deu para saber a duração do vídeo")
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
            decode(dubFiles, b.track, 0.0, 0.0) { t -> bShare.set((100 * t / duration).toInt().coerceIn(0, 99)); progress() }
                .also { bShare.set(100); progress() }
        }
        val slots = Semaphore(2)
        val span = duration - WINDOW_S - 10
        val first = (0 until WINDOWS).map { i ->
            val t = max(0.0, 5 + span * (0.04 + 0.92 * i / (WINDOWS - 1)))
            async(Dispatchers.IO) {
                val w = slots.withPermit { decode(mainFiles, a.track, t, WINDOW_S) }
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
                    val w = slots.withPermit { decode(mainFiles, a.track, t, REFINE_S) }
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
            async(Dispatchers.IO) { DubMatch.cut(slots.withPermit { decode(mainFiles, a.track, from, to - from) }, from, curve, r, c[i], c[i + 1]) }
        }.awaitAll()
        val plan = DubMatch.plan(c, cuts, r)
        Log.i(TAG, "${d.name}: método completo, velocidade $r, partes $plan")
        Result(d, r, DubMatch.mean(g.maxBy { it.size }, r), plan)
    }

    // ------------------------------------------------------------------ leitura do áudio (AudioReader, compartilhado)

    private suspend fun decode(files: AudioReader.Files, track: Int, from: Double, length: Double,
                               onTime: ((Double) -> Unit)? = null): FloatArray {
        val ctx = coroutineContext
        return AudioReader.decode(files, track, from, length, { !ctx.isActive }, onTime)
    }
}
