package com.lladlam.melox.playback.vocalsep

import org.junit.Assert.*
import org.junit.Test

class StereoCentreTest {
    @Test fun separatesCentreAndPreservesStereoSidesAndBass() {
        val n = MssEngine.BINS
        val input = FloatArray(MssEngine.FRAMES * 4 * n)
        val output = FloatArray(input.size * 4)
        for (bin in listOf(2, 40, 80)) {
            input[bin] = 1f
            input[bin + 2 * n] = if (bin == 80) -1f else 1f
        }
        StereoCentre().run(input, emptyArray(), output)
        assertEquals(1f, output[40], .001f)
        assertEquals(0f, output[40 + 4 * n], .001f)
        assertEquals(1f, output[2 + 4 * n], .001f)
        assertEquals(1f, output[80 + 4 * n], .001f)
        assertEquals(-1f, output[80 + 6 * n], .001f)
    }

    @Test fun longPressDragAndTrackChange() {
        Separation.trackChanged("a")
        Separation.toggle(true)
        assertEquals(VocalSeparationMode.VOCALS, Separation.state.value.mode)
        Separation.toggle(true)
        assertEquals(VocalSeparationMode.ACCOMPANIMENT, Separation.state.value.mode)
        Separation.adjust(1f)
        Separation.finish(.2f)
        assertFalse(Separation.state.value.enabled)
        assertEquals(.2f, Separation.state.value.ratio, .001f)
        Separation.toggle(false)
        assertTrue(Separation.state.value.enabled)
        Separation.trackChanged("b")
        assertFalse(Separation.state.value.enabled)
    }
}
