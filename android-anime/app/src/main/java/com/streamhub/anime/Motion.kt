package com.streamhub.anime

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator
import okhttp3.Request
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * O movimento do player e da abertura nos apps Android: os mesmos tempos e molas de shared/motion.ts. As telas da TV, em
 * Compose, têm os delas em tv-hub/.../Motion.kt.
 */
object Motion {
    const val STILL = 120L
    const val SCREEN = 240L
    const val RIPPLE = 300L
    const val FLY = 360L
    const val ENTER = 520L
    /** "Pular abertura" enche neste tempo e some */
    const val SKIP = 5000L
    /** a miniatura chega ao ponto da barra este tanto depois do dedo */
    const val LAG = 60f

    val CURVE: TimeInterpolator = PathInterpolator(.2f, .78f, .18f, 1f)
    val TURN = Spring(.85f, 90f)

    /** Animações desligadas no Android (ou "remover animações" na acessibilidade): só fade curto. */
    fun reduced(ctx: Context) = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    /** Mola com o amortecimento e a rigidez do Compose (massa 1), como interpolador; {@code ms} é quanto ela leva para assentar. */
    class Spring(private val damping: Float, stiffness: Float) : TimeInterpolator {
        private val w = sqrt(stiffness)
        private fun left(t: Float): Float {
            if (damping >= 1f) return exp(-w * t) * (1 + w * t)
            val d = w * sqrt(1 - damping * damping)
            return exp(-damping * w * t) * (cos(d * t) + damping * w / d * sin(d * t))
        }
        val ms: Long = (0..300).last { abs(left(it / 100f)) > .002f } * 10L + 10
        override fun getInterpolation(f: Float) = if (f >= 1f) 1f else 1 - left(f * ms / 1000f)
    }

    /** Duração em tempo real, mesmo com a escala de animação do Android mudada: quem chama já tratou o movimento reduzido. */
    fun run(ms: Long, curve: TimeInterpolator = CURVE, end: () -> Unit = {}, frame: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = curve
            addUpdateListener { frame(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) = end() })
            start()
        }
}

/**
 * Enquanto o vídeo não chega: a arte do título gira junto com a tela e uma claquete bate. Some no instante em que o vídeo
 * está pronto, mesmo no meio da batida.
 */
internal class OpeningView(ctx: Context, private val turned: Boolean) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val at = Matrix()
    private var art: Bitmap? = null
    private var artIn = 0f
    private var turn = if (turned) 0f else 1f
    private var clap = 0f
    private var gone = false
    private val still = Motion.reduced(ctx)
    private val running = ArrayList<ValueAnimator>()

    fun start(url: String) {
        if (still) { turn = 1f; clap = 1f }
        else {
            if (turned) running += Motion.run(Motion.TURN.ms, Motion.TURN) { turn = it; invalidate() }
            running += Motion.run(Motion.ENTER, { it }) { clap = it; invalidate() }
        }
        if (!url.startsWith("http")) return
        thread(name = "arte") {
            val b = try {
                Net.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val bytes = if (r.isSuccessful) r.body?.bytes() else null
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, o); o.inSampleSize = max(1, o.outWidth / 1280); o.inJustDecodeBounds = false; BitmapFactory.decodeByteArray(it, 0, it.size, o) }
                }
            } catch (_: Exception) { null } ?: return@thread
            post { if (!gone) { art = b; running += Motion.run(Motion.SCREEN) { artIn = it; invalidate() } } }
        }
    }

    /** O vídeo começou (ou deu erro): sai da frente. */
    fun leave() {
        if (gone) return
        gone = true
        running.forEach { it.cancel() }
        animate().alpha(0f).setDuration(Motion.STILL).withEndAction { (parent as? android.view.ViewGroup)?.removeView(this) }.start()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Color.BLACK)
        art?.let { b ->
            c.save()
            // a arte vem em pé, do tamanho que tinha na tela do celular, e deita junto com ele
            val left = 1 - turn
            c.rotate(-90f * left, w / 2, h / 2)
            val s = max(w / b.width, h / b.height) * (1 - left * (1 - h / w) * .5f)
            at.setScale(s, s); at.postTranslate((w - b.width * s) / 2, (h - b.height * s) / 2)
            paint.alpha = (artIn * 130).toInt()
            c.drawBitmap(b, at, paint)
            c.restore()
            paint.alpha = 255
        }
        slate(c, w / 2, h / 2)
    }

    /** A claquete abre, bate (com um tranco) e fica fechada até o vídeo chegar. */
    private fun slate(c: Canvas, cx: Float, cy: Float) {
        val w = 108 * d; val h = 70 * d; val bar = 15 * d
        val angle = when {
            clap < .5f -> -26f * sin(clap / .5f * (Math.PI / 2).toFloat())
            clap < .68f -> -26f * (1 - (clap - .5f) / .18f)
            else -> 0f
        }
        val hit = if (clap in .68f.. .9f) (1 - (clap - .68f) / .22f) * 3 * d else 0f
        c.save()
        c.translate(cx - w / 2, cy - h / 2 + hit)
        paint.color = 0xFF15181D.toInt()
        c.drawRoundRect(0f, bar, w, h + bar, 6 * d, 6 * d, paint)
        paint.color = 0x55FFFFFF
        c.drawRect(9 * d, bar + 24 * d, w - 9 * d, bar + 25 * d, paint)
        c.drawRect(9 * d, bar + 42 * d, w - 9 * d, bar + 43 * d, paint)
        stripes(c, bar, w, bar)
        c.rotate(angle, 4 * d, bar)
        stripes(c, 0f, w, bar)
        c.restore()
    }

    private fun stripes(c: Canvas, top: Float, w: Float, h: Float) {
        val box = RectF(0f, top, w, top + h)
        c.save()
        c.clipRect(box)
        paint.color = 0xFFF4F4F5.toInt()
        c.drawRect(box, paint)
        paint.color = 0xFF15181D.toInt()
        val p = Path()
        var x = -h
        while (x < w) { p.moveTo(x, top + h); p.lineTo(x + h, top); p.lineTo(x + h + 11 * d, top); p.lineTo(x + 11 * d, top + h); p.close(); x += 22 * d }
        c.drawPath(p, paint)
        c.restore()
    }
}

