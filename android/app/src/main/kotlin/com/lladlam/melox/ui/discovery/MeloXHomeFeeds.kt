package com.lladlam.melox.ui.discovery

import android.content.Context
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.dailyhistory.MeloXDailyClock
import com.lladlam.melox.core.library.CachedHomeSection
import com.lladlam.melox.core.library.NeteaseHomeContent
import com.lladlam.melox.core.library.NeteaseLibraryCache
import com.lladlam.melox.core.library.NeteaseLibraryClient
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.library.decodeNeteaseHomeContent
import com.lladlam.melox.core.library.decodePlaylists
import com.lladlam.melox.core.library.decodeSongs
import com.lladlam.melox.core.library.encodeNeteaseHomeContent
import com.lladlam.melox.core.library.encodePlaylists
import com.lladlam.melox.core.library.encodeSongs
import com.lladlam.melox.core.library.isFresh
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MeloXTrackJson
import com.lladlam.melox.core.music.model.MusicHomeFeed
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicRankingSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.music.provider.HomeFeedCapability
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.ProviderAccountManager
import com.lladlam.melox.ui.library.MeloXPlaylistArtworkPalettes
import com.lladlam.melox.ui.library.decodePlaylistArtworkPalette
import com.lladlam.melox.ui.library.encodePlaylistArtworkPalette
import com.lladlam.melox.ui.library.playlistArtworkUrl
import com.lladlam.melox.ui.player.ArtworkDynamicPalette
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class PreparedHomeSection<T>(val value: T, val palettes: Map<String, ArtworkDynamicPalette>)

