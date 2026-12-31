package com.lladlam.melox.playback

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceOrderTest {
    private fun <T> List<T>.restoredFuture() = indices.drop(1).sortedBy { playbackSourceIndex(it) }.map { this[it] }

    @Test fun fixedHeadRestoresSourceOrderNotShuffledOrder() {
        val source = listOf("A", "B", "C")
        val shuffled = (0..99).asSequence().map { source.shuffledForPlayback(Random(it)) }
            .first { it == listOf("A", "C", "B") }
        assertEquals(listOf("B", "C"), shuffled.restoredFuture())
        assertEquals(0, shuffled.playbackSourceIndex(0))
    }

    @Test fun preservesCurrentAndRestoresAllOtherOccurrencesIncludingDuplicates() {
        val source = listOf("A", "same", "C", "same", "E")
        val starts = mutableSetOf<Int>()
        repeat(100) { seed ->
            val queue = source.shuffledForPlayback(Random(seed)).shuffledForPlayback(Random(seed + 1))
            val head = queue.playbackSourceIndex(0)
            starts += head
            assertEquals(source[head], queue.first())
            assertEquals(source.indices.toList(), queue.indices.map(queue::playbackSourceIndex).sorted())
            assertEquals(source.filterIndexed { index, _ -> index != head }, queue.restoredFuture())
        }
        assertEquals(source.indices.toSet(), starts)
    }

    @Test fun conversionAndAvailabilityFilteringDoNotRenumberOccurrences() {
        val source = listOf(4, 1, 3, 2, 0)
        val converted = source.shuffledForPlayback(Random(1)).mapPlaybackTracks { it.takeIf { id -> id != 3 } }
        val playable = converted.indices.filter { converted[it] != 2 }
        assertEquals(listOf(4, 1, 0), playable.sortedBy(converted::playbackSourceIndex).map(converted::get))
        assertTrue(emptyList<Int>().shuffledForPlayback().isEmpty())
        assertEquals(2, source.playbackSourceIndex(2))
    }
}
