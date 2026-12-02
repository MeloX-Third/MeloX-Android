package com.lladlam.melox.core.provider.bilibili

import com.lladlam.melox.core.music.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LegacyBilibiliSearchTest {
    @Test fun preservesWindowOffsetsAndLegacyPlaybackIdentity() = runBlocking {
        val calls = mutableListOf<Pair<Int, Int>>()
        val result = requireNotNull(LegacyBilibiliSearch.loadPage(2, 20) { page, size ->
            calls += page to size
            val cid = page.toLong()
            val track = MusicTrack(MusicResourceId(LegacyBilibiliSearch.binding.source, "BV1234567890:$cid"), "Video", emptyList())
            MusicPage(listOf(track), page, size, hasMore = page < 7)
        })
        assertEquals(listOf(5 to 5, 6 to 5, 7 to 5), calls)
        assertFalse(result.hasMore)
        assertEquals(2, result.page)
        assertEquals(20, result.pageSize)
        assertEquals(MusicResourceId(MusicSource.Bilibili, "BV1234567890:7"), result.items.last().id)
        assertEquals(ProviderTrackMetadata.Bilibili("BV1234567890", 7), result.items.last().providerMetadata)
    }

    @Test fun unsupportedAndEntirelyFilteredWindowsFallBack() = runBlocking {
        assertNull(LegacyBilibiliSearch.loadPage(1, 49) { _, _ -> error("Unexpected plugin call") })
        assertNull(LegacyBilibiliSearch.loadPage(2, 10) { page, size -> MusicPage(emptyList(), page, size, hasMore = true) })
    }
}
