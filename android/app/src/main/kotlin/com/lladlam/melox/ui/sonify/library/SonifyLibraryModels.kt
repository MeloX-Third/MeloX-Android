/*
 * Sonify library navigation/data models, MeloX-specific.
 *
 * These are presentation-only adapters over MeloX data:
 *   SearchSong / NeteasePlaylistSummary / MeloXAlbumSummary / MusicAlbumSummary
 *   / MusicArtistSummary.
 * No Sonify KugouRepository, DiscoveryObject, MusicLibrary or SettingsLibrary
 * objects are imported.
 */
package com.lladlam.melox.ui.sonify.library

import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicAlbumSummary
import com.lladlam.melox.core.music.model.MusicArtistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.network.MeloXAlbumSummary
import com.lladlam.melox.ui.sonify.AlphabetIndex
import com.lladlam.melox.ui.library.CollectionSortKey

internal data class SonifyAlbumTarget(
    val sortKey: CollectionSortKey,
    val title: String,
    val artistText: String,
    val artworkUrl: String?,
    val neteaseAlbumId: Long? = null,
    val providerAlbum: MusicAlbumSummary? = null,
    val localSongs: List<SearchSong> = emptyList(),
    val trackCount: Int = localSongs.size,
)

internal data class SonifyAlbumData(
    val title: String,
    val artistText: String,
    val artworkUrl: String?,
    val description: String?,
    val songs: List<SearchSong>,
    val trackNumbers: List<Int?> = emptyList(),
    val subscribed: Boolean? = null,
)

internal data class SonifyArtistData(
    val artist: com.lladlam.melox.core.network.MeloXArtistDetail,
    val allSongs: List<SearchSong>,
    val canFollow: Boolean,
)

internal data class SonifyPlaylistData(
    val name: String,
    val artworkUrl: String?,
    val description: String?,
    val songs: List<SearchSong>,
    val trackCount: Int = songs.size,
    val creatorName: String? = null,
    val subscribed: Boolean? = null,
)

internal data class SonifyAlbumCard(
    val title: String,
    val artistText: String,
    val artworkUrl: String?,
    val songCount: Int,
    val target: SonifyAlbumTarget,
)

internal data class SonifyArtistTarget(
    val name: String,
    val artworkUrl: String? = null,
    val neteaseArtistId: Long? = null,
    val providerArtist: MusicArtistSummary? = null,
)

internal data class SonifyLocalAlbum(
    val sortKey: CollectionSortKey,
    val name: String,
    val artistText: String,
    val artworkUrl: String?,
    val songs: List<SearchSong>,
)

// Group and navigate with the same identity. The legacy albumId loses non-numeric
// provider IDs and leading zeroes, so prefer the original album reference.
internal fun buildSonifyLocalAlbums(songs: List<SearchSong>): List<SonifyLocalAlbum> =
    songs.groupBy { song ->
        val source = song.providerTrack?.id?.sourceId ?: SourceId.fromBuiltIn(MusicSource.Local)
        val id = song.providerTrack?.album?.id ?: song.albumId?.let { MusicResourceId(source, it.toString()) }
        if (id != null) CollectionSortKey.album(id)
        else CollectionSortKey.localAlbum(song.album, song.artists, source)
    }.map { (sortKey, grouped) ->
        val first = grouped.first()
        SonifyLocalAlbum(
            sortKey = sortKey,
            name = first.album.ifBlank { "未知专辑" },
            artistText = first.artists.ifBlank { "未知歌手" },
            artworkUrl = grouped.firstNotNullOfOrNull { it.artworkUrl },
            songs = grouped,
        )
    }.sortedBy { it.name.lowercase() }

internal data class SonifyLocalArtist(
    val name: String,
    val artworkUrl: String?,
    val songs: List<SearchSong>,
    val neteaseArtistId: Long? = null,
)

internal data class SonifyPlaylistTarget(
    val summary: NeteasePlaylistSummary,
    val providedSongs: List<SearchSong>? = null,
    val isLikedSongs: Boolean = false,
)

