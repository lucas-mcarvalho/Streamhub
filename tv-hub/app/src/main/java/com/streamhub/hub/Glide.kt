package com.streamhub.hub

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A camada que se move por cima das telas: o contorno do foco, que desliza de um item ao outro, o perfil que voa para o
 * canto e a capa que abre na tela toda. O foco de verdade muda na hora; aqui é só desenho.
 */
internal class Glide(val view: View, private val still: Boolean) {
    class Owner { var at: LayoutCoordinates? = null; var focused = false }

    private var owner: Owner? = null
    private var to = Rect.Zero
    private val spring = GlideSpring()
    private var radius = 0f
    private var width = 0f
    private var color = Color.White
    private var alpha = 0f
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** muda a cada quadro desenhado */
    private var frame by mutableLongStateOf(0L)

    fun aim(o: Owner, scale: Float, radius: Float, width: Float, color: Color) {
        val box = o.at?.takeIf { it.isAttached }?.boundsInRoot() ?: return
        // fora da tela (ainda rolando até ele): espera aparecer
        if (box.width <= 0f || box.height <= 0f) return
        val dx = box.width * (scale - 1) / 2 + width / 2; val dy = box.height * (scale - 1) / 2 + width / 2
        to = Rect(box.left - dx, box.top - dy, box.right + dx, box.bottom + dy)
        this.radius = radius * scale; this.width = width; this.color = color
        // vindo de um lugar sem contorno, ele já nasce no item
        if (still || owner == null && alpha < .05f) spring.jump(to)
        owner = o
        wake.trySend(Unit)
    }

    fun leave(o: Owner) { if (owner === o) { owner = null; wake.trySend(Unit) } }

    /** O item saiu da tela com o foco: o contorno some junto, sem ficar por cima da próxima. */
    fun drop(o: Owner) { if (owner === o) { owner = null; alpha = 0f; frame++ } }

    /** Onde está o item em foco, para a capa sair dele. */
    val focused: Rect? get() = to.takeIf { owner != null }

    suspend fun run() {
        for (x in wake) {
            var last = 0L
            var moving = true
            while (moving) withFrameNanos { now ->
                val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceAtMost(.05f)
                last = now
                val want = if (owner != null) 1f else 0f
                alpha = if (still) want else alpha + (want - alpha).coerceIn(-dt * 9, dt * 14)
                val rest = spring.step(to, dt)
                frame = now
                moving = !rest || alpha != want
            }
        }
    }

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope) = with(scope) {
        if (frame < 0 || alpha <= 0f) return@with
        val r = spring.now
        drawRoundRect(color.copy(alpha = alpha), r.topLeft, r.size, CornerRadius(radius + width / 2), Stroke(width))
    }

    // ------------------------------------------------------------------ voos

    internal class Cover(val url: String, val from: Rect, val size: Size)
    var cover by mutableStateOf<Cover?>(null)
    internal class Pilot(val profile: Profile, val from: Rect)
    var pilot by mutableStateOf<Pilot?>(null)
    /** o avatar do canto, na tela que abriu */
    var corner by mutableStateOf<Rect?>(null)

    fun open(item: Item) {
        val from = focused ?: return
        val url = item.backdrop ?: item.poster ?: return
        if (!still && !panelEnabled) cover = Cover(url, from, from.size)
    }

    fun enter(p: Profile) {
        val from = focused ?: return
        corner = null
        if (!still) pilot = Pilot(p, from)
    }

    companion object { var current: Glide? = null }
}

/**
 * Retângulo puxado por uma mola até um alvo que pode mudar a qualquer quadro: a velocidade continua, então segurar a seta
 * não enfileira nada. O atraso nunca passa de um item.
 */
internal class GlideSpring {
    private val x = FloatArray(4)
    private val v = FloatArray(4)
    val now get() = Rect(x[0], x[1], x[0] + x[2], x[1] + x[3])

    fun jump(to: Rect) { val t = parts(to); for (i in 0..3) { x[i] = t[i]; v[i] = 0f } }
    private fun parts(r: Rect) = floatArrayOf(r.left, r.top, r.width, r.height)

    /** Avança {@code dt} segundos; true quando chegou. */
    fun step(to: Rect, dt: Float): Boolean {
        val t = parts(to)
        val damp = 2 * Motion.GLIDE_DAMPING * sqrt(Motion.GLIDE_STIFFNESS)
        val slices = (dt / .004f).toInt() + 1
        val h = dt / slices
        var rest = true
        for (i in 0..3) {
            repeat(slices) { v[i] += (Motion.GLIDE_STIFFNESS * (t[i] - x[i]) - damp * v[i]) * h; x[i] += v[i] * h }
            val far = (if (i % 2 == 0) t[2] else t[3]) * 1.2f
            if (i < 2) x[i] = x[i].coerceIn(t[i] - far, t[i] + far)
            if (abs(x[i] - t[i]) < .4f && abs(v[i]) < 4f) { x[i] = t[i]; v[i] = 0f } else rest = false
        }
        return rest
    }
}

private val LocalGlide = staticCompositionLocalOf<Glide?> { null }

/** Nas janelas por cima (diálogos) não há a camada: os itens desenham a própria borda. */
@Composable
private fun glideHere(): Glide? = LocalGlide.current?.takeIf { it.view === LocalView.current }

/** A borda de foco do item, ou nenhuma quando quem a desenha é o contorno que desliza. */
@Composable
internal fun glideBorder(own: Border): Border = if (glideHere() == null) own else Border.None

