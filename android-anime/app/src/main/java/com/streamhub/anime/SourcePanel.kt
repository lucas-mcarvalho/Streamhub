package com.streamhub.anime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import kotlin.math.roundToInt

/**
 * Lista de fontes por cima do vídeo ("Trocar fonte" no player da TV): uma coluna à direita, com a fonte aberta marcada.
 * OK troca, no mesmo ponto do vídeo; ← ou Voltar fecha. O vídeo segue tocando enquanto a pessoa escolhe.
 */
class SourcePanel(private val ctx: Context, private val accent: Int, private val onPick: (Int) -> Unit) {
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()

    val width = dp(430)
    private val cards = ArrayList<View>()
    private val status = text(15f, 0xCCFFFFFF.toInt()).apply { maxLines = 4 }
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; isFocusable = false; addView(column) }

    val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setBackgroundColor(0xEB0D0D0F.toInt())
        setPadding(dp(22), dp(28), dp(22), dp(18))
        addView(text(20f, Color.WHITE, true).apply { text = "Trocar fonte" })
        addView(text(12f, 0x99FFFFFF.toInt()).apply { text = "OK: abrir neste ponto do vídeo   ·   ← ou Voltar: fechar"; setPadding(0, dp(4), 0, dp(12)) })
        addView(status)
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    val visible get() = root.visibility == View.VISIBLE

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        textSize = size; setTextColor(color); ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun loading() {
        cards.clear()
        column.removeAllViews()
        root.visibility = View.VISIBLE
        message("Procurando fontes…")
    }

    fun message(s: String) { status.text = s; status.visibility = View.VISIBLE }

    fun hide() { root.visibility = View.GONE }

    fun fill(list: JSONArray) {
        cards.clear()
        column.removeAllViews()
        if (list.length() == 0) { message("Os addons não encontraram outra fonte."); return }
        status.visibility = View.GONE
        var start = 0
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            val current = o.optBoolean("current")
            if (current) start = i
            val card = card(o.optString("title"), o.optString("detail"), o.optString("tags"), current)
            val key = o.optInt("key")
            card.setOnClickListener { if (current) hide() else onPick(key) }
            cards += card
            column.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        root.post { cards.getOrNull(start)?.requestFocus() }
    }

    /** ↑ e ↓ andam na lista; o foco não sai do painel. */
    fun key(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> return cards.none { it.isFocused }
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && step != 0) {
            val at = cards.indexOfFirst { it.isFocused }
            cards.getOrNull(if (at < 0) 0 else at + step)?.requestFocus()
        }
        return true
    }

    private fun card(title: String, detail: String, tags: String, current: Boolean): View {
        fun paint(focused: Boolean) = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(if (focused) 0xFF2B2B31.toInt() else 0xFF18181C.toInt())
            if (focused) setStroke(dp(2), accent)
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true; isClickable = true
            if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            background = paint(false)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(text(14f, Color.WHITE, true).apply { text = if (current) "▶ $title" else title; maxLines = 1; if (current) setTextColor(accent) })
            if (detail.isNotBlank()) addView(text(12f, 0xB3FFFFFF.toInt()).apply { text = detail; maxLines = 2 })
            addView(text(12f, 0xFF8FE3A8.toInt()).apply { text = if (current) "Tocando agora  ·  $tags" else tags; maxLines = 1; setPadding(0, dp(3), 0, 0) })
            setOnFocusChangeListener { v, on ->
                v.background = paint(on)
                if (on) scroll.smoothScrollTo(0, (v.top - (scroll.height - v.height) / 2).coerceAtLeast(0))
            }
        }
    }
}
