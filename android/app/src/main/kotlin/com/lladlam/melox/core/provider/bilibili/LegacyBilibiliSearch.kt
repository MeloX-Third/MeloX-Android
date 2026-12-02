package com.lladlam.melox.core.provider.bilibili

import android.content.Context
import com.lladlam.melox.core.music.model.AudioQualityTier
import com.lladlam.melox.core.music.model.MusicPage
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import com.lladlam.melox.core.music.model.TrackAvailability
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginAccountVault
import com.lladlam.melox.core.plugin.PluginMusicProvider
import com.lladlam.melox.playback.LegacyPluginPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object LegacyBilibiliSearch {
    val binding = LegacyPluginPlayback.Binding(
        MusicSource.Bilibili, "org.melox.bilibili", Regex("BV[A-Za-z0-9]{10}:[1-9][0-9]{0,15}"),
        setOf("7eee5ca254a2cac8901b61640a9cb000a0d1a09b8fee71efb16db53bf0c66c05"),
        preferenceSuffix = "legacy_guest_search",
    )

    suspend fun search(
        context: Context,
        query: String,
        page: Int,
        pageSize: Int,
        legacyIsGuest: () -> Boolean,
    ): MusicPage<MusicTrack>? = withContext(Dispatchers.IO) {
        binding.initialize(context)
        if (!binding.enabled.value || !legacyIsGuest()) return@withContext null
        if (window(page, pageSize) == null) return@withContext null
        val registry = MeloXMusicProviders.create(context)
        val plugin = registry[binding.source] as? PluginMusicProvider ?: return@withContext null
        if (!binding.approved(plugin.archiveDigest) || !plugin.supports(MusicCapability.Search)) return@withContext null
        val vault = PluginAccountVault(context, plugin.sourceId)
        try {
            val stamp = vault.sessionStamp()
            if (!stamp?.substringBefore('\n').isNullOrEmpty()) return@withContext null
            fun isCurrent() = legacyIsGuest() && vault.sessionStamp() == stamp &&
                registry[binding.source] === plugin && binding.approved(plugin.archiveDigest)
            loadPage(page, pageSize) { index, size ->
                plugin.searchSongs(query, index, size, ::isCurrent)
            }?.takeIf { isCurrent() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun window(page: Int, pageSize: Int): Pair<IntRange, Int>? {
        if (page <= 0 || pageSize !in 1..50) return null
        // The released plugin translates these sizes into contiguous upstream windows.
        val size = listOf(5, 4, 2, 1).first { pageSize % it == 0 }
        val chunks = pageSize / size
        if (chunks > 10 || page.toLong() * chunks > Int.MAX_VALUE) return null
        val last = page * chunks
        return ((last - chunks + 1)..last) to size
    }

    internal suspend fun loadPage(
        page: Int,
        pageSize: Int,
        fetch: suspend (Int, Int) -> MusicPage<MusicTrack>,
    ): MusicPage<MusicTrack>? {
        val (pages, size) = window(page, pageSize) ?: return null
        val tracks = mutableListOf<MusicTrack>()
        var hasMore = false
        for (index in pages) {
            val result = fetch(index, size)
            tracks += result.items.map(::legacyTrack)
            hasMore = result.hasMore
            if (!hasMore) break
        }
        // A whole window of filtered/failed rows cannot advance the legacy UI reliably.
        if (tracks.isEmpty() && hasMore) return null
        return MusicPage(tracks, page, pageSize, hasMore = hasMore)
    }

    private fun legacyTrack(track: MusicTrack): MusicTrack {
        require(track.id.sourceId == binding.source && binding.accepts(track.id.value))
        val (bvid, cid) = requireNotNull(BilibiliProvider.parseIdentity(track.id.value))
        return track.copy(
            id = MusicResourceId(binding.legacy, track.id.value),
            availability = TrackAvailability.Playable,
            providerMetadata = ProviderTrackMetadata.Bilibili(bvid, cid),
            bestQuality = AudioQualityTier.High,
            bestBitrate = 192_000,
        )
    }
}
