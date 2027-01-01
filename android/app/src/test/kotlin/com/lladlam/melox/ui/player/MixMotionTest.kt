package com.lladlam.melox.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixMotionTest {
    @Test fun focusReturnsToNeutralWithoutShrinking() {
        assertEquals(0f, mixFocusPulse(0f), 0f)
        assertEquals(1f, mixFocusPulse(.5f), 0f)
        assertEquals(0f, mixFocusPulse(1f), 0f)
        for (i in -10..110) {
            val t = i / 100f
            assertTrue(mixFocusPulse(t) in 0f..1f)
            assertEquals(mixFocusPulse(t), mixFocusPulse(1f - t), .0001f)
        }
    }

    @Test fun activeBeamReplacesProgressAndWrapsContinuously() {
        for (i in 0..100) {
            val x = i / 100f
            assertEquals(mixLightLevel(x, .4f, 1f, true), mixLightLevel(x, .4f, 1f, false), 0f)
            assertEquals(mixLightLevel(x, 0f, 1f, false), mixLightLevel(x, 1f, 1f, false), .0001f)
        }
        assertEquals(1f, mixLightLevel(.5f, .5f, 1f, false), .0001f)
    }

    @Test fun progressBoundaryFadesToZeroAndReturnsOnlyOnExit() {
        for (i in 0..100) {
            val m = i / 100f
            val edge = mixLightLevel(.2f, .7f, m, true) - mixLightLevel(.2f, .7f, m, false)
            assertEquals(.768f * (1f - m), edge, .0001f)
        }
    }
}
