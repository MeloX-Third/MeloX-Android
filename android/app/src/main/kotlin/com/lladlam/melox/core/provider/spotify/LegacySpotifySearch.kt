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
    const val CATALOG_DIGEST = "a3cbf2a2c1d290a2781f0069b9b8cd52abd11be347a020288ff341ae09f0b44b"
    private val spotifyId = Regex("[A-Za-z0-9]{22}")
    val binding = Binding(MusicSource.Spotify, "org.melox.spotify", spotifyId, setOf(DIGEST, CATALOG_DIGEST), "legacy_song_search")
    val catalog = Binding(MusicSource.Spotify, "org.melox.spotify", spotifyId, setOf(CATALOG_DIGEST), "legacy_catalog_search")

    suspend fun search(context: Context, query: String, page: Int, size: Int): MusicPage<MusicTrack>? =
        searchPage(context, binding, MusicCapability.Search, query, page, size,
            { q, p, n, current -> searchSongs(q, p, n, current) }, ::legacyTrack)

    suspend fun playlists(context: Context, query: String, page: Int, size: Int) =
        searchPage(context, catalog, MusicCapability.Playlists, query, page, size,
            { q, p, n, current -> searchPlaylists(q, p, n, current) }) { it.copy(id = legacyId(it.id)) }

    suspend fun albums(context: Context, query: String, page: Int, size: Int) =
        searchPage(context, catalog, MusicCapability.Albums, query, page, size,
            { q, p, n, current -> searchAlbums(q, p, n, current) }) { album ->
            album.copy(id = legacyId(album.id), artists = album.artists.map { it.copy(id = it.id?.let(::legacyId)) })
        }

    suspend fun artists(context: Context, query: String, page: Int, size: Int) =
        searchPage(context, catalog, MusicCapability.Artists, query, page, size,
            { q, p, n, current -> searchArtists(q, p, n, current) }) { it.copy(id = legacyId(it.id)) }

    private suspend fun <T> searchPage(
        context: Context, route: Binding, capability: MusicCapability, query: String, page: Int, size: Int,
        read: suspend PluginMusicProvider.(String, Int, Int, () -> Boolean) -> MusicPage<T>,
        map: (T) -> T,
    ): MusicPage<T>? {
        val keyword = query.trim()
        if (keyword.length !in 1..1024 || page < 1 || size !in 1..50) return null
        return readScoped(context, route, capability) { current ->
            val result = read(keyword, page, size, current)
            result.copy(items = result.items.map(map))
        }
    }

    internal suspend fun <T> readScoped(
        context: Context, route: Binding, capability: MusicCapability,
        read: suspend PluginMusicProvider.(() -> Boolean) -> T,
    ): T? = withContext(Dispatchers.IO) {
            route.initialize(context)
            if (!route.enabled.value) return@withContext null
            try {
                val legacy = SpotifySessionStore.read(context)
                if (!legacy.isLoggedIn || legacy.accountId.isBlank()) return@withContext null
                val registry = MeloXMusicProviders.create(context)
                val plugin = registry[route.source] as? PluginMusicProvider ?: return@withContext null
                if (!route.approved(plugin.archiveDigest) || !plugin.supports(capability) ||
                    !plugin.supports(MusicCapability.Library)) return@withContext null
                val vault = PluginAccountVault(context, route.source)
                val stamp = vault.sessionStamp() ?: return@withContext null
                if (stamp.substringBefore('\n').isBlank()) return@withContext null
                fun current() = route.approved(plugin.archiveDigest) && registry[route.source] === plugin &&
                    vault.sessionStamp() == stamp && SpotifySessionStore.read(context) == legacy
                if (plugin.accountSummary(::current)?.id != legacy.accountId || !current()) return@withContext null
                plugin.read(::current).takeIf { current() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    internal fun legacyId(id: MusicResourceId): MusicResourceId {
        require(id.sourceId == binding.source && spotifyId.matches(id.value))
        return MusicResourceId(MusicSource.Spotify, id.value)
    }

    internal fun legacyTrack(track: MusicTrack): MusicTrack {
        return track.copy(
            id = legacyId(track.id),
            artists = track.artists.map { it.copy(id = it.id?.let(::legacyId)) },
            album = track.album?.let { album -> album.copy(id = album.id?.let(::legacyId), artworkUrl = album.artworkUrl ?: track.artworkUrl) },
            availability = if (track.availability == TrackAvailability.Unknown) TrackAvailability.Playable else track.availability,
            providerMetadata = ProviderTrackMetadata.Spotify(track.id.value, track.isrc),
            bestQuality = AudioQualityTier.High,
            bestBitrate = 320_000,
        )
    }
}
