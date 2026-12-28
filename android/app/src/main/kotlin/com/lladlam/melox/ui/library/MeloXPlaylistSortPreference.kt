package com.lladlam.melox.ui.library

import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites

/** Legacy format for playlists whose actual identity is a numeric ID, not a UI hash. */
internal fun meloXPlaylistSortPreferenceKey(sourceId: SourceId?, playlistId: Long): String =
    "library_playlist_sort:${sourceId?.value ?: "netease"}:$playlistId"

/** One identity for both retained detail state and the persisted sort choice. */
internal data class CollectionSortKey(val value: String, val isAlbum: Boolean = false) {
    companion object {
        // SourceId excludes '/', even for plugin:... sources. The opaque resource ID is
        // the entire remaining suffix, so '/' and ':' inside it need no escaping.
        private fun resource(kind: String, id: MusicResourceId) =
            "library_${kind}_sort:${id.sourceId.value}/${id.value}"

        fun playlist(playlist: NeteasePlaylistSummary, source: MusicSource? = null): CollectionSortKey {
            val id = playlist.providerPlaylist?.id
            if (id == null) {
                val owner = if (playlist.isMeloXLocal) MusicSource.Local else source
                return CollectionSortKey(meloXPlaylistSortPreferenceKey(owner?.let(SourceId::fromBuiltIn), playlist.id))
            }
            // Only reuse a legacy key when the mapping is lossless and independent of the
            // route's presentation ID. Never import a hashed ID shared by unrelated rows.
            val owner = id.sourceId.builtIn
            val number = id.value.toLongOrNull()
            val legacyId = when {
                owner == MusicSource.Local && id.value == MeloXUnifiedFavorites.PlaylistId ->
                    MeloXUnifiedFavorites.LegacyPlaylistId
                (owner == MusicSource.Netease || owner == MusicSource.Local) &&
                    number != null && number > 0 && number.toString() == id.value -> number
                else -> null
            }
            return CollectionSortKey(
                if (legacyId != null) meloXPlaylistSortPreferenceKey(id.sourceId, legacyId)
                else resource("playlist", id),
            )
        }

        fun album(id: MusicResourceId) = CollectionSortKey(resource("album", id), isAlbum = true)

        // Local groups have no provider ID. Prefix the title length to distinguish
        // ("X:A", "B") from ("X", "A:B") even when both fields contain separators.
        fun localAlbum(title: String, artist: String) =
            CollectionSortKey("library_local_album_sort:${title.length}:$title:$artist", isAlbum = true)

        fun artist(id: MusicResourceId) = CollectionSortKey(resource("artist", id))
        fun ranking(id: MusicResourceId) = CollectionSortKey(resource("ranking", id))
        fun homeList(action: String) = CollectionSortKey("library_home_sort:netease/$action")
        fun dailyHistory(date: String) = CollectionSortKey("library_daily_history_sort:netease/$date")
    }
}
