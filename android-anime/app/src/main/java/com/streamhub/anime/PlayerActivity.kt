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
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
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
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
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
        /** o app estava em pé quando abriu o player: a arte gira junto com a tela */
        const val PORTRAIT = "portrait"
        const val RESULT = "result"
        private const val SEEK_MS = 10_000L
        /** marca, no id da faixa, as legendas que vieram dos addons (as outras são do próprio arquivo) */
        private const val EXTERNAL_SUB = "addon-sub"

        /** Registrado pelo app de TV; os apps de celular não usam (o player fecha e volta ao app, como antes). */
        @JvmStatic var switcher: EpisodeSwitcher? = null
        /** Também só do app de TV: trocar a fonte com o vídeo aberto e a miniatura na tela do título. */
        @JvmStatic var sources: SourceSwitcher? = null
        @JvmStatic var miniHost: MiniHost? = null
    }

    /** As fontes do vídeo aberto ({@code list} devolve um JSON com {key, title, detail, tags, current}) e a troca por uma delas. */
    interface SourceSwitcher {
        fun list(done: (String?, String?) -> Unit)
        fun pick(key: Int, state: JSONObject, report: (String) -> Unit, done: (String?, String?) -> Unit)
    }

    /**
     * Voltar na TV: em vez de fechar, o vídeo continua tocando numa janela na tela do título. Esta tela fica viva atrás,
     * com tudo o que é do player (dublagem, próximo episódio, torrent); só a imagem vai para a outra.
     */
    interface MiniHost {
        /** Traz a tela do título para a frente; false se não der (o player então fecha, como antes). */
        fun shrink(player: PlayerActivity, state: JSONObject): Boolean
        /** O player voltou à tela cheia. */
        fun expanded()
        /** O player fechou enquanto estava na janela (o vídeo acabou ou a pessoa saiu do título). */
        fun closed(result: String)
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
    private var videoRatio = 0f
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
    private var sourcePanel: SourcePanel? = null
    private lateinit var sourceBtn: TextView
    /** controles da TV (no celular, null: valem os do ExoPlayer) */
    private var ctl: TvControls? = null
    private var tracks: TrackPanel? = null
    /** a arte e a claquete, até o vídeo chegar (só no celular) */
    private var opening: OpeningView? = null
    private lateinit var ripple: RippleView
    /** "Pular abertura": o trecho em que ele está, quanto já encheu e se já sumiu */
    private var skipOf: Skip? = null
    private var skipMs = 0f
    private val skipPill by lazy { FillPill(mix(accent, 0xFF0B1216.toInt(), .62f), accent) }
    /** miniaturas da linha do tempo (só na TV) */
    private var frames: SeekFrames? = null
    /** imagem ajustada à mão: preencher (true) ou inteira (false); nulo = automático */
    private var zoomed: Boolean? = null
    /** tamanho da legenda escolhido no player; vale enquanto ele estiver aberto */
    private var subtitleSize: String? = null
    /** tocando na janela da tela do título; {@code miniView} é onde a imagem aparece lá */
    private var shrunk = false
    private var miniView: PlayerView? = null
    /** a janela saiu da tela (outra página, tela inicial da TV): pausado até ela voltar */
    private var suspended = false
    private var resumeAfter = false
    private var released = false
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
        sourceBtn = findViewById(R.id.source)
        showTitle()
        findViewById<ImageButton>(R.id.back).setOnClickListener { finishWithResult() }
        findViewById<ImageButton>(R.id.fit).setOnClickListener { toggleFit() }
        for (b in listOf(skipBtn, nextBtn)) {
            b.background = GradientDrawable().apply { cornerRadius = 999f; setColor(accent) }
            b.elevation = 8f
        }
        skipBtn.setOnClickListener { currentSkip()?.let { seekTo((it.end * 1000).toLong()) } }
        // aviso de fonte errada: tocar nele fecha o player (o app volta às fontes)
        notice.setOnClickListener { if (notice.tag == "verify") finishWithResult() }
        if (tv) setupTvControls()
        else if (sources != null) {
            sourceBtn.visibility = View.VISIBLE
            sourceBtn.background = GradientDrawable().apply { cornerRadius = 999f; setColor(0x66000000); setStroke(2, 0x66FFFFFF) }
            sourceBtn.setOnClickListener { showSources() }
        }
        nextBtn.setOnClickListener { goNext() }

        readArgs()
        if (tv) {
            top.visibility = View.GONE
            flash(args.optString("subtitle").ifBlank { args.optString("title") })
        }
        if (!tv) {
            opening = OpeningView(this, intent.getBooleanExtra(PORTRAIT, false)).also {
                // por cima do vídeo e por baixo do título e dos avisos
                (view.parent as FrameLayout).addView(it, 1, FrameLayout.LayoutParams(-1, -1))
                it.start(args.optString("art"))
            }
            setupBubble()
        }
        setupPlayer()
        setupGestures()
        styleControls()

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            if (ctl == null) top.visibility = if (inPip) View.GONE else v
            if (v == View.VISIBLE) immersive()
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // na TV, Voltar fecha o que estiver por cima (listas, controles); sem nada por cima, o vídeo vai para a janela
            // da tela do título e continua tocando. A lista de episódios abre com a seta para baixo
            override fun handleOnBackPressed() = when {
                // aviso de fonte errada na tela: Voltar fecha o player para escolher outra
                verdict == "different" && notice.visibility == View.VISIBLE && notice.tag == "verify" -> finishWithResult()
                sourcePanel?.visible == true -> hideSources()
                panel?.visible == true -> hidePanel()
                tracks?.visible == true -> hideTracks()
                tv && controlsVisible() -> hideControls()
                else -> shrinkOrFinish()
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
        ctl?.available(hasNext, episodes.isNotEmpty() && switcher != null, sources != null)
    }

    // ------------------------------------------------------------------ controles (na TV, os próprios; no celular, os do ExoPlayer)

    private fun controlsVisible() = ctl?.visible ?: view.isControllerFullyVisible
    private fun showControls() { val c = ctl; if (c == null) view.showController() else if (!listOpen()) c.show() }
    private fun hideControls() { val c = ctl; if (c == null) view.hideController() else c.hide() }
    private fun enableControls(on: Boolean) { if (ctl == null) view.useController = on }
    /** uma das listas (episódios, fontes, áudio e legendas) está por cima do vídeo */
    private fun listOpen() = panel?.visible == true || sourcePanel?.visible == true || tracks?.visible == true

    /** Tocando para a pessoa: carregando ou esperando a dublagem conta; parado por erro ou no fim, não. */
    private fun playing() = dub?.waiting == true ||
        exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && exo.playbackState != Player.STATE_IDLE

    private fun toggleFit() {
        val zoom = view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        zoomed = zoom
        applyFit()
        flash(if (zoom) "Preencher a tela" else "Imagem inteira")
    }

    /**
     * Na TV, o vídeo quase no formato da tela (1,85:1, 1,66:1) a preenche: a sobra seria só um filete preto. Os mais largos,
     * como os 2,39:1 de cinema, ficam inteiros, com as faixas do próprio filme.
     */
    private fun applyFit() {
        val auto = tv && videoRatio > 0 && view.width > 0 && view.height > 0 && run {
            val screen = view.width.toFloat() / view.height
            1 - minOf(screen, videoRatio) / maxOf(screen, videoRatio) <= 0.07f
        }
        view.resizeMode = if (zoomed ?: auto) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    private fun setupTvControls() {
        view.useController = false
        fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
        // título à esquerda e o selo da qualidade à direita, dentro da margem segura da TV
        findViewById<View>(R.id.back).visibility = View.GONE
        findViewById<View>(R.id.fit).visibility = View.GONE
        top.setPadding(dp(40), dp(28), dp(48), dp(56))
        findViewById<TextView>(R.id.title).textSize = 22f
        findViewById<TextView>(R.id.subtitle).textSize = 14f
        quality.textSize = 13f
        for (b in listOf(skipBtn, nextBtn)) {
            b.isFocusable = true
            if (Build.VERSION.SDK_INT >= 26) b.defaultFocusHighlightEnabled = false
            (b.layoutParams as FrameLayout.LayoutParams).marginEnd = dp(48)
            b.setOnFocusChangeListener { _, _ -> paintExtra(b) }
            paintExtra(b)
        }
        ctl = TvControls(this, findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout, accent, object : TvControls.Host {
            override fun player() = exo
            override fun playing() = this@PlayerActivity.playing()
            override fun toggle() = toggleByRemote()
            override fun step(back: Boolean) = stepSeek(if (back) -SEEK_MS else SEEK_MS)
            override fun seek(ms: Long) = seekTo(ms)
            override fun fit() = toggleFit()
            override fun next() { nextBtn.performClick() }
            override fun episodes() { if (canShowPanel()) showPanel() }
            override fun tracks() = showTracks()
            override fun sources() = showSources()
            override fun frame(ms: Long, ahead: Boolean) = frames?.run { want(ms, ahead); at(ms) }
            override fun hasFrames() = frames?.dead == false
            override fun scrubEnded() { frames?.rest(); extras() }
            override fun visibilityChanged(visible: Boolean) {
                top.visibility = if (visible) View.VISIBLE else View.GONE
                // o botão de pular e a legenda sobem para não ficar por baixo dos controles
                for (b in listOf(skipBtn, nextBtn)) { b.translationY = if (visible) -dp(58).toFloat() else 0f; paintExtra(b) }
                view.subtitleView?.setBottomPaddingFraction(if (visible) 0.28f else 0.07f)
                if (visible) immersive()
                extras()
            }
        })
    }

    /** "Pular abertura" e "Próximo episódio" na TV: na cor do app quando o OK vale para eles. */
    private fun paintExtra(b: TextView) {
        val on = b.isFocused || ctl?.visible != true
        b.background = if (b === skipBtn && on) skipPill else GradientDrawable().apply { cornerRadius = 999f; setColor(if (on) accent else 0xCC081118.toInt()) }
        b.setTextColor(if (on) onAccent(accent) else Color.WHITE)
    }

    /** Pausar e continuar pelo controle; depois de um erro, tenta de novo. */
    private fun toggleByRemote() {
        if (switching || done) return
        if (playing()) { dub?.suspendPlayback(); exo.pause() }
        else { if (exo.playbackState == Player.STATE_IDLE) notice.visibility = View.GONE; Util.handlePlayButtonAction(exo) }
    }

    // ------------------------------------------------------------------ áudio, legendas e velocidade (TV)

    private fun showTracks() {
        if (switching || done) return
        val p = tracks ?: TrackPanel(this, accent).also {
            tracks = it
            (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout).addView(it.root,
                FrameLayout.LayoutParams(it.width, -1, android.view.Gravity.END))
        }
        hideControls()
        p.fill(trackSections())
        extras()
    }

    /** Fechar a lista volta aos controles, no botão dela. */
    private fun hideTracks(back: Boolean = true) {
        if (tracks?.visible != true) return
        tracks?.hide()
        if (back) { showControls(); ctl?.focusTracks() }
    }

    private fun trackSections(): List<TrackPanel.Section> {
        fun refresh() { tracks?.takeIf { it.visible }?.fill(trackSections()) }
        // português primeiro; o resto na ordem do arquivo e dos addons
        fun options(type: Int, pick: (Tracks.Group, Int) -> Unit): List<TrackPanel.Option> = exo.currentTracks.groups.filter { it.type == type }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                val f = g.getTrackFormat(i)
                val lang = TrackPanel.language(f.language)
                val label = f.label?.trim().orEmpty()
                val detail = listOf(label.takeIf { lang.isNotEmpty() && !it.equals(lang, true) }.orEmpty(),
                    if (type == C.TRACK_TYPE_AUDIO) TrackPanel.audioDetail(f) else "").filter { it.isNotBlank() }.joinToString(" · ")
                f to TrackPanel.Option(lang.ifEmpty { label.ifEmpty { "Idioma não informado" } }, detail, g.isTrackSelected(i)) { pick(g, i) }
            }
        }.sortedBy { (f, _) -> if (f.language?.lowercase()?.startsWith("pt") == true) 0 else 1 }.map { it.second }

        fun choose(g: Tracks.Group, i: Int) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).setTrackTypeDisabled(g.type, false).build()
        }
        val audio = ArrayList<TrackPanel.Option>()
        dub?.let { audio += TrackPanel.Option("Português (dublado)", "Sincronizado · ${it.name}", true) {} }
        audio += options(C.TRACK_TYPE_AUDIO) { g, i -> dropDub(); choose(g, i) }
        val texts = options(C.TRACK_TYPE_TEXT) { g, i -> choose(g, i) }
        val off = TrackPanel.Option("Desligadas", null, texts.none { it.selected }) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
        val size = subtitleSize ?: args.optString("subtitleSize")
        val sizes = listOf("p" to "Pequena", "" to "Média", "g" to "Grande").map { (id, name) ->
            TrackPanel.Option(name, null, if (id.isEmpty()) size != "p" && size != "g" else size == id) { subtitleSize = id; styleControls(); refresh() }
        }
        val now = exo.playbackParameters.speed
        val speeds = listOf(0.75f to "0,75×", 1f to "Normal", 1.25f to "1,25×", 1.5f to "1,5×").map { (v, name) ->
            TrackPanel.Option(name, null, abs(now - v) < 0.01f) { exo.setPlaybackSpeed(v); refresh() }
        }
        return listOf(TrackPanel.Section("Áudio", audio), TrackPanel.Section("Legendas", listOf(off) + texts),
            TrackPanel.Section("Tamanho da legenda", sizes, chips = true), TrackPanel.Section("Velocidade", speeds, chips = true))
    }

    /** Escolheu o áudio do próprio vídeo: a dublagem que tocava junto para. */
    private fun dropDub() {
        val d = dub ?: return
        val resume = d.waiting
        dub = null
        d.release()
        exo.setAudioAttributes(exo.audioAttributes, true)
        if (resume) exo.play()
    }

    // ------------------------------------------------------------------ lista de episódios e troca sem sair

    private fun canShowPanel() = episodes.isNotEmpty() && switcher != null && !switching

    private fun showPanel() {
        val p = panel ?: EpisodePanel(this, accent, Net.client, { key -> onPickEpisode(key) }).also {
            panel = it
            (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout).addView(it.root,
                FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
            it.fill(episodes.map { e -> EpisodePanel.Item(e.key, e.label, e.title, e.overview, e.thumb, e.date, e.watched, e.position) }, currentKey)
        }
        hideControls()
        enableControls(false)
        p.show(currentKey)
        extras()
    }

    private fun hidePanel() {
        panel?.hide()
        enableControls(!inPip)
    }

    private fun onPickEpisode(key: Int) {
        if (key == currentKey) hidePanel() else switchEpisode(key)
    }

    /** Pede ao app o outro episódio e troca o vídeo aqui mesmo; enquanto isso, o atual fica pausado. */
    private fun switchEpisode(key: Int) {
        val sw = switcher
        if (sw == null) { wantNext = true; finishWithResult(); return }
        val label = episodes.firstOrNull { it.key == key }?.label ?: "o próximo episódio"
        swap("Abrindo $label…", "Volte e escolha a fonte na tela do título.") { state, report, done -> sw.switchTo(key, state, report, done) }
    }

    /** Outro episódio ou outra fonte: pausa o atual, espera o app achar o novo e troca. Sem sucesso, o atual continua. */
    private fun swap(text: String, advice: String, ask: (JSONObject, (String) -> Unit, (String?, String?) -> Unit) -> Unit) {
        if (switching || done) return
        switching = true
        dub?.suspendPlayback()
        hidePanel()
        hideSources()
        hideTracks(back = false)
        ctl?.hide()
        exo.pause()
        showNotice(text, "switch", 0)
        ask(state(), { t -> runOnUiThread { if (switching && !done) showNotice(t, "switch", 0) } }) { next, error ->
            runOnUiThread {
                if (done) return@runOnUiThread
                switching = false
                if (next != null) {
                    reload(JSONObject(next))
                } else {
                    showNotice("Não deu para abrir: ${error ?: "sem fonte"}.\n$advice", "error", 9000)
                    if (ended) finishWithResult() else if (suspended) resumeAfter = true else exo.play()
                }
            }
        }
    }

    /** Onde o vídeo está agora, para o app guardar o progresso. */
    fun state(): JSONObject {
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        return JSONObject().put("position", exo.currentPosition / 1000.0).put("duration", dur / 1000.0).put("ended", ended)
            .put("verify", verdict ?: JSONObject.NULL)
    }

    // ------------------------------------------------------------------ trocar de fonte sem sair

    private fun showSources() {
        val sw = sources ?: return
        if (switching || done) return
        val p = sourcePanel ?: SourcePanel(this, accent) { key ->
            swap("Abrindo a outra fonte…", "O vídeo segue na fonte de antes.") { state, report, done -> sw.pick(key, state, report, done) }
        }.also {
            sourcePanel = it
            (findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout).addView(it.root,
                FrameLayout.LayoutParams(it.width, -1, android.view.Gravity.END))
        }
        hidePanel()
        hideControls()
        enableControls(false)
        p.loading()
        extras()
        sw.list { json, error ->
            runOnUiThread { if (!done && p.visible) { if (json != null) p.fill(JSONArray(json)) else p.message(error ?: "Nenhuma fonte encontrada.") } }
        }
    }

    private fun hideSources() {
        if (sourcePanel?.visible != true) return
        sourcePanel?.hide()
        enableControls(!inPip)
    }

    // ------------------------------------------------------------------ janela na tela do título

    private fun shrinkOrFinish() {
        val host = miniHost
        val ok = tv && host != null && readyOnce && !switching && !ended && exo.playerError == null
        if (ok) shrunk = true
        if (!ok || !host!!.shrink(this, state())) { shrunk = false; finishWithResult() }
    }

    /** A janela da tela do título está pronta: a imagem passa para ela sem parar o vídeo. */
    fun attachWindow(target: PlayerView) {
        if (done || !shrunk) return
        val old = miniView ?: view
        miniView = target
        if (old !== target) PlayerView.switchTargetView(exo, old, target)
        resumeShrunk()
    }

    /** A janela saiu da tela: pausa e espera ela voltar. */
    fun detachWindow(target: PlayerView) {
        if (miniView !== target) return
        miniView = null
        target.player = null
        if (shrunk) suspendShrunk()
    }

    fun suspendShrunk() {
        if (suspended || done) return
        suspended = true
        resumeAfter = exo.playWhenReady || switching
        dub?.suspendPlayback()
        exo.pause()
    }

    fun resumeShrunk() {
        if (!suspended || done) return
        suspended = false
        if (resumeAfter && !switching) exo.play()
    }

    fun togglePlay() { if (!done && !switching) { if (exo.playWhenReady) exo.pause() else exo.play() } }

    fun closeShrunk() { if (shrunk) finishWithResult() }

    override fun onStart() {
        super.onStart()
        if (!shrunk || done) return
        shrunk = false
        val from = miniView
        miniView = null
        if (from != null) PlayerView.switchTargetView(exo, from, view) else view.player = exo
        resumeShrunk()
        immersive()
        miniHost?.expanded()
    }

    /** Outro episódio no mesmo player: solta o vídeo atual (e o torrent dele, se for outro) e abre o novo. */
    private fun reload(next: JSONObject) {
        val oldHash = if (torrent) args.optString("torrentHash") else null
        dub?.release()
        dub = null
        stopVerify()
        stopFrames()
        verdict = null
        durationChecked = false
        exo.release()
        args = next
        if (!oldHash.isNullOrBlank() && oldHash != args.optString("torrentHash")) Torrents.stopHash(oldHash)
        ended = false; wantNext = false; videoW = 0; videoH = 0; videoRatio = 0f; readyOnce = false; rebuffers = 0; warnedSlow = false; subsChecked = false
        autoSkipped.clear()
        quality.visibility = View.GONE
        notice.visibility = View.GONE
        showTitle()
        readArgs()
        setupPlayer()
        styleControls()
        flash(args.optString("subtitle").ifBlank { "▶" })
    }

    /**
     * Fonte de link que diz ter PT-BR: em geral a legenda já está na imagem. Mas os links de debrid (TorBox) trazem o
     * arquivo original, com a legenda numa faixa: se ela existe e o áudio não é português, é ligada.
     */
    private fun embeddedSubtitle(tracks: Tracks) {
        fun pt(f: Format) = f.language?.lowercase()?.startsWith("pt") == true
        if (tracks.groups.any { g -> g.type == C.TRACK_TYPE_AUDIO && (0 until g.length).any { g.isTrackSelected(it) && pt(g.getTrackFormat(it)) } }) return
        val inside = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { g to it } }
            .filter { (g, i) -> g.isTrackSupported(i) && pt(g.getTrackFormat(i)) && g.getTrackFormat(i).id?.contains(EXTERNAL_SUB) != true }
        // a completa antes da que só traz letreiros, e a do Brasil antes da de Portugal
        val (group, index) = inside.maxByOrNull { (g, i) ->
            val f = g.getTrackFormat(i)
            (if (f.selectionFlags and C.SELECTION_FLAG_FORCED == 0) 2 else 0) + (if (f.language.equals("pt-br", true) || f.label?.contains("bra", true) == true) 1 else 0)
        } ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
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
        // extensões (o FFmpeg, para AC3/EAC3/DTS/TrueHD) entram quando o celular não tem o decodificador;
        exo = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setMediaSourceFactory(sources)
            .setLoadControl(load)
            .setTrackSelector(selector)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), dubSpec == null)
            .setHandleAudioBecomingNoisy(true)
            .build()
        (miniView ?: view).player = exo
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
                    .setId("$EXTERNAL_SUB-$i")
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
                        opening?.leave()
                        opening = null
                        readyOnce = true
                        if (notice.tag == "slow") notice.visibility = View.GONE
                        if (!durationChecked && exo.duration != C.TIME_UNSET && exo.duration > 0) {
                            durationChecked = true
                            startVerify(exo.duration / 1000.0)
                            startFrames(exo.duration)
                        }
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
                this@PlayerActivity.tracks?.takeIf { it.visible }?.fill(trackSections())
                if (subsChecked || tracks.groups.isEmpty()) return
                if (tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) return
                subsChecked = true
                if (ptbrSource) { if (dubSpec == null) embeddedSubtitle(tracks); return }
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
                videoRatio = size.width * size.pixelWidthHeightRatio / size.height
                applyFit()
                updateQuality()
            }

            override fun onPlayerError(error: PlaybackException) {
                opening?.leave()
                opening = null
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
                showControls()
            }
        })
        exo.setMediaItem(item.build(), args.optLong("startMs", 0))
        exo.prepare()
        exo.playWhenReady = !suspended
        if (suspended) resumeAfter = true
        if (dubSpec != null) {
            dub = DubAudio(this, exo, dubSpec, Net.client, onNote = { msg -> showNotice(msg, "dubNote", 6000) }) { msg ->
                dub = null
                // a dublagem caiu: o vídeo volta a tocar o próprio áudio
                this.selector?.let { it.parameters = it.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build() }
                showNotice(msg, "dub", 8000)
            }
            flash(if (dub?.checking == true) "Dublado · ${dub?.name} · conferindo o resto do episódio" else "Dublado sincronizado · ${dub?.name}")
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

    /** Miniaturas da linha do tempo. Torrent no aparelho e HLS ficam de fora, como na conferência: lá aparece só o tempo. */
    private fun startFrames(durationMs: Long) {
        val url = args.optString("url")
        if (ctl == null || torrent || args.optBoolean("hls") || exo.isCurrentMediaItemLive || !url.startsWith("http")) return
        val headers = HashMap<String, String>()
        args.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.getString(k) } }
        frames?.close()
        frames = SeekFrames(url, headers, durationMs) { ui.post { ctl?.frameReady() } }
    }

    private fun stopFrames() { frames?.close(); frames = null }

    /** Só busca miniaturas com folga: vídeo na memória, tela à frente e a dublagem e a conferência já terminadas. */
    private fun feedFrames() {
        val f = frames ?: return
        val pos = exo.currentPosition
        val free = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && !switching &&
            exo.playbackState == Player.STATE_READY && (exo.bufferedPosition - pos >= 25_000 || exo.bufferedPosition >= exo.duration - 1000) &&
            dub?.checking != true && verifyThread?.isAlive != true
        f.tick(pos, free)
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
        showControls()
    }

    /** Legenda de anime: branca com contorno preto, sem caixa, no tamanho escolhido no app; barra de progresso na cor do app. */
    private fun styleControls() {
        view.subtitleView?.apply {
            setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.DEFAULT_BOLD))
            val factor = when (subtitleSize ?: args.optString("subtitleSize")) { "p" -> 0.85f; "g" -> 1.25f; else -> 1f }
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * factor)
            setApplyEmbeddedFontSizes(false)
            setBottomPaddingFraction(if (ctl?.visible == true) 0.28f else 0.07f)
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
            extras()
            if (torrent) torrentInfo()
            feedFrames()
            ui.postDelayed(this, 500)
        }
    }

    /** "Pular abertura" e "Próximo episódio": somem com uma lista aberta; na TV, os controles já têm o botão do próximo. */
    private fun extras() {
        val s = currentSkip()
        val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val pos = exo.currentPosition
        val ed = skips.firstOrNull { it.kind == "ed" }
        val nearEnd = dur > 0 && (if (ed != null) pos >= ed.start * 1000 else dur - pos <= 100_000)
        val showNext = hasNext && nearEnd && !inPip && !switching && !listOpen() && ctl?.visible != true
        if (s != null && autoSkip && s.kind != "ed" && s !in autoSkipped) {
            autoSkipped += s
            seekTo((s.end * 1000).toLong())
            flash(if (s.kind == "recap") "Recapitulação pulada" else "Abertura pulada")
        }
        nextBtn.visibility = if (showNext) View.VISIBLE else View.GONE
        if (s != skipOf) { skipOf = s; skipMs = 0f }
        // cheio, ele some; com os controles na tela continua à mão
        val spent = skipMs >= Motion.SKIP && !controlsVisible()
        val was = skipBtn.visibility
        skipBtn.visibility = if (s != null && !spent && !showNext && !inPip && !listOpen() && ctl?.scrubbing != true) View.VISIBLE else View.GONE
        if (was != View.VISIBLE && skipBtn.visibility == View.VISIBLE) { paintExtra(skipBtn); skipTick = System.nanoTime(); skipBtn.postOnAnimation(skipFill) }
        if (s != null) skipBtn.text = when (s.kind) { "ed" -> "Pular encerramento  ›"; "recap" -> "Pular recapitulação  ›"; else -> "Pular abertura  ›" }
    }

    private var skipTick = 0L
    /** Enche "Pular abertura" no tempo do relógio, parado com o vídeo parado. */
    private val skipFill = object : Runnable {
        override fun run() {
            if (skipBtn.visibility != View.VISIBLE || done) return
            val now = System.nanoTime()
            if (exo.isPlaying) skipMs += (now - skipTick) / 1e6f
            skipTick = now
            skipPill.progress = (skipMs / Motion.SKIP).coerceAtMost(1f)
            if (skipMs < Motion.SKIP) skipBtn.postOnAnimation(this) else extras()
        }
    }

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun part(shift: Int) = ((a shr shift and 255) * (1 - f) + (b shr shift and 255) * f).roundToInt()
        return Color.rgb(part(16), part(8), part(0))
    }

    /** O botão cresce até virar a tela. Na TV o episódio já está sendo buscado por baixo; no celular quem busca é o app. */
    private fun goNext() {
        if (switching || done) return
        val here = switcher != null
        if (Motion.reduced(this)) { if (here) switchEpisode(-1) else { wantNext = true; finishWithResult() }; return }
        val box = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout
        val d = resources.displayMetrics.density
        val from = if (nextBtn.visibility == View.VISIBLE && nextBtn.width > 0) android.graphics.RectF(nextBtn.x, nextBtn.y, nextBtn.x + nextBtn.width, nextBtn.y + nextBtn.height)
            else android.graphics.RectF(box.width - 220 * d, box.height - 130 * d, box.width - 48 * d, box.height - 86 * d)
        val grow = GrowView(this, from, accent, "Próximo episódio")
        box.addView(grow, FrameLayout.LayoutParams(-1, -1))
        if (here) switchEpisode(-1) else exo.pause()
        grow.start {
            if (here) grow.animate().alpha(0f).setDuration(Motion.SCREEN).withEndAction { box.removeView(grow) }.start()
            else { wantNext = true; finishWithResult() }
        }
    }

    /** No celular, ao arrastar a linha do tempo: o tempo do ponto acompanha o dedo por cima dela (as miniaturas são só da TV). */
    private fun setupBubble() {
        val bar = view.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress) ?: return
        val box = view.parent as FrameLayout
        val d = resources.displayMetrics.density
        val bubble = TextView(this).apply {
            background = GradientDrawable().apply { cornerRadius = 10 * d; setColor(0xF2101418.toInt()); setStroke((1.5f * d).toInt(), accent) }
            setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
            setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER; minWidth = (76 * d).toInt()
            visibility = View.GONE
        }
        box.addView(bubble, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.START))
        val follow = Follower(bubble)
        bar.addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
            private fun move(ms: Long) {
                val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
                bubble.text = TvControls.clock(ms)
                bubble.measure(0, 0)
                val w = bubble.measuredWidth
                val at = IntArray(2); bar.getLocationInWindow(at)
                val root = IntArray(2); box.getLocationInWindow(root)
                bubble.pivotX = w / 2f; bubble.pivotY = bubble.measuredHeight * 1.4f
                bubble.translationY = at[1] - root[1] - bubble.measuredHeight - 6 * d
                follow.to((at[0] - root[0] + bar.width * (ms.toFloat() / dur) - w / 2f).coerceIn(8 * d, max(8 * d, box.width - w - 8 * d)))
                bubble.visibility = View.VISIBLE
            }
            override fun onScrubStart(timeBar: androidx.media3.ui.TimeBar, position: Long) = move(position)
            override fun onScrubMove(timeBar: androidx.media3.ui.TimeBar, position: Long) = move(position)
            override fun onScrubStop(timeBar: androidx.media3.ui.TimeBar, position: Long, canceled: Boolean) { follow.stop(); bubble.visibility = View.GONE }
        })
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
     * Com os controles escondidos: ←/→ abrem a linha do tempo e escolhem o ponto pela miniatura, OK pausa (ou aperta "Pular abertura" /
     * "Próximo episódio" quando estão na tela), ↓ abre a lista de episódios e ↑ mostra os controles. Com os controles à
     * mostra, as setas andam entre os botões (TvControls). As teclas de mídia do controle funcionam sempre.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ctl != null && mediaKey(event)) return true
        sourcePanel?.takeIf { it.visible }?.let { p ->
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { if (event.action == KeyEvent.ACTION_DOWN) hideSources(); return true }
            return p.key(event) || super.dispatchKeyEvent(event)
        }
        tracks?.takeIf { it.visible }?.let { p -> return p.key(event) { hideTracks() } || super.dispatchKeyEvent(event) }
        // lista de episódios aberta: as setas andam nela; ↑ fecha e volta ao vídeo
        if (panel?.visible == true) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) { if (event.action == KeyEvent.ACTION_DOWN) hidePanel(); return true }
            return super.dispatchKeyEvent(event)
        }
        if (switching) return super.dispatchKeyEvent(event)
        ctl?.takeIf { it.visible }?.let { c ->
            val extra = listOf(nextBtn, skipBtn).firstOrNull { it.visibility == View.VISIBLE }
            return c.key(event, extra) { canShowPanel().also { if (it) showPanel() } } || super.dispatchKeyEvent(event)
        }
        if (inPip || controlsVisible()) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        val center = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        val handled = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || center ||
            k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
        if (!handled) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when {
            k == KeyEvent.KEYCODE_DPAD_LEFT -> scrubOrStep(true, event)
            k == KeyEvent.KEYCODE_DPAD_RIGHT -> scrubOrStep(false, event)
            center && event.repeatCount == 0 -> when {
                nextBtn.visibility == View.VISIBLE -> nextBtn.performClick()
                skipBtn.visibility == View.VISIBLE -> skipBtn.performClick()
                else -> {
                    if (ctl != null) toggleByRemote() else if (exo.isPlaying) exo.pause() else exo.play()
                    flash(if (exo.playWhenReady) "▶" else "❚❚")
                    if (!exo.playWhenReady) showControls()
                }
            }
            k == KeyEvent.KEYCODE_DPAD_DOWN && canShowPanel() -> showPanel()
            k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN -> showControls()
        }
        return true
    }

    /** Teclas de mídia na TV: valem com qualquer coisa por cima do vídeo. */
    private fun mediaKey(event: KeyEvent): Boolean {
        val k = event.keyCode
        val known = k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_HEADSETHOOK || k == KeyEvent.KEYCODE_MEDIA_PLAY ||
            k == KeyEvent.KEYCODE_MEDIA_PAUSE || k == KeyEvent.KEYCODE_MEDIA_REWIND || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || k == KeyEvent.KEYCODE_MEDIA_NEXT
        if (!known) return false
        if (event.action != KeyEvent.ACTION_DOWN || switching) return true
        when (k) {
            KeyEvent.KEYCODE_MEDIA_REWIND -> scrubOrStep(true, event)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> scrubOrStep(false, event)
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (hasNext && event.repeatCount == 0) nextBtn.performClick()
            else -> if (event.repeatCount == 0) {
                val want = when (k) { KeyEvent.KEYCODE_MEDIA_PLAY -> true; KeyEvent.KEYCODE_MEDIA_PAUSE -> false; else -> !playing() }
                if (want != playing()) toggleByRemote()
                flash(if (playing()) "▶" else "❚❚")
                if (!playing()) showControls()
            }
        }
        return true
    }

    // ------------------------------------------------------------------ gestos

    private fun setupGestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val layer = View(this)
        view.overlayFrameLayout?.addView(layer, FrameLayout.LayoutParams(-1, -1))
        ripple = RippleView(this)
        view.overlayFrameLayout?.addView(ripple, FrameLayout.LayoutParams(-1, -1))
        ripple.isClickable = false
        var mode = 0  // 1 = brilho, 2 = volume, 3 = horizontal (ignorado)
        var startValue = 0f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { mode = 0; return true }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (controlsVisible()) hideControls() else showControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = layer.width
                when {
                    e.x < w / 3f -> { stepSeek(-SEEK_MS); wave(e, true) }
                    e.x > w * 2 / 3f -> { stepSeek(SEEK_MS); wave(e, false) }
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

    private fun wave(e: MotionEvent, back: Boolean) { if (!Motion.reduced(this)) ripple.hit(e.x, e.y, back) }

    private fun brightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0) return b
        return try { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f } catch (_: Exception) { 0.5f }
    }

    /** ←/→ na TV: pela linha do tempo, com miniatura; com uma lista aberta ou sem duração, pula 10 s direto. */
    private fun scrubOrStep(back: Boolean, event: KeyEvent) {
        if (listOpen() || ctl?.scrub(back, event.repeatCount) != true) stepSeek(if (back) -SEEK_MS else SEEK_MS)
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
        enableControls(!inPip)
        if (inPip) { top.visibility = View.GONE; skipBtn.visibility = View.GONE; nextBtn.visibility = View.GONE; notice.visibility = View.GONE; panel?.hide() }
    }

    override fun onStop() {
        super.onStop()
        if (shrunk) return   // o vídeo segue na janela da tela do título
        dub?.suspendPlayback()
        // janelinha fechada no X: encerra e devolve o progresso ao app
        if (inPip || (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode)) finishWithResult()
        else exo.pause()
    }

    private fun finishWithResult() {
        if (done) return
        done = true
        val result = state()
            .put("next", wantNext)
            .put("width", videoW)
            .put("height", videoH)
        // na janela, a tela do título está na frente e o Android só entregaria o resultado mais tarde: vai direto
        if (!shrunk) setResult(RESULT_OK, Intent().putExtra(RESULT, result.toString()))
        exo.pause()
        dub?.suspendPlayback()
        if (torrent) { exo.stop(); Torrents.stopHash(args.optString("torrentHash")) }
        stopVerify()
        if (shrunk) {
            // o decodificador da TV fica livre já para o próximo vídeo (o onDestroy de uma tela de trás demora)
            miniView?.player = null
            miniView = null
            releasePlayer()
            miniHost?.closed(result.toString())
        }
        finish()
    }

    private fun releasePlayer() {
        if (released) return
        released = true
        stopFrames()
        dub?.release()
        exo.release()
    }

    override fun onDestroy() {
        stopVerify()
        ui.removeCallbacksAndMessages(null)
        panel?.release()
        ctl?.release()
        // o Android fechou esta tela enquanto o vídeo estava na janela: o progresso não se perde
        if (shrunk && !done) { done = true; val last = state(); miniView?.player = null; releasePlayer(); miniHost?.closed(last.toString()) }
        releasePlayer()
        // assistido (ou desistiu): o torrent sai e o arquivo é apagado
        if (torrent) Torrents.stopHash(args.optString("torrentHash"))
        super.onDestroy()
    }
}