/** Onda do toque duplo, no lado em que o dedo bateu. */
internal class RippleView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var x0 = 0f; private var y0 = 0f; private var f = 1f
    private var back = false
    private var run: ValueAnimator? = null

    fun hit(x: Float, y: Float, back: Boolean) {
        x0 = x; y0 = y; this.back = back
        run?.cancel()
        run = Motion.run(Motion.RIPPLE, end = { f = 1f; invalidate() }) { f = it; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        if (f >= 1f) return
        val w = width.toFloat(); val h = height.toFloat()
        val clip = Path()
        // o lado da tela, com a borda de dentro curva
        val r = h * 1.15f
        clip.addCircle(if (back) w * .36f - r else w * .64f + r, h / 2, r, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        paint.alpha = ((1 - f) * 34).toInt()
        c.drawRect(0f, 0f, w, h, paint)
        paint.alpha = ((1 - f) * 70).toInt()
        c.drawCircle(x0, y0, f * w * .42f, paint)
        c.restore()
    }
}

/** Fundo de "Pular abertura", que se enche da esquerda para a direita. */
internal class FillPill(private val base: Int, private val fill: Int) : android.graphics.drawable.Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    var progress = 1f
        set(v) { field = v; invalidateSelf() }

    override fun onBoundsChange(b: android.graphics.Rect) { shape.reset(); shape.addRoundRect(RectF(b), b.height() / 2f, b.height() / 2f, Path.Direction.CW) }
    override fun draw(c: Canvas) {
        paint.color = base
        c.drawPath(shape, paint)
        c.save()
        c.clipRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + bounds.width() * progress, bounds.bottom.toFloat())
        paint.color = fill
        c.drawPath(shape, paint)
        c.restore()
    }
    override fun getOutline(o: android.graphics.Outline) { o.setRoundRect(bounds, bounds.height() / 2f) }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** Leva uma view até um ponto com um pequeno atraso, inclinando no caminho (a miniatura da linha do tempo). */
internal class Follower(private val v: View) {
    private var target = 0f
    private var last = 0L
    private var moving = false
    private val still = Motion.reduced(v.context)
    private val step = object : Runnable {
        override fun run() {
            if (!moving) return
            val now = System.nanoTime()
            val dt = min(50f, (now - last) / 1e6f)
            last = now
            val was = v.translationX
            v.translationX = was + (target - was) * (1 - exp(-dt / Motion.LAG))
            val speed = (v.translationX - was) / max(1f, dt) / v.resources.displayMetrics.density
            v.rotation += ((speed * 7).coerceIn(-11f, 11f) - v.rotation) * (1 - exp(-dt / Motion.LAG))
            if (abs(target - v.translationX) < .5f && abs(v.rotation) < .2f) { v.translationX = target; v.rotation = 0f; moving = false } else v.postOnAnimation(this)
        }
    }

    fun to(x: Float) {
        target = x
        // acabou de aparecer: já nasce no lugar
        if (still || v.visibility != View.VISIBLE) { moving = false; v.translationX = x; v.rotation = 0f; return }
        if (moving) return
        moving = true
        last = System.nanoTime()
        v.postOnAnimation(step)
    }

    fun stop() { moving = false; v.rotation = 0f }
}

/** "Próximo episódio" cresce do botão até a tela inteira. */
internal class GrowView(ctx: Context, private val from: RectF, private val color: Int, private val label: String) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 22 * resources.displayMetrics.density; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private var f = 0f

    fun start(end: () -> Unit) { Motion.run(Motion.ENTER, end = end) { f = it; invalidate() } }

    override fun onDraw(c: Canvas) {
        fun mix(a: Float, b: Float) = a + (b - a) * f
        val box = RectF(mix(from.left, 0f), mix(from.top, 0f), mix(from.right, width.toFloat()), mix(from.bottom, height.toFloat()))
        val r = mix(from.height() / 2, 0f)
        // a cor do botão escurece até o preto do vídeo que vem
        fun part(shift: Int) = ((color shr shift and 255) * (1 - f * .92f)).toInt()
        paint.color = Color.rgb(part(16), part(8), part(0))
        c.drawRoundRect(box, r, r, paint)
        text.color = Color.WHITE
        text.alpha = (max(0f, f - .35f) / .65f * 255).toInt()
        c.drawText(label, box.centerX(), box.centerY() + text.textSize / 3, text)
    }
}
