package com.lladlam.melox.core.library

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.network.NeteaseRequestException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class NeteaseLibraryReadTest {
    private val requests = mutableListOf<String>()
    private val missing = """{"code":404,"message":"成功"}"""
    private val songs = """{"code":200,"songs":[{"id":7,"name":"Favorite"}]}"""
    private val recent = """{"code":200,"data":{"list":[{"data":{"id":8,"name":"Recent"}}]}}"""

    private fun client(reply: (String) -> String): NeteaseLibraryClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += path
            val body = when (path) {
                "/eapi/user/playlist" -> """{"code":200,"playlist":[{"id":12,"name":"Playlist"}]}"""
                "/eapi/song/like/get" -> """{"code":200,"ids":[7]}"""
                else -> reply(path)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return NeteaseLibraryClient({ "MUSIC_U=test" }, http)
    }

    private fun cachedPlaylist(vararg ids: Long, playlistId: Long = 42L) = NeteasePlaylistDetail(
        summary = NeteasePlaylistSummary(playlistId, "Old", null, ids.size, creatorName = ""),
        songs = ids.map { SearchSong(it, "Old $it", "Artist", "Album", artworkUrl = null) },
    )

    private fun playlistClient(playlist: String, extra: String = "[]") = client { path ->
        when (path) {
            "/eapi/v6/playlist/detail" -> """{"code":200,"playlist":$playlist}"""
            "/weapi/v3/song/detail", "/eapi/v3/song/detail" -> """{"code":200,"songs":$extra}"""
            else -> error("Unexpected request: $path")
        }
    }

    @Test
    fun deletedTrackDoesNotFillTheGapOfAnUnresolvedNewTrack() = runBlocking {
        val library = playlistClient(
            """{"id":42,"trackCount":4,"trackIds":[{"id":1},{"id":3},{"id":4},{"id":5}],
                "tracks":[{"id":1},{"id":3},{"id":4}]}""",
        )
        val detail = library.playlistDetail(42, cached = cachedPlaylist(1, 2, 3, 4))
        assertEquals(listOf(1L, 3L, 4L), detail.songs.map { it.id })
        assertEquals(4, detail.summary.trackCount)
    }

    @Test
    fun partialMetadataFollowsCurrentOrderAndKeepsFreshValuesAndRepeatedIds() = runBlocking {
        val library = playlistClient(
            """{"id":42,"trackCount":5,"trackIds":[{"id":4},{"id":2},{"id":3},{"id":2},{"id":1}],
                "tracks":[{"id":1,"name":"Fresh 1"},{"id":4,"name":"Fresh 4"}]}""",
            extra = """[{"id":3,"name":"Fresh 3"}]""",
        )
        val detail = library.playlistDetail(42, cached = cachedPlaylist(1, 2, 3))
        assertEquals(listOf(4L, 2L, 3L, 2L, 1L), detail.songs.map { it.id })
        assertEquals(listOf("Fresh 4", "Old 2", "Fresh 3", "Old 2", "Fresh 1"), detail.songs.map { it.name })
    }

    @Test
    fun anotherPlaylistCannotProvideMissingMetadata() = runBlocking {
        val library = playlistClient(
            """{"id":42,"trackCount":2,"trackIds":[{"id":1},{"id":2}],"tracks":[{"id":1}]}""",
        )
        val detail = library.playlistDetail(42, cached = cachedPlaylist(1, 2, playlistId = 99L))
        assertEquals(listOf(1L), detail.songs.map { it.id })
    }

    @Test
    fun cacheFromAnotherCollectionTypeCannotFillNativePlaylistMetadata() = runBlocking {
        val library = playlistClient(
            """{"id":42,"trackCount":2,"trackIds":[{"id":1},{"id":2}],"tracks":[{"id":1,"name":"Fresh 1"}]}""",
        )
        val foreign = cachedPlaylist(1, 2).copy(collectionSource = "netease:album:42")
        val detail = library.playlistDetail(42, cached = foreign)
        assertEquals(listOf(1L), detail.songs.map { it.id })
        assertEquals("netease:playlist:42", detail.collectionSource)
        assertEquals(listOf(1L, 2L), detail.trackIds)
    }

    @Test
    fun currentTrackIdsAreTheOnlyCacheBackfillAllowList() = runBlocking {
        val library = playlistClient(
            """{"id":42,"trackCount":3,"trackIds":[{"id":3},{"id":1}],"tracks":[{"id":1}]}""",
        )
        val detail = library.playlistDetail(42, cached = cachedPlaylist(1, 2, 3))
        assertEquals(listOf(3L, 1L), detail.songs.map { it.id })
        assertEquals(listOf(3L, 1L), detail.trackIds)
    }

    @Test
    fun explicitEmptyMembershipRejectsStaleEmbeddedAndCachedSongs() = runBlocking {
        val library = playlistClient("""{"id":42,"trackIds":[],"tracks":[{"id":1}]}""")
        assertEquals(emptyList<SearchSong>(), library.playlistDetail(42, cachedPlaylist(1, 2)).songs)
    }

    @Test
    fun matchingPresentationIdDoesNotAuthorizeLocalOrForeignMetadata() = runBlocking {
        val library = playlistClient("""{"id":42,"trackIds":[{"id":1},{"id":2}],"tracks":[{"id":1}]}""")
        val cached = cachedPlaylist(1, 2)
        val local = cached.copy(summary = cached.summary.copy(isMeloXLocal = true))
        assertEquals(listOf(1L), library.playlistDetail(42, local).songs.map { it.id })
        val mismatch = playlistClient("""{"id":99,"trackIds":[{"id":2}]}""")
        assertEquals(true, runCatching { mismatch.playlistDetail(42, cached) }.exceptionOrNull() is IOException)
    }

    @Test
    fun likedSnapshotDoesNotAppendOldFavoritesByCount() = runBlocking {
        val old = NeteaseLibrarySnapshot(emptyList(), cachedPlaylist(7, 8).songs, emptyList(), 12L)
        val snapshot = client { path ->
            when (path) {
                "/weapi/v3/song/detail" -> songs
                "/weapi/play-record/song/list" -> recent
                else -> error(path)
            }
        }.snapshot(42, cachedLibrary = old)
        assertEquals(listOf(7L), snapshot.likedSongs.map { it.id })
        assertEquals("Favorite", snapshot.likedSongs.single().name)
    }

    @Test
    fun missingWebRoutesFallBackToMobileReads() = runBlocking {
        val library = client { path ->
            when (path) {
                "/weapi/v3/song/detail", "/weapi/play-record/song/list" -> missing
                "/eapi/v3/song/detail" -> songs
                "/eapi/play-record/song/list" -> recent
                else -> error("Unexpected request: $path")
            }
        }.snapshot(42)
        assertEquals(listOf(7L), library.likedSongs.map { it.id })
        assertEquals(listOf(8L), library.recentSongs.map { it.id })
        assertEquals(6, requests.size)
    }

    @Test
    fun unavailableHistoryKeepsCachedHistoryAndFreshFavorites() = runBlocking {
        val cached = listOf(SearchSong(9, "Cached", "Artist", "Album", artworkUrl = null))
        val library = client { path ->
            when (path) {
                "/weapi/v3/song/detail" -> songs
                "/weapi/play-record/song/list" -> missing
                "/eapi/play-record/song/list" -> throw IOException("offline")
                else -> error("Unexpected request: $path")
            }
        }.snapshot(42, cachedRecentSongs = cached)
        assertEquals(listOf(12L), library.playlists.map { it.id })
        assertEquals(listOf(7L), library.likedSongs.map { it.id })
        assertEquals(cached, library.recentSongs)
    }

    @Test
    fun emptyHistoryFromServerSupersedesCache() = runBlocking {
        val cached = listOf(SearchSong(9, "Cached", "Artist", "Album", artworkUrl = null))
        val library = client { path ->
            if (path == "/weapi/v3/song/detail") songs else """{"code":200,"data":{"list":[]}}"""
        }.snapshot(42, cachedRecentSongs = cached)
        assertEquals(emptyList<SearchSong>(), library.recentSongs)
        assertEquals(4, requests.size)
    }

    @Test
    fun songDetailAuthFailureIsNotRetriedOrTreatedAsEmptyFavorites() {
        val failure = assertThrows(NeteaseRequestException::class.java) {
            runBlocking { client { """{"code":401,"message":"Login required","private":"hidden"}""" }.snapshot(42) }
        }
        assertEquals(401, failure.code)
        assertFalse(failure.message.orEmpty().contains("hidden"))
        assertEquals("/weapi/v3/song/detail", requests.last())
        assertEquals(3, requests.size)
    }

    @Test
    fun cancelledHistoryReadStillCancelsSnapshot() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                client { path ->
                    if (path == "/weapi/v3/song/detail") songs else throw CancellationException()
                }.snapshot(42)
            }
        }
    }
}