/** Keep the feed and any available cover colours in the same cached section. */
internal class MeloXHomeSection<T>(
    private val context: Context,
    private val key: String,
    private val daily: Boolean,
    private val decode: (JSONObject) -> T,
    private val encode: (T) -> JSONObject,
    private val artwork: (T) -> List<String?>,
    private val legacy: (suspend () -> CachedHomeSection<T>?)? = null,
) {
    private val cache = NeteaseLibraryCache(context)

    private fun sources(value: T): List<String> = artwork(value)
        .mapNotNull { playlistArtworkUrl(null, it) }
        .distinct()

    private fun CachedHomeSection<T>.prepared(): PreparedHomeSection<T> {
        val colors = palettes.mapNotNull { (url, json) ->
            decodePlaylistArtworkPalette(json)?.let { url to it }
        }.toMap()
        return PreparedHomeSection(value, colors)
    }

    suspend fun cached(): PreparedHomeSection<T>? = cache.loadHomeSection(key, decode)?.prepared()

    suspend fun refresh(load: suspend () -> T): PreparedHomeSection<T> = cache.withHomeSectionLock(key) {
        val today = MeloXDailyClock.todayKey()
        val now = System.currentTimeMillis()
        val saved = cache.loadHomeSection(key, decode)
        val previous = saved?.prepared()
        if (previous != null && saved.isFresh(daily, today, now)) {
            return@withHomeSectionLock previous
        }
        val pendingKey = "$key:pending"
        try {
            // A slow or failed artwork request must not refetch the feed on the next entry.
            val fetched = if (saved?.isFresh(daily, today, now) == true) saved else {
                val pending = cache.loadHomeSection(pendingKey, decode)?.takeIf { it.isFresh(daily, today, now) }
                pending ?: run {
                    val old = if (saved == null) legacy?.invoke() else null
                    val entry = old?.takeIf { it.isFresh(daily, today, now) } ?: loadHomeResult {
                        CachedHomeSection(load(), System.currentTimeMillis(), today, emptyMap())
                    }.getOrElse { error -> old ?: throw error }
                    entry.also {
                        cache.saveHomeSection(pendingKey, it, encode)
                    }
                }
            }
            val palettes = coroutineScope {
                sources(fetched.value).map { url ->
                    async {
                        val palette = previous?.palettes?.get(url) ?: withTimeoutOrNull(4_000L) {
                            loadHomeResult { MeloXPlaylistArtworkPalettes.load(context, url) }.getOrNull()
                        }
                        palette?.let { url to it }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
            cache.saveHomeSection(
                key,
                fetched.copy(palettes = palettes.mapValues { encodePlaylistArtworkPalette(it.value) }),
                encode,
            )
            cache.deleteHomeSection(pendingKey)
            PreparedHomeSection(fetched.value, palettes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            previous ?: throw error
        }
    }
}

internal class NeteaseHomeFeeds(private val context: Context, private val cookie: String) {
    val client = NeteaseLibraryClient(cookieProvider = { cookie }, context = context.applicationContext)

    val recommendations = MeloXHomeSection(
        context, "netease:daily:$cookie", true,
        { decodePlaylists(it.getJSONArray("playlists")) },
        { JSONObject().put("playlists", encodePlaylists(it)) },
        { it.map(NeteasePlaylistSummary::coverUrl) },
    )
    val dailySongs = MeloXHomeSection<List<SearchSong>>(
        context, "netease:daily-songs:$cookie", true,
        { decodeSongs(it.getJSONArray("songs")) },
        { JSONObject().put("songs", encodeSongs(it)) },
        { listOf(it.firstOrNull()?.artworkUrl) },
    )

    fun regular(area: String, podcasts: Boolean) = MeloXHomeSection(
        context, "netease:regular:$cookie:$area:$podcasts", false,
        ::decodeNeteaseHomeContent, ::encodeNeteaseHomeContent,
        { content: NeteaseHomeContent ->
            (content.chartPlaylists + content.radarPlaylists + content.personalPlaylists).map(NeteasePlaylistSummary::coverUrl)
        },
        legacy = { NeteaseLibraryCache(context).loadLegacyHomeSection("${cookie.hashCode()}_${area}_$podcasts") },
    )

    suspend fun refreshRecommendations() = recommendations.refresh {
        client.homeRecommendedPlaylists().also {
            if (it.isEmpty()) throw IOException("暂未获取到每日推荐歌单")
        }
    }

    suspend fun refreshDailySongs() = dailySongs.refresh {
        client.dailyRecommendedSongs().also {
            if (it.isEmpty()) throw IOException("暂未获取到每日推荐歌曲")
        }
    }
}

internal class ProviderHomeFeeds(context: Context, source: MusicSource, account: ProviderAccountManager.AccountState) {
    private val scope = "provider:${source.storageValue}:${account.loggedIn}:${account.accountId.orEmpty()}"

    val recommendations = MeloXHomeSection(
        context, "$scope:daily", true, ::decodeProviderHome, ::encodeProviderHome,
        { feed -> feed.recommendedPlaylists.map(MusicPlaylistSummary::artworkUrl) },
    )
    val regular = MeloXHomeSection(
        context, "$scope:regular", false, ::decodeProviderHome, ::encodeProviderHome,
        { feed -> feed.rankings.map(MusicRankingSummary::artworkUrl) },
    )

    suspend fun refreshRecommendations(home: HomeFeedCapability) = recommendations.refresh {
        val playlists = home.homeFeed(12, 0, 0).recommendedPlaylists
        if (playlists.isEmpty()) throw IOException("暂未获取到每日推荐歌单")
        MusicHomeFeed(recommendedPlaylists = playlists)
    }
}

internal suspend fun prewarmDailyHome(context: Context, source: MusicSource, neteaseCookie: String) = withContext(Dispatchers.IO) {
    if (source == MusicSource.Netease) {
        val feeds = NeteaseHomeFeeds(context, neteaseCookie)
        launchHomePrewarm { feeds.refreshRecommendations() }
        if (NeteaseSessionStore.containsMusicU(neteaseCookie)) launchHomePrewarm { feeds.refreshDailySongs() }
    } else {
        val home = MeloXMusicProviders.create(context)[source] as? HomeFeedCapability ?: return@withContext
        val account = ProviderAccountManager(context).state(source)
        launchHomePrewarm { ProviderHomeFeeds(context, source, account).refreshRecommendations(home) }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchHomePrewarm(load: suspend () -> Unit) = launch {
    loadHomeResult(load)
}

internal suspend fun <T> loadHomeResult(load: suspend () -> T): Result<T> = try {
    Result.success(load())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}

private fun encodeProviderHome(feed: MusicHomeFeed): JSONObject = JSONObject()
    .put("playlists", JSONArray(feed.recommendedPlaylists.map {
        encodeId(it.id).put("title", it.title).put("artwork", it.artworkUrl)
            .put("creator", it.creatorName).put("description", it.description)
            .put("tracks", it.trackCount).put("plays", it.playCount).put("editable", it.isEditable)
    }))
    .put("songs", JSONArray(feed.newSongs.map(MeloXTrackJson::encode)))
    .put("rankings", JSONArray(feed.rankings.map {
        encodeId(it.id).put("title", it.title).put("artwork", it.artworkUrl).put("subtitle", it.subtitle)
            .put("preview", JSONArray(it.previewTracks.map(MeloXTrackJson::encode)))
    }))

private fun decodeProviderHome(data: JSONObject): MusicHomeFeed = MusicHomeFeed(
    recommendedPlaylists = data.getJSONArray("playlists").objects().map {
        MusicPlaylistSummary(
            id = decodeId(it),
            title = it.getString("title"),
            artworkUrl = it.stringOrNull("artwork"),
            creatorName = it.stringOrNull("creator"),
            description = it.stringOrNull("description"),
            trackCount = if (it.has("tracks")) it.getInt("tracks") else null,
            playCount = if (it.has("plays")) it.getLong("plays") else null,
            isEditable = if (it.has("editable")) it.getBoolean("editable") else null,
        )
    },
    newSongs = data.getJSONArray("songs").objects().mapNotNull(MeloXTrackJson::decode),
    rankings = data.getJSONArray("rankings").objects().map {
        MusicRankingSummary(
            id = decodeId(it),
            title = it.getString("title"),
            artworkUrl = it.stringOrNull("artwork"),
            subtitle = it.stringOrNull("subtitle"),
            previewTracks = it.getJSONArray("preview").objects().mapNotNull(MeloXTrackJson::decode),
        )
    },
)

private fun encodeId(id: MusicResourceId) = JSONObject().put("source", id.sourceId.value).put("id", id.value)
private fun decodeId(data: JSONObject) =
    MusicResourceId(requireNotNull(SourceId.parse(data.getString("source"))), data.getString("id"))

private fun JSONArray.objects() = List(length(), ::getJSONObject)
private fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)
