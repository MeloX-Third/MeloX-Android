package com.lladlam.melox.core.provider.spotify

import android.content.Context
import com.lladlam.melox.core.music.model.*
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginAccountVault
import com.lladlam.melox.core.plugin.PluginMusicProvider
import com.lladlam.melox.playback.LegacyPluginPlayback.Binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object LegacySpotifySearch {
    const val DIGEST = "ff6fff0f43116d5809b1f4c582c401bc8cdfc754519ebe864f24ab5676e38c28"
    private val spotifyId = Regex("[A-Za-z0-9]{22}")
    val binding = Binding(MusicSource.Spotify, "org.melox.spotify", spotifyId, setOf(DIGEST), "legacy_song_search")

    suspend fun search(context: Context, query: String, page: Int, size: Int): MusicPage<MusicTrack>? =
        withContext(Dispatchers.IO) {
            val keyword = query.trim()
            if (keyword.length !in 1..1024 || page < 1 || size !in 1..50) return@withContext null
            binding.initialize(context)
            if (!binding.enabled.value) return@withContext null
            try {
                val legacy = SpotifySessionStore.read(context)
                if (!legacy.isLoggedIn || legacy.accountId.isBlank()) return@withContext null
                val registry = MeloXMusicProviders.create(context)
                val plugin = registry[binding.source] as? PluginMusicProvider ?: return@withContext null
                if (!binding.approved(plugin.archiveDigest) || !plugin.supports(MusicCapability.Search) ||
                    !plugin.supports(MusicCapability.Library)) return@withContext null
                val vault = PluginAccountVault(context, binding.source)
                val stamp = vault.sessionStamp() ?: return@withContext null
                if (stamp.substringBefore('\n').isBlank()) return@withContext null
                fun current() = binding.approved(plugin.archiveDigest) && registry[binding.source] === plugin &&
                    vault.sessionStamp() == stamp && SpotifySessionStore.read(context) == legacy
                if (plugin.accountSummary(::current)?.id != legacy.accountId || !current()) return@withContext null
                val result = plugin.searchSongs(keyword, page, size, ::current)
                if (!current()) return@withContext null
                result.copy(items = result.items.map(::legacyTrack))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    internal fun legacyTrack(track: MusicTrack): MusicTrack {
        fun map(id: MusicResourceId): MusicResourceId {
            require(id.sourceId == binding.source && spotifyId.matches(id.value))
            return MusicResourceId(MusicSource.Spotify, id.value)
        }
        return track.copy(
            id = map(track.id),
            artists = track.artists.map { it.copy(id = it.id?.let(::map)) },
            album = track.album?.let { album -> album.copy(id = album.id?.let(::map), artworkUrl = album.artworkUrl ?: track.artworkUrl) },
            availability = if (track.availability == TrackAvailability.Unknown) TrackAvailability.Playable else track.availability,
            providerMetadata = ProviderTrackMetadata.Spotify(track.id.value, track.isrc),
            bestQuality = AudioQualityTier.High,
            bestBitrate = 320_000,
        )
    }
}
