package com.lladlam.melox.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionRequestsTest {
    @Test
    fun selectsTheActualPeakRateWithoutRoundingOrASixtyHertzCutoff() {
        for (peak in listOf(59.94f, 60f, 90f, 119.88f, 144f, 165f, 240f, 360f, 480f)) {
            assertEquals(peak, playlistRefreshRate(48f, sequenceOf(peak, 48f, 30f)), 0f)
        }
        assertEquals(144f, playlistRefreshRate(144f, sequenceOf(60f, 90f)), 0f)
    }

    @Test
    fun ignoresInvalidModesAndCanFallBackToTheCurrentDisplay() {
        val bad = listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f)
        assertEquals(90f, playlistRefreshRate(90f, bad.asSequence()), 0f)
        assertEquals(0f, playlistRefreshRate(Float.NaN, bad.asSequence()), 0f)
    }

    @Test
    fun keepsFastRefreshUntilTheLastLayerInEachWindowHasSettled() {
        val requests = TransitionRequests<String>()
        val changes = mutableListOf<String>()
        fun start(window: String) {
            requests.acquire(window) {
                changes.add("start $window")
                val restore: () -> Unit = { changes.add("end $window") }
                restore
            }
        }
        start("main")
        start("main")
        start("detail")
        requests.release("main")
        assertEquals(listOf("start main", "start detail"), changes)
        requests.release("detail")
        assertTrue(requests.active)
        requests.release("main")
        assertEquals(listOf("start main", "start detail", "end detail", "end main"), changes)
        assertFalse(requests.active)
    }
}
