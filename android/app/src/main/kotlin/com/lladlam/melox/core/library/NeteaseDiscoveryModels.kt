package com.lladlam.melox.core.library
import com.lladlam.melox.core.model.SearchSong

data class NeteaseHomePodcast(
    val id: Long,
    val name: String,
    val artworkUrl: String?,
    val programId: Long? = null,
    val playbackSong: SearchSong? = null,
)
data class NeteaseHomeContent(
    val playlists: List<NeteasePlaylistSummary>,
    val newSongs: List<SearchSong>,
    val recentlyTrending: List<SearchSong> = emptyList(),
    val tailoredSongs: List<SearchSong> = emptyList(),
    val chartPlaylists: List<NeteasePlaylistSummary> = emptyList(),
    val radarPlaylists: List<NeteasePlaylistSummary> = emptyList(),
    val personalPlaylists: List<NeteasePlaylistSummary> = emptyList(),
    val regionalSongs: List<SearchSong> = emptyList(),
    val roamingSongs: List<SearchSong> = emptyList(),
    val similarSongs: List<SearchSong> = emptyList(),
    val podcasts: List<NeteaseHomePodcast> = emptyList(),
)

internal data class CachedHomeSection<T>(
    val value: T,
    val savedAtMillis: Long,
    val localDay: String,
    val palettes: Map<String, String>,
)

internal const val HomeSectionFreshMillis = 30 * 60 * 1_000L

internal fun CachedHomeSection<*>.isFresh(daily: Boolean, today: String, nowMillis: Long): Boolean =
    if (daily) localDay == today else nowMillis - savedAtMillis in 0 until HomeSectionFreshMillis
