package com.lladlam.melox.core.provider.local

import android.content.Context
import com.lladlam.melox.core.music.model.MusicPage
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginMusicProvider
import com.lladlam.melox.playback.LegacyPluginPlayback
import kotlinx.coroutines.CancellationException

internal object LegacyLocalPlugin {
    private const val archive = "9c202f6067cbae34766baece64bf4d91950c28fda4e5139280780a990d0b63e3"
    val search = binding("legacy_search")
    val favorites = binding("legacy_favorites")
    val playlists = binding("legacy_playlists")

    private fun binding(suffix: String) = LegacyPluginPlayback.Binding(
        MusicSource.Local, "org.melox.local", Regex("[0-9a-f]{64}"), setOf(archive),
        preferenceSuffix = suffix,
    )

    fun provider(context: Context, binding: LegacyPluginPlayback.Binding, capability: MusicCapability): PluginMusicProvider? {
        binding.initialize(context)
        if (!binding.enabled.value) return null
        val provider = MeloXMusicProviders.create(context)[binding.source] as? PluginMusicProvider ?: return null
        return provider.takeIf { binding.approved(it.archiveDigest) && it.supports(capability) }
    }

    suspend fun <T> readOrFallback(read: suspend () -> T): T? = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** Translate the old absolute window into bounded plugin requests, including unaligned pages. */
    suspend fun searchPage(
        page: Int,
        size: Int,
        fetch: suspend (Int, Int) -> MusicPage<MusicTrack>,
    ): MusicPage<MusicResourceId> = window(page, size, fetch) { track ->
        check(track.id.sourceId == search.source && search.accepts(track.id.value))
        track.id
    }

    suspend fun <T, R> window(
        page: Int,
        size: Int,
        fetch: suspend (Int, Int) -> MusicPage<T>,
        map: (T) -> R,
    ): MusicPage<R> {
        require(page > 0 && size in 1..1000)
        val offset = (page.toLong() - 1) * size
        val chunk = minOf(size, 50)
        val first = offset / chunk + 1
        val last = (offset + size - 1) / chunk + 1
        require(last <= Int.MAX_VALUE)
        val items = ArrayList<R>()
        val seen = HashSet<R>()
        var total: Long? = null
        for (current in first..last) {
            val response = fetch(current.toInt(), chunk)
            val count = requireNotNull(response.total)
            check(count >= 0 && (total == null || total == count))
            total = count
            val start = (current - 1) * chunk
            check(response.items.size.toLong() == (count - start).coerceIn(0, chunk.toLong()))
            check(response.hasMore == (start + response.items.size < count))
            val skip = (offset - start).coerceAtLeast(0).toInt()
            for (item in response.items.drop(skip).take(size - items.size)) {
                val value = map(item)
                check(seen.add(value))
                items += value
            }
            if (!response.hasMore) break
        }
        return MusicPage(items, page, size, requireNotNull(total))
    }
}
