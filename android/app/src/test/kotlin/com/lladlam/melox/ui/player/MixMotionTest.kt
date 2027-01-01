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
}
