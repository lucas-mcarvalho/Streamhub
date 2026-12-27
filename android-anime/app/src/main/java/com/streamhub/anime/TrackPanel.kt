package com.streamhub.anime

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import kotlin.math.roundToInt

/**
 * "Áudio e legendas" do player na TV: uma coluna à direita com as faixas do vídeo, o tamanho da legenda e a velocidade.
 * ↑/↓ andam nas linhas, ←/→ nas opções lado a lado; ← na primeira, ou Voltar, fecha. O vídeo segue tocando.
 */
internal class TrackPanel(private val ctx: Context, private val accent: Int) {
    class Option(val title: String, val detail: String?, val selected: Boolean, val pick: () -> Unit)
    /** {@code chips}: opções curtas, lado a lado. */
    class Section(val title: String, val options: List<Option>, val chips: Boolean = false)

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()

    val width = dp(360)
    private val rows = ArrayList<List<View>>()
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(30), dp(48), dp(30)) }
    val root = ScrollView(ctx).apply {
        visibility = View.GONE
        isVerticalScrollBarEnabled = false
        isFocusable = false
        isFillViewport = true
        setBackgroundColor(0xF20F1E28.toInt())
        addView(column.apply { gravity = Gravity.CENTER_VERTICAL })
    }

    val visible get() = root.visibility == View.VISIBLE

    fun hide() { root.visibility = View.GONE }

    /** Preenche de novo guardando o foco; ao abrir, o foco vai para a faixa de áudio que está tocando. */
    fun fill(sections: List<Section>) {
        val opening = !visible
        val row = rows.indexOfFirst { r -> r.any { it.isFocused } }
        val col = rows.getOrNull(row)?.indexOfFirst { it.isFocused } ?: 0
        var start: View? = null
        rows.clear()
        column.removeAllViews()
        sections.filter { it.options.isNotEmpty() }.forEachIndexed { i, s ->
            column.addView(label(s.title, 16f, FG, true).apply { setPadding(dp(12), if (i == 0) 0 else dp(16), 0, dp(6)) })
            if (s.chips) {
                val line = LinearLayout(ctx).apply { setPadding(dp(12), 0, 0, 0) }
                rows += s.options.map { o -> chip(o).also { line.addView(it, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(6) }) } }
                column.addView(line)
            } else for (o in s.options) {
                val v = line(o)
                if (start == null && o.selected) start = v
                rows += listOf(v)
                column.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
            }
        }
        root.visibility = View.VISIBLE
        val target = if (opening) start ?: rows.firstOrNull()?.firstOrNull() else rows.getOrNull(row)?.let { it.getOrNull(col) ?: it.last() }
        if (opening) root.scrollTo(0, 0)
        root.post { (target ?: rows.firstOrNull()?.firstOrNull())?.requestFocus() }
    }

    fun key(event: KeyEvent, close: () -> Unit): Boolean {
        val k = event.keyCode
        val arrow = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
        if (!arrow) return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val row = rows.indexOfFirst { r -> r.any { it.isFocused } }
        if (row < 0) { rows.firstOrNull()?.firstOrNull()?.requestFocus(); return true }
        val col = rows[row].indexOfFirst { it.isFocused }
        when (k) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (col > 0) rows[row][col - 1].requestFocus() else if (event.repeatCount == 0) close()
            KeyEvent.KEYCODE_DPAD_RIGHT -> rows[row].getOrNull(col + 1)?.requestFocus()
            else -> rows.getOrNull(row + if (k == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)?.let { r ->
                // entrando numa fileira de opções, o foco vai para a escolhida
                (r.firstOrNull { it.isSelected } ?: r.first()).requestFocus()
            }
        }
        return true
    }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(color); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun focusable(v: View, o: Option, paint: (Boolean) -> Unit) {
        v.isFocusable = true; v.isClickable = true; v.isSelected = o.selected
        if (Build.VERSION.SDK_INT >= 26) v.defaultFocusHighlightEnabled = false
        paint(false)
        v.setOnFocusChangeListener { _, on ->
            paint(on)
            if (on) {
                // posição na coluna: as opções lado a lado estão dentro de outra linha
                val y = if (v.parent === column) v.top else (v.parent as View).top
                root.smoothScrollTo(0, (y - (root.height - v.height) / 2).coerceAtLeast(0))
            }
        }
        v.setOnClickListener { if (!o.selected) o.pick() }
    }

    private fun line(o: Option): View {
        val mark = ImageView(ctx).apply { setImageResource(R.drawable.ic_tv_check); visibility = if (o.selected) View.VISIBLE else View.INVISIBLE }
        val title = label(o.title, 14f, FG, o.selected)
        val detail = o.detail?.takeIf { it.isNotBlank() }?.let { label(it, 12f, MUTED) }
        return LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            addView(mark, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(title); detail?.let { addView(it) } },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            focusable(this, o) { on ->
                background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(if (on) accent else Color.TRANSPARENT) }
                title.setTextColor(if (on) onAccent(accent) else FG)
                detail?.setTextColor(if (on) onAccent(accent) else MUTED)
                mark.imageTintList = ColorStateList.valueOf(if (on) onAccent(accent) else accent)
            }
        }
    }

    private fun chip(o: Option): View = label(o.title, 13f, FG).apply {
        gravity = Gravity.CENTER
        setPadding(dp(11), 0, dp(11), 0)
        focusable(this, o) { on ->
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (on) accent else 0xFF1A2D39.toInt())
                if (o.selected && !on) setStroke(dp(2), accent)
            }
            setTextColor(if (on) onAccent(accent) else if (o.selected) accent else FG)
        }
    }

    companion object {
        private const val FG = 0xFFF2F9F8.toInt()
        private const val MUTED = 0xFFA5BAC2.toInt()
        private val PT = Locale("pt", "BR")

        /** "pt-BR" = "Português (Brasil)"; vazio quando o arquivo não diz o idioma. */
        fun language(tag: String?): String {
            val t = tag?.trim().orEmpty()
            if (t.isEmpty() || t.equals("und", true)) return ""
            val name = Locale.forLanguageTag(t.replace('_', '-')).getDisplayName(PT)
            return name.ifBlank { t }.replaceFirstChar { it.titlecase(PT) }
        }

        @OptIn(UnstableApi::class)
        fun audioDetail(f: Format): String {
            val codec = when (f.sampleMimeType) {
                "audio/ac3" -> "Dolby Digital"
                "audio/eac3", "audio/eac3-joc" -> "Dolby Digital+"
                "audio/true-hd" -> "Dolby TrueHD"
                "audio/mp4a-latm" -> "AAC"
                "audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.uhd;profile=p2" -> "DTS"
                "audio/opus" -> "Opus"
                "audio/flac" -> "FLAC"
                "audio/mpeg" -> "MP3"
                else -> null
            }
            val ch = when (f.channelCount) { 1 -> "mono"; 2 -> "2.0"; 6 -> "5.1"; 8 -> "7.1"; else -> null }
            return listOfNotNull(codec, ch).joinToString(" ")
        }
    }
}
