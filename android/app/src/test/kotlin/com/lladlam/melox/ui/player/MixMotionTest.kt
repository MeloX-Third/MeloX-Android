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

    @Test fun singleBeamReplacesTheRealFillAndStaysInBounds() {
        for (i in 0..100) {
            val phase = i / 100f
            val beam = mixSegment(1f, phase, 1f)
            assertEquals(.32f, beam.length, .0001f)
            assertEquals(beam, mixSegment(0f, phase, 1f))
            assertTrue(beam.left >= 0f && beam.right <= 1.00001f)
        }
        assertEquals(mixSegment(1f, 0f, 1f), mixSegment(1f, 1f, 1f))
    }

    @Test fun interruptionReturnsToShortOrLongProgressFromTheCurrentCrest() {
        for (target in listOf(0f, .05f, .93f, 1f)) {
            for (i in 100 downTo 0) {
                val m = i / 100f
                val segment = mixSegment(target, .4f, m)
                assertEquals(.32f * m + target * (1f - m), segment.length, .0001f)
            }
            assertEquals(MixSegment(0f, target), mixSegment(target, .4f, 0f))
        }
    }
}

class TransitionAnimationPolicyTest {
    @Test fun transitionUiIsForcedOnEvenWithoutUserPreference() {
        assertTrue(com.lladlam.melox.ui.settings.MeloXSettingsRuntime.transitionUiEnabled)
        val source = java.io.File("src/main/kotlin/com/lladlam/melox/ui/settings/MeloXSettingsPreferences.kt").readText()
        assertTrue(source.contains("val transitionUiEnabled: Boolean get() = true"))
        assertTrue(!source.contains("transition_ui_enabled"))
    }
}
