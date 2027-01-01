package com.lladlam.melox.ui.discovery

import com.lladlam.melox.playback.QueueRequests

internal fun opensHomeSongList(action: String) =
    action == "每日推荐" || action == "热歌榜" || action == "私人雷达"

/** One instance per tap, even when the same detail is reopened before the old request finishes. */
internal class HomeQuickRequest(val action: String, private val queues: QueueRequests, val seedSongId: Long? = null) {
    // Only stable detail lists are reusable. Radio, heart mode and similar tracks generate a new queue.
    val opensList = opensHomeSongList(action)
    val cacheKey: String? get() = action.takeIf { opensList }
    private val playbackRequest = if (opensList) null else queues.begin()

    fun accepts(active: HomeQuickRequest?, currentSongId: Long?): Boolean =
        active === this && (playbackRequest == null || queues.current(playbackRequest)) &&
            (action != "相似歌曲" || seedSongId == currentSongId)
}
