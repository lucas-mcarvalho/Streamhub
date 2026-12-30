package com.streamhub.hub

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// O movimento é só da camada visual. O controle continua no mesmo item durante a transição.
@Composable
fun Modifier.arrive(key: Any?, distance: Dp = 10.dp): Modifier {
    val still = reducedMotion()
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, Motion.of(if (still) Motion.STILL else Motion.SCREEN)) }
    return graphicsLayer {
        if (!still) translationY = (1f - progress.value) * distance.toPx()
        alpha = .55f + .45f * progress.value
    }
}
