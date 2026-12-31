package com.lladlam.melox.playback.vocalsep

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class FastV2Test {
    @Test fun disablingDoesNotReplayThePreviousWindow() {
        val model = FastV2(44100) { x, y -> x.copyInto(y) }
        val state = SeparationState(enabled = true, mode = VocalSeparationMode.VOCALS, ratio = 0f)
        val first = model.process(FloatArray(120000) { if (it < 32000) .3f else 0f }, state)
        assertTrue(first.isNotEmpty())
        val tail = model.process(FloatArray(0), state.copy(enabled = false), true)
        assertEquals(120000, first.size + tail.size)
        assertTrue(tail.all { abs(it) < .0001f })
    }

    @Test fun originalAndStemsStayAlignedAcrossWindowsAndEnd() {
        for (rate in listOf(44100, 48000)) {
            val src = FloatArray(rate * 4 + 246) { (.3 * sin(2 * PI * 440 * (it / 2) / rate)).toFloat() }
            fun render(mode: VocalSeparationMode, ratio: Float): FloatArray {
                val model = FastV2(rate) { x,y -> x.copyInto(y) }
                val state = SeparationState(enabled = true, mode = mode, ratio = ratio)
                assertTrue(model.process(FloatArray(16000) { 1f }, state).isEmpty())
                model.reset()
                var result = FloatArray(0)
                for (i in src.indices step 9876) {
                    result += model.process(src.copyOfRange(i, min(i + 9876, src.size)), state)
                }
                result += model.process(FloatArray(0), state, true)
                assertEquals(src.size, result.size)
                return result
            }
            val voice = render(VocalSeparationMode.VOCALS, 0f)
            val music = render(VocalSeparationMode.ACCOMPANIMENT, 0f)
            assertArrayEquals(src, render(VocalSeparationMode.VOCALS, 1f), 0f)
            for (i in 8000 until src.size - 8000) {
                assertEquals(src[i], voice[i], .002f)
                assertEquals(src[i], voice[i] + music[i], .00001f)
            }
        }
    }
}
