package com.lladlam.melox.core.library

import com.lladlam.melox.core.model.SearchSong
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Replay disk -> network -> disk through the production codec. Only the HTTP responses are synthetic. */
class NeteasePlaylistCacheReplayTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun replay(
        members: List<Long>,
        embedded: List<Long>,
        previousSource: String? = null,
    ): NeteasePlaylistDetail {
        val old = NeteasePlaylistDetail(
            NeteasePlaylistSummary(42L, "Before", null, 4, creatorName = ""),
            (1L..4L).map { SearchSong(it, "Old $it", "Artist", "Album", artworkUrl = null) },
            collectionSource = previousSource,
        )
        NeteaseLibraryCache(folder.root).savePlaylistDetail(42L, old)
        val cached = requireNotNull(NeteaseLibraryCache(folder.root).loadPlaylistDetail(42L))
        assertEquals(previousSource, cached.collectionSource)
        assertEquals(listOf(1L, 2L, 3L, 4L), cached.songs.map { it.id })
        val ids = members.joinToString { """{"id":$it}""" }
        val tracks = embedded.joinToString { """{"id":$it,"name":"New $it"}""" }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/eapi/v6/playlist/detail" -> """{"code":200,"playlist":{"id":42,"name":"After",
                    "trackCount":${members.size},"trackIds":[$ids],"tracks":[$tracks]}}"""
                "/eapi/v3/song/detail" -> """{"code":200,"songs":[]}"""
                else -> error("Unexpected fixture request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val refreshed = NeteaseLibraryClient({ "" }, http).playlistDetail(42L, cached = cached)
        NeteaseLibraryCache(folder.root).savePlaylistDetail(42L, refreshed)
        val reloaded = requireNotNull(NeteaseLibraryCache(folder.root).loadPlaylistDetail(42L))
        assertEquals("After", reloaded.summary.name)
        assertEquals(members.size, reloaded.summary.trackCount)
        assertEquals(members, reloaded.trackIds)
        assertEquals("netease:playlist:42", reloaded.collectionSource)
        assertEquals(refreshed.songs.map { it.id }, reloaded.songs.map { it.id })
        return reloaded
    }

    @Test fun unresolvedReplacementDoesNotResurrectTheRemovedTrackOnDisk() = runBlocking {
        val replayed = replay(listOf(1, 3, 4, 5), listOf(1, 3, 4))
        assertEquals(listOf(1L, 3L, 4L), replayed.songs.map { it.id })
    }

    @Test fun backfillKeepsMembershipOrderDuplicatesAndNewTitlesAfterReload() = runBlocking {
        val replayed = replay(listOf(4, 2, 1, 2), listOf(1, 4))
        assertEquals(listOf(4L, 2L, 1L, 2L), replayed.songs.map { it.id })
        assertEquals(listOf("New 4", "Old 2", "New 1", "Old 2"), replayed.songs.map { it.name })
    }

    @Test fun sameIdAlbumMetadataCannotFillAPlaylistGapAfterReload() = runBlocking {
        val replayed = replay(listOf(1, 2), listOf(1), previousSource = "netease:album:42")
        assertEquals(listOf(1L), replayed.songs.map { it.id })
    }

    @Test fun emptyMembershipOverwritesPreviouslyPopulatedFile() = runBlocking {
        assertTrue(replay(emptyList(), listOf(1, 2)).songs.isEmpty())
    }
}
