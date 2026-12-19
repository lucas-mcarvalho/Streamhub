package com.streamhub.anime

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.SeekMap
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Lê trechos do áudio de um vídeo por link (pelo decodificador do aparelho) e devolve a curva de ataques do som
 * ({@link DubMatch.Onsets}): é o que o dublado sincronizado e a conferência da fonte comparam.
 */
object AudioReader {
    private const val TAG = "AudioReader"

    /** A faixa de áudio escolhida, se ela é em português, e a duração do vídeo (0 se não deu para saber). */
    class Probe(val track: Int, val portuguese: Boolean, val duration: Double)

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
    fun duration(url: String, headers: Map<String, String>): Double = runCatching {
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

    /**
     * Leitores já abertos de um arquivo: o trecho seguinte pula direto ao ponto, sem baixar de novo o cabeçalho e o
     * índice. Cada leitor serve a uma leitura por vez; depois de {@link #close}, os devolvidos são liberados.
     */
    class Files(val url: String, val headers: Map<String, String>) : java.io.Closeable {
        private val idle = ArrayList<MediaExtractorCompat>()
        private var closed = false

        internal fun take(): MediaExtractorCompat = synchronized(idle) { idle.removeLastOrNull() } ?: open(url, headers)

        internal fun give(ex: MediaExtractorCompat) {
            val kept = synchronized(idle) { if (!closed && idle.size < 3) idle.add(ex) else false }
            if (!kept) runCatching { ex.release() }
        }

        override fun close() {
            val all = synchronized(idle) { closed = true; idle.toList().also { idle.clear() } }
            all.forEach { runCatching { it.release() } }
        }
    }

    /** O campo com o índice do arquivo (o MediaExtractorCompat não informa a duração): achado pelo tipo, vale com o R8. */
    @OptIn(UnstableApi::class)
    private val seekMapField by lazy {
        runCatching {
            MediaExtractorCompat::class.java.declaredFields.first { SeekMap::class.java.isAssignableFrom(it.type) }.apply { isAccessible = true }
        }.getOrNull()
    }

    @OptIn(UnstableApi::class)
    private fun indexDuration(ex: MediaExtractorCompat): Double = runCatching {
        val us = (seekMapField?.get(ex) as? SeekMap)?.durationUs ?: C.TIME_UNSET
        if (us == C.TIME_UNSET || us <= 0) 0.0 else us / 1e6
    }.getOrDefault(0.0)

    /**
     * A faixa de áudio a usar, entre as que o aparelho decodifica: a em português ({@code portuguese}) ou a original
     * (inglês quando marcada); sem a pedida, a primeira. Nulo quando nenhuma faixa dá para decodificar.
     */
    fun probe(url: String, headers: Map<String, String>, portuguese: Boolean, withDuration: Boolean = true): Probe? =
        Files(url, headers).use { probe(it, portuguese, withDuration) }

    /** Como o de cima, deixando o leitor aberto em {@code files} para os trechos seguintes. */
    @OptIn(UnstableApi::class)
    fun probe(files: Files, portuguese: Boolean, withDuration: Boolean = true): Probe? {
        val ex = files.take()
        var ok = false
        try {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val audio = (0 until ex.trackCount).filter { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                .filter { runCatching { codecs.findDecoderForFormat(stripRate(ex.getTrackFormat(it))) != null }.getOrDefault(false) }
            if (audio.isEmpty()) return null
            fun lang(i: Int) = ex.getTrackFormat(i).getString(MediaFormat.KEY_LANGUAGE)?.lowercase() ?: ""
            fun pt(i: Int) = lang(i).startsWith("pt") || lang(i) == "por"
            val track = if (portuguese) audio.firstOrNull { pt(it) } ?: audio.first() else audio.firstOrNull { lang(it).startsWith("en") } ?: audio.first()
            Log.i(TAG, "faixas: " + (0 until ex.trackCount).joinToString { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) + "/" + lang(it) } + " → $track")
            var dur = 0.0
            if (withDuration) {
                // o índice do MKV só aparece ao chegar no primeiro bloco; o MP4 já o tem
                ex.selectTrack(track)
                ex.sampleTime
                dur = indexDuration(ex)
                if (dur <= 0) dur = duration(files.url, files.headers)
            }
            ok = true
            return Probe(track, pt(track), dur)
        } finally {
            if (ok) files.give(ex) else ex.release()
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
     * {@code cancelled}: consultado a cada pedaço; quando diz sim, a leitura para com CancellationException.
     */
    fun decode(url: String, headers: Map<String, String>, track: Int, from: Double, length: Double,
               cancelled: () -> Boolean = { false }, onTime: ((Double) -> Unit)? = null): FloatArray =
        Files(url, headers).use { decode(it, track, from, length, cancelled, onTime) }

    /** Como o de cima, com um leitor já aberto do arquivo (devolvido a {@code files} no fim, se a leitura deu certo). */
    @OptIn(UnstableApi::class)
    fun decode(files: Files, track: Int, from: Double, length: Double,
               cancelled: () -> Boolean = { false }, onTime: ((Double) -> Unit)? = null): FloatArray {
        var codec: MediaCodec? = null
        val onsets = DubMatch.Onsets()
        val ex = files.take()
        var ok = false
        try {
            for (i in 0 until ex.trackCount) if (i != track) ex.unselectTrack(i)
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            // o índice do MKV só aparece ao chegar no primeiro bloco: lê a primeira amostra antes de pular
            // (um leitor reaproveitado está em outro ponto do arquivo: pula sempre)
            ex.sampleTime
            ex.seekTo((from * 1e6).toLong(), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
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
            var shorts = ShortArray(8192)
            var floats = FloatArray(0)
            while (produced < end) {
                if (cancelled()) throw CancellationException("leitura cancelada")
                // Não esperar pela saída enquanto ainda há espaço para enviar o próximo pacote.
                var fed = false
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i >= 0) {
                        fed = true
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
                val o = codec.dequeueOutputBuffer(info, if (fed) 0 else 5_000)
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
                    val size = frames * channels
                    if (float) {
                        if (floats.size < size) floats = FloatArray(size)
                        buf.asFloatBuffer().get(floats, 0, size)
                    } else {
                        if (shorts.size < size) shorts = ShortArray(size)
                        buf.asShortBuffer().get(shorts, 0, size)
                    }
                    val scale = if (float) 1.0 / channels else 1.0 / (32768.0 * channels)
                    for (k in 0 until frames) {
                        var v = 0.0
                        val base = k * channels
                        if (float) for (ch in 0 until channels) v += floats[base + ch]
                        else for (ch in 0 until channels) v += shorts[base + ch]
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
                        sum += v * scale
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
            ok = true
            return onsets.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (ok) files.give(ex) else ex.release()
        }
    }
}
