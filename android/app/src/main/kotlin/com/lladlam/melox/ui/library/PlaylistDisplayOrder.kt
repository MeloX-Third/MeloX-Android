package com.lladlam.melox.ui.library

import com.lladlam.melox.core.model.SearchSong

/** Sort the view, never the playlist. Equal keys must retain every original occurrence. */
internal fun MeloXPlaylistSortMode.displayOrder(songs: List<SearchSong>): List<SearchSong> {
    if (songs.size < 2) return songs
    val groupBy = when (this) {
        MeloXPlaylistSortMode.Original -> return songs
        MeloXPlaylistSortMode.Title -> null
        MeloXPlaylistSortMode.Artist -> SearchSong::artists
        MeloXPlaylistSortMode.Album -> SearchSong::album
    }
    // Compose calls this on the UI thread. Normalize each field once per row rather
    // than allocating lowercase strings on every comparison of a large playlist.
    val rows = songs.mapTo(ArrayList(songs.size)) { song ->
        val title = song.name.lowercase()
        SortRow(song, groupBy?.get(song)?.lowercase() ?: title, title)
    }
    rows.sortWith(compareBy(SortRow::primary, SortRow::title))
    return rows.map { it.song }
}

private class SortRow(val song: SearchSong, val primary: String, val title: String)
