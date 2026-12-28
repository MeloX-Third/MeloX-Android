package com.lladlam.melox.ui.library

import android.content.SharedPreferences
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXLegacyUiBridge
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites

/** Legacy format for playlists whose actual identity is a numeric ID, not a UI hash. */
internal fun meloXPlaylistSortPreferenceKey(sourceId: SourceId?, playlistId: Long): String =
    "library_playlist_sort:${sourceId?.value ?: "netease"}:$playlistId"

private fun MusicResourceId.positiveNumericId(): Long? =
    value.toLongOrNull()?.takeIf { it > 0 && it.toString() == value }

internal data class PlaylistSortPreference(val mode: MeloXPlaylistSortMode, val migrateTo: String? = null) {
    fun migrateIfAbsent(prefs: SharedPreferences) {
        val key = migrateTo ?: return
        // A menu selection may have landed between composition and the effect. Keep the old key for rollback.
        if (!prefs.contains(key)) prefs.edit().putString(key, mode.name).apply()
    }
}

/** One identity for both retained detail state and the persisted sort choice. */
internal data class CollectionSortKey(val value: String, val isAlbum: Boolean = false) {
    fun readPreference(playlist: NeteasePlaylistSummary, prefs: SharedPreferences): PlaylistSortPreference {
        val legacy = if (prefs.contains(value)) null else legacyPlaylistAlias(playlist)
        val stored = runCatching { prefs.getString(legacy ?: value, null) }.getOrNull()
        val mode = MeloXPlaylistSortMode.entries.firstOrNull { it.name == stored }
            ?: return PlaylistSortPreference(MeloXPlaylistSortMode.Original)
        return PlaylistSortPreference(mode, if (legacy != null) value else null)
    }

    private fun legacyPlaylistAlias(playlist: NeteasePlaylistSummary): String? {
        val provider = playlist.providerPlaylist ?: return null
        val id = provider.id
        if (id.sourceId.builtIn != MusicSource.Local) return null
        val number = id.positiveNumericId() ?: return null
        // The same summary can also back an album or a supplied list. Check the resolved detail key.
        if (value != meloXPlaylistSortPreferenceKey(id.sourceId, number)) return null
        val bridgeId = MeloXLegacyUiBridge.playlist(provider).id
        // Never infer identity from a negative Long, or reuse the range of old album/artist hashCode IDs.
        if (playlist.id != bridgeId || bridgeId >= Int.MIN_VALUE.toLong()) return null
        return meloXPlaylistSortPreferenceKey(id.sourceId, bridgeId)
    }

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
            val number = id.positiveNumericId()
            return if ((owner == MusicSource.Netease || owner == MusicSource.Local) && number != null) {
                CollectionSortKey(meloXPlaylistSortPreferenceKey(id.sourceId, number))
            } else {
                CollectionSortKey(resource("playlist", id))
            }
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
