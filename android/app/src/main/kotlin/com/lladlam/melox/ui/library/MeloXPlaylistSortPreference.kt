package com.lladlam.melox.ui.library

import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXLegacyUiBridge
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

        // A supplied list may have no tracks yet, and its presentation Long is not a resource ID.
        fun detail(
            playlist: NeteasePlaylistSummary,
            albumId: Long? = null,
            providerAlbumId: MusicResourceId? = null,
            providedSortKey: CollectionSortKey? = null,
        ): CollectionSortKey = when {
            providedSortKey != null -> providedSortKey
            providerAlbumId != null -> album(providerAlbumId)
            albumId != null -> album(MusicResourceId(MusicSource.Netease, albumId.toString()))
            else -> playlist(playlist)
        }

        fun playlist(playlist: NeteasePlaylistSummary, source: MusicSource? = null): CollectionSortKey {
            val id = playlist.providerPlaylist?.id ?: run {
                val owner = if (playlist.isMeloXLocal) MusicSource.Local else source ?: MusicSource.Netease
                val value = if (playlist.isMeloXLocal && playlist.id == MeloXUnifiedFavorites.LegacyPlaylistId) {
                    MeloXUnifiedFavorites.PlaylistId
                } else playlist.id.toString()
                MusicResourceId(owner, value)
            }
            // Preserve existing numeric playlist preferences only when the mapping is lossless.
            val owner = id.sourceId.builtIn
            val number = id.value.toLongOrNull()
            return if ((owner == MusicSource.Netease || owner == MusicSource.Local) &&
                number != null && number > 0 && number.toString() == id.value
            ) {
                CollectionSortKey(meloXPlaylistSortPreferenceKey(id.sourceId, number))
            } else {
                CollectionSortKey(resource("playlist", id))
            }
        }

        /**
         * The pre-provider-neutral UI persisted provider playlists under the negative
         * presentation ID produced by [MeloXLegacyUiBridge]. It is safe to read that
         * alias only when the current row carries the exact provider identity; never
         * scan or import arbitrary negative IDs, because they are not reversible.
         */
        fun legacyPlaylistAliases(playlist: NeteasePlaylistSummary): List<String> {
            val provider = playlist.providerPlaylist ?: return emptyList()
            val legacyId = MeloXLegacyUiBridge.playlist(provider).id
            if (legacyId >= 0L) return emptyList()
            return listOf(meloXPlaylistSortPreferenceKey(provider.id.sourceId, legacyId))
        }


        fun album(id: MusicResourceId) = CollectionSortKey(resource("album", id), isAlbum = true)

        // Only for groups without an album ID. Keep metadata in a separate namespace so
        // even a real provider ID equal to the encoded title/artist pair cannot collide.
        fun localAlbum(title: String, artist: String, source: SourceId = SourceId.fromBuiltIn(MusicSource.Local)) =
            CollectionSortKey(resource("album_group", MusicResourceId(source, "${title.length}:$title:$artist")), isAlbum = true)

        fun artist(id: MusicResourceId) = CollectionSortKey(resource("artist", id))
        fun ranking(id: MusicResourceId) = CollectionSortKey(resource("ranking", id))
        fun homeList(action: String) = CollectionSortKey("library_home_sort:netease/$action")
        fun dailyHistory(date: String) = CollectionSortKey("library_daily_history_sort:netease/$date")
    }
}
