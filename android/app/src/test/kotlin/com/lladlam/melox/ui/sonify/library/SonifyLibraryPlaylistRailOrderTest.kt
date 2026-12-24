package com.lladlam.melox.ui.sonify.library

import com.lladlam.melox.core.library.NeteasePlaylistSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** Regression test: Library first-page rail pins "我喜欢" first, remaining playlists sort alphabetically. */
class SonifyLibraryPlaylistRailOrderTest {
    private fun target(
        id: Long,
        name: String,
        isMeloXLocal: Boolean = false,
        isLikedSongs: Boolean = false,
    ) = SonifyPlaylistTarget(
        summary = NeteasePlaylistSummary(
            id = id,
            name = name,
            coverUrl = null,
            trackCount = 0,
            creatorName = "",
            isMeloXLocal = isMeloXLocal,
        ),
        isLikedSongs = isLikedSongs,
    )

    @Test
    fun pinnedLikedFirstThenAlphabetical() {
        val sorted = sortSonifyPlaylistsForRail(
            listOf(
                target(1, "Zebra", isLikedSongs = true),
                target(2, "Apple"),
                target(3, "我喜欢", isMeloXLocal = true),
                target(4, "Mango"),
            ),
        )
        assertEquals(listOf("我喜欢", "Apple", "Mango", "Zebra"), sorted.map { it.summary.name })
    }

    @Test
    fun emptyAndSingleStayStable() {
        assertEquals(emptyList<SonifyPlaylistTarget>(), sortSonifyPlaylistsForRail(emptyList()))
        val only = target(1, "Only")
        assertEquals(listOf(only), sortSonifyPlaylistsForRail(listOf(only)))
    }
}
