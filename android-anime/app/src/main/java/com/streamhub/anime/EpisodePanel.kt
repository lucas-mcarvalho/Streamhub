package com.streamhub.anime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Lista de episódios por cima do vídeo (Voltar no player abre, como nos apps de IPTV): fileira com a imagem de cada
 * episódio e, acima dela, o nome e a sinopse do que está em foco. OK abre o episódio; ↑ volta ao vídeo; Voltar sai.
 */
class EpisodePanel(private val ctx: Context, private val accent: Int, private val http: OkHttpClient, private val onPick: (Int) -> Unit) {
    class Item(val key: Int, val label: String, val title: String?, val overview: String?, val thumb: String?, val date: String?,
               val watched: Boolean, val position: Double)

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).roundToInt()

    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val images = LruCache<String, Bitmap>(40)
    private val cards = LinkedHashMap<Int, View>()
    private var items = emptyList<Item>()
    private var playing = 0

    private val name = TextView(ctx).apply {
        setTextColor(Color.WHITE); textSize = 22f; typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val meta = TextView(ctx).apply { setTextColor(0xB3FFFFFF.toInt()); textSize = 13f; maxLines = 1 }
    private val overview = TextView(ctx).apply {
        setTextColor(0xE6FFFFFF.toInt()); textSize = 15f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(0f, 1.15f)
    }
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
    private val scroll = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; isFocusable = false
        addView(row)
    }

    val root: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        clipChildren = false; clipToPadding = false
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF2000000.toInt(), 0xD9000000.toInt(), 0x00000000))
        setPadding(dp(48), dp(90), dp(48), dp(28))
        addView(TextView(ctx).apply {
            text = "Episódios"; setTextColor(accent); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f
        })
        addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        addView(meta)
        addView(overview, LinearLayout.LayoutParams((ctx.resources.displayMetrics.widthPixels * 0.62f).toInt(), dp(66)).apply { topMargin = dp(6) })
        addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        addView(TextView(ctx).apply {
            text = "OK: assistir   ·   ↑: voltar ao vídeo   ·   Voltar: sair do player"
            setTextColor(0x99FFFFFF.toInt()); textSize = 12f
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
    }

    val visible get() = root.visibility == View.VISIBLE

    fun fill(list: List<Item>, currentKey: Int) {
        items = list
        playing = currentKey
        row.removeAllViews()
        cards.clear()
        for (it in list) {
            val card = card(it)
            cards[it.key] = card
            row.addView(card, LinearLayout.LayoutParams(dp(232), -2).apply { marginEnd = dp(16) })
        }
    }

    fun show(currentKey: Int) {
        playing = currentKey
        root.visibility = View.VISIBLE
        val target = cards[currentKey] ?: cards.values.firstOrNull() ?: return
        // o atual em foco e no meio da fileira
        root.post {
            target.requestFocus()
            scroll.scrollTo((target.left - (scroll.width - target.width) / 2).coerceAtLeast(0), 0)
        }
        items.firstOrNull { it.key == currentKey }?.let { describe(it) }
    }

    fun hide() { root.visibility = View.GONE }

    fun release() { pool.shutdownNow() }

    private fun describe(it: Item) {
        name.text = listOfNotNull(it.label, it.title).joinToString(" · ")
        meta.text = listOfNotNull(it.date, if (it.key == playing) "Assistindo agora" else if (it.watched) "✓ Visto" else null).joinToString("  ·  ")
        overview.text = it.overview ?: "Sem descrição para este episódio."
        overview.alpha = if (it.overview == null) 0.55f else 1f
    }

    private fun card(it: Item): View {
        val w = dp(232)
        val h = dp(130)
        val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF1F1F1F.toInt()) }
        val frame = FrameLayout(ctx).apply {
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xFF1F1F1F.toInt()) }
            addView(image, FrameLayout.LayoutParams(-1, -1))
            if (it.watched && it.key != playing) addView(View(ctx).apply { setBackgroundColor(0x73000000) }, FrameLayout.LayoutParams(-1, -1))
            val badge = when { it.key == playing -> "▶ Assistindo"; it.watched -> "✓ Visto"; else -> null }
            if (badge != null) addView(TextView(ctx).apply {
                text = badge; setTextColor(Color.WHITE); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = 999f; setColor(if (it.key == playing) accent else 0xB3000000.toInt()) }
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
        }
        val title = TextView(ctx).apply {
            text = listOfNotNull(it.label, it.title).joinToString(" · "); setTextColor(Color.WHITE); textSize = 13f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true; isFocusableInTouchMode = false; isClickable = true
            // sem o fundo cinza que o Android põe no item em foco (a borda e o zoom já mostram o foco)
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            addView(frame, LinearLayout.LayoutParams(w, h))
            addView(title, LinearLayout.LayoutParams(w, -2).apply { topMargin = dp(6) })
        }
        val border = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.TRANSPARENT); setStroke(dp(3), accent) }
        card.setOnFocusChangeListener { v, focused ->
            v.animate().scaleX(if (focused) 1.07f else 1f).scaleY(if (focused) 1.07f else 1f).setDuration(120).start()
            frame.foreground = if (focused) border else null
            if (focused) {
                describe(it)
                // a fileira acompanha o foco, deixando o cartão perto do meio
                scroll.smoothScrollTo((v.left - (scroll.width - v.width) / 2).coerceAtLeast(0), 0)
            }
        }
        card.setOnClickListener { _ -> onPick(it.key) }
        it.thumb?.let { url -> load(url, image) }
        return card
    }

    private fun load(url: String, into: ImageView) {
        images.get(url)?.let { into.setImageBitmap(it); return }
        into.tag = url
        pool.execute {
            val bmp = runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) null else r.body?.bytes()?.let { b ->
                        // imagens grandes (banners) reduzidas: a fileira mostra cartões de ~230 dp
                        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(b, 0, b.size, o)
                        var sample = 1
                        while (o.outWidth / (sample * 2) >= 480) sample *= 2
                        BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                }
            }.getOrNull() ?: return@execute
            images.put(url, bmp)
            ui.post { if (into.tag == url) into.setImageBitmap(bmp) }
        }
    }
}
