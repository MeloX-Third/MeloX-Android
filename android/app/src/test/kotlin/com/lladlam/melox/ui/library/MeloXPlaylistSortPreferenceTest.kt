package com.lladlam.melox.ui.library

import com.lladlam.melox.core.account.InMemorySharedPreferences
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicAlbumRef
import com.lladlam.melox.core.music.model.MusicAlbumSummary
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXLegacyUiBridge
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites
import com.lladlam.melox.ui.sonify.library.asSonifyTarget
import com.lladlam.melox.ui.sonify.library.buildSonifyLocalAlbums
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
    }

    // 1012f743 wrote the bridge Long, not the decimal resource ID. Don't derive this fixture from the bridge.
    private val oldLocal42 = "library_playlist_sort:local:-4997917301442138014"
    private val local42 = MusicResourceId(MusicSource.Local, "42")

    private fun bridged(id: MusicResourceId) = MeloXLegacyUiBridge.playlist(MusicPlaylistSummary(id, row.name))

    @Test fun upgradeCopiesTheRecordedLocal42ChoiceOnceAndKeepsTheOldKey() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString(oldLocal42, "Title").apply()
        val summary = bridged(local42)
        val key = CollectionSortKey.detail(summary)
        assertEquals(-4997917301442138014L, summary.id)
        assertEquals("library_playlist_sort:local:42", key.value)

        val saved = key.readPreference(summary, prefs)
        assertEquals(MeloXPlaylistSortMode.Title, saved.mode)
        assertNull(prefs.getString(key.value, null))
        saved.migrateIfAbsent(prefs)
        assertEquals("Title", prefs.getString(key.value, null))
        assertEquals("Title", prefs.getString(oldLocal42, null))
        val reopened = row.copy(isMeloXLocal = true)
        val restored = CollectionSortKey.detail(reopened).readPreference(reopened, prefs)
        assertEquals(MeloXPlaylistSortMode.Title, restored.mode)
        assertNull(restored.migrateTo)
    }

    @Test fun existingOrNewerChoiceWinsAndInvalidLegacyValuesAreNotCopied() {
        val summary = bridged(local42)
        val key = CollectionSortKey.detail(summary)
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString(oldLocal42, "Unknown").apply()
        val invalid = key.readPreference(summary, prefs)
        assertEquals(MeloXPlaylistSortMode.Original, invalid.mode)
        invalid.migrateIfAbsent(prefs)
        assertNull(prefs.getString(key.value, null))

        prefs.edit().putString(oldLocal42, "Title").apply()
        val pending = key.readPreference(summary, prefs)
        prefs.edit().putString(key.value, "Artist").apply()
        pending.migrateIfAbsent(prefs)
        assertEquals(MeloXPlaylistSortMode.Artist, key.readPreference(summary, prefs).mode)
        prefs.edit().putString(key.value, "Original").apply()
        val explicit = key.readPreference(summary, prefs)
        assertEquals(MeloXPlaylistSortMode.Original, explicit.mode)
        assertNull(explicit.migrateTo)
        assertEquals("Title", prefs.getString(oldLocal42, null))
    }

    @Test fun onlyExactLocalNumericBridgeRowsCanImportEvenWhenOtherAliasesExist() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString(oldLocal42, "Title").apply()
        val ids = listOf(MusicResourceId(qq, "42"), MusicResourceId(plugin, "42"), MusicResourceId(MusicSource.Netease, "42")) +
            listOf("042", "+42", "0", "-42", "9223372036854775808", MeloXUnifiedFavorites.PlaylistId).map {
                MusicResourceId(MusicSource.Local, it)
            }
        for (id in ids) {
            val summary = bridged(id)
            prefs.edit().putString(meloXPlaylistSortPreferenceKey(id.sourceId, summary.id), "Artist").apply()
            val key = CollectionSortKey.detail(summary)
            val saved = key.readPreference(summary, prefs)
            assertEquals(key.value, MeloXPlaylistSortMode.Original, saved.mode)
            assertNull(saved.migrateTo)
            assertNull(prefs.getString(key.value, null))
        }
        val exact = bridged(local42)
        for (summary in listOf(exact.copy(providerPlaylist = null, isMeloXLocal = true), exact.copy(id = -7L))) {
            val saved = CollectionSortKey.detail(summary).readPreference(summary, prefs)
            assertEquals(MeloXPlaylistSortMode.Original, saved.mode)
            assertNull(saved.migrateTo)
        }
    }

    @Test fun fullLongIdDoesNotInheritTheChoiceOfItsLowBits() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString(oldLocal42, "Title").apply()
        val summary = bridged(MusicResourceId(MusicSource.Local, "4294967338")) // 2^32 + 42
        val key = CollectionSortKey.detail(summary)
        assertEquals("library_playlist_sort:local:4294967338", key.value)
        assertEquals(MeloXPlaylistSortMode.Original, key.readPreference(summary, prefs).mode)
        prefs.edit().putString("library_playlist_sort:local:${summary.id}", "Album").apply()
        key.readPreference(summary, prefs).migrateIfAbsent(prefs)
        assertEquals("Album", prefs.getString(key.value, null))
        assertNull(prefs.getString("library_playlist_sort:local:42", null))
    }

    @Test fun sameTitleSonifyAlbumAndOtherDetailTypesNeverImportThePlaylistBridgeChoice() {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString(oldLocal42, "Title").apply()
        val summary = bridged(local42)
        val album = MusicAlbumSummary(local42, summary.name).asSonifyTarget()
        val keys = listOf(
            CollectionSortKey.detail(summary, providedSortKey = album.sortKey),
            CollectionSortKey.detail(summary, providedSortKey = CollectionSortKey.artist(local42)),
            CollectionSortKey.detail(summary, providedSortKey = CollectionSortKey.ranking(local42)),
            CollectionSortKey.detail(summary, providedSortKey = CollectionSortKey.playlist(row)),
        )
        for (key in keys) {
            val saved = key.readPreference(summary, prefs)
            assertEquals(key.value, MeloXPlaylistSortMode.Original, saved.mode)
            assertNull(saved.migrateTo)
        }
        prefs.edit().putString(album.sortKey.value, "Artist").apply()
        assertEquals(MeloXPlaylistSortMode.Title, CollectionSortKey.detail(summary).readPreference(summary, prefs).mode)
        assertEquals(MeloXPlaylistSortMode.Artist, album.sortKey.readPreference(summary, prefs).mode)
    }

    @Test fun neteaseAlbumAndPlaylistWithSameIdKeepSeparateChoicesAcrossDetailRoutes() {
        val prefs = InMemorySharedPreferences()
        val playlist = CollectionSortKey.detail(row).value
        val album = CollectionSortKey.detail(row, albumId = row.id).value
        prefs.edit().putString(playlist, "Title").apply()
        assertNull(prefs.getString(album, null))
        prefs.edit().putString(album, "Album").apply()
        val id = MusicResourceId(MusicSource.Netease, "42")
        assertEquals("Title", prefs.getString(providerKey(id), null))
        assertEquals("Album", prefs.getString(CollectionSortKey.detail(row, providerAlbumId = id).value, null))
    }

    @Test fun unifiedFavoritesUsesItsReservedLocalKeyWithOrWithoutBackingSummary() {
        val fallback = row.copy(id = MeloXUnifiedFavorites.LegacyPlaylistId, isMeloXLocal = true)
        val id = MusicResourceId(MusicSource.Local, MeloXUnifiedFavorites.PlaylistId)
        assertEquals("library_playlist_sort:local/${id.value}", providerKey(id))
        assertEquals(CollectionSortKey.playlist(fallback).value, providerKey(id))
        assertNotEquals(providerKey(id), providerKey(MusicResourceId(plugin, id.value)))
    }

    @Test fun sonifyAlbumsKeepSeparateChoicesForSameTitleAndSameIdAcrossSources() {
        val prefs = InMemorySharedPreferences()
        fun key(album: MusicAlbumSummary) = CollectionSortKey.detail(row, providedSortKey = album.asSonifyTarget().sortKey).value
        val first = MusicAlbumSummary(MusicResourceId(plugin, "catalog:/Aa"), row.name)
        val second = first.copy(id = MusicResourceId(plugin, "catalog:/BB")) // Same string hash.
        val otherSource = first.copy(id = MusicResourceId(qq, first.id.value))
        prefs.edit().putString(key(first), "Title").putString(key(second), "Artist")
            .putString(key(otherSource), "Album").apply()

        // Both playlists have the same title and full ID as their respective Sonify albums.
        val pluginPlaylist = providerKey(first.id)
        val qqPlaylist = providerKey(otherSource.id)
        assertNull(prefs.getString(pluginPlaylist, null))
        assertNull(prefs.getString(qqPlaylist, null))
        prefs.edit().putString(pluginPlaylist, "Artist").putString(qqPlaylist, "Title").apply()
        assertEquals("Artist", prefs.getString(pluginPlaylist, null))
        assertEquals("Title", prefs.getString(qqPlaylist, null))
        assertEquals("Title", prefs.getString(key(first.copy(title = "改名")), null))
        assertEquals("Artist", prefs.getString(CollectionSortKey.album(second.id).value, null))
        assertEquals("Album", prefs.getString(CollectionSortKey.album(otherSource.id).value, null))
    }

    @Test fun sonifyLocalAlbumGroupsCarryIdsThroughNavigationEvenWithIdenticalMetadata() {
        val prefs = InMemorySharedPreferences()
        val first = SearchSong(1L, "A", "同一歌手", "同名专辑", albumId = 42L, artworkUrl = null)
        val second = first.copy(id = 2L, albumId = 43L)
        fun keys(songs: List<SearchSong>) = buildSonifyLocalAlbums(songs).associate { album ->
            album.songs.first().albumId to CollectionSortKey.detail(row, providedSortKey = album.asSonifyTarget().sortKey).value
        }
        val before = keys(listOf(first, second))
        prefs.edit().putString(before.getValue(42L), "Title").putString(before.getValue(43L), "Artist").apply()
        val after = keys(listOf(second, first.copy(album = "改名")))
        assertEquals("Title", prefs.getString(after.getValue(42L), null))
        assertEquals("Artist", prefs.getString(after.getValue(43L), null))
    }

    @Test fun sonifyGroupingPreservesOpaqueProviderAlbumIdsBeforeLegacyNumericConversion() {
        val ids = listOf(MusicResourceId(plugin, "042"), MusicResourceId(plugin, "42"), MusicResourceId(qq, "42"))
        val songs = ids.mapIndexed { index, id ->
            MeloXLegacyUiBridge.track(
                MusicTrack(MusicResourceId(id.sourceId, "track$index"), "曲目", emptyList(), MusicAlbumRef(id, "同名专辑")),
            )
        }
        val albums = buildSonifyLocalAlbums(songs)
        assertEquals(ids.map { CollectionSortKey.album(it) }, albums.map { it.asSonifyTarget().sortKey })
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