/** Item que o contorno do foco visita. {@code scale}: quanto ele cresce em foco. */
@Composable
internal fun Modifier.glide(radius: Dp, scale: Float = 1f, width: Dp = 3.dp, color: Color = androidx.tv.material3.MaterialTheme.colorScheme.primary): Modifier {
    val g = glideHere() ?: return this
    val o = remember { Glide.Owner() }
    val d = LocalDensity.current
    fun aim() = with(d) { g.aim(o, scale, radius.toPx(), width.toPx(), color) }
    DisposableEffect(g) { onDispose { g.drop(o) } }
    return onFocusChanged { o.focused = it.isFocused; if (it.isFocused) aim() else g.leave(o) }
        .onGloballyPositioned { o.at = it; if (o.focused) aim() }
}

/** O avatar do canto: é aqui que o perfil escolhido pousa. */
@Composable
internal fun Modifier.profileCorner(): Modifier {
    val g = glideHere() ?: return this
    return onGloballyPositioned { val b = it.boundsInRoot(); if (b.width > 0 && g.corner != b) g.corner = b }
        .graphicsLayer { alpha = if (g.pilot != null) 0f else 1f }
}

@Composable
internal fun GlideLayer(content: @Composable BoxScope.() -> Unit) {
    val view = LocalView.current
    val still = reducedMotion()
    val g = remember(view) { Glide(view, still) }
    DisposableEffect(g) { Glide.current = g; onDispose { if (Glide.current === g) Glide.current = null } }
    LaunchedEffect(g) { g.run() }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalGlide provides g) { content() }
        Box(Modifier.fillMaxSize().drawBehind { g.draw(this) })
        g.cover?.let { key(it) { CoverFlight(it) { if (g.cover === it) g.cover = null } } }
        g.pilot?.let { key(it) { PilotFlight(g, it) { if (g.pilot === it) g.pilot = null } } }
    }
}

/**
 * De 0 a 1 em {@code ms}, contando no máximo 40 ms por quadro: a tela que abre por baixo prende a TV por alguns quadros, e
 * pelo relógio o voo inteiro passaria sem aparecer.
 */
internal suspend fun paced(ms: Int, onFrame: (Float) -> Unit) {
    var last = 0L
    var t = 0f
    while (t < ms) withFrameNanos { now ->
        if (last != 0L) t += ((now - last) / 1e6f).coerceAtMost(40f)
        last = now
        onFrame(Motion.CURVE.transform((t / ms).coerceAtMost(1f)))
    }
}

private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

/** A capa cresce do cartão até a tela toda e se desfaz sobre a página que já abriu por baixo. */
@Composable
private fun CoverFlight(c: Glide.Cover, done: () -> Unit) {
    val ctx = LocalContext.current
    // o mesmo tamanho do cartão: já está na memória, aparece no primeiro quadro
    val near = rememberAsyncImagePainter(remember(c) { ImageRequest.Builder(ctx).data(c.url).size(c.size.width.toInt(), c.size.height.toInt()).build() })
    var f by remember { mutableFloatStateOf(0f) }
    var out by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(c) {
        paced(Motion.ENTER) { f = it }
        paced(Motion.SCREEN) { out = 1 - it }
        done()
    }
    val path = remember { Path() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = out }.drawBehind {
        val p = f
        val l = lerp(c.from.left, 0f, p); val t = lerp(c.from.top, 0f, p)
        val w = lerp(c.from.width, size.width, p); val h = lerp(c.from.height, size.height, p)
        val inside = near.intrinsicSize
        if (near.state.value !is AsyncImagePainter.State.Success || inside.width <= 0f) return@drawBehind
        val s = maxOf(w / inside.width, h / inside.height)
        path.rewind()
        path.addRoundRect(RoundRect(l, t, l + w, t + h, CornerRadius(12.dp.toPx() * (1 - p))))
        clipPath(path) {
            translate(l + (w - inside.width * s) / 2, t + (h - inside.height * s) / 2) { with(near) { draw(Size(inside.width * s, inside.height * s)) } }
        }
    })
}

/** O avatar escolhido voa de "Quem está assistindo?" até o canto da tela inicial. */
@Composable
private fun PilotFlight(g: Glide, p: Glide.Pilot, done: () -> Unit) {
    var f by remember { mutableFloatStateOf(0f) }
    var to by remember { mutableStateOf<Rect?>(null) }
    val d = LocalDensity.current
    LaunchedEffect(p) {
        // o canto só existe depois que a tela inicial é medida; se ela não tiver avatar, o voo não acontece
        var frames = 0
        while (g.corner == null && frames++ < 20) withFrameNanos { }
        val end = g.corner ?: run { done(); return@LaunchedEffect }
        to = end
        paced(Motion.FLY) { f = it }
        done()
    }
    val size = with(d) { p.from.width.toDp() }
    Box(Modifier.size(size).graphicsLayer {
        val end = to
        val k = f
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = if (end == null) p.from.left else lerp(p.from.left, end.left, k)
        // um arco leve
        translationY = if (end == null) p.from.top else lerp(p.from.top, end.top, k) - 26.dp.toPx() * 4 * k * (1 - k)
        val s = if (end == null) 1f else lerp(1f, end.width / p.from.width, k)
        scaleX = s; scaleY = s
    }) { AvatarView(p.profile, size) }
}
