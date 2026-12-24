package com.lladlam.melox.ui.animation

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lladlam.melox.ui.player.sheet.playerSheetSpring
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeloXCardExpandEasingTest {
    @Test
    fun openingMatchesThePlayerSheet() = checkMotion(open = true)

    @Test
    fun closingMatchesThePlayerSheet() = checkMotion(open = false)

    private fun checkMotion(open: Boolean) = runTest {
        val clock = BroadcastFrameClock()
        val motion = MeloXPlaylistMotion(CoroutineScope(coroutineContext + clock), initiallyOpen = !open)
        val player = TargetBasedAnimation(
            playerSheetSpring(), Dp.VectorConverter,
            if (open) 0.dp else 800.dp,
            if (open) 800.dp else 0.dp,
        )
        motion.moveTo(open)
        var previous = if (open) 0f else 1f
        for (ms in 0..800 step 5) {
            val nanos = ms * 1_000_000L
            clock.sendFrame(nanos)
            runCurrent()
            val progress = motion.value
            assertEquals("player at $ms ms", player.getValueFromNanos(nanos).value / 800f, progress, 0.0002f)
            assertTrue(progress in 0f..1f)
            assertTrue(if (open) progress >= previous else progress <= previous)
            previous = progress
        }
        assertEquals(if (open) 1f else 0f, motion.value, 0f)
    }

    @Test
    fun everyDisplayFrameMovesTheCoverAndClipUntilTheSpringSettles() = runTest {
        val source = Rect(48f, 360f, 408f, 720f)
        val hero = Rect(180f, 288f, 900f, 1008f)
        val frame = MeloXCardExpandFrame()
        for (hz in listOf(60, 90, 120, 144, 165, 240, 360)) {
            val clock = BroadcastFrameClock()
            val motion = MeloXPlaylistMotion(CoroutineScope(coroutineContext + clock), initiallyOpen = false)
            val cache = MeloXCardExpandWindowShapeCache()
            var lastShape: Shape? = null
            var lastScale = 0f
            var lastHeight = 0f
            motion.moveTo(true)
            for (index in 0..hz) {
                clock.sendFrame(index * 1_000_000_000L / hz)
                runCurrent()
                meloXCardExpandFrame(
                    out = frame, e = motion.value, start = source, hero = hero,
                    rootOrigin = Offset.Zero, rootSize = IntSize(1080, 2400),
                    startCornerPx = 36f, midCornerPx = 96f,
                )
                assertTrue("$hz Hz, frame $index", frame.scale > lastScale && frame.winHeight > lastHeight)
                if (frame.settled) break
                val shape = cache.shapeFor(
                    frame.cornerPx, frame.smoothing, frame.winLeft, frame.winTop, frame.winWidth, frame.winHeight,
                )
                assertNotSame("$hz Hz, frame $index", lastShape, shape)
                assertSame(shape, cache.shapeFor(
                    frame.cornerPx, frame.smoothing, frame.winLeft, frame.winTop, frame.winWidth, frame.winHeight,
                ))
                lastShape = shape
                lastScale = frame.scale
                lastHeight = frame.winHeight
            }
            assertEquals(1f, motion.value, 0f)
        }
    }

    @Test
    fun fractionalFrameTimesKeepThePlayerSpringInsteadOfRoundingToWholeMilliseconds() = runTest {
        val clock = BroadcastFrameClock()
        val motion = MeloXPlaylistMotion(CoroutineScope(coroutineContext + clock), initiallyOpen = false)
        motion.moveTo(true)
        var previous = -1f
        for (nanos in listOf(0L, 8_333_333L, 16_666_666L, 17_000_000L, 17_500_000L, 18_000_000L, 800_000_000L)) {
            clock.sendFrame(nanos)
            runCurrent()
            assertTrue("time=$nanos", motion.value > previous)
            previous = motion.value
        }
        assertEquals(1f, motion.value, 0f)
    }

    @Test
    fun openingHasMoreVisibleFramesAtTheSameRefreshRate() = checkGeometry(open = true)

    @Test
    fun closingHasMoreVisibleFramesAtTheSameRefreshRate() = checkGeometry(open = false)

    private fun checkGeometry(open: Boolean) = runTest {
        val source = Rect(48f, 360f, 408f, 720f)
        val hero = Rect(180f, 288f, 900f, 1008f)
        val frame = MeloXCardExpandFrame()
        for (hz in listOf(60, 90, 120, 144)) {
            val clock = BroadcastFrameClock()
            val motion = MeloXPlaylistMotion(CoroutineScope(coroutineContext + clock), initiallyOpen = !open)
            val heights = mutableSetOf<Int>()
            val coverWidths = mutableSetOf<Int>()
            motion.moveTo(open)
            for (index in 0..hz) {
                clock.sendFrame(index * 1_000_000_000L / hz)
                runCurrent()
                meloXCardExpandFrame(
                    out = frame, e = motion.value, start = source, hero = hero,
                    rootOrigin = Offset.Zero, rootSize = IntSize(1080, 2400),
                    startCornerPx = 36f, midCornerPx = 96f,
                )
                heights += frame.winHeight.roundToInt()
                coverWidths += (frame.scale * hero.width).roundToInt()
            }
            // 去掉初始帧；同一像素停留多帧也只计一次。原 330ms 补间即使每帧都变也有上限。
            val oldLimit = ceil(hz * 0.330).toInt()
            println("open=$open hz=$hz heightChanges=${heights.size - 1} coverChanges=${coverWidths.size - 1} oldLimit=$oldLimit")
            assertTrue(heights.size - 1 > oldLimit)
            assertTrue(coverWidths.size - 1 > oldLimit)
            assertEquals(if (open) 2400 else 360, heights.last())
            assertEquals(if (open) 720 else 360, coverWidths.last())
        }
    }
}
