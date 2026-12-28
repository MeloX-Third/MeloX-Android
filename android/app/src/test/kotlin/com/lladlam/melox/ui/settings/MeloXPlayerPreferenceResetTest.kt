package com.lladlam.melox.ui.settings

import com.lladlam.melox.core.account.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeloXPlayerPreferenceResetTest {
    @Test fun clearsPlayerOverridesTogetherWithTheirMigrationMarkers() {
        val store = InMemorySharedPreferences()
        store.edit()
            .putString("playback_volume_mode", "Player")
            .putBoolean("playback_show_volume_slider", false)
            .putBoolean("lyrics_translation", false)
            .putString("lyrics_translation_display_mode", "FocusedLine")
            .putFloat("lyrics_font_scale", 1.2f)
            .putInt("lyrics_advance_ms", 800)
            .putBoolean("lyrics_cascade_meilox_curve_v2", true)
            .putInt("player_transition_duration_ms", 270)
            .putBoolean("player_transition_duration_ms__migrated_v3", true)
            .putFloat("player_flowing_brightness", 1.2f)
            .putBoolean("playback_auto_mix", true)
            .apply()

        MeloXSettingsPreferences.clearPlayerPreferences(store)

        assertTrue(store.all.isEmpty())
        assertEquals("System", store.getString("playback_volume_mode", "System"))
        assertTrue(store.getBoolean("playback_show_volume_slider", true))
        assertEquals(.8f, store.getFloat("player_flowing_brightness", .8f), 0f)
    }

    @Test fun repeatedResetKeepsAppearanceUserFilesStorageAndLibraryPreferences() {
        val store = InMemorySharedPreferences()
        store.edit()
            .putString("page_appearance", "Sonify")
            .putString("theme_mode", "Dark")
            .putString("player_custom_background_path", "cover.jpg")
            .putBoolean("download_lyrics", false)
            .putLong("playback_cache_limit_bytes", 1048576L)
            .putLong("playback_sleep_timer_end_epoch_ms", 12345L)
            .putString("library_playlist_sort:netease:42", "Title")
            .putString("library_album_sort:netease/42", "Artist")
            .putString("lyrics_unrelated_future_key", "keep")
            .apply()
        val preserved = store.all.toMap()
        store.edit().putBoolean("lyrics_reduce_motion", true).apply()

        repeat(2) { MeloXSettingsPreferences.clearPlayerPreferences(store) }

        assertFalse(store.contains("lyrics_reduce_motion"))
        assertEquals(preserved, store.all)
    }
}
