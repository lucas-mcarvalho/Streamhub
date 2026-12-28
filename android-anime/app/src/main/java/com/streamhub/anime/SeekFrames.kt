package com.streamhub.anime

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.extractor.DefaultExtractorsFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Quais miniaturas buscar e em que ordem. O vídeo é dividido em pontos de 10 s; uma grade mais larga (no máximo 100 pontos)
 * é preenchida aos poucos, para haver sempre uma imagem por perto, e o ponto exato entra quando a pessoa para nele.
 */
internal class SeekSlots(durationMs: Long) {
    val count = max(1, (durationMs / STEP_MS).toInt())
    val coarse = max(6, (count + 99) / 100)

    fun slot(ms: Long) = ((ms + STEP_MS / 2) / STEP_MS).toInt().coerceIn(0, count - 1)
    fun isCoarse(slot: Int) = slot % coarse == 0

    /** O ponto escolhido, depois os vizinhos na direção em que a pessoa anda; com o vídeo folgado, o resto da grade. */
    fun next(wanted: Int, forward: Boolean, position: Int, calm: Boolean, missing: (Int) -> Boolean): Int? {
        if (wanted >= 0) {
            if (missing(wanted)) return wanted
            if (calm) for (k in 1..4) (wanted + if (forward) k else -k).takeIf { it in 0 until count && missing(it) }?.let { return it }
        }
        if (!calm) return null
        val from = if (wanted >= 0) wanted else position
        // o que vem pela frente conta como mais perto do que o que já passou
        return (0 until count step coarse).filter(missing).minByOrNull { if (it >= from) it - from else (from - it) * 3 }
    }

    companion object { const val STEP_MS = 10_000L }
}

/**
 * Miniaturas da linha do tempo na TV: abre o vídeo por um segundo leitor, pula aos quadros-chave e os decodifica em
 * software (HEVC pelo {@link HevcFrame}, o resto pelo Android), para não disputar com o player o decodificador da TV. Fica quieto enquanto o vídeo não tiver folga na memória
 * e desiste depois de algumas falhas seguidas (arquivo sem índice, formato sem decodificador): sobra só o tempo na tela.
 */
