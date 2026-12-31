package com.lladlam.melox.ui.podcast

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.network.MeloXPodcastPage
import com.lladlam.melox.core.network.MeloXPodcastProgram

internal data class PodcastProgramPageState(
    val programs: List<MeloXPodcastProgram>,
    val nextOffset: Int,
    val hasMore: Boolean,
)

/**
 * Appends a server page without changing the server order. [requestedOffset] is the
 * actual offset sent to the API, so a page containing duplicates still advances by
 * the number of rows returned rather than by the number of unique rows displayed.
 */
internal fun appendPodcastProgramPage(
    existing: List<MeloXPodcastProgram>,
    page: MeloXPodcastPage<MeloXPodcastProgram>,
    requestedOffset: Int,
): PodcastProgramPageState {
    val merged = (existing + page.values).distinctBy { it.id }
    val nextOffset = requestedOffset + page.values.size
    return PodcastProgramPageState(
        programs = merged,
        nextOffset = nextOffset,
        // A server repeating the same page must not keep the footer fetching forever.
        hasMore = page.hasMore && merged.size > existing.size && nextOffset > requestedOffset,
    )
}

internal data class PodcastProgramQueue(val songs: List<SearchSong>, val selectedIndex: Int)

// Program IDs identify episodes; two episodes may point to the same audio track.
internal fun PodcastProgramPageState.queueFor(programId: Long): PodcastProgramQueue? {
    val songs = ArrayList<SearchSong>(programs.size)
    var selectedIndex = -1
    for (program in programs) {
        val song = program.playbackSong ?: continue
        if (program.id == programId) selectedIndex = songs.size
        songs.add(song)
    }
    return if (selectedIndex < 0) null else PodcastProgramQueue(songs, selectedIndex)
}