/**
 * Pin the app-owned "我喜欢" playlist first, then sort the remaining playlists
 * alphabetically using the same pinyin-aware sort key as the Sonify index.
 */
internal fun sortSonifyPlaylistsForRail(
    playlists: List<SonifyPlaylistTarget>,
): List<SonifyPlaylistTarget> {
    val (pinned, rest) = playlists.partition { it.summary.isMeloXLocal }
    return pinned + rest.sortedWith(
        compareBy<SonifyPlaylistTarget> { AlphabetIndex.sortKeyOf(it.summary.name) }
            .thenBy { it.summary.name.lowercase() },
    )
}

internal sealed interface SonifyLibraryRoute {
    data object Hub : SonifyLibraryRoute
    data class Songs(
        val title: String,
        val songs: List<SearchSong>,
        val emptyText: String,
    ) : SonifyLibraryRoute

    data object DailyRecommendations : SonifyLibraryRoute
    data object LocalAlbums : SonifyLibraryRoute
    data object CollectedAlbums : SonifyLibraryRoute
    data class Album(val target: SonifyAlbumTarget) : SonifyLibraryRoute
    data object LocalArtists : SonifyLibraryRoute
    data object OnlineArtists : SonifyLibraryRoute
    data class Artist(val target: SonifyArtistTarget) : SonifyLibraryRoute
    data object Playlists : SonifyLibraryRoute
    data object LocalPlaylists : SonifyLibraryRoute
    data object DownloadProgress : SonifyLibraryRoute
    data object OnlinePlaylists : SonifyLibraryRoute
    data class Playlist(val target: SonifyPlaylistTarget) : SonifyLibraryRoute
    data object FavoriteSongs : SonifyLibraryRoute
}

/**
 * 2026-12-16：AM 外观「点封面 -> 详情页」卡片展开的 key / 路由判定。
 *
 * key 必须**两端同源**：列表卡（源）与路由（目标）用同一个字符串，
 * 展开动画期间才能只藏掉「正在飞的那张卡」的封面。
 */
internal fun SonifyPlaylistTarget.expandKey(): String = "playlist-${summary.id}"

internal fun SonifyAlbumTarget.expandKey(): String = "album-${neteaseAlbumId ?: title}"

/** 会走「卡片展开」覆盖层（而不是整页滑动）的详情路由。 */
internal val SonifyLibraryRoute.isCardExpandDetail: Boolean
    get() = this is SonifyLibraryRoute.Playlist || this is SonifyLibraryRoute.Album

internal fun SonifyLibraryRoute.expandKey(): String? = when (this) {
    is SonifyLibraryRoute.Playlist -> target.expandKey()
    is SonifyLibraryRoute.Album -> target.expandKey()
    else -> null
}

internal fun SonifyLocalAlbum.asSonifyTarget(): SonifyAlbumTarget = SonifyAlbumTarget(
    sortKey = sortKey,
    title = name,
    artistText = artistText,
    artworkUrl = artworkUrl,
    localSongs = songs,
)

internal fun MeloXAlbumSummary.asSonifyTarget(): SonifyAlbumTarget = SonifyAlbumTarget(
    sortKey = CollectionSortKey.album(MusicResourceId(MusicSource.Netease, id.toString())),
    title = name,
    artistText = artistText,
    artworkUrl = artworkUrl,
    neteaseAlbumId = id,
)

internal fun MusicAlbumSummary.asSonifyTarget(): SonifyAlbumTarget = SonifyAlbumTarget(
    sortKey = CollectionSortKey.album(id),
    title = title,
    artistText = artists.joinToString(" / ") { it.name }.ifBlank { "未知歌手" },
    artworkUrl = artworkUrl,
    providerAlbum = this,
    trackCount = trackCount?.toInt() ?: 0,
)

internal fun MusicArtistSummary.asSonifyTarget(): SonifyArtistTarget = SonifyArtistTarget(
    name = name,
    artworkUrl = artworkUrl,
    providerArtist = this,
)
