package com.lladlam.melox.playback

import android.content.Context
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginMusicProvider

internal object LegacyPluginLyrics {
    private val bindings = listOf(
        LegacyPluginPlayback.Binding(
            MusicSource.QQMusic, "org.melox.qqmusic", Regex("[a-zA-Z0-9]{1,40}"),
            setOf("8fb0fce61acfe4b6f92481ad9a83e135636a355d073131751164b5346f34aeb2"),
            preferenceSuffix = "legacy_lyrics",
        ),
        LegacyPluginPlayback.Binding(
            MusicSource.Netease, "org.melox.netease", Regex("[1-9][0-9]{0,19}"),
            setOf("03013fca4fef1cff9ed734ee315551d1ade9b2c51a03039c53765594343425df"),
            preferenceSuffix = "legacy_lyrics",
        ),
    )

    fun forPlugin(source: SourceId) = bindings.firstOrNull { it.source == source }

    fun provider(context: Context, resource: MusicResourceId): PluginMusicProvider? {
        val binding = bindings.firstOrNull { it.legacy == resource.sourceId.builtIn } ?: return null
        if (!binding.accepts(resource.value)) return null
        binding.initialize(context)
        val provider = MeloXMusicProviders.create(context)[binding.source] as? PluginMusicProvider ?: return null
        return provider.takeIf { binding.approved(it.archiveDigest) && it.supports(MusicCapability.Lyrics) }
    }
}
