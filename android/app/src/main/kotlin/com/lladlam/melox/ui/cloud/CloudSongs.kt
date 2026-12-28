package com.lladlam.melox.ui.cloud

import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.network.MeloXCloudPage
import com.lladlam.melox.core.network.MeloXCloudSong
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val CloudMaximumPages = 100

internal data class CloudPlayRequest(val token: Long, val query: String, val cloudId: Long) {
    fun playIfCurrent(
        loaded: CloudSongs,
        currentQuery: String,
        isCurrent: (Long) -> Boolean,
        play: (List<SearchSong>, Int) -> Unit,
    ) {
        if (!isCurrent(token) || query != currentQuery.trim() || loaded.page.hasMore) return
        val matches = loaded.matching(query)
        // Different cloud entries can refer to the same underlying playback ID.
        val index = matches.indexOfFirst { it.id == cloudId }
        if (index >= 0) play(matches.map(MeloXCloudSong::song), index)
    }
}

/** The API offset counts returned rows, not the number of distinct cloud IDs in the UI. */
internal data class CloudSongs(
    val page: MeloXCloudPage,
    val nextOffset: Int = page.values.size,
) {
    fun matching(query: String): List<MeloXCloudSong> = if (query.isEmpty()) page.values else page.values.filter {
        it.song.name.contains(query, ignoreCase = true) ||
            it.song.artists.contains(query, ignoreCase = true) ||
            it.song.album.contains(query, ignoreCase = true)
    }

    fun without(target: MeloXCloudSong): CloudSongs {
        val remaining = page.values.filterNot { it.id == target.id }
        if (remaining.size == page.values.size) return this
        return CloudSongs(
            page.copy(
                values = remaining,
                totalCount = (page.totalCount - 1).coerceAtLeast(0),
                usedBytes = (page.usedBytes - target.fileSize).coerceAtLeast(0L),
            ),
            nextOffset - 1,
        )
    }
}

/** Commit each good page for retry, but never report a truncated scan as complete. */
internal suspend fun CloudSongs.loadMore(
    all: Boolean,
    fetch: suspend (offset: Int) -> MeloXCloudPage,
    publish: (CloudSongs) -> Unit,
): CloudSongs {
    var loaded = this
    var pages = 0
    while (loaded.page.hasMore) {
        if (pages++ >= CloudMaximumPages) throw IOException()
        val next = fetch(loaded.nextOffset)
        currentCoroutineContext().ensureActive()
        val merged = (loaded.page.values + next.values).distinctBy(MeloXCloudSong::id)
        if (merged.size <= loaded.page.values.size) throw IOException()
        if (!next.hasMore && merged.size < next.totalCount) throw IOException()
        loaded = CloudSongs(next.copy(values = merged), loaded.nextOffset + next.values.size)
        publish(loaded)
        if (!all) break
    }
    if (all && loaded.page.values.size < loaded.page.totalCount) throw IOException()
    return loaded
}
