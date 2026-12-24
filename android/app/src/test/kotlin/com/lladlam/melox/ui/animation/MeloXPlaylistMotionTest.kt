package com.lladlam.melox.ui.animation

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeloXPlaylistMotionTest {
    private class Scene(val test: TestScope) {
        val clock = BroadcastFrameClock()
        val motion = MeloXPlaylistMotion(CoroutineScope(test.coroutineContext + clock), false)
        val spec = tween<Float>(durationMillis = 100, easing = LinearEasing)
        var exits = 0
        var time = 0L

        fun frame(millis: Int) {
            test.runCurrent()
            time += millis * 1_000_000L
            clock.sendFrame(time)
            test.runCurrent()
        }

        fun open() {
            motion.moveTo(true, spec)
            frame(0)
        }

        fun close() {
            exits++
            motion.moveTo(false, spec)
        }
    }

    @Test
    fun cardGeometryAdvancesAtDisplayCadenceAbove120HzInBothDirections() = runTest {
        val scene = Scene(this)
        with(scene) {
            for (opening in listOf(true, false)) {
                motion.moveTo(opening)
                frame(0)
                var previous = motion.value
                repeat(35) {
                    time += 6_944_444L // 144 Hz
                    clock.sendFrame(time)
                    test.runCurrent()
                    val current = motion.value
                    assertTrue(if (opening) current > previous else current < previous)
                    previous = current
                }
                frame(550)
                assertEquals(if (opening) 1f else 0f, motion.value, 0f)
            }
        }
    }

    @Test
    fun backTakesOverBeforeFirstProgressAndClosesFromTheLastGestureFrame() = runTest {
        val scene = Scene(this)
        with(scene) {
            open()
            frame(40)
            val events = Channel<Float>(Channel.UNLIMITED)
            val gesture = launch { motion.back(events.receiveAsFlow(), ::close) }
            frame(120)
            assertEquals(0.4f, motion.value, 0.001f)
            events.send(0.5f)
            frame(10)
            assertEquals(0.2f, motion.value, 0.001f)
            events.close()
            gesture.join()
            assertEquals(0.2f, motion.value, 0.001f)
            frame(0)
            frame(50)
            assertEquals(0.1f, motion.value, 0.001f)
            motion.back(emptyFlow(), ::close)
            assertEquals(1, exits)
            frame(60)
            assertEquals(0f, motion.value, 0f)
        }
    }

    @Test
    fun cancellationAtZeroResumesOpeningAndCanImmediatelyBeInterruptedAgain() = runTest {
        val scene = Scene(this)
        with(scene) {
            open()
            frame(70)
            repeat(4) {
                val events = Channel<Float>(Channel.UNLIMITED)
                val gesture = launch { motion.back(events.receiveAsFlow(), ::close) }
                events.send(1f)
                frame(10)
                assertEquals(0f, motion.value, 0f)
                gesture.cancelAndJoin()
                frame(0)
                frame(30)
                assertEquals(0.3f, motion.value, 0.001f)
            }
            assertEquals(0, exits)
            motion.back(flowOf(0.5f), ::close)
            assertEquals(0.15f, motion.value, 0.001f)
            frame(0)
            frame(100)
            assertEquals(0f, motion.value, 0f)
        }
    }

    @Test
    fun repeatedKeyBackAndReopenDoNotFinishOldAnimations() = runTest {
        val scene = Scene(this)
        with(scene) {
            repeat(6) {
                open()
                frame(35)
                val before = motion.value
                motion.back(emptyFlow(), ::close)
                frame(0)
                frame(40)
                assertTrue(motion.value in 0f..before && motion.value < before)
                val closing = motion.value
                open()
                assertEquals(closing, motion.value, 0f)
                frame(20)
                assertTrue(motion.value > closing)
            }
            frame(120)
            assertEquals(1f, motion.value, 0f)
            assertEquals(6, exits)
        }
    }

    @Test
    fun immediateReturnBeforeFirstFrameNeverFlashesOpen() = runTest {
        val scene = Scene(this)
        with(scene) {
            repeat(3) {
                motion.moveTo(true)
                motion.back(emptyFlow(), ::close)
                frame(16)
                frame(400)
                assertEquals(0f, motion.value, 0f)
            }
            assertEquals(3, exits)
        }
    }

    @Test
    fun playerSpringReversesAtEachGesturePositionWithoutOldMomentum() = runTest {
        val scene = Scene(this)
        with(scene) {
            for (elapsed in listOf(70, 240, 440)) {
                motion.moveTo(true)
                frame(0)
                frame(elapsed)
                val opening = motion.value
                assertTrue(opening > 0f && opening < 1f)
                motion.back(flowOf(0.5f, 0.25f)) { motion.moveTo(false) }
                val released = opening * 0.75f
                assertEquals(released, motion.value, 0.001f)
                frame(0)
                frame(32)
                assertTrue(motion.value > 0f && motion.value < released)
                val closing = motion.value
                motion.moveTo(true)
                assertEquals(closing, motion.value, 0f)
                frame(0)
                frame(16)
                assertTrue(motion.value > closing)
                motion.moveTo(false)
                frame(0)
                frame(800)
                assertEquals(0f, motion.value, 0f)
            }
        }
    }

    @Test
    fun staleGestureCannotDismissANewPlaylist() = runTest {
        val scene = Scene(this)
        with(scene) {
            open()
            frame(50)
            val events = Channel<Float>(Channel.UNLIMITED)
            val gesture = launch { motion.back(events.receiveAsFlow(), ::close) }
            events.send(0.5f)
            frame(10)
            close()
            open()
            events.send(1f)
            events.close()
            gesture.join()
            frame(110)
            assertEquals(1f, motion.value, 0f)
            assertEquals(1, exits)
        }
    }
}
