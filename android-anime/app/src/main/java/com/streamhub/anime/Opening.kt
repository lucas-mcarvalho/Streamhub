package com.streamhub.anime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/**
 * A abertura do app, por cima do WebView enquanto ele carrega. Continua do ponto em que a tela do sistema parou (mesmo
 * lugar e tamanho do ícone) e só cobre o tempo que o app já levaria: quando a primeira tela está desenhada, vai direto
 * para a revelação. Qual abertura usar vem do manifesto (meta-data "opening").
 *
 * Ela tem a própria superfície e a própria thread: o WebView ocupa a thread da tela por centenas de milissegundos
 * enquanto carrega, e a animação parava junto.
 */
internal abstract class Opening(ctx: Context, protected val accent: Int) : SurfaceView(ctx), SurfaceHolder.Callback, Choreographer.FrameCallback {
    protected val d = resources.displayMetrics.density
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val still = Motion.reduced(ctx)
    abstract val ground: Int

    private val screen = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("abertura", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val brush = Handler(thread.looper)
    /** um quadro por vez, e o Android não destrói a superfície no meio de um */
    private val gate = Any()
    private var alive = false

    // daqui para baixo, só a thread da abertura mexe (as outras só leem o que é @Volatile)
    /** o desenho do ícone (108 × 108, como no arquivo dele) na tela */
    protected val mark = RectF()
    /** ms de animação; conta no máximo 50 por quadro, para um engasgo não engolir o movimento */
    protected var t = 0f
    /** a revelação, de 0 a 1; negativa: ainda não começou */
    @Volatile protected var out = -1f
    /** a espera longa entrando, de 0 a 1 */
    protected var wait = 0f
    private var began = 0L
    private var last = 0L
    private var ended = false
    private var ticking = false
    private var drawn = 0
    private var covered: (() -> Unit)? = null
    /** a marca parada já saiu da janela: a revelação pode mostrar o app */
    @Volatile private var bare = false

    @Volatile var ready = false
    @Volatile var failed = false
    @Volatile var label = "Abrindo o app"
    var onReveal: () -> Unit = {}
    var onEnd: () -> Unit = {}
    protected val leaving get() = out >= 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; contentDescription = label
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        // até a superfície ter o primeiro quadro, é a janela que mostra a marca parada: sem isto o app aparecia antes
        background = object : Drawable() {
            override fun draw(c: Canvas) { synchronized(gate) { if (!still) scene(c) else { c.drawColor(ground); logo(c) } } }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(filter: ColorFilter?) {}
            @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
        }
    }

    /**
     * A tela do sistema vai sair: {@code icon} é onde ela deixou o ícone (null: não mostrou nenhum). {@code shown} é
     * chamado na thread da tela quando a abertura já cobre tudo.
     */
    fun begin(icon: RectF?, shown: () -> Unit = {}) {
        brush.post {
            if (began != 0L) { screen.post(shown); return@post }
            synchronized(gate) { icon?.let(mark::set) }
            covered = shown
            began = SystemClock.uptimeMillis(); last = began
            tick()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val s = 288 * d
        synchronized(gate) { mark.set((w - s) / 2, (h - s) / 2, (w + s) / 2, (h + s) / 2) }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        synchronized(gate) { alive = true }
        brush.post { tick() }
        // aparelhos que não avisam da saída da tela do sistema
        screen.postDelayed({ begin(null) }, 500)
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) = synchronized(gate) { alive = false }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        thread.quitSafely()
    }

    private fun tick() {
        if (began == 0L || ended || ticking) return
        ticking = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        ticking = false
        if (ended) return
        val now = max(last, nanos / 1_000_000)
        if (drawn == 2) screen.post { background = null; postOnAnimation { postOnAnimation { bare = true } } }
        // os dois primeiros quadros saem parados: neles a placa de vídeo ainda está se preparando
        val dt = if (drawn < 2) 0f else min(now - last, 50L).toFloat()
        last = now
        t += dt
        when (OpeningRule.step(now - began, ready && bare, failed)) {
            OpeningRule.Step.REVEAL -> if (!leaving) { out = 0f; screen.post { onReveal() } } else out += dt / if (still) Motion.STILL else OpeningRule.REVEAL
            OpeningRule.Step.WAIT -> wait = min(1f, wait + dt / Motion.SCREEN)
            OpeningRule.Step.DRAW -> {}
        }
        if (out >= 1f) ended = true
        val on = synchronized(gate) { alive && show() }
        if (on) drawn++
        // o terceiro quadro: os dois primeiros já chegaram à tela
        if (drawn >= 3 || ended) covered?.let { covered = null; screen.post(it) }
        if (ended) screen.post { onEnd() } else if (on) tick()
    }

