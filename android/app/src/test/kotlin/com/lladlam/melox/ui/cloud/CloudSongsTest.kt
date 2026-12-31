package com.lladlam.melox.ui.cloud

import com.lladlam.melox.core.network.NeteaseUniversalSearchClient
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSongsTest {
    private val client = NeteaseUniversalSearchClient({ "" }, OkHttpClient())
    private fun page(offset: Int, rows: String, total: Int) = client.parseCloudPage(
        JSONObject("""{"count":$total,"data":[$rows]}"""), offset,
    )
    private fun row(id: Int) = """{"songId":$id,"simpleSong":{"id":7,"name":"song"}}"""

    @Test fun singlePagePlaysClickedOccurrenceDespiteInvalidRowsAndDuplicateIds() = runBlocking {
        val first = CloudSongs.first(page(0, "null,${row(1)},${row(1)},{},${row(2)}", 5))
        assertFalse(first.page.hasMore)
        assertEquals(5, first.nextOffset)
        val loaded = first.loadMore(true, { error("Unexpected fetch") }, {})
        var played = -1
        CloudPlayRequest(1, "song", 2).playIfCurrent(loaded, " song ", { it == 1L }) { songs, index ->
            assertEquals(listOf(7L, 7L), songs.map { it.id })
            played = index
        }
        assertEquals(1, played)
    }

    @Test fun retryContinuesAfterInvalidPageUsingRawOffset() = runBlocking {
        var loaded = CloudSongs.first(page(0, "${row(1)},{}", 6))
        val offsets = mutableListOf<Int>()
        val failure = runCatching {
            loaded.loadMore(false, { offset ->
                offsets += offset
                if (offset == 2) page(offset, "null,{}", 6) else throw IOException()
            }, { loaded = it })
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(4, loaded.nextOffset)
        val complete = loaded.loadMore(true, { offset ->
            offsets += offset
            page(offset, "${row(2)},{}", 6)
        }, { loaded = it })
        assertEquals(listOf(2, 4, 4), offsets)
        assertEquals(listOf(1L, 2L), complete.page.values.map { it.id })
        assertEquals(5, complete.without(complete.page.values.first()).nextOffset)
    }

    @Test fun emptyOrTruncatedResponseDoesNotConsumeTheRetryCursor() = runBlocking {
        val start = CloudSongs.first(page(0, row(1), 3))
        for (bad in listOf(page(1, "", 3), page(1, row(2), 3).copy(hasMore = false))) {
            val failure = runCatching { start.loadMore(true, { bad }, { error("Unexpected publish") }) }.exceptionOrNull()
            assertTrue(failure is IOException)
        }
    }
}
