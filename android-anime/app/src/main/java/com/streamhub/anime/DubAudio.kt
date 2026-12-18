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
class DubAudio(ctx: Context, private val main: ExoPlayer, spec: JSONObject, client: OkHttpClient, private val onFail: (String) -> Unit) {
    private class Part(val from: Double, val to: Double, val c: Double)

    private val r = spec.optDouble("r", 1.0)
    private val plan: List<Part>
    val name: String = spec.optString("name")
    val player: ExoPlayer
    private val ui = Handler(Looper.getMainLooper())
    /** o principal está parado esperando o dublado carregar (não foi a pessoa que pausou) */
    private var holding = false
    private var ours = false
    private var failed = false

    private val tick = object : Runnable {
        override fun run() {
            if (failed) return
            step()
            ui.postDelayed(this, 100)
        }
    }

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
                if (failed) return
                failed = true
                ui.post {
                    release()
                    onFail("A dublagem de $name parou (${error.errorCodeName}): voltando ao áudio original.")
                }
            }
        })
        main.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) want(new.positionMs)?.let { if (!failed) player.seekTo(it.coerceAtLeast(0)) }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // a pessoa pausou ou continuou: não é mais o dublado que segura o vídeo
                if (!ours) holding = false
            }
        })
        ui.post(tick)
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
        val target = want(pos)
        val mainGoing = main.playWhenReady && main.playbackState == Player.STATE_READY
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
        if (abs(diff) > 350 && player.playbackState != Player.STATE_BUFFERING) {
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
                if (mainGoing) { holding = true; setMain(false) }
                player.playWhenReady = true
            }
            Player.STATE_READY -> {
                if (holding) { holding = false; setMain(true) }
                player.playWhenReady = true
                // diferença pequena: corrige em ~2 s acelerando ou atrasando até 5%
                val adj = if (abs(diff) < 25) 0.0 else (-diff / 2000.0).coerceIn(-0.05, 0.05)
                val speed = (r * main.playbackParameters.speed * (1 + adj)).toFloat()
                if (abs(player.playbackParameters.speed - speed) > 0.002f) player.setPlaybackSpeed(speed)
            }
            else -> player.playWhenReady = false
        }
    }

    fun release() {
        ui.removeCallbacks(tick)
        if (holding) { holding = false; setMain(true) }
        player.release()
    }
}
