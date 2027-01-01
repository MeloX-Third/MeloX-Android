package com.lladlam.melox.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.MeloXAppVisibility
import com.lladlam.melox.R
import com.lladlam.melox.ui.settings.MeloXSettingsRuntime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI

internal class MixLight(val amount: State<Float>, val phase: State<Float>, val halo: Float) {
    val visible = derivedStateOf { amount.value > 0f }
    val showQuality = derivedStateOf { amount.value < .5f }
}

@Composable
internal fun rememberMixLight(mixing: Boolean, playing: Boolean): MixLight {
    val reduced = MeloXSettingsRuntime.reduceMotion
    val sweeping = mixing && playing
    val amount = animateFloatAsState(if (sweeping) 1f else 0f,
        tween(if (reduced) 180 else if (sweeping) 560 else 460), label = "mix-morph")
    val phase = remember { mutableFloatStateOf(0f) }
    val halo = lyricHaloGain(.55f, 1f, MeloXSettingsRuntime.lyricGlowStrength)
    val light = remember(amount, halo) { MixLight(amount, phase, halo) }
    val visible = light.visible.value
    LaunchedEffect(visible, sweeping, reduced, MeloXAppVisibility.isForeground) {
        if (!visible || reduced) {
            phase.floatValue = if (reduced) .25f else 0f
        } else if (sweeping && MeloXAppVisibility.isForeground) {
            var previous = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                phase.floatValue = (phase.floatValue + (now - previous) / 2_800_000_000f) % 1f
                previous = now
            }
        }
    }
    return light
}

internal data class MixSegment(val left: Float, val right: Float) {
    val length get() = right - left
}

// A single segment, anchored to the actual playhead at rest. Stop advancing the
// phase on interruption so the capsule returns from its last visible position.
internal fun mixSegment(progress: Float, phase: Float, amount: Float): MixSegment {
    val m = amount.coerceIn(0f, 1f)
    val start = .34f * (1f - cos(2.0 * PI * phase).toFloat())
    val left = start * m
    return MixSegment(left, left + .32f * m + progress.coerceIn(0f, 1f) * (1f - m))
}

internal fun mixCrest(distance: Float): Float {
    val t = (1f - abs(distance)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lightBrush(amount: Float, width: Float): Brush {
    val stops = Array(17) { i ->
        val x = i / 16f
        val gain = sweepAlpha(mixCrest(2f * x - 1f), .65f)
        x to Color.White.copy(alpha = .96f * (1f - amount) + gain * amount)
    }
    return Brush.horizontalGradient(*stops, endX = width)
}

internal fun Modifier.mixLightTrack(light: MixLight, progress: State<Float>) = drawWithCache {
    val corner = CornerRadius(size.height / 2f)
    val outline = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size), corner))
    }
    val beam = lightBrush(1f, size.width * .32f)
    val haloWidth = 7.dp.toPx()
    onDrawBehind {
        drawRoundRect(Color.White.copy(alpha = .2f), cornerRadius = corner)
        val amount = light.amount.value
        val segment = mixSegment(progress.value, light.phase.value, amount)
        val width = size.width * segment.length
        if (width <= 0f) return@onDrawBehind
        val x = size.width * segment.left
        if (amount > 0f && light.halo > 0f) {
            // Keep the halo local even while the real progress is nearly full.
            val haloLength = minOf(width, size.width * .32f)
            val center = x + width / 2f
            withTransform({ clipPath(outline, ClipOp.Difference) }) {
                translate(left = center - size.width * .16f) {
                    for (i in 1..10) {
                        val pad = haloWidth * i / 10f
                        drawRoundRect(beam, topLeft = Offset(size.width * .16f - haloLength / 2f - pad, -pad),
                            size = Size(haloLength + 2f * pad, size.height + 2f * pad),
                            cornerRadius = CornerRadius(corner.x + pad), alpha = light.halo * amount * (11 - i) / 55f)
                    }
                }
            }
        }
        withTransform({ clipPath(outline) }) {
            translate(left = x) {
                if (amount == 0f) drawRect(Color.White.copy(alpha = .96f), size = Size(width, size.height))
                else drawRoundRect(if (amount == 1f) beam else lightBrush(amount, width),
                    size = Size(width, size.height), cornerRadius = CornerRadius(corner.x * amount))
            }
        }
    }
}

@Composable
internal fun MixLightLabel(light: MixLight, modifier: Modifier) {
    Text(
        text = stringResource(R.string.player_mixing), fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1, color = Color.White,
        style = TextStyle(shadow = Shadow(Color.White.copy(alpha = light.halo), Offset.Zero,
            with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.toPx() })),
        modifier = modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            alpha = ((light.amount.value - .35f) / .65f).coerceIn(0f, 1f)
        }.drawWithCache {
            onDrawWithContent {
                drawContent()
                val center = mixSegment(0f, light.phase.value, 1f).left + .16f
                val mask = Brush.horizontalGradient(
                    colors = listOf(Color.White.copy(alpha = .25f), Color.White, Color.White.copy(alpha = .25f)),
                    startX = (center - .46f) * size.width, endX = (center + .46f) * size.width,
                )
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }.padding(horizontal = 5.dp, vertical = 4.dp),
    )
}
