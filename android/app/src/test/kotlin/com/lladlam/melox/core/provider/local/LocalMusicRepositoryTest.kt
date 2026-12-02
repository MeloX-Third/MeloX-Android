package com.lladlam.melox.core.provider.local

import com.lladlam.melox.core.account.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LocalMusicRepositoryTest {
    @Test fun favoriteChangesSurviveScansAndAreVisibleAcrossRepositories() {
        val preferences = InMemorySharedPreferences()
        val scanner = LocalMusicRepository(preferences)
        val plugin = LocalMusicRepository(preferences)
        val record = LocalTrackRecord("song", "content://local/song", "song", "Song", "Artist", "Album",
            1000, null, 0, 0)
        scanner.replaceTracks(listOf(record))
        plugin.setFavorite(record.fileKey, true)
        scanner.replaceTracks(listOf(record.copy(title = "Scanned again")))
        assertTrue(scanner.tracks().single().isFavorite)
        assertEquals("Scanned again", plugin.tracks().single().title)
        scanner.setFavorite(record.fileKey, false)
        assertFalse(plugin.tracks().single().isFavorite)
    }

    @Test fun bothPlaylistWritersKeepTheirChanges() {
        val preferences = InMemorySharedPreferences()
        val first = LocalMusicRepository(preferences)
        val second = LocalMusicRepository(preferences)
        first.savePlaylist(LocalPlaylist("list", "Playlist"))
        val barrier = CyclicBarrier(2)
        val workers = Executors.newFixedThreadPool(2)
        try {
            listOf(first to "a", second to "b").map { (repository, key) ->
                workers.submit(Callable {
                    barrier.await(5, TimeUnit.SECONDS)
                    repository.transaction {
                        val playlist = repository.playlists().single()
                        repository.savePlaylist(playlist.copy(trackKeys = playlist.trackKeys + key))
                    }
                })
            }.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(setOf("a", "b"), first.playlists().single().trackKeys.toSet())
        } finally {
            workers.shutdownNow()
        }
    }
}
