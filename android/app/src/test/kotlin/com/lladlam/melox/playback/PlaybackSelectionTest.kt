package com.lladlam.melox.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSelectionTest {
    @Test
    fun manualPlayFromPauseOrEndedOpensPlayer() {
        assertTrue(shouldOpenOnSelection(userInitiated = true, playWhenReady = false, ended = false))
        assertTrue(shouldOpenOnSelection(userInitiated = true, playWhenReady = true, ended = true))
    }

    @Test
    fun switchingWhilePlayingOrBufferingKeepsTheCurrentPage() {
        assertFalse(shouldOpenOnSelection(userInitiated = true, playWhenReady = true, ended = false))
    }

    @Test
    fun backgroundQueueChangesNeverExpandThePlayer() {
        assertFalse(shouldOpenOnSelection(userInitiated = false, playWhenReady = false, ended = false))
        assertFalse(shouldOpenOnSelection(userInitiated = false, playWhenReady = true, ended = true))
    }
}
