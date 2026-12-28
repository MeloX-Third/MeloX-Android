package com.lladlam.melox.ui.podcast

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.network.MeloXPodcastPage
import com.lladlam.melox.core.network.MeloXPodcastProgram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastPaginationTest {
    private fun program(id: Long) = MeloXPodcastProgram(
        id = id,
        name = "episode-$id",
        radioId = 7L,
        radioName = "test podcast",
    )

    @Test
    fun appendKeepsServerOrderDeduplicatesAndUsesRawPageOffset() {
        val result = appendPodcastProgramPage(
            existing = listOf(program(48), program(49)),
            page = MeloXPodcastPage(
                values = listOf(program(50), program(49), program(51)),
                hasMore = true,
                totalCount = 100,
            ),
            requestedOffset = 50,
        )

        assertEquals(listOf(48L, 49L, 50L, 51L), result.programs.map(MeloXPodcastProgram::id))
        assertEquals(53, result.nextOffset)
        assertTrue(result.hasMore)
    }

    private fun playable(id: Long, songId: Long = id) = program(id).copy(
        playbackSong = SearchSong(songId, "episode-$id", "host", "podcast", artworkUrl = null),
    )

    @Test
    fun secondAndThirdPagesArePlayableInServerOrder() {
        val first = appendPodcastProgramPage(emptyList(), MeloXPodcastPage((1L..50L).map { playable(it) }, true, 101), 0)
        val second = appendPodcastProgramPage(first.programs, MeloXPodcastPage((51L..100L).map { playable(it) }, true, 101), first.nextOffset)
        val last = appendPodcastProgramPage(second.programs, MeloXPodcastPage(listOf(playable(101)), false, 101), second.nextOffset)
        assertEquals(50, first.nextOffset)
        assertEquals(100, second.nextOffset)
        assertTrue(second.hasMore)
        assertFalse(last.hasMore)
        val queue = requireNotNull(last.queueFor(51))
        assertEquals((1L..101L).toList(), queue.songs.map { it.id })
        assertEquals(50, queue.selectedIndex)
        assertEquals(100, requireNotNull(last.queueFor(101)).selectedIndex)
    }

    @Test
    fun unavailableRowsAndRepeatedAudioDoNotShiftTheSelectedEpisode() {
        val items = listOf(playable(1, 8), program(2), playable(3, 8))
        val state = appendPodcastProgramPage(emptyList(), MeloXPodcastPage(items), 0)
        val queue = requireNotNull(state.queueFor(3))
        assertEquals(listOf(8L, 8L), queue.songs.map { it.id })
        assertEquals(1, queue.selectedIndex)
        assertEquals(null, state.queueFor(2))
        assertEquals(null, state.queueFor(99))
    }

    @Test
    fun repeatedPageStopsWithoutDuplicatingEpisodes() {
        val items = (1L..50L).map { program(it) }
        val result = appendPodcastProgramPage(items, MeloXPodcastPage(items, true, 150), 50)
        assertEquals(items, result.programs)
        assertFalse(result.hasMore)
    }

    @Test
    fun emptyPageStopsEvenIfServerIncorrectlyReportsMore() {
        val result = appendPodcastProgramPage(
            existing = listOf(program(1)),
            page = MeloXPodcastPage(emptyList(), hasMore = true, totalCount = 1),
            requestedOffset = 50,
        )

        assertEquals(listOf(1L), result.programs.map(MeloXPodcastProgram::id))
        assertEquals(50, result.nextOffset)
        assertFalse(result.hasMore)
    }
}
