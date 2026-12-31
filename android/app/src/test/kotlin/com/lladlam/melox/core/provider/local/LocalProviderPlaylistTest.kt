package com.lladlam.melox.core.provider.local

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.lladlam.melox.core.account.InMemorySharedPreferences
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalProviderPlaylistTest {
    private val context = object : ContextWrapper(null) {
        private val stores = mutableMapOf<String, SharedPreferences>()
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            stores.getOrPut(name) { InMemorySharedPreferences() }
    }
    private val provider = LocalProvider(context)
    private val playlist = MusicPlaylistSummary(MusicResourceId(MusicSource.Local, "42"), "List")
    private val track = MusicTrack(MusicResourceId(MusicSource.Local, "1"), "Song", emptyList())
    private val original = LocalPlaylist("42", "List", listOf("offline", "1"))
    private val repository = LocalMusicRepository(context).apply {
        replaceTracks(listOf(LocalTrackRecord("1", "content://media/1", "1", "Song", "Artist", "Album", 1000, null, 0, 0)))
        savePlaylist(original)
    }

    private fun rejectsForeign(action: suspend () -> Unit) {
        val revision = repository.indexRevision()
        assertThrows(IllegalArgumentException::class.java) { runBlocking { action() } }
        assertEquals(revision, repository.indexRevision())
        assertEquals(listOf(original), repository.playlists())
    }

    @Test fun matchingBareIdCannotDeleteOrEditAnotherSourcesPlaylist() {
        val other = playlist.copy(id = MusicResourceId(MusicSource.Netease, playlist.id.value))
        rejectsForeign { provider.deletePlaylist(other) }
        rejectsForeign { provider.renamePlaylist(other, "Changed") }
        rejectsForeign { provider.playlistDetail(other) }
        rejectsForeign { provider.addTrackToPlaylist(track, other) }
        rejectsForeign { provider.removeTrackFromPlaylist(track, other) }
        rejectsForeign { provider.reorderPlaylistTrack(other, track, 0) }
    }

    @Test fun pluginTrackCannotAliasALocalFileKey() {
        val plugin = requireNotNull(SourceId.parse("plugin:org.example.music"))
        val other = track.copy(id = MusicResourceId(plugin, track.id.value))
        rejectsForeign { provider.addTrackToPlaylist(other, playlist) }
        rejectsForeign { provider.removeTrackFromPlaylist(other, playlist) }
        rejectsForeign { provider.reorderPlaylistTrack(playlist, other, 0) }
        rejectsForeign { provider.setFavorite(other, true) }
        rejectsForeign { provider.isFavorite(other) }
    }

    @Test fun staleAddCannotRecreateDeletedPlaylistOrInsertMissingTrack() {
        val missing = track.copy(id = MusicResourceId(MusicSource.Local, "gone"))
        assertThrows(IllegalStateException::class.java) { runBlocking { provider.addTrackToPlaylist(missing, playlist) } }
        assertEquals(listOf(original), repository.playlists())
        runBlocking { provider.deletePlaylist(playlist) }
        val revision = repository.indexRevision()
        assertThrows(IllegalStateException::class.java) { runBlocking { provider.addTrackToPlaylist(track, playlist) } }
        assertTrue(repository.playlists().isEmpty())
        assertEquals(revision, repository.indexRevision())
    }

    @Test fun localEditsPreserveOfflineMembersAndDuplicateAddIsANoOp() = runBlocking {
        provider.removeTrackFromPlaylist(track, playlist)
        assertEquals(listOf("offline"), repository.playlists().single().trackKeys)
        provider.addTrackToPlaylist(track, playlist)
        val revision = repository.indexRevision()
        provider.addTrackToPlaylist(track, playlist)
        assertEquals(revision, repository.indexRevision())
        assertEquals(original, repository.playlists().single())
    }

    @Test fun unifiedFavoritesStillAcceptCrossSourceTracks() = runBlocking {
        val favorites = playlist.copy(id = MusicResourceId(MusicSource.Local, MeloXUnifiedFavorites.PlaylistId))
        val remote = track.copy(id = MusicResourceId(MusicSource.Netease, track.id.value))
        provider.addTrackToPlaylist(remote, favorites)
        assertEquals(remote.id, provider.playlistDetail(favorites).tracks.single().id)
        provider.removeTrackFromPlaylist(remote, favorites)
        assertTrue(provider.playlistDetail(favorites).tracks.isEmpty())
        assertEquals(listOf(original), repository.playlists())
    }
}
