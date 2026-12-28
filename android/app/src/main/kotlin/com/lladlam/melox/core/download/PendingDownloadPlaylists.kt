package com.lladlam.melox.core.download

import java.util.concurrent.ConcurrentHashMap

data class MeloXDownloadPlaylistRef(
    val id: Long,
    val name: String,
    val artworkUrl: String? = null,
)

/** Playlist membership survives a pause, but not cancellation or a failed transfer. */
internal class PendingDownloadPlaylists {
    private val bySong = ConcurrentHashMap<Long, List<MeloXDownloadPlaylistRef>>()

    fun add(songId: Long, ref: MeloXDownloadPlaylistRef) {
        bySong.compute(songId) { _, previous ->
            val refs = previous.orEmpty()
            if (refs.any { it.id == ref.id }) refs else refs + ref
        }
    }

    fun snapshot(songId: Long): List<MeloXDownloadPlaylistRef> = bySong[songId].orEmpty()

    fun onTransferEnded(songId: Long, paused: Boolean) {
        if (!paused) remove(songId)
    }

    fun remove(songId: Long): List<MeloXDownloadPlaylistRef> = bySong.remove(songId).orEmpty()

    fun forgetPlaylist(playlistId: Long) {
        for (songId in bySong.keys) {
            bySong.computeIfPresent(songId) { _, refs ->
                refs.filterNot { it.id == playlistId }.takeIf { it.isNotEmpty() }
            }
        }
    }

    fun clear() = bySong.clear()
}
