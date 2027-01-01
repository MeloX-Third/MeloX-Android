package com.lladlam.melox.ui.glass

import org.junit.Assert.*
import org.junit.Test

class GlassCadenceTest {
    @Test fun defaultsTo60AndAllows120() {
        for (hz in listOf(60, 90, 120, 144, 165)) {
            val rates = listOf(60f, hz.toFloat())
            fun frames(cadence: GlassCadence) = (0 until hz).count {
                cadence.accept(it * 1_000_000_000L / hz)
            }
            assertEquals(60, frames(GlassCadence()))
            assertEquals(60f, glassRefreshTarget(rates), 0f)
            assertEquals(minOf(120, hz), frames(GlassCadence(120)))
            assertEquals(minOf(120, hz).toFloat(), glassRefreshTarget(rates, 120), 0f)
        }
    }

    @Test fun invalidRateFallsBackTo60() {
        for (hz in listOf(-1, 0, 90, 144)) assertEquals(60, glassRate(hz))
    }

    @Test fun longPauseDoesNotCreateBurst() {
        val cadence = GlassCadence()
        assertTrue(cadence.accept(0))
        assertTrue(cadence.accept(3_000_000_000L))
        assertFalse(cadence.accept(3_000_000_010L))
    }
}
