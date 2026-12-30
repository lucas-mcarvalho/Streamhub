package com.streamhub.hub

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.streamhub.anime.Motion as Common

/** O movimento das telas da TV: os mesmos tempos e molas de shared/motion.ts. O player usa os de android-anime/.../Motion.kt. */
internal object Motion {
    const val STILL = 120
    const val SCREEN = 240
    /** o perfil que voa para o canto */
    const val FLY = 360
    /** a capa que abre na tela toda */
    const val ENTER = 520
    /** a arte de fundo, depois que o foco para */
    const val TINT = 450
    /** quanto o foco precisa ficar parado para o fundo trocar */
    const val REST = 220L
    /** foco que desliza: amortecimento e rigidez, como em spring() */
    const val GLIDE_DAMPING = .85f
    const val GLIDE_STIFFNESS = 260f

    val CURVE = CubicBezierEasing(.2f, .78f, .18f, 1f)
    fun <T> of(ms: Int): FiniteAnimationSpec<T> = tween(ms, easing = CURVE)
}

/** Animações desligadas na TV: nada sai do lugar, só um fade curto. */
@Composable
internal fun reducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember { Common.reduced(ctx) }
}
