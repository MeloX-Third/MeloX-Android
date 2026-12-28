package com.lladlam.melox.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueClearTest {
    @Test fun clearingAfterCloudReplyButBeforeControllerConnectionRejectsBothCallbacks() {
        val requests = QueueRequests()
        val cloud = requests.begin()
        val queue = mutableListOf("old")
        val lateCallback = { if (requests.current(cloud)) queue.add("A") }
        assertTrue(requests.current(cloud))
        queue.clear()
        requests.onQueueTransition(playlistChanged = true, missingItem = true, activeSession = true, itemCount = 0)
        lateCallback()
        assertTrue(queue.isEmpty())
        assertFalse(requests.current(cloud))
        val next = requests.begin()
        lateCallback()
        assertTrue(requests.current(next))
        assertEquals(emptyList<String>(), queue)
    }

    @Test fun coldStartupStandbyDeckAndNormalTransitionsDoNotCancelPlayback() {
        val requests = QueueRequests()
        val current = requests.begin()
        // No playlist-removal transition at startup or on release, even if the player is empty.
        assertFalse(requests.onQueueTransition(false, true, true, 0))
        assertFalse(requests.onQueueTransition(true, true, false, 0))
        assertFalse(requests.onQueueTransition(true, false, true, 1))
        assertFalse(requests.onQueueTransition(true, true, true, 2))
        assertTrue(requests.current(current))
    }

    @Test fun clearingAfterNewSelectionRejectsAllEarlierResponses() {
        val requests = QueueRequests()
        val old = requests.begin()
        val recent = requests.begin()
        assertFalse(requests.current(old))
        assertTrue(requests.onQueueTransition(true, true, true, 0))
        assertFalse(requests.current(recent))
        assertFalse(requests.current(old))
    }
}
