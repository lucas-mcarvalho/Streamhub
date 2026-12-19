package com.streamhub.anime

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import okhttp3.OkHttpClient
import org.json.JSONObject
import kotlin.math.abs

/**
 * Dublagem de outra fonte tocando junto com o vídeo (dublado sincronizado do app de TV): um segundo player, só de
 * áudio, que segue o principal. Cada parte do episódio tem o seu atraso ({@code tempo_dublado = c + r · tempo}); nas
 * partes de silêncio o dublado fica parado. Diferenças pequenas são corrigidas mudando a velocidade um pouco por
 * alguns segundos (não se ouve); grandes, com um pulo.
 */
class DubAudio(ctx: Context, private val main: ExoPlayer, spec: JSONObject, client: OkHttpClient,
               private val onWait: (Boolean) -> Unit, private val onFail: (String) -> Unit) {
    private class Part(val from: Double, val to: Double, val c: Double)

    private var r = spec.optDouble("r", 1.0)
    private var plan: List<Part>
    private val provisional = spec.has("session")
    private var session = if (provisional) DubSession.take(spec.getString("session")) else null
    @Volatile private var confirmed = !provisional
    private var waitingSince = 0L
    private var lastCorrection = 0L
    private var corrections = 0
    @Volatile private var released = false
    val checking get() = !confirmed && !released
    val name: String = spec.optString("name")
    val player: ExoPlayer
    private val ui = Handler(Looper.getMainLooper())
    /** o principal está parado esperando o dublado carregar (não foi a pessoa que pausou) */
    private var holding = false
    private var ours = false
    private var failed = false

    private val tick = object : Runnable {
        override fun run() {
            if (failed || released) return
            step()
            if (!released && !failed) ui.postDelayed(this, 70)
        }
    }

    private val mainListener = object : Player.Listener {
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (released || failed) return
            corrections = 0
            player.pause()
            if (confirmed || session?.covers(new.positionMs) == true) {
                want(new.positionMs)?.let { player.seekTo(it.coerceAtLeast(0)) }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!ours) {
                holding = false
                if (!playWhenReady) pauseDub()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) pauseDub()
        }
    }

    private fun pauseDub() { if (!released) player.pause() }

    init {
        val a = spec.optJSONArray("plan")
        plan = (0 until (a?.length() ?: 0)).map { i ->
            val o = a!!.getJSONObject(i)
            Part(o.optDouble("from", -1e9), if (o.has("to")) o.getDouble("to") else Double.POSITIVE_INFINITY,
                if (o.has("c")) o.getDouble("c") else Double.NaN)
        }.ifEmpty { listOf(Part(-1e9, Double.POSITIVE_INFINITY, 0.0)) }
        val headers = HashMap<String, String>()
        spec.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.getString(k) } }
        val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Net.USER_AGENT
        headers.keys.removeAll { it.equals("User-Agent", true) }
        val http = OkHttpDataSource.Factory(client).setUserAgent(ua).setDefaultRequestProperties(headers)
        val selector = DefaultTrackSelector(ctx).apply {
            parameters = buildUponParameters().setPreferredAudioLanguages("pt-BR", "pt")
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
        player = ExoPlayer.Builder(ctx, DefaultRenderersFactory(ctx).setEnableDecoderFallback(true).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, http)))
            .setTrackSelector(selector)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 90_000, 1_000, 2_000).setPrioritizeTimeOverSizeThresholds(true).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        player.setMediaItem(MediaItem.fromUri(Uri.parse(spec.getString("url"))), want(main.currentPosition)?.coerceAtLeast(0) ?: 0)
        player.prepare()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                fail("A dublagem de $name parou (${error.errorCodeName}).")
            }
        })
        main.addListener(mainListener)
        hold()
        ui.post(tick)
    }


    private fun fail(reason: String) {
        if (failed || released) return
        failed = true
        player.pause()
        ui.post {
            if (released) return@post
            val resume = holding
            release()
            onFail("$reason Voltando ao áudio original.")
            if (resume) main.play()
        }
    }

    private fun hold() {
        player.pause()
        if (main.playWhenReady) {
            holding = true
            setMain(false)
        }
    }

    /** Nunca extrapola o atraso inicial ao avançar, voltar ou pular uma abertura. */
    private fun allowed(pos: Long): Boolean {
        if (confirmed) return true
        val current = session
        when (val state = current?.state) {
            null, DubSession.State.Rejected -> {
                fail("Não foi possível confirmar o sincronismo.")
                return false
            }
            DubSession.State.Checking -> if (!current.covers(pos)) {
                hold()
                val now = android.os.SystemClock.elapsedRealtime()
                if (waitingSince == 0L) { waitingSince = now; onWait(true) }
                if (now - waitingSince > 120_000) fail("O trecho não foi confirmado a tempo.")
                return false
            }
            is DubSession.State.Ready -> {
                plan = state.parts.map { Part(it.from, it.to, it.c) }
                r = state.speed
                confirmed = true
                session = null
            }
        }
        if (waitingSince != 0L) { waitingSince = 0L; onWait(false) }
        return true
    }

    private fun part(posMs: Long): Part {
        val t = posMs / 1000.0
        return plan.firstOrNull { t >= it.from && t < it.to } ?: plan.last()
    }

    /** Ponto do dublado (ms) que corresponde a este ponto do vídeo; null nas partes de silêncio. */
    private fun want(posMs: Long): Long? {
        val p = part(posMs)
        if (p.c.isNaN()) return null
        return ((p.c + r * posMs / 1000.0) * 1000).toLong()
    }

    private fun setMain(play: Boolean) {
        ours = true
        main.playWhenReady = play
        ours = false
    }

    private fun step() {
        val pos = main.currentPosition
        if (!allowed(pos)) return
        if (main.playbackState != Player.STATE_READY || main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            player.pause()
            return
        }
        val mainGoing = main.playWhenReady
        val target = want(pos)
        if (target == null || target < 0) {
            // silêncio (cena que o dublado não tem, ou antes de ele começar): parado, já no ponto em que vai continuar
            player.playWhenReady = false
            if (holding) { holding = false; setMain(true) }
            val next = plan.firstOrNull { it.from > pos / 1000.0 && !it.c.isNaN() }
            val resume = next?.let { ((it.c + r * it.from) * 1000).toLong().coerceAtLeast(0) } ?: (target?.coerceAtLeast(0) ?: 0)
            if (abs(player.currentPosition - resume) > 300 && player.playbackState != Player.STATE_BUFFERING) player.seekTo(resume)
            return
        }
        val diff = player.currentPosition - target
        if (player.playbackState == Player.STATE_ENDED && target >= player.duration - 200) {
            fail("A faixa dublada terminou antes do vídeo.")
            return
        }
        // No corte ou após uma busca, os dois relógios ficam parados durante o reposicionamento.
        if (player.playbackState == Player.STATE_ENDED || abs(diff) > 150 && player.playbackState != Player.STATE_BUFFERING) {
            val now = android.os.SystemClock.elapsedRealtime()
            corrections = if (now - lastCorrection < 2500) corrections + 1 else 1
            lastCorrection = now
            if (corrections > 4) { fail("Não foi possível manter o áudio no tempo do vídeo."); return }
            hold()
            player.seekTo(target)
            return
        }
        if (!mainGoing && !holding) {
            player.playWhenReady = false
            return
        }
        when (player.playbackState) {
            Player.STATE_BUFFERING, Player.STATE_IDLE -> {
                // o dublado ainda carregando: o vídeo espera, para os dois não se separarem
                hold()
            }
            Player.STATE_READY -> {
                if (holding) { holding = false; setMain(true) }
                player.playWhenReady = main.isPlaying
                // diferença pequena: corrige em ~2 s acelerando ou atrasando até 5%
                val adj = if (abs(diff) < 25) 0.0 else (-diff / 2000.0).coerceIn(-0.05, 0.05)
                val speed = (r * main.playbackParameters.speed * (1 + adj)).toFloat()
                if (abs(player.playbackParameters.speed - speed) > 0.002f) player.setPlaybackSpeed(speed)
            }
            else -> player.playWhenReady = false
        }
    }

    fun suspendPlayback() {
        holding = false
        pauseDub()
    }

    fun release() {
        if (released) return
        released = true
        ui.removeCallbacksAndMessages(null)
        main.removeListener(mainListener)
        session?.close()
        session = null
        player.release()
    }
}