@OptIn(UnstableApi::class)
internal class SeekFrames(private val url: String, private val headers: Map<String, String>, durationMs: Long, private val onFrame: () -> Unit) {
    private val slots = SeekSlots(durationMs)
    private val lock = ReentrantLock()
    private val wake = lock.newCondition()
    private val grid = HashMap<Int, Bitmap>()
    private val recent = object : LinkedHashMap<Int, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?) = size > 60
    }
    private val failed = HashSet<Int>()
    private var wanted = -1
    private var forward = true
    private var position = 0
    private var calm = false
    @Volatile private var closed = false
    /** desistiu deste vídeo */
    @Volatile var dead = false
        private set

    private val thread = Thread({ loop() }, "miniaturas").apply { isDaemon = true; start() }

    /** A miniatura do ponto ou, até ela chegar, a mais próxima (até 45 s de distância). */
    fun at(ms: Long): Bitmap? = lock.withLock {
        val s = slots.slot(ms)
        grid[s] ?: recent[s] ?: run {
            val near = (grid.keys + recent.keys).minByOrNull { abs(it - s) }?.takeIf { abs(it - s) * SeekSlots.STEP_MS <= 45_000 }
            near?.let { grid[it] ?: recent[it] }
        }
    }

    fun want(ms: Long, ahead: Boolean) = lock.withLock { wanted = slots.slot(ms); forward = ahead; wake.signalAll() }
    fun rest() = lock.withLock { wanted = -1 }

    /** Onde o vídeo está e se há folga (vídeo na memória) para buscar imagens que ninguém pediu ainda. */
    fun tick(ms: Long, free: Boolean) = lock.withLock { position = slots.slot(ms); calm = free }

    fun close() {
        closed = true
        lock.withLock { wake.signalAll() }
        thread.interrupt()
    }

    private fun missing(s: Int) = s !in grid && s !in recent && s !in failed

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        var errors = 0
        var worked = System.currentTimeMillis()
        var reader: Reader? = null
        try {
            while (!closed) {
                val slot = lock.withLock {
                    slots.next(wanted, forward, position, calm, ::missing) ?: run { wake.await(500, TimeUnit.MILLISECONDS); null }
                }
                if (slot == null) {
                    // parado há um tempo: devolve a memória do decodificador e a conexão
                    if (reader != null && System.currentTimeMillis() - worked > 30_000) { reader.close(); reader = null }
                    continue
                }
                try {
                    val r = reader ?: Reader().also { reader = it }
                    val image = r.frame(slot * SeekSlots.STEP_MS * 1000)
                    lock.withLock { if (slots.isCoarse(slot)) grid[slot] = image else recent[slot] = image }
                    errors = 0
                    if (!closed) onFrame()
                    // sem ninguém esperando, vai devagar
                    lock.withLock { if (wanted < 0) wake.await(300, TimeUnit.MILLISECONDS) }
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Throwable) {
                    if (closed) return
                    Log.i(TAG, "sem miniatura em ${slot * 10} s: ${e.javaClass.simpleName} ${e.message}")
                    reader?.close()
                    reader = null
                    lock.withLock { failed += slot }
                    if (++errors >= 4 || e is Unsupported) { dead = true; return }
                }
                worked = System.currentTimeMillis()
            }
        } catch (_: InterruptedException) {
        } finally {
            reader?.close()
        }
    }

    private class Unsupported(why: String) : Exception(why)

    /** O arquivo aberto e o decodificador, reaproveitados de um quadro para o outro. */
    private inner class Reader {
        private val ex: MediaExtractorCompat
        private var codec: MediaCodec? = null
        private var hevc: HevcFrame? = null
        private var sample = java.nio.ByteBuffer.allocate(0)
        private lateinit var track: MediaFormat
        private var prefix = ByteArray(0)
        private var gray = false

        init {
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Net.USER_AGENT
            val http = OkHttpDataSource.Factory(client).setUserAgent(ua).setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", true) })
            ex = MediaExtractorCompat(DefaultExtractorsFactory(), http)
            try { open() } catch (e: Throwable) { close(); throw e }
        }

        private fun open() {
            ex.setDataSource(Uri.parse(url), 0)
            val i = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: throw Unsupported("sem faixa de vídeo")
            track = ex.getTrackFormat(i)
            ex.selectTrack(i)
            var mime = track.getString(MediaFormat.KEY_MIME)!!
            if (mime == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION) {
                // a camada de base é um HEVC comum; no perfil 5 as cores são próprias do Dolby Vision, então fica em cinza
                val id = track.getString("codecs-string").orEmpty()
                mime = if (id.startsWith("dva")) MediaFormat.MIMETYPE_VIDEO_AVC else if (id.startsWith("dav1")) "video/av01" else MediaFormat.MIMETYPE_VIDEO_HEVC
                gray = id.contains(".05")
            }
            val w = track.getInteger(MediaFormat.KEY_WIDTH)
            val h = track.getInteger(MediaFormat.KEY_HEIGHT)
            if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) hevc = HevcFrame.create()
            val name = if (hevc != null) "hevcframe" else software(mime, w, h) ?: throw Unsupported("sem decodificador em software para $mime ${w}x$h")
            val f = MediaFormat.createVideoFormat(mime, w, h)
            for (k in listOf("csd-0", "csd-1", "csd-2")) track.getByteBuffer(k)?.let { b ->
                val bytes = ByteArray(b.duplicate().apply { rewind() }.remaining()).also { b.duplicate().apply { rewind() }.get(it) }
                f.setByteBuffer(k, java.nio.ByteBuffer.wrap(bytes))
                // repetido antes de cada quadro: alguns decodificadores esquecem os parâmetros no flush
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC || mime == MediaFormat.MIMETYPE_VIDEO_HEVC) prefix += bytes
            }
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, (w * h * 3 / 2).coerceIn(1 shl 20, 8 shl 20))
            f.setInteger(MediaFormat.KEY_PRIORITY, 1)
            if (hevc == null) codec = MediaCodec.createByCodecName(name).apply { configure(f, null, null, 0); start() }
            // o índice do MKV só aparece ao chegar no primeiro bloco
            ex.sampleTime
            Log.i(TAG, "miniaturas: $name ${w}x$h")
        }

        fun frame(us: Long): Bitmap {
            ex.seekTo(us, MediaExtractorCompat.SEEK_TO_CLOSEST_SYNC)
            var skipped = 0
            while (ex.sampleTime >= 0 && ex.sampleFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0 && skipped++ < 300) ex.advance()
            val t = ex.sampleTime
            if (t < 0) throw IllegalStateException("fim do arquivo")
            // sem índice, o leitor volta ao começo do arquivo
            if (abs(t - us) > 60_000_000) throw IllegalStateException("pulou para ${t / 1_000_000} s")
            hevc?.let { d ->
                val size = ex.sampleSize.toInt() + prefix.size
                if (sample.capacity() < size) sample = java.nio.ByteBuffer.allocate(size + size / 2)
                sample.clear()
                sample.put(prefix)
                val n = ex.readSampleData(sample, prefix.size)
                val p = d.decode(sample.array(), prefix.size + n, WIDTH)
                return picture(p.y, p.u, p.v, p.height, p.transfer == 16 || color(MediaFormat.KEY_COLOR_TRANSFER) == MediaFormat.COLOR_TRANSFER_ST2084,
                    p.matrix == 9 || color(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT2020, p.full, track.getInteger(MediaFormat.KEY_HEIGHT))
            }
            val c = codec!!
            val i = c.dequeueInputBuffer(3_000_000)
            if (i < 0) throw IllegalStateException("decodificador ocupado")
            val buf = c.getInputBuffer(i)!!
            if (ex.sampleSize + prefix.size > buf.capacity()) throw IllegalStateException("quadro grande demais")
            buf.clear()
            buf.put(prefix)
            val n = ex.readSampleData(buf, prefix.size)
            c.queueInputBuffer(i, 0, prefix.size + n, t, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            val info = MediaCodec.BufferInfo()
            val limit = System.currentTimeMillis() + 6000
            var out: Bitmap? = null
            while (out == null && !closed && System.currentTimeMillis() < limit) {
                val o = c.dequeueOutputBuffer(info, 100_000)
                if (o < 0) continue
                try {
                    if (info.size > 0) c.getOutputImage(o)?.use { out = picture(it, c.outputFormat) }
                } finally {
                    c.releaseOutputBuffer(o, false)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            c.flush()
            return out ?: throw IllegalStateException("o decodificador não devolveu imagem")
        }

        private fun color(key: String, format: MediaFormat = track) =
            listOf(format, track).firstNotNullOfOrNull { f -> if (f.containsKey(key)) f.getInteger(key).takeIf { it > 0 } else null }

        private fun picture(img: Image, format: MediaFormat): Bitmap {
            val crop = img.cropRect
            val h = (WIDTH * crop.height() / crop.width()).coerceIn(80, 320)
            // 10 bits (P010): dois bytes por amostra, o mais significativo é o segundo
            val high = if (img.format == 54) 1 else 0
            val y = shrink(img.planes[0], crop.left, crop.top, crop.width(), crop.height(), WIDTH, h, 3, high)
            val u = shrink(img.planes[1], crop.left / 2, crop.top / 2, crop.width() / 2, crop.height() / 2, WIDTH, h, 2, high)
            val v = shrink(img.planes[2], crop.left / 2, crop.top / 2, crop.width() / 2, crop.height() / 2, WIDTH, h, 2, high)
            return picture(y, u, v, h, color(MediaFormat.KEY_COLOR_TRANSFER, format) == MediaFormat.COLOR_TRANSFER_ST2084,
                color(MediaFormat.KEY_COLOR_STANDARD, format) == MediaFormat.COLOR_STANDARD_BT2020,
                color(MediaFormat.KEY_COLOR_RANGE, format) == MediaFormat.COLOR_RANGE_FULL, crop.height())
        }

        private fun picture(y: IntArray, u: IntArray, v: IntArray, h: Int, hdr: Boolean, bt2020: Boolean, full: Boolean, lines: Int): Bitmap {
            if (gray) { u.fill(128); v.fill(128) }
            val pq = gray || hdr
            val wide = bt2020 || pq
            val sd = lines < 650
            val kr = if (wide) 0.2627f else if (sd) 0.299f else 0.2126f
            val kb = if (wide) 0.0593f else if (sd) 0.114f else 0.0722f
            return Bitmap.createBitmap(toRgb(y, u, v, kr, kb, full, pq), WIDTH, h, Bitmap.Config.RGB_565)
        }

        fun close() {
            runCatching { codec?.release() }
            codec = null
            runCatching { hevc?.close() }
            hevc = null
            runCatching { ex.release() }
        }
    }

    companion object {
        private const val TAG = "SeekFrames"
        private const val WIDTH = 320

        /** As conexões do app, com espera curta: miniatura que demora não serve mais. */
        private val client by lazy { Net.client.newBuilder().readTimeout(10, TimeUnit.SECONDS).build() }

        private fun software(mime: String, w: Int, h: Int): String? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { c ->
            !c.isEncoder && c.supportedTypes.any { it.equals(mime, true) } &&
                (if (Build.VERSION.SDK_INT >= 29) c.isSoftwareOnly else c.name.startsWith("OMX.google.") || c.name.startsWith("c2.android.")) &&
                runCatching { c.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(w, h) }.getOrDefault(false)
        }?.name

        /** Reduz um plano da imagem pela média de {@code n}×{@code n} pontos por pixel. */
        private fun shrink(p: Image.Plane, left: Int, top: Int, w: Int, h: Int, outW: Int, outH: Int, n: Int, high: Int): IntArray {
            val buf = p.buffer.duplicate()
            val row = ByteArray(p.rowStride)
            val xs = IntArray(outW * n) { (left + (it * 2 + 1) * w / (outW * n * 2)) * p.pixelStride + high }
            val out = IntArray(outW * outH)
            for (j in 0 until outH * n) {
                buf.position((top + (j * 2 + 1) * h / (outH * n * 2)) * p.rowStride)
                buf.get(row, 0, min(row.size, buf.remaining()))
                val base = j / n * outW
                for (i in xs.indices) out[base + i / n] += row[xs[i]].toInt() and 0xff
            }
            for (i in out.indices) out[i] /= n * n
            return out
        }

        /** Curva PQ (HDR10): do valor gravado à luz, em unidades de 100 nits. */
        private val pqLight by lazy {
            FloatArray(1024) {
                val e = (it / 1023.0).pow(1 / 78.84375)
                (100 * (max(e - 0.8359375, 0.0) / (18.8515625 - 18.6875 * e)).pow(1 / 0.1593017578125)).toFloat()
            }
        }

        internal fun toRgb(y: IntArray, u: IntArray, v: IntArray, kr: Float, kb: Float, full: Boolean, pq: Boolean): IntArray {
            val kg = 1 - kr - kb
            val yo = if (full) 0 else 16
            val ys = if (full) 255f else 219f
            val cs = if (full) 255f else 224f
            fun byte(x: Float) = (x * 255 + 0.5f).toInt().coerceIn(0, 255)
            return IntArray(y.size) { i ->
                val l = (y[i] - yo) / ys
                val cb = (u[i] - 128) / cs
                val cr = (v[i] - 128) / cs
                var r = l + 2 * (1 - kr) * cr
                var b = l + 2 * (1 - kb) * cb
                var g = l - (2 * (1 - kr) * kr * cr + 2 * (1 - kb) * kb * cb) / kg
                if (pq) {
                    // HDR numa imagem comum: luz de verdade, cores para BT.709 e os brilhos comprimidos
                    fun light(x: Float) = pqLight[(x * 1023).toInt().coerceIn(0, 1023)]
                    fun tone(x: Float): Float { val p = max(x, 0f); return min(1f, p * (1 + p / 100) / (1 + p)).pow(1 / 2.2f) }
                    val lr = light(r); val lg = light(g); val lb = light(b)
                    r = tone(1.6605f * lr - 0.5876f * lg - 0.0728f * lb)
                    g = tone(-0.1246f * lr + 1.1329f * lg - 0.0083f * lb)
                    b = tone(-0.0182f * lr - 0.1006f * lg + 1.1187f * lb)
                }
                (0xff shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
            }
        }
    }
}