    /** Desenha um quadro. O último fica vazio: a tela de baixo já está inteira. */
    private fun show(): Boolean {
        val c = runCatching { if (Build.VERSION.SDK_INT >= 26) holder.lockHardwareCanvas() else holder.lockCanvas() }.getOrNull() ?: return false
        try {
            c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (!ended) frame(c)
        } finally { runCatching { holder.unlockCanvasAndPost(c) } }
        return true
    }

    private fun frame(c: Canvas) {
        if (!still) return scene(c)
        val a = if (leaving) ((1 - out) * 255).toInt() else 255
        val n = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), a)
        c.drawColor(ground); logo(c); waiting(c); c.restoreToCount(n)
    }

    /** Um quadro da animação, com a revelação. */
    protected abstract fun scene(c: Canvas)
    /** A marca parada, para o movimento reduzido. */
    protected abstract fun logo(c: Canvas)
    /** Até onde a marca desce: o texto da espera vai embaixo. */
    protected abstract val foot: Float

    /** O ícone crescendo até virar a tela: começa e termina devagar, com o movimento repartido por todos os quadros. */
    protected fun growth(): Float { val x = (t / GROW).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    protected inline fun Canvas.icon(scale: Float, draw: Canvas.() -> Unit) {
        val n = save()
        translate(mark.centerX(), mark.centerY()); scale(mark.width() / 108 * scale, mark.width() / 108 * scale); translate(-54f, -54f)
        draw(); restoreToCount(n)
    }

    /** O que está carregando, com uma barra sem porcentagem. */
    protected fun waiting(c: Canvas) {
        if (wait <= 0f) return
        val a = (wait * 255 * if (leaving) max(0f, 1 - out * 4) else 1f).toInt()
        val y = min(foot + 44 * d, height - 60 * d)
        paint.reset(); paint.isAntiAlias = true
        paint.color = Color.WHITE; paint.alpha = a; paint.textSize = 15 * resources.displayMetrics.scaledDensity; paint.textAlign = Paint.Align.CENTER
        c.drawText(label, width / 2f, y, paint)
        val w = 132 * d; val x = (width - w) / 2; val top = y + 18 * d
        paint.alpha = a / 5; c.drawRoundRect(x, top, x + w, top + 3 * d, 2 * d, 2 * d, paint)
        val run = if (still) .5f else (1 - cos(t / 700f * PI.toFloat())) / 2
        paint.color = accent; paint.alpha = a
        c.drawRoundRect(x + (w * .65f) * run, top, x + w * .35f + (w * .65f) * run, top + 3 * d, 2 * d, 2 * d, paint)
    }

    /** Durante a revelação, o toque já vale para a tela de baixo. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent) = !leaving

    protected fun cut(c: Canvas, p: Path) { if (Build.VERSION.SDK_INT >= 26) c.clipOutPath(p) else @Suppress("DEPRECATION") c.clipPath(p, Region.Op.DIFFERENCE) }

    companion object {
        const val GROW = 360f
        fun of(name: String?, ctx: Context, accent: Int): Opening? = when (name) {
            "filmes" -> FilmesOpening(ctx, accent)
            "animes" -> AnimesOpening(ctx, accent)
            else -> null
        }
    }
}

private fun path(data: String): Path = PathParser.createPathFromPathData(data)

/** O balde de pipoca do ícone estoura, e o início aparece dentro do facho que sai da boca dele. */
internal class FilmesOpening(ctx: Context, accent: Int) : Opening(ctx, accent) {
    override val ground = Color.parseColor("#1E1B4B")
    // as mesmas formas de ic_launcher_filmes_fg.xml
    private val corn = listOf(floatArrayOf(40f, 47f, 7f), floatArrayOf(68f, 48f, 7f), floatArrayOf(47f, 41f, 8f), floatArrayOf(61f, 41f, 8f), floatArrayOf(54f, 46f, 8f))
    private val tones = intArrayOf(0xFFFDE68A.toInt(), 0xFFFDE68A.toInt(), 0xFFFFF7CC.toInt(), 0xFFFFF7CC.toInt(), 0xFFFFFBE0.toInt())
    private val bucket = path("M37,52 L71,52 L67,85 L41,85 Z")
    private val stripes = path("M42,52 L48,52 L47,85 L43,85 Z M52,52 L58,52 L57.4,85 L52.6,85 Z M62,52 L68,52 L67.4,85 L63,85 Z")
    private val rim = path("M35,50 L73,50 Q74,50 74,51 L74,54 Q74,55 73,55 L35,55 Q34,55 34,54 L34,51 Q34,50 35,50 Z")
    /** x, velocidade em x e y (unidades do ícone por segundo) e tamanho das 14 que saem voando */
    private val flying = Random(7).let { r -> List(14) { i -> floatArrayOf(40f + i * 2.1f, (i - 6.5f) * 13 + r.nextFloat() * 14 - 7, -(120f + r.nextFloat() * 95), 3.6f + r.nextFloat() * 2.6f) } }
    private val beam = Path()
    private val breu by lazy { Breu(accent) }
    init { thread(priority = Thread.MIN_PRIORITY) { breu } }
    private var burst = -1f

    private val size get() = 1 + .22f * growth()
    override val foot get() = mark.centerY() + (85 - 54) * mark.width() / 108 * if (still) 1f else size

    override fun logo(c: Canvas) = c.icon(1f) { pops(this, 0f); pail(this) }

    override fun scene(c: Canvas) {
        if (burst < 0f && (t >= GROW || leaving)) burst = t
        val p = if (leaving) Motion.CURVE.getInterpolation(out.coerceIn(0f, 1f)) else 0f
        val unit = mark.width() / 108 * size
        // o balde desce até sair da tela
        val fall = if (leaving) out * out * (height - mark.centerY() + 40 * unit) else 0f
        val mouth = mark.centerY() + (52 - 54) * unit + fall
        val n = c.save()
        if (leaving) { cone(mouth, unit, p); cut(c, beam) }
        c.drawColor(ground)
        // o ícone cresce até virar a tela
        val grown = growth()
        if (grown < 1f) {
            paint.reset(); paint.isAntiAlias = true; paint.color = Color.parseColor("#4F46A5"); paint.alpha = ((1 - grown) * 150).toInt()
            c.drawCircle(mark.centerX(), mark.centerY(), 36 * mark.width() / 108 + grown * hypot(width.toFloat(), height.toFloat()) / 2, paint)
        }
        c.restoreToCount(n)
        if (leaving) light(c, mouth, unit)
        val m = c.save()
        c.translate(0f, fall)
        if (wait > 0f) {
            // o Breu sobe de trás do balde
            val w = 74 * unit
            val k = c.save()
            c.clipRect(0f, 0f, width.toFloat(), mark.centerY() + 29 * unit)
            c.translate(mark.centerX() - w / 2, mark.centerY() + 29 * unit - w + (1 - Motion.CURVE.getInterpolation(wait)) * w)
            c.scale(w / 800, w / 800); breu.draw(c); c.restoreToCount(k)
        }
        c.icon(size) { pops(this, max(0f, t - burst).takeIf { burst >= 0 } ?: 0f); squash(this); pail(this) }
        waiting(c)
        c.restoreToCount(m)
        if (burst >= 0f) c.icon(size) { fly(this, (t - burst) / 1000) }
    }

    /** O balde amassa de leve quando as pipocas estouram (200 ms). */
    private fun squash(c: Canvas) {
        val s = ((t - burst) / 200).takeIf { burst >= 0f && it in 0f..1f } ?: return
        val k = sin(s * PI.toFloat())
        c.scale(1 + .07f * k, 1 - .13f * k, 54f, 85f)
    }

    private fun pail(c: Canvas) {
        paint.reset(); paint.isAntiAlias = true
        paint.color = Color.WHITE; c.drawPath(bucket, paint)
        paint.color = 0xFFE11D48.toInt(); c.drawPath(stripes, paint); c.drawPath(rim, paint)
    }

    /** As cinco pipocas da logo pulam, uma depois da outra. */
    private fun pops(c: Canvas, ms: Float) {
        paint.reset(); paint.isAntiAlias = true
        corn.forEachIndexed { i, (x, y, r) ->
            val s = ((ms - i * 22) / 260).coerceIn(0f, 1f)
            paint.color = tones[i]; c.drawCircle(x, y - 40 * s * (1 - s), r, paint)
        }
    }

    private fun fly(c: Canvas, s: Float) {
        if (s > 2.2f) return
        val seen = if (leaving) ((1 - out) * 4).coerceIn(0f, 1f) else 1f
        paint.reset(); paint.isAntiAlias = true
        for ((i, f) in flying.withIndex()) {
            val x = f[0] + f[1] * s; val y = 48 + f[2] * s + 260 * s * s; val r = f[3]
            paint.color = tones[i % 5]; paint.alpha = (seen * 255).toInt()
            c.drawCircle(x - r * .5f, y, r * .7f, paint); c.drawCircle(x + r * .5f, y + r * .1f, r * .7f, paint); c.drawCircle(x, y - r * .5f, r * .75f, paint)
        }
    }

    private fun cone(mouth: Float, unit: Float, p: Float) {
        val half = 17 * unit; val far = 2f * max(width, height)
        val open = tan(Math.toRadians((4 + 80 * p).toDouble())).toFloat() * far
        beam.rewind()
        beam.moveTo(mark.centerX() - half, mouth); beam.lineTo(mark.centerX() - half - open, mouth - far)
        beam.lineTo(mark.centerX() + half + open, mouth - far); beam.lineTo(mark.centerX() + half, mouth); beam.close()
    }

    /** A luz quente dentro do facho, que clareia e some, e o brilho das bordas. */
    private fun light(c: Canvas, mouth: Float, unit: Float) {
        val a = ((1 - out) * 170).toInt().coerceIn(0, 255)
        paint.reset(); paint.isAntiAlias = true
        paint.shader = LinearGradient(0f, mouth, 0f, mouth - max(1f, height * .8f), ColorUtils.setAlphaComponent(0xFFFFE9A8.toInt(), a), ColorUtils.setAlphaComponent(0xFFFFD37A.toInt(), a / 6), Shader.TileMode.CLAMP)
        c.drawPath(beam, paint)
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.color = 0xFFFFF1C2.toInt()
        paint.strokeWidth = 6 * d; paint.alpha = a / 3; c.drawPath(beam, paint)
        paint.strokeWidth = 2 * d; paint.alpha = a; c.drawPath(beam, paint)
    }
}

/** O play é riscado em três traços; depois a tela se parte na diagonal, como um corte de mangá. */
internal class AnimesOpening(ctx: Context, accent: Int) : Opening(ctx, accent) {
    override val ground = Color.parseColor("#0F2A33")
    // o mesmo triângulo de opening_play.xml, o ícone da tela do sistema
    private val corners = arrayOf(floatArrayOf(43f, 34f), floatArrayOf(43f, 74f), floatArrayOf(77f, 54f))
    private val play = path("M43,34 L43,74 L77,54 Z")
    private val rays = Path()
    private val disc = Path()
    private val half = Path()
    /** o Nori procurando, para a espera longa */
    private val nori: Bitmap? by lazy { runCatching { context.assets.open("www/nori-procura.webp").use(BitmapFactory::decodeStream) }.getOrNull() }
    init { thread(priority = Thread.MIN_PRIORITY) { nori } }

    private val size get() = 1 + .25f * growth()
    override val foot get() = mark.centerY() + 24 * mark.width() / 108 * if (still) 1f else size

    override fun logo(c: Canvas) = c.icon(1f) { triangle(this, 1f) }

    override fun scene(c: Canvas) {
        if (!leaving) { whole(c); return }
        val w = width.toFloat(); val h = height.toFloat()
        val angle = Math.toRadians(if (h > w) -58.0 else -38.0)
        val ux = cos(angle).toFloat(); val uy = sin(angle).toFloat()
        val nx = -uy; val ny = ux
        val far = hypot(w, h)
        // o corte risca a tela e, logo depois, as metades se afastam
        val slash = Motion.CURVE.getInterpolation((out / .4f).coerceIn(0f, 1f))
        val split = ((out - .22f) / .78f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val band = 13 * d
        val go = split * ((w * abs(nx) + h * abs(ny)) / 2 + band * 2)
        for (side in intArrayOf(-1, 1)) {
            val n = c.save()
            c.translate(nx * go * side, ny * go * side)
            val k = c.save()
            half.rewind()
            half.moveTo(w / 2 - ux * far, h / 2 - uy * far); half.lineTo(w / 2 + ux * far, h / 2 + uy * far)
            half.lineTo(w / 2 + ux * far + nx * far * side, h / 2 + uy * far + ny * far * side)
            half.lineTo(w / 2 - ux * far + nx * far * side, h / 2 - uy * far + ny * far * side); half.close()
            c.clipPath(half); whole(c); c.restoreToCount(k)
            // a faixa branca vai com uma metade, a da cor do app com a outra
            paint.reset(); paint.isAntiAlias = true; paint.style = Paint.Style.STROKE; paint.strokeWidth = band
            paint.color = if (side < 0) Color.WHITE else accent
            val from = far / 2 * 1.1f; val ox = w / 2 + nx * band / 2 * side; val oy = h / 2 + ny * band / 2 * side
            val dir = -side
            c.drawLine(ox - ux * from * dir, oy - uy * from * dir, ox + ux * from * dir * (2 * slash - 1), oy + uy * from * dir * (2 * slash - 1), paint)
            c.restoreToCount(n)
        }
    }

    private fun whole(c: Canvas) {
        c.drawColor(ground)
        val grown = growth(); val reach = hypot(width.toFloat(), height.toFloat()) / 2 + d
        // os raios se abrem do centro: é o ícone virando a tela
        val n = c.save()
        val r = 26 * mark.width() / 108 * grown + reach * grown
        disc.rewind(); disc.addCircle(mark.centerX(), mark.centerY(), max(1f, r), Path.Direction.CW); c.clipPath(disc)
        rays.rewind()
        for (i in 0 until 14) {
            val a = (i * 2 * PI / 14 + t * .00005).toFloat(); val b = a + .2f
            rays.moveTo(mark.centerX(), mark.centerY()); rays.lineTo(mark.centerX() + cos(a) * reach * 1.2f, mark.centerY() + sin(a) * reach * 1.2f)
            rays.lineTo(mark.centerX() + cos(b) * reach * 1.2f, mark.centerY() + sin(b) * reach * 1.2f); rays.close()
        }
        paint.reset(); paint.isAntiAlias = true; paint.color = Color.WHITE; paint.alpha = 15; c.drawPath(rays, paint)
        c.restoreToCount(n)
        // na espera longa o próprio play respira
        val breathe = 1 + .05f * wait * sin((t - OpeningRule.WAIT) / 420f)
        val drawn = max((t - GROW) / 260, if (leaving) out * 5 else 0f).coerceIn(0f, 1f)
        if (wait > 0f) nori?.let {
            // ele sobe de trás do play
            val s = 62 * mark.width() / 108 * size; val foot = mark.centerY() + 6 * mark.width() / 108 * size
            val k = c.save()
            c.clipRect(0f, 0f, width.toFloat(), foot)
            val top = foot - s + (1 - Motion.CURVE.getInterpolation(wait)) * s
            paint.reset(); paint.isAntiAlias = true; paint.isFilterBitmap = true
            c.drawBitmap(it, null, RectF(mark.centerX() - s / 2, top, mark.centerX() + s / 2, top + s), paint)
            c.restoreToCount(k)
        }
        c.icon(size * breathe) { triangle(this, drawn) }
        waiting(c)
    }

    private fun triangle(c: Canvas, drawn: Float) {
        paint.reset(); paint.isAntiAlias = true; paint.style = Paint.Style.STROKE; paint.strokeWidth = 5f
        paint.strokeJoin = Paint.Join.ROUND; paint.strokeCap = Paint.Cap.ROUND
        if (drawn < 1f) { paint.color = FAINT; c.drawPath(play, paint) }
        paint.color = accent
        for (i in 0..2) {
            val s = (drawn / .8f * 3 - i).coerceIn(0f, 1f); if (s <= 0f) break
            val (ax, ay) = corners[i]; val (bx, by) = corners[(i + 1) % 3]
            c.drawLine(ax, ay, ax + (bx - ax) * s, ay + (by - ay) * s, paint)
        }
        val fill = ((drawn - .75f) / .25f).coerceIn(0f, 1f)
        if (fill > 0f) { paint.style = Paint.Style.FILL; paint.alpha = (fill * 255).toInt(); c.drawPath(play, paint) }
    }

    private companion object { val FAINT = Color.parseColor("#3A5C67") }
}

/** O Breu procurando ("foco"), com o mesmo desenho de filmes-app/src/components/Breu.tsx. */
private class Breu(accent: Int) {
    private class Shape(val path: Path, val fill: Int?, val line: Float, val lineColor: Int, val alpha: Int = 255)
    private val shapes = ArrayList<Shape>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val head = path("M400 118C450 118 486 128 520 146C560 128 604 92 640 62C654 122 652 186 640 226C668 290 662 372 620 424C566 486 234 486 180 424C138 372 132 290 160 226C148 186 146 122 160 62C196 92 240 128 280 146C314 128 350 118 400 118Z")

    private fun add(p: Path, fill: Int?, line: Float = 0f, color: Int = DARK, alpha: Int = 255) { shapes += Shape(p, fill, line, color, alpha) }
    private fun dot(x: Float, y: Float, r: Float) = Path().apply { addCircle(x, y, r, Path.Direction.CW) }

    init {
        val blue = 0xFF2B2F63.toInt(); val high = 0xFF474D92.toInt(); val cream = 0xFFFFF1D6.toInt(); val beak = 0xFFFF8A3C.toInt()
        val deep = ColorUtils.blendARGB(0xFF06222B.toInt(), accent, .7f); val soft = ColorUtils.blendARGB(Color.WHITE, accent, .55f)
        add(path("M604 520C660 500 712 440 726 372C742 356 760 376 754 398C778 392 786 416 768 432C786 440 782 464 760 468C736 540 680 596 616 606Z"), blue, 15f)
        add(path("M400 380C560 380 610 480 604 570C598 676 500 708 400 708C300 708 202 676 196 570C190 480 240 380 400 380Z"), blue, 15f)
        add(path("M400 440C270 440 190 470 160 560C140 640 128 700 116 742Q168 716 204 746Q240 712 282 744C300 660 306 560 340 500L400 474L460 500C494 560 500 660 518 744Q560 712 596 746Q632 716 684 742C672 700 660 640 640 560C610 470 530 440 400 440Z"), accent, 15f)
        for ((x, y) in listOf(214f to 560f, 246f to 630f, 266f to 556f, 586f to 560f, 554f to 630f, 534f to 556f)) add(dot(x, y, 9f), soft)
        add(path("M400 440C300 440 232 456 190 500Q290 520 400 492Q510 520 610 500C568 456 500 440 400 440Z"), deep, 15f)
        add(head, blue)
        add(path("M160 62L190 160L240 140ZM640 62L610 160L560 140ZM400 118L352 214L400 262L448 214Z").apply { op(head, Path.Op.INTERSECT) }, high)
        add(dot(296f, 316f, 136f).apply { op(head, Path.Op.INTERSECT) }, cream); add(dot(504f, 316f, 136f).apply { op(head, Path.Op.INTERSECT) }, cream)
        add(path("M400 118L352 214L400 262L448 214Z"), high)
        add(head, null, 15f)
        for (x in floatArrayOf(302f, 498f)) {
            add(dot(x, 300f, 82f), 0xFFFFC24A.toInt(), 15f)
            add(Path().apply { addArc(x - 82, 218f, x + 82, 382f, 180f, 180f); close() }, high, 15f)
            add(dot(x, 326f, 34f), DARK); add(dot(x + 12, 318f, 9f), Color.WHITE)
        }
        add(path("M362 356Q400 340 438 356L408 420Q400 432 392 420Z"), beak, 15f)
        for (x in floatArrayOf(204f, 596f)) add(Path().apply { addOval(x - 28, 376f, x + 28, 408f, Path.Direction.CW) }, 0xFFFF8F8A.toInt(), alpha = 204)
    }

    fun draw(c: Canvas) {
        for (s in shapes) {
            if (s.fill != null) { paint.style = Paint.Style.FILL; paint.color = s.fill; paint.alpha = s.alpha; c.drawPath(s.path, paint) }
            if (s.line > 0f) { paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND; paint.strokeWidth = s.line; paint.color = s.lineColor; c.drawPath(s.path, paint) }
        }
    }

    private companion object { val DARK = 0xFF0A1A22.toInt() }
}
