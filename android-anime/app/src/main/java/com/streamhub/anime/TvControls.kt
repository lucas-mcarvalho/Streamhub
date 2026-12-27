package com.streamhub.anime

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import kotlin.math.roundToInt

/** Texto sobre a cor de destaque: preto nas cores claras (menta, amarelo), branco nas outras. */
internal fun onAccent(c: Int) =
    if (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c) > 0.65 * 255) 0xFF111111.toInt() else Color.WHITE

/**
 * Controles do player na TV, no jeito dos streamings: a linha do tempo com o que falta e, embaixo, pausar e ±10 s de um lado
 * e as opções com nome do outro. ←/→ andam nos botões; ↑ vai à linha do tempo, onde ←/→ avançam e voltam. No celular
 * continuam os controles do ExoPlayer.
 */
@OptIn(UnstableApi::class)
internal class TvControls(private val ctx: Context, parent: ViewGroup, private val accent: Int, private val host: Host) {
    interface Host {
        fun player(): ExoPlayer
        /** tocando para a pessoa, mesmo que parado um instante esperando a dublagem */
        fun playing(): Boolean
        fun toggle()
        fun step(back: Boolean)
        fun seek(ms: Long)
        fun fit()
        fun next()
        fun episodes()
        fun tracks()
        fun sources()
        fun visibilityChanged(visible: Boolean)
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()

    val root: View = LayoutInflater.from(ctx).inflate(R.layout.tv_controls, parent, false)
    private val bar: DefaultTimeBar = root.findViewById(R.id.tv_bar)
    private val left: TextView = root.findViewById(R.id.tv_left)
    private val transport: LinearLayout = root.findViewById(R.id.tv_transport)
    private val options: LinearLayout = root.findViewById(R.id.tv_options)
    private val ui = Handler(Looper.getMainLooper())
    private val buttons = ArrayList<View>()
    private var scrubbing = false
    private var playIcon = 0

    private val play = round(R.drawable.ic_tv_pause, "Pausar ou continuar") { host.toggle(); refresh() }
    private val next = pill(R.drawable.ic_tv_next, "Próximo episódio") { host.next() }
    private val episodes = pill(R.drawable.ic_tv_episodes, "Episódios") { host.episodes() }
    private val tracks = pill(R.drawable.ic_tv_subs, "Áudio e legendas") { host.tracks() }
    private val sources = pill(R.drawable.ic_tv_swap, "Trocar fonte") { host.sources() }

    var visible = false
        private set

