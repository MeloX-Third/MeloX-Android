package com.lladlam.melox.ui.animation

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFloatAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.lladlam.melox.ui.player.sheet.PlayerSheetMorphSpring
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.sqrt

// Compose 的 FloatSpringSpec 按整毫秒取样，高刷下相邻帧会交替走 8/9 ms 或 6/7 ms。
// 使用播放器的临界阻尼解直接计算帧时间对应的位置和速度，落定时间仍交给原弹簧。
private class PlaylistFrameSpring(spring: FloatSpringSpec) :
    FloatAnimationSpec by spring, FiniteAnimationSpec<Float> {
    private val omega = sqrt(spring.stiffness.toDouble())

    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<Float, V>) =
        VectorizedFloatAnimationSpec<V>(this)

    override fun getValueFromNanos(
        playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float,
    ): Float {
        val t = playTimeNanos / 1_000_000_000.0
        val delta = initialValue.toDouble() - targetValue
        val slope = initialVelocity + omega * delta
        return (targetValue + (delta + slope * t) * exp(-omega * t)).toFloat()
    }

    override fun getVelocityFromNanos(
        playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float,
    ): Float {
        val t = playTimeNanos / 1_000_000_000.0
        val slope = initialVelocity + omega * (initialValue.toDouble() - targetValue)
        return ((initialVelocity - omega * slope * t) * exp(-omega * t)).toFloat()
    }
}

internal val PlaylistSpring: FiniteAnimationSpec<Float> = PlayerSheetMorphSpring.run {
    if (dampingRatio == Spring.DampingRatioNoBouncy) {
        PlaylistFrameSpring(FloatSpringSpec(dampingRatio, stiffness, requireNotNull(visibilityThreshold)))
    } else this
}

/** 打开、跟手、收回只写同一个进度。所有操作都在 UI 线程，手势开始即撤掉下一帧的补间。 */
@Stable
internal class MeloXPlaylistMotion(
    private val scope: CoroutineScope,
    initiallyOpen: Boolean,
) : State<Float> {
    private var position by mutableFloatStateOf(if (initiallyOpen) 1f else 0f)
    override val value: Float get() = position.coerceIn(0f, 1f)

    private val driver = Animatable(position)
    private var animation: Job? = null
    private var generation = 0
    private var openingSpec: FiniteAnimationSpec<Float>? = null

    fun stop() {
        generation++
        animation?.cancel()
        animation = null
        openingSpec = null
    }

    fun moveTo(open: Boolean, spec: FiniteAnimationSpec<Float> = PlaylistSpring) {
        // 和播放器 settle 一样，只保留指向新目标的速度，反向点击不能先沿旧方向滑一段。
        val inherited = if (animation?.isActive == true) driver.velocity else 0f
        val velocity = if (open) inherited.coerceAtLeast(0f) else inherited.coerceAtMost(0f)
        stop()
        if (open) openingSpec = spec
        val start = value
        val end = if (open) 1f else 0f
        if (start == end || !scope.isActive) {
            position = end
            return
        }
        animation = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            driver.snapTo(start)
            driver.animateTo(end, spec, initialVelocity = velocity) {
                position = value.coerceIn(0f, 1f)
            }
            // 只在正常收敛时落位。被手势打断的协程不能覆盖手指刚接管的进度。
            position = end
        }
    }

    suspend fun back(events: Flow<Float>, onBack: () -> Unit) {
        val resumeSpec = openingSpec
        if (resumeSpec == null) {
            // 退场中再次返回，只消费本次手势，不能把下层页面也弹出。
            events.collect {}
            return
        }
        animation?.cancel()
        val session = ++generation
        val start = value
        try {
            events.collect { progress ->
                if (session == generation && progress.isFinite()) {
                    // 锚在按下那一帧。直接用 1 - progress 会先跳到全屏。
                    position = start * (1f - progress.coerceIn(0f, 1f))
                }
            }
        } catch (cancelled: CancellationException) {
            // 系统会取消手势协程，恢复动画必须运行在页面自己的作用域。
            if (session == generation) moveTo(true, resumeSpec)
            throw cancelled
        }
        if (session == generation) {
            openingSpec = null
            onBack()
        }
    }
}

@Composable
internal fun PlaylistMotionEffect(
    motion: MeloXPlaylistMotion,
    open: Boolean,
    spec: FiniteAnimationSpec<Float>,
) {
    DisposableEffect(motion, open) {
        motion.moveTo(open, spec)
        onDispose { motion.stop() }
    }
}

internal val LocalPlaylistBackHandled = staticCompositionLocalOf { false }

/** 在详情内容之前注册，页内菜单和弹窗仍有更高的返回优先级。 */
@Composable
internal fun PlaylistBackScope(
    motion: MeloXPlaylistMotion,
    onBack: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val currentBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled = enabled) { events ->
        motion.back(events.map { it.progress }) { currentBack() }
    }
    CompositionLocalProvider(LocalPlaylistBackHandled provides true, content = content)
}
