package com.lladlam.melox.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMixHandoffTest {
    private val handoff = AutoMixHandoff("A", 3, "B", 4)

    @Test fun delayedOutgoingEventsCannotUndoPromotionEvenAfterControllerCaughtUp() {
        assertTrue(handoff.needsSnapshot("A", 3, "B", 4))
        assertTrue(handoff.needsSnapshot(null, -1, "B", 4))
        assertFalse(handoff.needsSnapshot("B", 4, "B", 4))
        assertTrue(handoff.needsSnapshot("A", 3, "B", 4))
    }

    @Test fun previousNextQueueReplacementAndCancelAreNotMasked() {
        assertFalse(handoff.needsSnapshot("A", 3, "A", 3))
        assertFalse(handoff.needsSnapshot("A", 3, "C", 5))
        assertFalse(handoff.needsSnapshot("C", 5, "B", 4))
        assertFalse(handoff.needsSnapshot("A", 3, null, -1))
        assertFalse(handoff.needsSnapshot(null, -1, "B", 0))
    }

    @Test fun repeatedSongUsesQueuePositionNotOnlyId() {
        val repeated = AutoMixHandoff("A", 3, "A", 4)
        assertTrue(repeated.needsSnapshot("A", 3, "A", 4))
        assertFalse(repeated.needsSnapshot("A", 4, "A", 4))
        assertFalse(repeated.needsSnapshot("A", 5, "A", 4))
    }
}
