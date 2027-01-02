package com.lladlam.melox.playback

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.lladlam.melox.lan.MeloXLanRelayDataSource
import com.lladlam.melox.core.download.MeloXDownloadStore
import com.lladlam.melox.core.download.MeloXProviderDownloadStore
import com.lladlam.melox.core.network.NeteaseSearchClient
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.remoteconfig.MeloXRemoteConfigPolicy
import com.lladlam.melox.core.music.provider.ThirdPartyMusicSourceConsentStore

@OptIn(UnstableApi::class)
internal class MediaInputs(
    val resolver: NeteasePlaybackResolver,
    val playback: ResolvedMediaSources,
    val prefetcher: MeloXMediaPrefetcher,
    val downloads: MeloXDownloadStore,
    val providers: MeloXProviderDownloadStore,
) {
    fun local(item: MediaItem): android.net.Uri? {
        item.localConfiguration?.uri?.let { if (it.scheme == "file" || it.scheme == "content") return it }
        val id = PlaybackTrackIdentity.fromMediaItem(item) ?: return null
        return PlaybackTrackIdentity.neteaseNumericId(item)?.let(downloads::localPlaybackUri)
            ?: providers.localPlaybackUri(id)
    }
}

@OptIn(UnstableApi::class)
internal fun Context.createMediaInputs(manual: Boolean = false): MediaInputs {
    val httpFactory = com.lladlam.melox.core.network.MeloXCountedDataSourceFactory(
        OkHttpDataSource.Factory(com.lladlam.melox.core.network.MeloXHttpClient.thirdPartyAndMedia)
            .setDefaultRequestProperties(
                mapOf(
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36",
                    "Referer" to "https://music.163.com/",
                ),
            ),
        com.lladlam.melox.core.network.MeloXNetworkCategory.Playback,
    )
    val downloadStore = MeloXDownloadStore.get(this)
    val providerDownloadStore = MeloXProviderDownloadStore.get(this)
    ProviderPlaybackRuntime.initialize(this)
    val crossProviderFallback = CrossProviderPlaybackFallbackResolver(
        enabledProvider = {
            CrossProviderPlaybackPreferences.enabled(this@createMediaInputs) &&
                MeloXRemoteConfigPolicy.capabilityEnabled(
                    this@createMediaInputs,
                    "cross_provider_fallback",
                )
        },
        registryProvider = ProviderPlaybackRuntime::registryOrNull,
        cacheIdentityProvider = {
            CrossProviderPlaybackFallbackResolver.EligibleSources
                .sortedBy(MusicSource::storageValue)
                .joinToString("|") { source ->
                    "${source.storageValue}:${ProviderPlaybackRuntime.authKey(source)}"
                }
        },
        eventLogger = { message -> Log.i("MediaInputs", "Cross-provider fallback: $message") },
        fallbackConfigProvider = {
            MeloXRemoteConfigPolicy.activeConfig(this@createMediaInputs).fallback
        },
    )
    val cookieProvider = { com.lladlam.melox.core.provider.netease.neteasePlaybackCookie(this@createMediaInputs) }
    // 🔴 第三方脚本音源播放兜底（2026-10-20 恢复）。`c8465c2`（merge 上游 0.6.5 / fork public
    // upload）把 `ProviderPlaybackResolver` 的 lxUserPlayback 接线删了，官方失败时第三方脚本
    // 不再参与播放（只有歌词解析还在用 `LxUserPlaybackResolver`）。这里把延迟构造的 resolver
    // 传回播放链，恢复 0.5.2 行为；`thirdPartySourcesEnabled` 开关仍由服务端策略决定。
    val lxUserPlayback = LxUserPlaybackResolver(this)
    // 自定义解析接口（pyncmd / GD Studio 形态）。与 LX 脚本同级，只在网易云官方明确
    // 不可播时兜底；地址/音源/音质由用户在 设置→音乐服务 里配置，默认公共实例。
    val pyncmdPlayback = PyncmdPlaybackResolver(this)
    // 2026-12-17：B站本地通道已移除（原 BilibiliPlaybackResolver）。B站现在只在
    // 跨平台链里参与，用的是合进 ThirdPartyArbiter.accuracy 的那套判据，不再双跑。
    // 上游 0.7.0 新增的统一第三方解析器（CHKSZ + 用户导入的 LX 脚本）。与本地通道
    // 并存：播放链先跑本地裁决层（pyncmd / LX，见 ThirdPartyFallbackCoordinator），
    // 全失败后再跑上游兜底链（跨平台官方 → 这一层），上游新增的 CHKSZ 通道由此可达。
    val thirdPartyResolver = ThirdPartyPlaybackResolver(
        context = this,
        enabledProvider = { ThirdPartyMusicSourceConsentStore.enabled(this@createMediaInputs) },
        membershipOnlyProvider = {
            ThirdPartyMusicSourceConsentStore.membershipFallbackOnly(this@createMediaInputs)
        },
        pluginResolvers = {
            ProviderPlaybackRuntime.registryOrNull()
                ?.enabledDynamicProviders()
                ?.filterIsInstance<com.lladlam.melox.core.plugin.PluginMusicProvider>()
                ?.filter { it.supports(com.lladlam.melox.core.music.provider.MusicCapability.Resolver) }
                .orEmpty()
        },
    )
    val playbackResolver = NeteasePlaybackResolver(
        cookieProvider = cookieProvider,
        client = NeteaseSearchClient(cookieProvider = cookieProvider),
        localSourceProvider = { songId ->
            downloadStore.localPlaybackUri(songId) ?: providerDownloadStore.localPlaybackUri(
                MusicResourceId(MusicSource.Netease, songId.toString()),
            )
        },
        providerLocalSourceProvider = providerDownloadStore::localPlaybackUri,
        crossProviderFallback = crossProviderFallback,
        lxUserPlayback = lxUserPlayback,
        pyncmdPlayback = pyncmdPlayback,
        thirdPartyResolver = thirdPartyResolver,
        // 只能拿到试听片段时的提示（换不到完整音频 / 未开启跨平台获取）。
        previewOnlyNotice = if (manual) null else { track ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(
                    this@createMediaInputs,
                    "「${track.title}」只有试听片段，可在 设置 → 播放 打开“从其他平台获取不可用资源”",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        },
        providerPlaybackEnabled = { source ->
            MeloXRemoteConfigPolicy.providerPlaybackEnabled(this@createMediaInputs, source)
        },
        thirdPartySourcesEnabled = { ThirdPartyMusicSourceConsentStore.enabled(this@createMediaInputs) },
        thirdPartyOnlyForMembership = { ThirdPartyMusicSourceConsentStore.membershipFallbackOnly(this@createMediaInputs) },
    )
    val defaultUpstream = DefaultDataSource.Factory(this, httpFactory)
    // 上游插件网络策略层：对插件媒体的每次 socket 打开做配额/401/403/410 处理
    //（见 [PluginMediaDataSource]）。普通非插件 URL 原样回落给 Default。
    val upstream = androidx.media3.datasource.DataSource.Factory { PluginMediaDataSource(defaultUpstream) }
    val playbackCache = MeloXMediaCache.get(this)
    // ⚠ 顺序很重要（2026-10-24 实测 bug）：缓存必须放在「解析之后」。
    //   旧顺序是 Cache -> Resolving -> Default，cache key 取的是 `melox:qq_music:<id>`
    //   这种「歌曲 id」；而解析出来的直链（B站/QQ 带签名）每次都会变。
    //   于是「上一次选错的音频」一旦写进缓存，之后即使解析已经修好，同一个 key
    //   仍然命中旧内容 —— 用户表现为「清了数据就正常」。现在 cache key 变成解析后的
    //   直链，解析结果一变 key 就变，不会再复用旧内容。
    // 上游 0.7.0 新增的局域网中继层（`melox-lan://`，见 [MeloXLanRelayDataSource]）挂在
    // 缓存与真实网络源之间（与上游的位置一致）：中继 URL 走它的裸 socket 并同样进缓存，
    // 普通 URL 原样转发给 Default。解析（Resolving）仍在最外层 —— 见上面的 2026-10-24 修复，
    // cache key 必须取解析后的直链而不是 `melox://` 音轨 id。
    val lanAware = MeloXLanRelayDataSource.Factory(upstream)
    val pluginAwareCache = ResolvedMediaSources.create(playbackCache, lanAware, playbackResolver)
    // Only HTTP reads count bytes. Cache hits never reach this Prefetch scope.
    val prefetchUpstream = com.lladlam.melox.core.network.MeloXCountedDataSourceFactory(
        lanAware,
        com.lladlam.melox.core.network.MeloXNetworkCategory.Prefetch,
        scopeOnly = true,
    )
    fun backgroundSources(purpose: MediaReadPurpose) =
        ResolvedMediaSources.create(playbackCache, prefetchUpstream) { spec ->
            playbackResolver.resolveDataSpec(spec, purpose)
        }
    val mediaPrefetcher = MeloXMediaPrefetcher(
        analysisDirectory = java.io.File(cacheDir, "automix_analysis"),
        prefetchSources = backgroundSources(MediaReadPurpose.Prefetch),
        analysisSources = backgroundSources(MediaReadPurpose.Analysis),
    )
    return MediaInputs(playbackResolver, pluginAwareCache, mediaPrefetcher, downloadStore, providerDownloadStore)
}
