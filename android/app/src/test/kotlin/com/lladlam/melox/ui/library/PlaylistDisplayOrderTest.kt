package com.lladlam.melox.ui.library

import com.lladlam.melox.core.account.InMemorySharedPreferences
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.MeloXLegacyUiBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlaylistDisplayOrderTest {
    private val zulu = SearchSong(0L, "Zulu QA", "Artist A", "Two", artworkUrl = null)
    private val alpha = SearchSong(1L, "Alpha QA", "Artist Z", "One", artworkUrl = null)
    private val songs = listOf(zulu, alpha)

    private fun key(source: MusicSource, id: String): String {
        val summary = MusicPlaylistSummary(MusicResourceId(source, id), "QA Sort Fixture")
        return CollectionSortKey.detail(MeloXLegacyUiBridge.playlist(summary)).value
    }

    @Test fun rewriteEitherSourceAndReopenWithoutChangingTheControlPlaylist() {
        var prefs = InMemorySharedPreferences()
        val local = MusicSource.Local
        val cloud = MusicSource.Netease
        fun save(source: MusicSource, mode: MeloXPlaylistSortMode) {
            prefs.edit().putString(key(source, "42"), mode.name).apply()
        }
        fun reopen() {
            val saved = prefs.all
            prefs = InMemorySharedPreferences()
            val editor = prefs.edit()
            saved.forEach { (name, value) -> editor.putString(name, value as String) }
            editor.apply()
        }
        fun checkRows(source: MusicSource, id: String, expected: List<Long>) {
            val mode = MeloXPlaylistSortMode.valueOf(prefs.getString(key(source, id), "Original")!!)
            val rows = mode.displayOrder(songs)
            assertEquals(2, rows.size)
            assertEquals(expected, rows.map { it.id })
        }
        save(local, MeloXPlaylistSortMode.Title)
        save(cloud, MeloXPlaylistSortMode.Artist)
        reopen()
        checkRows(local, "42", listOf(1L, 0L))
        checkRows(cloud, "42", listOf(0L, 1L))
        checkRows(local, "43", listOf(0L, 1L))
        save(cloud, MeloXPlaylistSortMode.Title)
        save(local, MeloXPlaylistSortMode.Artist)
        reopen()
        checkRows(cloud, "42", listOf(1L, 0L))
        checkRows(local, "42", listOf(0L, 1L))
        checkRows(local, "43", listOf(0L, 1L))
        assertEquals(listOf(0L, 1L), songs.map { it.id })
    }

    @Test fun tiesPreserveRepeatedMembersAndNeverMutateTheSource() {
        val second = zulu.copy(id = 2L, name = "ZULU QA")
        val rows = listOf(second, zulu, alpha, zulu)
        val expected = listOf(1L, 2L, 0L, 0L)
        assertEquals(expected, MeloXPlaylistSortMode.Title.displayOrder(rows).map { it.id })
        assertEquals(expected, MeloXPlaylistSortMode.Album.displayOrder(rows).map { it.id })
        assertEquals(listOf(2L, 0L, 0L, 1L), MeloXPlaylistSortMode.Artist.displayOrder(rows).map { it.id })
        assertSame(rows, MeloXPlaylistSortMode.Original.displayOrder(rows))
        assertEquals(listOf(2L, 0L, 1L, 0L), rows.map { it.id })
    }

    @Test fun artistAndAlbumBreakTiesByTitleIgnoringCase() {
        val rows = listOf(zulu, alpha.copy(artists = "ARTIST A", album = "two"))
        for (mode in listOf(MeloXPlaylistSortMode.Artist, MeloXPlaylistSortMode.Album)) {
            assertEquals(listOf(1L, 0L), mode.displayOrder(rows).map { it.id })
        }
    }
}
