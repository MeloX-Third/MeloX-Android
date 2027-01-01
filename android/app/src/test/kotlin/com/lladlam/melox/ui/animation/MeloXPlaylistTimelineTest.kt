package com.lladlam.melox.ui.animation

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeloXPlaylistTimelineTest {
    // 只组合动画，不创建 View 或启动 Activity。
    private class EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    @Test
    fun enteringEmbeddedPlaylistStartsClosedWhileRestoredPlaylistStartsOpen() = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val composition = Composition(EmptyApplier(), recomposer)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val spec = tween<Float>(200, easing = LinearEasing)
        lateinit var incoming: PlaylistLayers<String>
        lateinit var restored: PlaylistLayers<String>
        try {
            composition.setContent {
                incoming = rememberPlaylistLayers("P", "P", spec, initiallyOpen = false)
                restored = rememberPlaylistLayers("P", "P", spec)
            }
            assertEquals(0f, incoming.value, 0f)
            assertEquals(1f, restored.value, 0f)
            repeat(6) {
                Snapshot.sendApplyNotifications()
                runCurrent()
                clock.sendFrame(it * 16_666_667L)
                runCurrent()
            }
            assertTrue(incoming.value > 0f && incoming.value < 1f)
            assertEquals(1f, restored.value, 0f)
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }

    @Test
    fun closingAndOpeningRunTogetherAndReselectingReusesTheOriginalLayer() = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val composition = Composition(EmptyApplier(), recomposer)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        var target by mutableStateOf<String?>(null)
        lateinit var layers: PlaylistLayers<String>
        val spec = tween<Float>(200, easing = LinearEasing)
        var time = 0L
        fun frames(count: Int) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                runCurrent()
                time += 8_333_333L
                clock.sendFrame(time)
                runCurrent()
            }
        }
        try {
            composition.setContent { layers = rememberPlaylistLayers(target, target, spec) }
            frames(3)
            target = "A"
            frames(18)
            val a = requireNotNull(layers.active)
            assertTrue(a.motion.value in 0.4f..0.9f)
            target = null
            frames(4)
            val closing = a.motion.value
            target = "B"
            frames(5)
            val b = requireNotNull(layers.active)
            assertEquals(listOf("A", "B"), layers.entries.map { it.id })
            assertTrue(a.motion.value > 0f && a.motion.value < closing)
            assertTrue(b.motion.value > 0f && b.motion.value < a.motion.value)
            assertEquals(a.motion.value, layers.value, 0f)
            val before = a.motion.value
            target = "A"
            // 等目标提交后取反向起点。提交前的那一帧仍由 B 的入场动画推进。
            frames(1)
            assertSame(a, layers.active)
            assertEquals(listOf("B", "A"), layers.entries.map { it.id })
            val startA = a.motion.value
            val startB = b.motion.value
            assertTrue(startA > 0f && startA <= before)
            frames(5)
            assertTrue(a.motion.value > startA)
            assertTrue(b.motion.value < startB)
            frames(30)
            assertEquals(listOf(a), layers.entries)
            assertEquals(1f, a.motion.value, 0f)
            repeat(3) {
                target = null
                frames(5)
                target = "A"
                frames(1)
                val position = a.motion.value
                frames(7)
                assertSame(a, layers.active)
                assertTrue(a.motion.value > position)
            }
            target = null
            frames(32)
            assertTrue(layers.entries.isEmpty())
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }

    @Test
    fun sharedTransitionRewindsAndKeepsTheCorrectPlaylistDuringReentry() = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val composition = Composition(EmptyApplier(), recomposer)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        var target by mutableStateOf<String?>(null)
        val progress = mutableFloatStateOf(0f)
        lateinit var timeline: Transition<String?>
        lateinit var rendered: State<Float>
        var time = 0L
        fun checkFrame(value: Float) {
            progress.floatValue = value
            repeat(3) {
                Snapshot.sendApplyNotifications()
                runCurrent()
                time += 16_000_000L
                clock.sendFrame(time)
                runCurrent()
            }
            assertEquals(value, rendered.value, 0.001f)
        }

        try {
            composition.setContent {
                timeline = rememberPlaylistTimeline(target, progress)
                rendered = timeline.animateFloat(
                    transitionSpec = { tween(100, easing = LinearEasing) },
                ) { if (it != null) 1f else 0f }
            }
            checkFrame(0f)
            target = "A"
            checkFrame(0.4f)
            checkFrame(0.2f)
            target = null
            checkFrame(0.1f)
            checkFrame(0f)
            assertEquals(null, timeline.currentState)
            target = "A"
            checkFrame(0.5f)
            checkFrame(1f)
            assertEquals("A", timeline.currentState)
            checkFrame(0.6f)
            checkFrame(1f)
            assertEquals("A", timeline.currentState)
            target = null
            checkFrame(0.45f)
            target = "B"
            checkFrame(0.55f)
            assertEquals("B", timeline.targetState)
            checkFrame(1f)
            assertEquals("B", timeline.currentState)
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }
}
