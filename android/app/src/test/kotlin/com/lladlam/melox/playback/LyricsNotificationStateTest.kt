package com.lladlam.melox.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsNotificationStateTest {
    private val state = LyricsNotificationState()
    private val events = mutableListOf<String>()

    private fun tick(
        row: Int? = 2, playing: Boolean = true, foreground: Boolean = false,
        enabled: Boolean = true, now: Long = 100L, success: Boolean = true,
        dismissPaused: Boolean = true,
    ) {
        state.update(now, row, enabled, playing, true, foreground, dismissPaused, { events.add("cancel") }) {
            events.add("$it:$playing")
            success
        }
    }

    @Test fun sameLineFollowsAppVisibilityWithoutRepeatedPosts() {
        tick(foreground = true)
        tick(); tick()
        tick(foreground = true); tick(foreground = true)
        tick()
        assertEquals(listOf("2:true", "cancel", "2:true"), events)
    }

    @Test fun staleArtworkCannotResurrectDisabledNotification() {
        tick(); tick(enabled = false)
        state.invalidate(); tick(enabled = false)
        tick(); state.invalidate(); tick()
        assertEquals(listOf("2:true", "cancel", "2:true", "2:true"), events)
    }

    @Test fun pausePolicyAndSeekIntoIntroReconcileSameLine() {
        tick(); tick(playing = false); tick(playing = false, dismissPaused = false)
        tick(); tick(row = null); tick()
        assertEquals(listOf("2:true", "cancel", "2:false", "2:true", "cancel", "2:true"), events)
    }

    @Test fun trackResetAllowsSameIndexAndClearsDuringLoad() {
        tick(); state.dismiss { events.add("cancel") }; tick(row = null); tick()
        assertEquals(listOf("2:true", "cancel", "2:true"), events)
    }

    @Test fun failedPostIsRetriedWithoutBusyLoop() {
        tick(success = false); tick(now = 200L); tick(now = 5100L); tick(now = 5200L)
        assertEquals(listOf("2:true", "2:true"), events)
    }
}
