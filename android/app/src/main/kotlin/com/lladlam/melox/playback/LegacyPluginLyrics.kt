package com.lladlam.melox.playback

import android.content.Context
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.plugin.PluginMusicProvider

internal object LegacyPluginLyrics {
    private val qqMusic = LegacyPluginPlayback.Binding(
        MusicSource.QQMusic, "org.melox.qqmusic", Regex("[a-zA-Z0-9]{1,40}"),
        setOf("8fb0fce61acfe4b6f92481ad9a83e135636a355d073131751164b5346f34aeb2"),
        preferenceSuffix = "legacy_lyrics",
    )

    fun forPlugin(source: SourceId) = qqMusic.takeIf { it.source == source }

    fun provider(context: Context, resource: MusicResourceId): PluginMusicProvider? {
        if (resource.sourceId.builtIn != qqMusic.legacy || !qqMusic.accepts(resource.value)) return null
        qqMusic.initialize(context)
        val provider = MeloXMusicProviders.create(context)[qqMusic.source] as? PluginMusicProvider ?: return null
        return provider.takeIf { qqMusic.approved(it.archiveDigest) && it.supports(MusicCapability.Lyrics) }
    }
}
