package com.lladlam.melox.core.download

import com.lladlam.melox.core.audio.MusicQuality
import com.lladlam.melox.core.model.SearchSong

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingDownloadPlaylistsTest {
    private val refs = PendingDownloadPlaylists()
    private val first = MeloXDownloadPlaylistRef(7L, "First", "first.png")
    private val second = MeloXDownloadPlaylistRef(8L, "Second")

    @Test fun repeatedPausesKeepEverySourceInOrderWithoutDuplicates() {
        refs.add(1L, first)
        refs.add(1L, second)
        repeat(3) {
            refs.onTransferEnded(1L, paused = true)
            refs.add(1L, first.copy(name = "renamed"))
        }
        assertEquals(listOf(first, second), refs.remove(1L))
        assertTrue(refs.snapshot(1L).isEmpty())
    }

    @Test fun lateMembershipDoesNotChangeArtworkIterationOrGetLostAtCommit() {
        refs.add(1L, first)
        val artwork = refs.snapshot(1L)
        refs.add(1L, second)
        assertEquals(listOf(first), artwork)
        refs.onTransferEnded(1L, paused = true)
        assertEquals(listOf(first, second), refs.remove(1L))
    }

    @Test fun cancellingAPausedSongDoesNotLeakIntoTheNextRequest() {
        refs.add(1L, first)
        refs.onTransferEnded(1L, paused = true)
        refs.remove(1L)
        refs.add(1L, second)
        assertEquals(listOf(second), refs.remove(1L))
    }

    @Test fun failedTransferDoesNotClearAnotherPausedSong() {
        refs.add(1L, first)
        refs.add(2L, second)
        refs.onTransferEnded(2L, paused = true)
        refs.onTransferEnded(1L, paused = false)
        assertTrue(refs.snapshot(1L).isEmpty())
        assertEquals(listOf(second), refs.snapshot(2L))
    }

    @Test fun deletingAPlaylistDuringPauseCannotRestoreItsMembership() {
        refs.add(1L, first)
        refs.add(1L, second)
        refs.add(2L, first)
        refs.onTransferEnded(1L, paused = true)
        refs.forgetPlaylist(first.id)
        refs.onTransferEnded(1L, paused = true)
        assertEquals(listOf(second), refs.remove(1L))
        assertTrue(refs.remove(2L).isEmpty())
    }

    @Test fun clearRemovesBothActiveAndPausedMembership() {
        refs.add(1L, first)
        refs.add(2L, second)
        refs.onTransferEnded(1L, paused = true)
        refs.clear()
        assertTrue(refs.remove(1L).isEmpty())
        assertTrue(refs.remove(2L).isEmpty())
    }

    @Test fun resumeCarriesCapturedPlaylistMembershipIntoTheNextAttempt() = kotlinx.coroutines.runBlocking {
        val paused = MeloXActiveDownload(
            song = SearchSong(1L, "song", "artist", "album", artworkUrl = null),
            quality = MusicQuality.Standard,
            sourcePlaylists = listOf(first, second),
        )
        val pending = mutableMapOf(1L to paused)
        var restarted: List<MeloXDownloadPlaylistRef>? = null
        resumeAfterCleanup(previous = null, paused = paused, pending = pending) {
            restarted = it.sourcePlaylists
        }
        assertEquals(listOf(first, second), restarted)
    }
}
