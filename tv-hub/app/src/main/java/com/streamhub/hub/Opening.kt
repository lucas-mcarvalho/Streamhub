package com.streamhub.hub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.hypot

/** O OK apertado durante a abertura não escolhe um perfil, nem quando ela acaba com a tecla ainda apertada. */
internal class OkGuard {
    private var held = false
    fun swallows(open: Boolean, down: Boolean, repeat: Int): Boolean {
        if (open) { held = down; return true }
        if (!held) return false
        if (down && repeat == 0) { held = false; return false }
        if (!down) held = false
        return true
    }
}

private const val RING = 600f
/** o play pisca e firma enquanto o anel termina de fechar */
private const val PLAY = 300f
private const val BLINK = 200f
/** o anel começa a crescer aqui: tela livre em 1 s */
private const val GROW = 500f
private const val OPEN = 500f

/**
 * A abertura da TV: o anel da logo se fecha, o play pisca e o anel cresce até sair da tela, com os perfis dentro dele. A tela
 * de perfis é montada por baixo desde o primeiro quadro.
 */
@Composable
internal fun TvOpening(done: () -> Unit) {
    val still = reducedMotion()
    var t by remember { mutableFloatStateOf(0f) }
    var out by remember { mutableFloatStateOf(1f) }
    // TV lenta: sem o brilho, que é o que mais pinta
    var glow by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (still) { repeat(2) { withFrameNanos { } }; paced(Motion.STILL) { out = 1 - it }; done(); return@LaunchedEffect }
        var last = 0L; var late = 0
        while (t < GROW + OPEN) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else (now - last) / 1e6f
            last = now
            if (dt > 42 && ++late > 6) glow = false
            t += dt.coerceAtMost(50f)
        }
        done()
    }
    val hole = remember { Path() }
    val play = remember { Path() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = out }.drawBehind {
        val r0 = size.height * .23f
        val grow = ((t - GROW) / OPEN).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val r = r0 + (hypot(size.width, size.height) / 2 * 1.08f - r0) * grow
        // fora do anel, preto; dentro, a tela de perfis clareando
        hole.rewind(); hole.addOval(Rect(center, r))
        clipPath(hole, ClipOp.Difference) { drawRect(Color.Black) }
        val veil = 1 - ((t - GROW) / 160).coerceIn(0f, 1f)
        if (veil > 0f) drawCircle(Color.Black, r + 1, alpha = if (still) 1f else veil)
        val ring = if (still) 1f else Motion.CURVE.transform((t / RING).coerceIn(0f, 1f))
        neon(glow, 1f) { w, c, a -> drawArc(c, 90f, -360f * ring, false, center - Offset(r, r), Size(r * 2, r * 2), a, Stroke(w * r0 * (1 + grow), cap = StrokeCap.Round)) }
        // pisca duas vezes e firma
        val b = (t - PLAY) / BLINK
        val lit = when { still -> 1f; b < 0f -> 0f; b < .25f -> .8f; b < .45f -> .15f; b < .65f -> 1f; b < .8f -> .4f; else -> 1f } * veil
        if (lit > 0f) {
            play.rewind()
            play.moveTo(center.x - r0 * .29f, center.y - r0 * .37f); play.lineTo(center.x + r0 * .34f, center.y); play.lineTo(center.x - r0 * .29f, center.y + r0 * .37f); play.close()
            neon(glow, lit) { w, c, a -> drawPath(play, c, a, Stroke(w * r0, join = StrokeJoin.Round)) }
        }
    })
}

/** O brilho de neon: traços cada vez mais largos e fracos, sem desfoque. */
private inline fun DrawScope.neon(glow: Boolean, alpha: Float, stroke: DrawScope.(Float, Color, Float) -> Unit) {
    if (glow) { stroke(.30f, RED, .07f * alpha); stroke(.20f, RED, .10f * alpha); stroke(.12f, RED, .22f * alpha) }
    stroke(.065f, RED, alpha)
    stroke(.022f, HOT, alpha)
}

private val RED = Color(0xFFE0182B)
private val HOT = Color(0xFFFF6B74)
