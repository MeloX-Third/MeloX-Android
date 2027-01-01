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
import androidx.compose.ui.graphics.drawscope.Stroke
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

internal class MixLight(val amount: State<Float>, val phase: State<Float>, val halo: Float) {
    val visible = derivedStateOf { amount.value > 0f }
    val showQuality = derivedStateOf { amount.value < .5f }
}

@Composable
internal fun rememberMixLight(mixing: Boolean, playing: Boolean): MixLight {
    val reduced = MeloXSettingsRuntime.reduceMotion
    val amount = animateFloatAsState(if (mixing) 1f else 0f,
        tween(if (reduced) 180 else if (mixing) 520 else 620), label = "mix-morph")
    val phase = remember { mutableFloatStateOf(0f) }
    val halo = lyricHaloGain(.55f, 1f, MeloXSettingsRuntime.lyricGlowStrength)
    val light = remember(amount, halo) { MixLight(amount, phase, halo) }
    val visible = light.visible.value
    LaunchedEffect(visible, playing, reduced, MeloXAppVisibility.isForeground) {
        if (!visible || reduced) {
            phase.floatValue = if (reduced) .5f else 0f
        } else if (playing && MeloXAppVisibility.isForeground) {
            var previous = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                phase.floatValue = (phase.floatValue + (now - previous) / 1_650_000_000f) % 1f
                previous = now
            }
        }
    }
    return light
}

// Periodic soft crest. At a full morph there is no played/unplayed boundary.
internal fun mixLightLevel(x: Float, phase: Float, amount: Float, played: Boolean): Float {
    val distance = abs(x * .78f + .11f - phase)
    val t = (1f - minOf(distance, 1f - distance) / .47f).coerceIn(0f, 1f)
    val beam = sweepAlpha(t * t * (3f - 2f * t), .65f)
    return (if (played) .968f else .2f) * (1f - amount) + beam * amount
}

private fun lightBrush(phase: Float, amount: Float, progress: Float, width: Float): Brush {
    val stops = ArrayList<Pair<Float, Color>>(36)
    fun stop(x: Float, played: Boolean) {
        stops.add(x to Color.White.copy(alpha = mixLightLevel(x, phase, amount, played)))
    }
    for (i in 0..32) {
        val x = i / 32f
        if (amount < 1f && progress > 0f && progress < 1f && x >= progress && x - 1f / 32 < progress) {
            stop(progress, true)
            stop(progress, false)
        }
        if (x != progress || amount == 1f || progress == 0f || progress == 1f) {
            stop(x, x < progress || progress == 1f)
        }
    }
    return Brush.horizontalGradient(*stops.toTypedArray(), endX = width)
}

internal fun Modifier.mixLightTrack(light: MixLight, progress: Float) = drawWithCache {
    val corner = CornerRadius(size.height / 2f)
    val outline = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size), corner))
    }
    val widths = listOf(12.dp, 8.dp, 5.dp, 3.dp, 1.5.dp).map { Stroke(it.toPx()) }
    onDrawBehind {
        val amount = light.amount.value
        if (amount <= 0f) {
            drawRoundRect(Color.White.copy(alpha = .2f), cornerRadius = corner)
            withTransform({ clipPath(outline) }) {
                drawRect(Color.White.copy(alpha = .96f), size = Size(size.width * progress, size.height))
            }
        } else {
            val phase = light.phase.value
            val beam = lightBrush(phase, amount, progress, size.width)
            // Do not clip to the slider capsule: only the halo lives outside it.
            withTransform({ clipPath(outline, ClipOp.Difference) }) {
                for (stroke in widths) drawPath(outline, beam, alpha = light.halo * amount / widths.size, style = stroke)
            }
            drawRoundRect(beam, cornerRadius = corner)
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
                drawRect(lightBrush(light.phase.value, 1f, 0f, size.width), blendMode = BlendMode.DstIn)
            }
        }.padding(horizontal = 5.dp, vertical = 4.dp),
    )
}
