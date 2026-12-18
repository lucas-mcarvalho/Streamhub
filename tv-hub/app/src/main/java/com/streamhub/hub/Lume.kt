package com.streamhub.hub

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// O movimento é só da camada visual. O controle continua no mesmo item durante a transição.
@Composable
fun Modifier.arrive(key: Any?, distance: Dp = 10.dp): Modifier {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(220)) }
    return graphicsLayer {
        translationY = (1f - progress.value) * distance.toPx()
        alpha = .55f + .45f * progress.value
    }
}

enum class Pose { WAVE, POINT, POPCORN, CLAP }

@Composable
fun Lume(pose: Pose, size: Dp) {
    val assets = LocalContext.current.assets
    val sheet by produceState<ImageBitmap?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            assets.open("lume/poses.webp").use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
            }
        }
    }
    Canvas(Modifier.size(size).arrive(pose, 16.dp)) {
        val image = sheet ?: return@Canvas
        val cell = image.width / 2
        val edge = this.size.minDimension.toInt()
        drawImage(image, srcOffset = IntOffset(pose.ordinal % 2 * cell, pose.ordinal / 2 * cell),
            srcSize = IntSize(cell, cell), dstSize = IntSize(edge, edge))
    }
}
