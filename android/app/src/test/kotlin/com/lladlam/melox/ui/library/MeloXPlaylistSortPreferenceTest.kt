package com.lladlam.melox.ui.library

import com.lladlam.melox.core.account.InMemorySharedPreferences
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.music.model.MusicAlbumSummary
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXLegacyUiBridge
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites
import com.lladlam.melox.ui.state.RetainedPageStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeloXPlaylistSortPreferenceTest {
    private val qq = SourceId.fromBuiltIn(MusicSource.QQMusic)
    private val plugin = requireNotNull(SourceId.parse("plugin:org.example.music"))
    private val row = NeteasePlaylistSummary(42L, "同名歌单", null, 0, creatorName = "")

    private fun providerKey(id: MusicResourceId): String = CollectionSortKey.playlist(
        row.copy(providerPlaylist = MusicPlaylistSummary(id, row.name)),
    ).value

    @Test fun sourceAndPlaylistIdBothPartitionTheStoredChoice() {
        val prefs = InMemorySharedPreferences()
        val qqKey = providerKey(MusicResourceId(qq, "42"))
        val pluginKey = providerKey(MusicResourceId(plugin, "42"))
        val otherPlaylistKey = providerKey(MusicResourceId(qq, "43"))

        prefs.edit()
            .putString(qqKey, "Title")
            .putString(pluginKey, "Artist")
            .apply()

        assertNotEquals(qqKey, pluginKey)
        assertNotEquals(qqKey, otherPlaylistKey)
        assertEquals(MeloXPlaylistSortMode.Title, MeloXPlaylistSortMode.valueOf(prefs.getString(qqKey, "Original")!!))
        assertEquals(MeloXPlaylistSortMode.Artist, MeloXPlaylistSortMode.valueOf(prefs.getString(pluginKey, "Original")!!))
        assertNull(prefs.getString(otherPlaylistKey, null))
    }

    @Test fun reusedDisplayIdNeverImportsOrOverwritesAnAmbiguousPreference() {
        val prefs = InMemorySharedPreferences()
        val legacy = meloXPlaylistSortPreferenceKey(plugin, row.id)
        prefs.edit().putString(legacy, "Album").apply()
        val first = MusicResourceId(plugin, "Aa")
        val second = MusicResourceId(plugin, "BB") // Same hashCode and same presentation Long.
        assertNull(prefs.getString(providerKey(first), null))
        assertNull(prefs.getString(providerKey(second), null))
        prefs.edit().putString(providerKey(first), "Title").putString(providerKey(second), "Artist").apply()

        val reopened = MeloXLegacyUiBridge.playlist(MusicPlaylistSummary(first, "改名"))
        assertNotEquals(meloXPlaylistSortPreferenceKey(plugin, reopened.id), providerKey(first))
        assertEquals("Title", prefs.getString(CollectionSortKey.playlist(reopened, MusicSource.Local).value, null))
        assertEquals("Artist", prefs.getString(providerKey(second), null))
        assertEquals("Album", prefs.getString(legacy, null))
    }

    @Test fun nativeAndLocalNumericPlaylistsKeepTheirOwnLegacyChoicesAcrossRoutes() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString("library_playlist_sort:local:42", "Title")
            .putString("library_playlist_sort:netease:42", "Artist").apply()
        val local = CollectionSortKey.playlist(row, MusicSource.Local).value
        val native = CollectionSortKey.playlist(row).value
        assertEquals("Title", prefs.getString(local, null))
        assertEquals("Artist", prefs.getString(native, null))
        assertEquals(local, CollectionSortKey.playlist(row.copy(isMeloXLocal = true)).value)
        assertEquals(native, CollectionSortKey.playlist(row, MusicSource.Netease).value)
        assertEquals(native, providerKey(MusicResourceId(MusicSource.Netease, "42")))
        assertEquals(local, providerKey(MusicResourceId(MusicSource.Local, "42")))
        assertNotEquals(local, providerKey(MusicResourceId(MusicSource.Local, "042")))
        assertNotEquals(native, providerKey(MusicResourceId(MusicSource.Netease, "+42")))
        val album = CollectionSortKey.album(MusicResourceId(MusicSource.Netease, "42")).value
        assertNull(prefs.getString(album, null))
        prefs.edit().putString(album, "Album").apply()
        assertEquals("Artist", prefs.getString(native, null))
    }

    @Test fun unifiedFavoritesUsesItsReservedLocalKeyWithOrWithoutBackingSummary() {
        val fallback = row.copy(id = MeloXUnifiedFavorites.LegacyPlaylistId, isMeloXLocal = true)
        val id = MusicResourceId(MusicSource.Local, MeloXUnifiedFavorites.PlaylistId)
        assertEquals(CollectionSortKey.playlist(fallback).value, providerKey(id))
        assertNotEquals(providerKey(id), providerKey(MusicResourceId(plugin, id.value)))
    }

    @Test fun providerAlbumIdentityIgnoresTitleAndDoesNotDependOnTracks() {
        val first = MusicAlbumSummary(MusicResourceId(plugin, "Aa"), "同名专辑")
        val second = first.copy(id = MusicResourceId(plugin, "BB"))
        val otherSource = first.copy(id = MusicResourceId(qq, first.id.value))
        val key = CollectionSortKey.album(first.id).value
        assertNotEquals(key, CollectionSortKey.album(second.id).value)
        assertNotEquals(key, CollectionSortKey.album(otherSource.id).value)
        assertEquals(key, CollectionSortKey.album(first.copy(title = "改名").id).value)
    }

    @Test fun resourceAndLocalAlbumSeparatorsCannotMoveBetweenFields() {
        val plain = requireNotNull(SourceId.parse("plugin"))
        val id = MusicResourceId(plugin, "x:/音乐")
        val shifted = MusicResourceId(plain, "org.example.music:x:/音乐")
        assertNotEquals(providerKey(id), providerKey(shifted))
        assertNotEquals(CollectionSortKey.album(id).value, CollectionSortKey.album(shifted).value)
        assertNotEquals(CollectionSortKey.localAlbum("X", "A").value, CollectionSortKey.localAlbum("X", "B").value)
        assertNotEquals(CollectionSortKey.localAlbum("X:A", "B").value, CollectionSortKey.localAlbum("X", "A:B").value)
    }

    @Test fun retainedDetailRejectsDifferentSourcesTypesAndFullIds() {
        val id = MusicResourceId(plugin, "Aa")
        val store = RetainedPageStateStore()
        val token = store.retain("detail", listOf(providerKey(id)))
        assertEquals("detail", store.restore(token, listOf(providerKey(id))))
        val others = listOf(
            providerKey(MusicResourceId(plugin, "BB")), providerKey(MusicResourceId(qq, "Aa")),
            providerKey(MusicResourceId(requireNotNull(SourceId.parse("plugin:org.example.other")), "Aa")),
            CollectionSortKey.album(id).value, CollectionSortKey.ranking(id).value, CollectionSortKey.artist(id).value,
            CollectionSortKey.dailyHistory("Aa").value, CollectionSortKey.homeList("Aa").value,
        )
        assertEquals(others.size, others.distinct().size)
        others.forEach { assertNull(store.restore(token, listOf(it))) }
    }

    @Test fun missingSourceUsesTheNeteaseCompatibilityNamespace() {
        assertEquals(
            meloXPlaylistSortPreferenceKey(SourceId.fromBuiltIn(MusicSource.Netease), 42L),
            meloXPlaylistSortPreferenceKey(null, 42L),
        )
        assertEquals("library_playlist_sort:netease:42", meloXPlaylistSortPreferenceKey(null, 42L))
    }
}
