package com.lladlam.melox.ui.player

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import com.lladlam.melox.MeloXAppVisibility
import com.lladlam.melox.core.network.originalArtwork
import com.lladlam.melox.ui.settings.MeloXSettingsRuntime

internal fun mixFocusPulse(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    val envelope = 4f * p * (1f - p)
    return envelope * envelope
}

// Keep the shared cover's shape, shadow and position. Only its contents breathe.
@Composable
internal fun mixFocusModifier(phase: Animatable<Float, AnimationVector1D>?, text: Boolean = false): Modifier {
    if (phase == null) return Modifier
    val blurs = remember(text) {
        if (Build.VERSION.SDK_INT >= 31) List(9) { i ->
            if (i == 0) null else {
                val px = i * if (text) .8f else 3.5f
                BlurEffect(px, px, TileMode.Clamp)
            }
        } else emptyList()
    }
    return Modifier.graphicsLayer {
        val pulse = mixFocusPulse(phase.value)
        if (!text) {
            scaleX = 1f + .055f * pulse
            scaleY = scaleX
        }
        renderEffect = blurs.getOrNull((pulse * 8f + .5f).toInt())
    }
}

@Composable
internal fun MixIncomingCover(url: String, side: Int, phase: Animatable<Float, AnimationVector1D>) {
    val context = LocalContext.current
    val request = remember(context, url, side) {
        ImageRequest.Builder(context).data(originalArtwork(url)).size(side, side).precision(Precision.INEXACT).build()
    }
    var ready by remember(url) { mutableStateOf(false) }
    LaunchedEffect(ready, phase) {
        if (ready) phase.animateTo(1f, tween(1500, easing = LinearEasing))
    }
    AsyncImage(
        model = request, contentDescription = null, contentScale = ContentScale.Crop,
        onSuccess = { ready = true },
        modifier = Modifier.fillMaxSize().graphicsLayer {
            compositingStrategy = if (phase.value < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }.drawWithCache {
            // A soft, off-centre wash, not a second moving rectangle. DstIn is
            // confined to the incoming image and cannot erase the outgoing art.
            val width = size.maxDimension
            onDrawWithContent {
                val p = phase.value
                if (p > 0f) {
                    drawContent()
                    if (p < 1f) {
                        val spread = .02f + 2.6f * p
                        val wash = Brush.radialGradient(
                            0f to Color.White, .4f to Color.White, 1f to Color.Transparent,
                            center = Offset(size.width * .38f, size.height * .43f), radius = width * spread,
                        )
                        drawRect(wash, alpha = (p * 1.45f).coerceAtMost(1f), blendMode = BlendMode.DstIn)
                    }
                }
            }
        },
    )
}
