package com.lladlam.melox.core.provider.kugou

import com.lladlam.melox.core.music.model.MusicAlbumRef
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class LegacyKugouSearchTest {
    @Test fun eachEditionKeepsTheExactLegacyFileAndAlbumTrackIds() {
        val hash = "A".repeat(32)
        for (route in listOf(LegacyKugouSearch.standard, LegacyKugouSearch.lite)) {
            val track = MusicTrack(
                MusicResourceId(route.source, hash), "Song", emptyList(),
                album = MusicAlbumRef(MusicResourceId(route.source, "42"), "Album"),
                albumTrackId = "9007199254740993",
            )
            val legacy = LegacyKugouSearch.legacyTrack(route, track)
            assertEquals(MusicResourceId(route.legacy, hash), legacy.id)
            assertEquals(MusicResourceId(route.legacy, "42"), legacy.album?.id)
            assertEquals(ProviderTrackMetadata.Kugou(hash, 9007199254740993L, "42"), legacy.providerMetadata)
            assertThrows(IllegalArgumentException::class.java) {
                LegacyKugouSearch.legacyTrack(route, track.copy(albumTrackId = null))
            }
        }
    }

    @Test fun legacySearchRequiresReleasesThatPreserveGroupedVersions() {
        assertFalse(LegacyKugouSearch.standard.isTrusted(LegacyKugouSearch.STANDARD_DIGEST))
        assertFalse(LegacyKugouSearch.lite.isTrusted(LegacyKugouSearch.LITE_DIGEST))
        assertTrue(LegacyKugouSearch.standard.isTrusted(LegacyKugouSearch.STANDARD_GROUPED_DIGEST))
        assertTrue(LegacyKugouSearch.lite.isTrusted(LegacyKugouSearch.LITE_GROUPED_DIGEST))
        assertFalse(LegacyKugouSearch.lite.isTrusted(LegacyKugouSearch.STANDARD_GROUPED_DIGEST))
    }

}
