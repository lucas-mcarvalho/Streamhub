package com.streamhub.hub

import android.media.AudioFormat
import android.net.Uri
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.extractor.DefaultExtractorsFactory
import com.streamhub.anime.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.floor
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

    private suspend fun align(main: Input, a: Probe, d: Input, report: (String, Float) -> Unit): Result = coroutineScope {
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

    // ------------------------------------------------------------------ leitura do áudio

    private class Probe(val track: Int, val duration: Double)

    /**
     * Leitor do arquivo pelos extratores do ExoPlayer: pulam direto ao ponto pelo índice do MKV/MP4 (pedidos por faixa
     * de bytes), enquanto o MediaExtractor do sistema lê o arquivo inteiro até lá num MKV por link.
     */
    @OptIn(UnstableApi::class)
    private fun open(url: String, headers: Map<String, String>): MediaExtractorCompat {
        val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Net.USER_AGENT
        val http = OkHttpDataSource.Factory(Net.client).setUserAgent(ua).setDefaultRequestProperties(headers)
        val ex = MediaExtractorCompat(DefaultExtractorsFactory(), http)
        try {
            ex.setDataSource(Uri.parse(url), 0)
        } catch (e: Exception) {
            ex.release()
            throw e
        }
        return ex
    }

    /** Duração pelo cabeçalho (o leitor do ExoPlayer não a informa); 0 se não der. */
    private fun duration(url: String, headers: Map<String, String>): Double = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(url, headers)
            var dur = 0.0
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.containsKey(MediaFormat.KEY_DURATION)) dur = max(dur, f.getLong(MediaFormat.KEY_DURATION) / 1e6)
            }
            dur
        } finally {
            ex.release()
        }
    }.onFailure { Log.i(TAG, "duração: ${it.message}") }.getOrDefault(0.0)

    /** A faixa de áudio a usar (inglês no vídeo, português no dublado) que o aparelho decodifica, e a duração. */
    @OptIn(UnstableApi::class)
    private fun probe(url: String, headers: Map<String, String>, preferEnglish: Boolean): Probe? {
        val ex = open(url, headers)
        try {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val audio = (0 until ex.trackCount).filter { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                .filter { runCatching { codecs.findDecoderForFormat(stripRate(ex.getTrackFormat(it))) != null }.getOrDefault(false) }
            if (audio.isEmpty()) return null
            fun lang(i: Int) = ex.getTrackFormat(i).getString(MediaFormat.KEY_LANGUAGE)?.lowercase() ?: ""
            val track = if (preferEnglish) audio.firstOrNull { lang(it).startsWith("en") } ?: audio.first()
            else audio.firstOrNull { lang(it).startsWith("pt") || lang(it) == "por" } ?: audio.first()
            Log.i(TAG, "faixas: " + (0 until ex.trackCount).joinToString { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) + "/" + lang(it) } + " → $track")
            return Probe(track, duration(url, headers))
        } finally {
            ex.release()
        }
    }

    /** findDecoderForFormat recusa formatos com taxa de quadros em alguns aparelhos (Android 5). */
    private fun stripRate(f: MediaFormat): MediaFormat {
        if (Build.VERSION.SDK_INT == 21) f.setString(MediaFormat.KEY_FRAME_RATE, null)
        return f
    }

    /**
     * Curva de ataques do áudio de um trecho ({@code length} 0: até o fim). O som decodificado vira mono a 8 kHz pela
     * média de cada fatia de 1/8000 s, seguindo o tempo de cada pedaço (buracos viram silêncio), como no servidor.
     */
    @OptIn(UnstableApi::class)
    private suspend fun decode(url: String, headers: Map<String, String>, track: Int, from: Double, length: Double,
                               onTime: ((Double) -> Unit)? = null): FloatArray {
        var codec: MediaCodec? = null
        val onsets = DubMatch.Onsets()
        val ex = open(url, headers)
        try {
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            if (from > 0) {
                // o índice do MKV só aparece ao chegar no primeiro bloco: lê a primeira amostra antes de pular
                ex.sampleTime
                ex.seekTo((from * 1e6).toLong(), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
            }
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(stripRate(fmt))
            codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val end = if (length > 0) (length * DubMatch.RATE).toLong() else Long.MAX_VALUE
            val outBuf = FloatArray(4096)
            var outN = 0
            var idx = -1L          // fatia de 1/8000 s sendo somada
            var sum = 0.0
            var cnt = 0
            var produced = 0L
            fun emit(v: Float) {
                outBuf[outN++] = v
                produced++
                if (outN == outBuf.size) { onsets.push(outBuf, outN); outN = 0 }
            }
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var lastReport = 0L
            while (produced < end) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0 || length > 0 && ex.sampleTime > ((from + length + 2) * 1e6).toLong()) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    continue
                }
                if (o < 0) continue
                if (info.size > 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val frames = info.size / (channels * if (float) 4 else 2)
                    val t0 = info.presentationTimeUs / 1e6 - from
                    val step = DubMatch.RATE.toDouble() / rate
                    val fb = if (float) buf.asFloatBuffer() else null
                    val sb = if (float) null else buf.asShortBuffer()
                    for (k in 0 until frames) {
                        var v = 0.0
                        for (ch in 0 until channels) v += if (fb != null) fb.get(k * channels + ch).toDouble() else sb!!.get(k * channels + ch) / 32768.0
                        val slot = floor(t0 * DubMatch.RATE + k * step).toLong()
                        if (slot < 0 || slot < idx) continue      // antes do começo pedido, ou repetido
                        if (slot != idx) {
                            if (idx >= 0 && cnt > 0) emit((sum / cnt).toFloat())
                            // buraco no tempo (pedaço que faltou): silêncio no lugar
                            val gap = if (idx < 0) slot else slot - idx - 1
                            for (z in 0 until min(gap, end - produced)) emit(0f)
                            idx = slot
                            sum = 0.0
                            cnt = 0
                        }
                        sum += v / channels
                        cnt++
                    }
                    val now = System.currentTimeMillis()
                    if (onTime != null && now - lastReport > 500) { lastReport = now; onTime(info.presentationTimeUs / 1e6) }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            if (cnt > 0 && produced < end) emit((sum / cnt).toFloat())
            if (outN > 0) onsets.push(outBuf, outN)
            return onsets.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}
