package com.lladlam.melox.ui.animation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.lladlam.melox.ui.meloXPageSlideGeometry

// seekTo 已由弹簧逐帧推进。位移、透明度和共享封面只做线性映射，避免再加一次缓动。
// 这些 tween 的时长只用于统一子动画时间轴，实际落位时间由弹簧决定。
private val PlaylistSlideSpec = tween<IntOffset>(MeloXMotion.PageTransitionMillis, easing = LinearEasing)
internal val PlaylistFadeSpec = tween<Float>(MeloXMotion.PageTransitionMillis, easing = LinearEasing)

@OptIn(ExperimentalSharedTransitionApi::class)
internal val PlaylistBoundsTransform = BoundsTransform { _, _ ->
    tween(MeloXMotion.PageTransitionMillis, easing = LinearEasing)
}

/**
 * 保留已有的推入、淡入和 sharedElement 动画。手势控制整条时间轴，
 * 避免一边继续推入，一边在外层叠加反向位移。null 表示歌单下方的页面。
 */
@Composable
internal fun <T : Any> MeloXPlaylistContent(
    target: T?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    hasBasePage: Boolean = false,
    contentKey: (T?) -> Any? = { it },
    transitionSpec: AnimatedContentTransitionScope<T?>.() -> ContentTransform = {
        if (targetState != null) {
            (slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, PlaylistSlideSpec)
                togetherWith ExitTransition.None).using(null)
        } else {
            (EnterTransition.None togetherWith
                slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, PlaylistSlideSpec)).using(null)
        }
    },
    content: @Composable AnimatedVisibilityScope.(T?) -> Unit,
) {
    val layers = rememberPlaylistLayers(target, target?.let(contentKey))
    if (hasBasePage) {
        // 资料库只有一份列表及共享封面，不随着每个退场的详情复制列表。
        val current by rememberUpdatedState(layers)
        val background = remember { derivedStateOf { current.value } }
        rememberPlaylistTimeline(target, background).AnimatedContent(
            modifier = modifier.fillMaxSize(),
            transitionSpec = transitionSpec,
            contentKey = contentKey,
        ) { page -> if (page == null) content(null) }
    }
    for (layer in layers.entries) key(layer.id) {
        val active = layer === layers.active
        val page = layer.page.takeIf { active }
        val transition = rememberPlaylistTimeline(page, layer.motion)
        PlaylistBackScope(layer.motion, onBack, enabled = backEnabled && active) {
            PlaylistLayerSurface(layer.motion, active, modifier) {
                transition.AnimatedContent(
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = transitionSpec,
                    contentKey = contentKey,
                ) { detail -> if (detail != null) content(detail) }
            }
        }
    }
}

@Composable
internal fun <T : Any> rememberPlaylistTimeline(target: T?, motion: State<Float>): Transition<T?> {
    val timeline = remember { SeekableTransitionState(target.takeIf { motion.value == 1f }) }
    val transition = rememberTransition(timeline, label = "playlist")
    LaunchedEffect(target, motion) {
        // 列表背景共用一条时间轴，切换目标时清掉旧目标。详情各有自己的时间轴。
        val previous = timeline.currentState ?: timeline.targetState
        if (target != null && previous != null && target != previous) timeline.snapTo(null)
        snapshotFlow { motion.value }.collect { progress ->
            when {
                target == null && progress == 0f -> timeline.snapTo(null)
                target != null && progress == 1f -> timeline.snapTo(target)
                // 打开途中返回或取消时，沿原来的同一段转场倒放，不能重建起点。
                timeline.currentState == null -> timeline.seekTo(progress, target ?: timeline.targetState)
                else -> timeline.seekTo(1f - progress, null)
            }
        }
    }
    return transition
}

/** 没有共享封面的入口也保留退场内容，收回途中重新打开可直接反向。 */
@Composable
internal fun <T : Any> MeloXPlaylistSlidePage(
    target: T?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    pageId: Any? = target,
    layers: PlaylistLayers<T> = rememberPlaylistLayers(target, pageId),
    content: @Composable (T) -> Unit,
) {
    for (layer in layers.entries) key(layer.id) {
        val active = layer === layers.active
        // 每日推荐的加载结果可能在入场后才到达，退出时保留最后一次可见内容。
        var lastPage by remember { mutableStateOf(layer.page) }
        val page = target?.takeIf { active } ?: lastPage
        SideEffect { lastPage = page }
        PlaylistBackScope(layer.motion, onBack, enabled = backEnabled && active) {
            PlaylistLayerSurface(layer.motion, active, modifier) {
                Box(
                    Modifier.fillMaxSize().meloXPageSlideGeometry(
                        progress = { 1f - layer.motion.value },
                        settled = true,
                    ),
                ) {
                    content(page)
                }
            }
        }
    }
}
