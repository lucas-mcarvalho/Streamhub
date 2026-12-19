package com.streamhub.anime

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.content.pm.PackageManager
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Player (ExoPlayer): toca a fonte escolhida com os cabeçalhos que o addon pede, legendas externas (PT-BR primeiro),
 * pular abertura (AniSkip), próximo episódio, toque duplo para ±10 s, brilho e volume deslizando, imagem em imagem
 * e o selo com a resolução real do vídeo comparada com a anunciada.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    companion object {
        const val ARGS = "args"
        const val RESULT = "result"
        private const val SEEK_MS = 10_000L

        /** Registrado pelo app de TV; os apps de celular não usam (o player fecha e volta ao app, como antes). */
        @JvmStatic var switcher: EpisodeSwitcher? = null
    }

    /**
     * Troca de episódio sem sair do player: recebe o episódio ({@code key}; -1 = o próximo) e onde parou no atual, avisa o
     * andamento em {@code report} e devolve os dados do outro episódio (ou o erro) em {@code done}.
     */
    fun interface EpisodeSwitcher {
        fun switchTo(key: Int, state: JSONObject, report: (String) -> Unit, done: (String?, String?) -> Unit)
    }

    private data class Skip(val kind: String, val start: Double, val end: Double)

    /** Episódio da lista do player (Voltar abre a lista, como nos apps de IPTV). */
    private data class Ep(val key: Int, val label: String, val title: String?, val overview: String?, val thumb: String?, val date: String?,
                          val watched: Boolean, val position: Double)

    private lateinit var args: JSONObject
    private lateinit var exo: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var top: LinearLayout
    private lateinit var quality: TextView
    private lateinit var hint: TextView
    private lateinit var notice: TextView
    private lateinit var skipBtn: TextView
    private lateinit var nextBtn: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var accent = Color.parseColor("#E50914")
    private var skips = emptyList<Skip>()
    private val autoSkipped = HashSet<Skip>()
    private var autoSkip = false
    private var hasNext = false
    private var done = false
    private var wantNext = false
    private var ended = false
    private var videoW = 0
    private var videoH = 0
    private var readyOnce = false
    private var lastSeek = 0L
    private var rebuffers = 0
    private var warnedSlow = false
    private var inPip = false
    private var seekAccum = 0L
    private var torrent = false
    private var subsChecked = false
    private var episodes = emptyList<Ep>()
    private var currentKey = 0
    private var switching = false
    private var panel: EpisodePanel? = null
    /** dublagem de outra fonte tocando junto (dublado sincronizado do app de TV) */
    @Volatile private var dub: DubAudio? = null
    /** conferência da fonte (é mesmo o título?): duração e áudio contra uma fonte de nome conferido ("verify" nos args) */
    private var verifyThread: Thread? = null
    @Volatile private var verifyStop = false
    private var verdict: String? = null
    private var durationChecked = false
    private var selector: DefaultTrackSelector? = null
    /** na TV (controle remoto): setas avançam e voltam, OK pausa, sem imagem em imagem */
    private val tv by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        args = JSONObject(intent.getStringExtra(ARGS) ?: "{}")
        setContentView(R.layout.player)
        accent = getSharedPreferences("theme", MODE_PRIVATE).getInt("accent", accent)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        immersive()

        view = findViewById(R.id.player)
        top = findViewById(R.id.top)
        quality = findViewById(R.id.quality)
        hint = findViewById(R.id.hint)
        notice = findViewById(R.id.notice)
        skipBtn = findViewById(R.id.skip)
        nextBtn = findViewById(R.id.next)
        showTitle()
        findViewById<ImageButton>(R.id.back).setOnClickListener { finishWithResult() }
        findViewById<ImageButton>(R.id.fit).setOnClickListener {
            val zoom = view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            view.resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            flash(if (zoom) "Preencher a tela" else "Imagem inteira")
        }
        for (b in listOf(skipBtn, nextBtn)) {
            b.background = GradientDrawable().apply { cornerRadius = 999f; setColor(accent) }
            b.elevation = 8f
        }
        skipBtn.setOnClickListener { currentSkip()?.let { seekTo((it.end * 1000).toLong()) } }
        // aviso de fonte errada: tocar nele fecha o player (o app volta às fontes)
        notice.setOnClickListener { if (notice.tag == "verify") finishWithResult() }
        nextBtn.setOnClickListener { if (switcher != null) switchEpisode(-1) else { wantNext = true; finishWithResult() } }

        readArgs()
        setupPlayer()
        setupGestures()
        styleControls()

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            top.visibility = if (inPip) View.GONE else v
            if (v == View.VISIBLE) immersive()
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // na TV, o primeiro Voltar esconde os controles; com a lista de episódios, o seguinte a abre e o outro fecha o player
            override fun handleOnBackPressed() = when {
                // aviso de fonte errada na tela: Voltar fecha o player para escolher outra
                verdict == "different" && notice.visibility == View.VISIBLE && notice.tag == "verify" -> finishWithResult()
                panel?.visible == true -> finishWithResult()
                tv && view.isControllerFullyVisible -> view.hideController()
                episodes.isNotEmpty() && switcher != null && !switching -> showPanel()
                else -> finishWithResult()
            }
        })
        ui.post(ticker)
    }

    private fun showTitle() {
        findViewById<TextView>(R.id.title).text = args.optString("title")
        findViewById<TextView>(R.id.subtitle).text = listOf(args.optString("subtitle"), args.optString("addon")).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** O que vem do app além da fonte: pular abertura, próximo episódio e a lista de episódios. */
    private fun readArgs() {
        hasNext = args.optBoolean("hasNext")
        autoSkip = args.optBoolean("autoSkip")
        skips = args.optJSONArray("skips")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { Skip(it.optString("kind"), it.optDouble("start"), it.optDouble("end")) }
        } ?: emptyList()
        currentKey = args.optInt("current")
        episodes = args.optJSONArray("episodes")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map {
                Ep(it.optInt("key"), it.optString("label"), it.optString("title").takeIf { t -> t.isNotBlank() && t != "null" },
                    it.optString("overview").takeIf { t -> t.isNotBlank() && t != "null" }, it.optString("thumb").takeIf { t -> t.isNotBlank() && t != "null" },
                    it.optString("date").takeIf { t -> t.isNotBlank() && t != "null" }, it.optBoolean("watched"), it.optDouble("position", 0.0))
            }
        } ?: emptyList()
        panel?.let { (it.root.parent as? android.view.ViewGroup)?.removeView(it.root) }
        panel = null
    }

    // ------------------------------------------------------------------ lista de episódios e troca sem sair

    private fun showPanel() {
        val p = panel ?: EpisodePanel(this, accent, Net.client, { key -> onPickEpisode(key) }).also {
            panel = it
            (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout).addView(it.root,
                FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
            it.fill(episodes.map { e -> EpisodePanel.Item(e.key, e.label, e.title, e.overview, e.thumb, e.date, e.watched, e.position) }, currentKey)
        }
        view.hideController()
        view.useController = false
        p.show(currentKey)
    }

    private fun hidePanel() {
        panel?.hide()
        view.useController = !inPip
    }

    private fun onPickEpisode(key: Int) {
        if (key == currentKey) hidePanel() else switchEpisode(key)
    }

    /** Pede ao app o outro episódio e troca o vídeo aqui mesmo; enquanto isso, o atual fica pausado. */
    private fun switchEpisode(key: Int) {
        val sw = switcher
        if (sw == null) { wantNext = true; finishWithResult(); return }
        if (switching || done) return
        switching = true
        dub?.suspendPlayback()
        hidePanel()
        exo.pause()
        val label = episodes.firstOrNull { it.key == key }?.label ?: "o próximo episódio"
        showNotice("Abrindo $label…", "switch", 0)
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val state = JSONObject().put("position", exo.currentPosition / 1000.0).put("duration", dur / 1000.0).put("ended", ended)
        sw.switchTo(key, state, { text -> runOnUiThread { if (switching && !done) showNotice(text, "switch", 0) } }) { next, error ->
            runOnUiThread {
                if (done) return@runOnUiThread
                switching = false
                if (next != null) {
                    reload(JSONObject(next))
                } else {
                    showNotice("Não deu para abrir: ${error ?: "sem fonte"}.\nVolte e escolha a fonte na tela do título.", "error", 9000)
                    if (ended) finishWithResult() else exo.play()
                }
            }
        }
    }

    /** Outro episódio no mesmo player: solta o vídeo atual (e o torrent dele, se for outro) e abre o novo. */
    private fun reload(next: JSONObject) {
        val oldHash = if (torrent) args.optString("torrentHash") else null
        dub?.release()
        dub = null
        stopVerify()
        verdict = null
        durationChecked = false
        exo.release()
        args = next
        if (!oldHash.isNullOrBlank() && oldHash != args.optString("torrentHash")) Torrents.stopHash(oldHash)
        ended = false; wantNext = false; videoW = 0; videoH = 0; readyOnce = false; rebuffers = 0; warnedSlow = false; subsChecked = false
        autoSkipped.clear()
        quality.visibility = View.GONE
        notice.visibility = View.GONE
        showTitle()
        readArgs()
        setupPlayer()
        styleControls()
        flash(args.optString("subtitle").ifBlank { "▶" })
    }

    private fun setupPlayer() {
        val headers = HashMap<String, String>()
        args.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.getString(k) } }
        val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Net.USER_AGENT
        headers.keys.removeAll { it.equals("User-Agent", true) }
        torrent = args.optBoolean("torrent")
        val http = OkHttpDataSource.Factory(if (torrent) Net.local else Net.client).setUserAgent(ua).setDefaultRequestProperties(headers)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http))

        // começa rápido (1,5 s de vídeo na memória basta) e depois segura até 2 min, para aguentar quedas da fonte
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val ptbrSource = args.optBoolean("ptbr")
        // áudio preferido: anime em japonês; o app de filmes manda o dele (português, para quem prefere dublado)
        val audioLangs = args.optJSONArray("audioLangs")?.let { a -> Array(a.length()) { a.getString(it) } } ?: arrayOf("ja", "pt-BR", "pt")
        val dubFirst = args.optBoolean("dubFirst")
        val dubSpec = args.optJSONObject("dub")
        val selector = DefaultTrackSelector(this).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguages(*audioLangs)
                // dublado sincronizado: o som vem do outro player; este só mostra a imagem
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, dubSpec != null)
                // fonte já legendada em PT-BR (legenda na imagem): nenhuma legenda extra por cima; senão, PT-BR
                .apply { if (!ptbrSource) setPreferredTextLanguages("pt-BR", "pt") }
                .build()
        }
        // extensões (o FFmpeg do app de filmes, para AC3/EAC3/DTS/TrueHD) entram quando o celular não tem o decodificador;
        // no app de anime não há extensão e nada muda
        exo = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setMediaSourceFactory(sources)
            .setLoadControl(load)
            .setTrackSelector(selector)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), dubSpec == null)
            .setHandleAudioBecomingNoisy(true)
            .build()
        view.player = exo
        this.selector = selector

        val url = args.optString("url")
        val subs = ArrayList<MediaItem.SubtitleConfiguration>()
        var defaultSet = ptbrSource
        args.optJSONArray("subtitles")?.let { a ->
            for (i in 0 until a.length()) {
                val s = a.getJSONObject(i)
                val lang = s.optString("lang")
                val isDefault = !defaultSet && lang.startsWith("pt")
                if (isDefault) defaultSet = true
                // passa pelo servidor local: codificação corrigida e tudo em WebVTT (SRT, ASS, zip/gzip)
                subs += MediaItem.SubtitleConfiguration.Builder(Uri.parse(LocalServer.subtitleUrl(s.getString("url"))))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(lang.ifBlank { null })
                    .setLabel(s.optString("label").ifBlank { null })
                    .setSelectionFlags(if (isDefault) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            }
        }
        val item = MediaItem.Builder().setUri(url).setSubtitleConfigurations(subs)
        if (args.optBoolean("hls")) item.setMimeType(MimeTypes.APPLICATION_M3U8)

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        readyOnce = true
                        if (notice.tag == "slow") notice.visibility = View.GONE
                        if (!durationChecked && exo.duration != C.TIME_UNSET && exo.duration > 0) { durationChecked = true; startVerify(exo.duration / 1000.0) }
                    }
                    Player.STATE_BUFFERING -> if (readyOnce && System.currentTimeMillis() - lastSeek > 2500) {
                        rebuffers++
                        if (rebuffers >= 3 && !warnedSlow) {
                            warnedSlow = true
                            showNotice("A fonte está lenta e o vídeo está parando.\nSe continuar, volte e escolha outra (de preferência uma \"Estável\").", "slow", 9000)
                        }
                    }
                    Player.STATE_ENDED -> {
                        ended = true
                        // próximo episódio automático: troca aqui mesmo, sem voltar ao app
                        if (switcher != null && hasNext && args.optBoolean("autoNext")) switchEpisode(-1) else finishWithResult()
                    }
                    else -> {}
                }
            }

            /** Igual ao StreamHub da web: avisa quando não há legenda em português (nem no vídeo nem nos addons). */
            override fun onTracksChanged(tracks: Tracks) {
                if (subsChecked || ptbrSource || tracks.groups.isEmpty()) return
                if (tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) return
                subsChecked = true
                // tocando dublado (áudio em português escolhido): sem legenda automática, só as forçadas (placas, letreiros)
                val ptAudio = tracks.groups.any { g -> g.type == C.TRACK_TYPE_AUDIO && (0 until g.length).any { g.isTrackSelected(it) && g.getTrackFormat(it).language?.lowercase()?.startsWith("pt") == true } }
                if (dubFirst && ptAudio || dubSpec != null) {
                    selector.parameters = selector.buildUponParameters().setPreferredTextLanguages().setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
                    return
                }
                val pt = tracks.groups.any { g -> g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.getTrackFormat(it).language?.lowercase()?.startsWith("pt") == true } }
                if (!pt) showNotice("Sem legenda em português para este vídeo: nem no arquivo nem nos addons de legenda.\nAs legendas em inglês ficam no botão de legendas.", "subs", 8000)
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width <= 0 || size.height <= 0) return
                videoW = size.width; videoH = size.height
                updateQuality()
            }

            override fun onPlayerError(error: PlaybackException) {
                val cause = error.cause
                val msg = when {
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                        "Este aparelho não consegue tocar o formato deste vídeo (provavelmente HEVC 10-bit). Volte e escolha uma fonte H.264."
                    cause is HttpDataSource.InvalidResponseCodeException ->
                        "A fonte recusou o vídeo (HTTP ${cause.responseCode}): o link pode ter expirado. Volte e escolha outra."
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
                        "A fonte não entregou um vídeo válido. Volte e escolha outra."
                    error.errorCode in 2000..2999 -> "A fonte parou de responder. Confira a internet ou escolha outra fonte."
                    else -> "Não deu para tocar: ${error.errorCodeName}. Volte e escolha outra fonte."
                }
                showNotice(msg, "error", 0)
                view.showController()
            }
        })
        exo.setMediaItem(item.build(), args.optLong("startMs", 0))
        exo.prepare()
        exo.playWhenReady = true
        if (dubSpec != null) {
            dub = DubAudio(this, exo, dubSpec, Net.client, onWait = { waiting ->
                if (waiting) showNotice("Conferindo a dublagem deste trecho…", "syncWait", 0)
                else if (notice.tag == "syncWait") notice.visibility = View.GONE
            }) { msg ->
                dub = null
                // a dublagem caiu: o vídeo volta a tocar o próprio áudio
                this.selector?.let { it.parameters = it.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build() }
                showNotice(msg, "dub", 8000)
            }
            flash(if (dub?.checking == true) "Dublagem em análise · ${dub?.name}" else "Dublado sincronizado · ${dub?.name}")
        }
    }

    /**
     * Confere a fonte: a duração na hora; o áudio, contra as fontes de referência, depois de alguns segundos tocando (para
     * não disputar a internet com o começo do vídeo). Torrent no aparelho e HLS ficam de fora (não dá para pular no arquivo).
     */
    private fun startVerify(seconds: Double) {
        val spec = args.optJSONObject("verify") ?: return
        SourceVerify.durationMismatch(seconds, spec.optInt("expectedMin", 0), spec.optBoolean("movie"))?.let { wrongSource(it); return }
        val refs = spec.optJSONArray("refs") ?: return
        if (torrent || args.optBoolean("hls") || refs.length() == 0) return
        val list = (0 until refs.length()).map { refs.getJSONObject(it) }.map { r ->
            val h = HashMap<String, String>()
            r.optJSONObject("headers")?.let { o -> o.keys().forEach { k -> h[k] = o.getString(k) } }
            SourceVerify.Ref(r.getString("url"), h, r.optString("name"))
        }
        val headers = HashMap<String, String>()
        args.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.getString(k) } }
        val url = args.optString("url")
        verifyStop = false
        verifyThread = Thread {
            try {
                for (i in 0 until 24) { if (verifyStop) return@Thread; Thread.sleep(500) }
                // A análise da dublagem já usa os decodificadores e a rede da TV.
                while (dub?.checking == true) { if (verifyStop) return@Thread; Thread.sleep(500) }
                val r = SourceVerify.run(url, headers, seconds, list) { verifyStop }
                ui.post {
                    if (verifyStop || done) return@post
                    when (r.state) {
                        SourceVerify.State.SAME -> verdict = "same"
                        SourceVerify.State.DIFFERENT -> wrongSource(r.message ?: "")
                        else -> {}
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: java.util.concurrent.CancellationException) {
            } catch (e: Exception) {
                android.util.Log.i("SourceVerify", "sem resultado: ${e.message}")
            }
        }.apply { isDaemon = true; name = "conferência da fonte"; start() }
    }

    private fun stopVerify() {
        verifyStop = true
        verifyThread?.interrupt()
        verifyThread = null
    }

    /** A fonte parece ser outro vídeo: avisa e deixa voltar às fontes (o app marca a fonte como errada). */
    private fun wrongSource(why: String) {
        verdict = "different"
        val how = if (tv) "Aperte Voltar para escolher outra fonte." else "Toque aqui para escolher outra fonte."
        showNotice("⚠ Esta fonte parece ser outro vídeo.\n$why\n$how", "verify", 30_000)
        view.showController()
    }

    /** Legenda de anime: branca com contorno preto, sem caixa, no tamanho escolhido no app; barra de progresso na cor do app. */
    private fun styleControls() {
        view.subtitleView?.apply {
            setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.DEFAULT_BOLD))
            val factor = when (args.optString("subtitleSize")) { "p" -> 0.85f; "g" -> 1.25f; else -> 1f }
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * factor)
            setApplyEmbeddedFontSizes(false)
            setBottomPaddingFraction(0.07f)
        }
        view.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
            setPlayedColor(accent)
            setScrubberColor(accent)
            setBufferedColor(0x88FFFFFF.toInt())
        }
        view.findViewById<View>(androidx.media3.ui.R.id.exo_buffering)?.let { (it as? android.widget.ProgressBar)?.indeterminateTintList = ColorStateList.valueOf(accent) }
    }

    /** Selo da resolução real; em âmbar quando é menor que a anunciada pelo addon. */
    private fun updateQuality() {
        val real = resolutionClass(videoW, videoH)
        val advertised = args.optInt("advertised", 0)
        val worse = advertised > 0 && real < advertised
        quality.text = when {
            worse -> "${label(real)} · anunciado ${label(advertised)}"
            advertised > 0 -> "${label(real)} ✓"
            else -> label(real)
        }
        quality.background = GradientDrawable().apply { cornerRadius = 999f; setColor(if (worse) Color.parseColor("#E6B45309") else Color.parseColor("#B3000000")) }
        quality.visibility = View.VISIBLE
        if (worse) showNotice("Qualidade real: ${label(real)} (${videoW}×${videoH}), menor que a anunciada (${label(advertised)}).", "quality", 6000)
    }

    private fun label(res: Int) = if (res >= 2160) "4K" else "${res}p"

    private fun resolutionClass(w: Int, h: Int) = when {
        w >= 3200 || h >= 1800 -> 2160
        w >= 2300 || h >= 1300 -> 1440
        w >= 1700 || h >= 900 -> 1080
        w >= 1100 || h >= 650 -> 720
        w >= 800 || h >= 440 -> 480
        else -> h
    }

    private fun currentSkip(): Skip? {
        val pos = exo.currentPosition / 1000.0
        return skips.firstOrNull { pos >= it.start && pos < it.end - 1 }
    }

    /** A cada meio segundo: botão de pular abertura/encerramento e o de próximo episódio. */
    private val ticker = object : Runnable {
        override fun run() {
            if (done) return
            val s = currentSkip()
            val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            val pos = exo.currentPosition
            val ed = skips.firstOrNull { it.kind == "ed" }
            val nearEnd = dur > 0 && (if (ed != null) pos >= ed.start * 1000 else dur - pos <= 100_000)
            val showNext = hasNext && nearEnd && !inPip && !switching
            if (s != null && autoSkip && s.kind != "ed" && s !in autoSkipped) {
                autoSkipped += s
                seekTo((s.end * 1000).toLong())
                flash(if (s.kind == "recap") "Recapitulação pulada" else "Abertura pulada")
            }
            if (torrent) torrentInfo()
            nextBtn.visibility = if (showNext) View.VISIBLE else View.GONE
            skipBtn.visibility = if (s != null && !showNext && !inPip) View.VISIBLE else View.GONE
            if (s != null) skipBtn.text = when (s.kind) { "ed" -> "Pular encerramento  ›"; "recap" -> "Pular recapitulação  ›"; else -> "Pular abertura  ›" }
            ui.postDelayed(this, 500)
        }
    }

    /** Carregando do torrent: mostra de quantos participantes e a que velocidade, para a pessoa saber que está andando. */
    private var torrentTick = 0
    private fun torrentInfo() {
        if (exo.playbackState != Player.STATE_BUFFERING || inPip) {
            if (notice.tag == "torrent") notice.visibility = View.GONE
            return
        }
        if (torrentTick++ % 2 != 0) return
        if (notice.visibility == View.VISIBLE && notice.tag != "torrent") return
        val st = Torrents.status()
        val rate = st.optInt("rate") / 1024.0 / 1024.0
        val pct = if (st.optLong("size") > 0) st.optLong("done") * 100 / st.optLong("size") else 0
        showNotice("Carregando do torrent · ${String.format("%.1f", rate).replace('.', ',')} MB/s · ${st.optInt("peers")} conexões · $pct% baixado", "torrent", 0)
    }

    private fun seekTo(ms: Long) {
        lastSeek = System.currentTimeMillis()
        exo.seekTo(ms.coerceAtLeast(0))
    }

    // ------------------------------------------------------------------ controle remoto

    /**
     * Com os controles escondidos: ←/→ voltam e avançam 10 s (segurar soma), OK pausa (ou aperta "Pular abertura" /
     * "Próximo episódio" quando estão na tela) e ↑/↓ mostram os controles. Com os controles à mostra, as setas andam
     * entre os botões, como de costume. As teclas de mídia do controle funcionam sempre.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // lista de episódios aberta: as setas andam nela; ↑ fecha e volta ao vídeo
        if (panel?.visible == true) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) { if (event.action == KeyEvent.ACTION_DOWN) hidePanel(); return true }
            return super.dispatchKeyEvent(event)
        }
        if (switching) return super.dispatchKeyEvent(event)
        if (inPip || view.isControllerFullyVisible) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        val center = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        val handled = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || center ||
            k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
        if (!handled) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when {
            k == KeyEvent.KEYCODE_DPAD_LEFT -> stepSeek(-SEEK_MS)
            k == KeyEvent.KEYCODE_DPAD_RIGHT -> stepSeek(SEEK_MS)
            center && event.repeatCount == 0 -> when {
                nextBtn.visibility == View.VISIBLE -> nextBtn.performClick()
                skipBtn.visibility == View.VISIBLE -> skipBtn.performClick()
                else -> {
                    if (exo.isPlaying) exo.pause() else exo.play()
                    flash(if (exo.playWhenReady) "▶" else "❚❚")
                    if (!exo.playWhenReady) view.showController()
                }
            }
            k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN -> view.showController()
        }
        return true
    }

    // ------------------------------------------------------------------ gestos

    private fun setupGestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val layer = View(this)
        view.overlayFrameLayout?.addView(layer, FrameLayout.LayoutParams(-1, -1))
        var mode = 0  // 1 = brilho, 2 = volume, 3 = horizontal (ignorado)
        var startValue = 0f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { mode = 0; return true }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (view.isControllerFullyVisible) view.hideController() else view.showController()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = layer.width
                when {
                    e.x < w / 3f -> stepSeek(-SEEK_MS)
                    e.x > w * 2 / 3f -> stepSeek(SEEK_MS)
                    else -> { if (exo.isPlaying) exo.pause() else exo.play(); flash(if (exo.playWhenReady) "▶" else "❚❚") }
                }
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                val start = e1 ?: return false
                val h = layer.height.takeIf { it > 0 } ?: return false
                if (mode == 0) {
                    val totalX = e2.x - start.x
                    val totalY = e2.y - start.y
                    if (abs(totalY) < 24 && abs(totalX) < 24) return false
                    // as bordas de cima e de baixo ficam para os gestos do sistema
                    if (abs(totalY) <= abs(totalX) || start.y < h * 0.1f || start.y > h * 0.9f) { mode = 3; return false }
                    mode = if (start.x < layer.width / 2f) 1 else 2
                    startValue = if (mode == 1) brightness() else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                }
                val delta = (start.y - e2.y) / (h * 0.8f)
                val v = (startValue + delta).coerceIn(0f, 1f)
                if (mode == 1) {
                    window.attributes = window.attributes.apply { screenBrightness = v.coerceAtLeast(0.01f) }
                    flash("☀ Brilho ${(v * 100).roundToInt()}%")
                } else if (mode == 2) {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).roundToInt(), 0)
                    flash("🔊 Volume ${(v * 100).roundToInt()}%")
                }
                return mode == 1 || mode == 2
            }
        })
        layer.setOnTouchListener { _, e -> detector.onTouchEvent(e); true }
    }

    private fun brightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0) return b
        return try { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f } catch (_: Exception) { 0.5f }
    }

    /** Toques duplos seguidos somam: −10 s, −20 s… */
    private fun stepSeek(delta: Long) {
        seekAccum = if (seekAccum != 0L && (seekAccum > 0) == (delta > 0) && hint.visibility == View.VISIBLE) seekAccum + delta else delta
        seekTo(exo.currentPosition + delta)
        flash((if (seekAccum > 0) "+" else "−") + "${abs(seekAccum) / 1000} s")
    }

    private val hideHint = Runnable { hint.visibility = View.GONE; seekAccum = 0 }
    private fun flash(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        ui.removeCallbacks(hideHint)
        ui.postDelayed(hideHint, 900)
    }

    private val hideNotice = Runnable { notice.visibility = View.GONE }
    private fun showNotice(text: String, tag: String, ms: Long) {
        notice.text = text
        notice.tag = tag
        notice.visibility = View.VISIBLE
        ui.removeCallbacks(hideNotice)
        if (ms > 0) ui.postDelayed(hideNotice, ms)
    }

    // ------------------------------------------------------------------ tela, imagem em imagem e saída

    private fun immersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    /** Saindo para a tela inicial com o vídeo tocando: continua numa janelinha (Android 8+). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= 26 && exo.isPlaying && !done && !tv) {
            val ratio = if (videoW > 0 && videoH > 0) Rational(videoW, videoH) else Rational(16, 9)
            val safe = if (ratio.toFloat() > 2.39f) Rational(239, 100) else if (ratio.toFloat() < 0.42f) Rational(42, 100) else ratio
            try { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(safe).build()) } catch (_: Exception) {}
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        view.useController = !inPip
        if (inPip) { top.visibility = View.GONE; skipBtn.visibility = View.GONE; nextBtn.visibility = View.GONE; notice.visibility = View.GONE; panel?.hide() }
    }

    override fun onStop() {
        super.onStop()
        dub?.suspendPlayback()
        // janelinha fechada no X: encerra e devolve o progresso ao app
        if (inPip || (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode)) finishWithResult()
        else exo.pause()
    }

    private fun finishWithResult() {
        if (done) return
        done = true
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val result = JSONObject()
            .put("position", exo.currentPosition / 1000.0)
            .put("duration", dur / 1000.0)
            .put("ended", ended)
            .put("next", wantNext)
            .put("width", videoW)
            .put("height", videoH)
            .put("verify", verdict ?: JSONObject.NULL)
        setResult(RESULT_OK, Intent().putExtra(RESULT, result.toString()))
        exo.pause()
        dub?.suspendPlayback()
        if (torrent) { exo.stop(); Torrents.stopHash(args.optString("torrentHash")) }
        stopVerify()
        finish()
    }

    override fun onDestroy() {
        stopVerify()
        ui.removeCallbacksAndMessages(null)
        panel?.release()
        dub?.release()
        exo.release()
        // assistido (ou desistiu): o torrent sai e o arquivo é apagado
        if (torrent) Torrents.stopHash(args.optString("torrentHash"))
        super.onDestroy()
    }
}
