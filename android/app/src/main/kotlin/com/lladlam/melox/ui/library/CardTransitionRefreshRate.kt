package com.lladlam.melox.ui.library

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Display
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import com.lladlam.melox.ui.MeloXUiMotionRuntime

// 同一窗口可能有多个歌单同时运动。最后一个退出时才恢复窗口原来的帧率偏好。
internal class TransitionRequests<K> {
    private class Request(val restore: () -> Unit, var count: Int = 1)
    private val requests = mutableMapOf<K, Request>()
    val active get() = requests.isNotEmpty()

    fun acquire(key: K, start: () -> () -> Unit) {
        val current = requests[key]
        if (current == null) requests[key] = Request(start()) else current.count++
    }

    fun release(key: K) {
        val current = requests[key] ?: return
        if (--current.count == 0) requests.remove(key)?.restore?.invoke()
    }
}

private val windows = TransitionRequests<Window>()

// 保留 59.94、119.88 等实际频率。只比较当前分辨率，避免打开歌单时切换分辨率。
internal fun playlistRefreshRate(current: Float, supported: Sequence<Float>): Float =
    (supported + current).filter { it.isFinite() && it > 0f }.maxOrNull() ?: 0f

private fun Display.playlistRate(): Float {
    val current = mode
    return playlistRefreshRate(
        current.refreshRate,
        supportedModes.asSequence()
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .map { it.refreshRate },
    )
}

@Composable
internal fun Modifier.playlistTransitionFrameRate(active: Boolean): Modifier {
    if (!active) return this
    val view = LocalView.current
    val display = view.display
    val rate = remember(display, LocalConfiguration.current) { display?.playlistRate() ?: 0f }
    val window = view.context.findActivity()?.window
    if (window != null) DisposableEffect(window, rate) {
        windows.acquire(window) { requestHighestRate(window, rate) }
        MeloXUiMotionRuntime.cardExpand = true
        onDispose {
            windows.release(window)
            MeloXUiMotionRuntime.cardExpand = windows.active
        }
    }
    // Compose 自己会汇总各动画图层的数值并写入宿主 View，直接写 View 会被下一帧覆盖。
    return if (rate > 0f) preferredFrameRate(rate) else preferredFrameRate(FrameRateCategory.High)
}

private fun requestHighestRate(window: Window, rate: Float): () -> Unit {
    if (rate <= 0f) return {}
    val previous = window.attributes.preferredRefreshRate
    val previousMode = window.attributes.preferredDisplayModeId
    if (previous == rate && previousMode == 0) return {}
    // 指定了模式 ID 时系统会忽略 preferredRefreshRate。动画结束后恢复原偏好。
    window.attributes = window.attributes.apply {
        preferredDisplayModeId = 0
        preferredRefreshRate = rate
    }
    return {
        val attributes = window.attributes
        if (attributes.preferredRefreshRate == rate && attributes.preferredDisplayModeId == 0) {
            attributes.preferredRefreshRate = previous
            attributes.preferredDisplayModeId = previousMode
            window.attributes = attributes
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.findActivity()
    else -> null
}
