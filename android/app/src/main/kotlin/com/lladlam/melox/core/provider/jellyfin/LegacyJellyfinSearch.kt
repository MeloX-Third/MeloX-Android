package com.lladlam.melox.core.provider.jellyfin

import android.content.Context
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginLan
import com.lladlam.melox.core.plugin.PluginMusicProvider
import com.lladlam.melox.playback.LegacyPluginPlayback
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object LegacyJellyfinSearch {
    val binding = LegacyPluginPlayback.Binding(
        MusicSource.Jellyfin, "org.melox.jellyfin", Regex("[A-Za-z0-9_-]{1,128}"),
        setOf("f8425a680f1070c7817eb471eb823cfc2b8cd9997c841b73fed02c14ddcf5b96"),
        preferenceSuffix = "legacy_catalog_search",
    )

    internal fun sameLibrary(legacy: JellyfinSession, pluginUser: String, pluginBase: String?): Boolean {
        if (!legacy.isLoggedIn || legacy.userId != pluginUser) return false
        val old = legacy.baseUrl.toHttpUrlOrNull() ?: return false
        val current = pluginBase?.toHttpUrlOrNull() ?: return false
        return old == current && old.username.isEmpty() && old.password.isEmpty() &&
            old.query == null && old.fragment == null
    }

    fun legacyId(id: MusicResourceId): MusicResourceId {
        require(id.sourceId == binding.source && binding.accepts(id.value))
        return MusicResourceId(binding.legacy, id.value)
    }

    fun pluginId(id: MusicResourceId): MusicResourceId {
        require(id.sourceId.builtIn == binding.legacy && binding.accepts(id.value))
        return MusicResourceId(binding.source, id.value)
    }

    fun legacyTrack(track: MusicTrack): MusicTrack = track.copy(
        id = legacyId(track.id),
        artists = track.artists.map { it.copy(id = it.id?.let(::legacyId)) },
        album = track.album?.let { it.copy(id = it.id?.let(::legacyId)) },
    )

    /** Keep the legacy offset when the requested page needs two V1 calls. */
    internal fun detailWindow(page: Int, size: Int): Pair<List<Int>, Int> {
        require(page > 0 && size in 1..200)
        val chunks = if (size <= 100) 1 else if (size % 2 == 0) 2 else 3
        val chunk = size / chunks
        require(chunk * chunks == size && page.toLong() * chunks <= Int.MAX_VALUE)
        val last = page * chunks
        return ((last - chunks + 1)..last).toList() to chunk
    }

    suspend fun <T> read(
        context: Context?,
        session: () -> JellyfinSession,
        capability: MusicCapability,
        fetch: suspend (PluginMusicProvider) -> T,
    ): T? {
        if (context == null) return null
        binding.initialize(context)
        if (!binding.enabled.value) return null
        val legacy = session().takeIf { it.isLoggedIn } ?: return null
        val registry = MeloXMusicProviders.create(context)
        val plugin = registry[binding.source] as? PluginMusicProvider ?: return null
        if (!binding.approved(plugin.archiveDigest) || !plugin.supports(capability)) return null
        val lan = PluginLan(context, plugin.manifest)
        return try {
            val stamp = lan.stamp()
            if (stamp.second == null) return null
            val account = plugin.accountSummary() ?: return null
            fun isCurrent() = registry[binding.source] === plugin && binding.approved(plugin.archiveDigest) &&
                lan.stamp() == stamp && session() == legacy
            if (!sameLibrary(legacy, account.id, account.subtitle) || !isCurrent()) return null
            fetch(plugin).takeIf { isCurrent() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
