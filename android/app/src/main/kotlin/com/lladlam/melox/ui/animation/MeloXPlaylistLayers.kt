package com.lladlam.melox.ui.animation

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import com.lladlam.melox.ui.library.playlistTransitionFrameRate
import kotlinx.coroutines.flow.first

internal class PlaylistLayer<T : Any>(
    val id: Any,
    val page: T,
    val motion: MeloXPlaylistMotion,
) {
    var fallback by mutableStateOf(false)
    // 封面隐藏集合只在离开或回到原位时更新，避免每个显示帧都构造一个 Set。
    val away by derivedStateOf(structuralEqualityPolicy()) { motion.value > 0f }
}

internal class PlaylistLayers<T : Any>(
    val entries: List<PlaylistLayer<T>>,
    val active: PlaylistLayer<T>?,
) : State<Float> {
    // 两个窗口交接时，背景跟随离原位最远的那个。只在图层阶段读取。
    override val value: Float
        get() {
            var progress = 0f
            for (i in entries.indices) progress = maxOf(progress, entries[i].motion.value)
            return progress
        }
}

private fun <T : Any> List<PlaylistLayer<T>>.selectLayer(
    id: Any?,
    create: () -> PlaylistLayer<T>,
): PlaylistLayers<T> {
    if (id == null) return PlaylistLayers(this, null)
    val active = firstOrNull { it.id == id } ?: create()
    val ordered = if (lastOrNull() === active) this else filterNot { it === active } + active
    return PlaylistLayers(ordered, active)
}

/** 每个歌单拥有自己的进度、来源和退场任务。重选同一歌单时将原窗口移回最上层。 */
@Composable
internal fun <T : Any> rememberPlaylistLayers(
    target: T?,
    id: Any? = target,
    spec: FiniteAnimationSpec<Float> = PlaylistSpring,
    initiallyOpen: Boolean = target != null,
): PlaylistLayers<T> {
    val scope = rememberCoroutineScope()
    var retained by remember { mutableStateOf<List<PlaylistLayer<T>>?>(null) }
    val layers = remember(retained, id) {
        retained.orEmpty().selectLayer(id) {
            PlaylistLayer(requireNotNull(id), requireNotNull(target), MeloXPlaylistMotion(scope, retained == null && initiallyOpen))
        }
    }
    // 仅保留已经提交的组合，首帧就挂载新窗口，避免等下一帧才开始响应返回。
    SideEffect { retained = layers.entries }
    for (layer in layers.entries) key(layer.id) {
        val open = layer === layers.active
        val motion = layer.motion
        PlaylistMotionEffect(motion, open, spec)
        if (!open) LaunchedEffect(layer) {
            snapshotFlow { motion.value }.first { it == 0f }
            retained = retained.orEmpty() - layer
        }
    }
    return layers
}

/**
 * 退场时让列表先命中触摸。真实内容放在列表下方，前景只重放它的绘制指令，
 * 没有可点击节点。保留原组合和实时图层，反向时不用截屏、重载或重建滚动位置。
 */
@Composable
internal fun PlaylistLayerSurface(
    motion: MeloXPlaylistMotion,
    active: Boolean,
    modifier: Modifier = Modifier,
    source: PlaylistArtworkSource? = null,
    content: @Composable () -> Unit,
) {
    val moving by remember(motion, active) {
        derivedStateOf { if (active) motion.value < 1f else motion.value > 0f }
    }
    val foreground = modifier.playlistTransitionFrameRate(moving)
    val outgoing = if (active) null else rememberGraphicsLayer()
    val surface = if (outgoing == null) foreground else Modifier
        .zIndex(-1f)
        .clearAndSetSemantics {}
        .pointerInput(Unit) {
            // 列表空白处的触摸也不能误点到正在离开的详情。
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
        .drawWithContent {
            outgoing.record { this@drawWithContent.drawContent() }
        }
    Box(surface.fillMaxSize()) { content() }
    if (outgoing != null) {
        Spacer(foreground.fillMaxSize().drawBehind {
            // 源卡被滑出列表并回收，或已落回卡位时，不再重放旧坐标处的封面。
            if (moving && source?.anchor?.attached != false) drawLayer(outgoing)
        })
    }
}