    init {
        add(transport, play)
        add(transport, round(R.drawable.ic_tv_back10, "Voltar 10 segundos") { host.step(true); refresh() })
        add(transport, round(R.drawable.ic_tv_fwd10, "Avançar 10 segundos") { host.step(false); refresh() })
        add(transport, round(R.drawable.ic_tv_screen, "Ajustar à tela") { host.fit() })
        for (b in listOf(next, episodes, tracks, sources)) add(options, b)
        bar.setPlayedColor(accent)
        bar.setScrubberColor(accent)
        bar.setKeyTimeIncrement(10_000)
        if (Build.VERSION.SDK_INT >= 26) bar.defaultFocusHighlightEnabled = false
        // o marcador branco mostra que as setas estão na linha do tempo
        bar.setOnFocusChangeListener { _, on -> bar.setScrubberColor(if (on) Color.WHITE else accent) }
        bar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) { scrubbing = true; remaining(position) }
            override fun onScrubMove(timeBar: TimeBar, position: Long) { remaining(position) }
            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                scrubbing = false
                if (!canceled) host.seek(position)
                refresh()
            }
        })
        root.visibility = View.INVISIBLE   // e não GONE: já medido, o foco entra na primeira tecla
        parent.addView(root)
    }

    fun available(hasNext: Boolean, hasEpisodes: Boolean, hasSources: Boolean) {
        next.visibility = if (hasNext) View.VISIBLE else View.GONE
        episodes.visibility = if (hasEpisodes) View.VISIBLE else View.GONE
        sources.visibility = if (hasSources) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ mostrar e esconder

    private val autoHide = Runnable { if (scrubbing || !host.playing()) keep() else hide() }
    /** Cada tecla renova o tempo; com o vídeo pausado os controles ficam. */
    fun keep() { ui.removeCallbacks(autoHide); ui.postDelayed(autoHide, 7000) }

    private val tick = object : Runnable {
        override fun run() { if (visible) { refresh(); ui.postDelayed(this, 300) } }
    }

    fun show() {
        keep()
        if (visible) return
        visible = true
        root.animate().cancel()
        root.alpha = 0f
        root.visibility = View.VISIBLE
        root.animate().alpha(1f).setDuration(140).start()
        play.requestFocus()
        host.visibilityChanged(true)
        ui.removeCallbacks(tick)
        tick.run()
    }

    fun hide() {
        ui.removeCallbacks(autoHide)
        ui.removeCallbacks(tick)
        if (!visible) return
        visible = false
        root.animate().cancel()
        root.visibility = View.INVISIBLE
        host.visibilityChanged(false)
    }

    fun focusTracks() { tracks.requestFocus() }

    fun release() { ui.removeCallbacksAndMessages(null) }

    private fun refresh() {
        val p = host.player()
        val icon = if (host.playing()) R.drawable.ic_tv_pause else R.drawable.ic_tv_play
        if (icon != playIcon) { playIcon = icon; (play as ImageView).setImageResource(icon) }
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        bar.isEnabled = dur > 0
        bar.setDuration(dur)
        bar.setPosition(p.currentPosition)
        bar.setBufferedPosition(p.bufferedPosition)
        if (!scrubbing) remaining(p.currentPosition)
    }

    private fun remaining(position: Long) {
        val dur = host.player().duration.takeIf { it != C.TIME_UNSET && it > 0 }
        left.text = if (dur == null) "" else clock((dur - position).coerceAtLeast(0))
    }

    // ------------------------------------------------------------------ setas

    /** Teclas com os controles à mostra; {@code extra} é "Pular abertura" ou "Próximo episódio" na tela. False: o Android trata. */
    fun key(event: KeyEvent, extra: View?, openEpisodes: () -> Boolean): Boolean {
        val k = event.keyCode
        val arrow = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
        val center = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (!arrow && !center) return false
        val shown = buttons.filter { it.visibility == View.VISIBLE }
        val at = shown.indexOfFirst { it.isFocused }
        val onExtra = extra?.isFocused == true
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down) keep()
        if (at < 0 && !bar.isFocused && !onExtra) { if (down) play.requestFocus(); return true }
        if (center) {
            if (!bar.isFocused) return false
            if (scrubbing) return false   // confirma o ponto escolhido
            if (down && event.repeatCount == 0) { host.toggle(); refresh() }
            return true
        }
        if (!down) return false
        when (k) {
            KeyEvent.KEYCODE_DPAD_UP -> when {
                at >= 0 -> if (bar.isEnabled) bar.requestFocus() else extra?.requestFocus()
                bar.isFocused -> extra?.requestFocus()
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                onExtra -> if (bar.isEnabled) bar.requestFocus() else play.requestFocus()
                bar.isFocused -> play.requestFocus()
                event.repeatCount == 0 -> openEpisodes()
            }
            else -> {
                if (bar.isFocused) return false   // a própria linha do tempo avança e volta
                if (at >= 0) shown.getOrNull(at + if (k == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)?.requestFocus()
            }
        }
        return true
    }

    // ------------------------------------------------------------------ botões

    private fun add(row: LinearLayout, v: View) {
        buttons += v
        row.addView(v, LinearLayout.LayoutParams(if (row === transport) dp(40) else -2, dp(40)).apply { if (row.childCount > 0) marginStart = dp(9) })
    }

    private fun paint(on: Boolean) = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(if (on) accent else 0x99081118.toInt()) }

    private fun setup(v: View, click: () -> Unit, tint: (Int) -> Unit) {
        v.isFocusable = true
        v.isClickable = true
        if (Build.VERSION.SDK_INT >= 26) v.defaultFocusHighlightEnabled = false
        v.background = paint(false)
        tint(FG)
        v.setOnFocusChangeListener { _, on -> v.background = paint(on); tint(if (on) onAccent(accent) else FG) }
        v.setOnClickListener { keep(); click() }
    }

    private fun round(icon: Int, label: String, click: () -> Unit): View = ImageView(ctx).apply {
        setImageResource(icon)
        contentDescription = label
        setPadding(dp(9), dp(9), dp(9), dp(9))
        setup(this, click) { imageTintList = ColorStateList.valueOf(it) }
    }

    private fun pill(icon: Int, label: String, click: () -> Unit): View {
        val image = ImageView(ctx).apply { setImageResource(icon) }
        val text = TextView(ctx).apply { text = label; textSize = 13f; maxLines = 1; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        return LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = label
            setPadding(dp(13), 0, dp(15), 0)
            addView(image, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(text, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
            setup(this, click) { image.imageTintList = ColorStateList.valueOf(it); text.setTextColor(it) }
        }
    }

    companion object {
        private const val FG = 0xFFF2F9F8.toInt()

        /** 65 000 ms = "1:05"; com hora, "1:02:05". */
        fun clock(ms: Long): String {
            val s = ms / 1000
            val h = s / 3600
            val m = s / 60 % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s % 60) else "%d:%02d".format(m, s % 60)
        }
    }
}
