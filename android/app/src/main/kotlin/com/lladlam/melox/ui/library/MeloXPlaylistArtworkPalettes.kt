package com.lladlam.melox.ui.library

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.lladlam.melox.core.network.originalCoverUrl
import com.lladlam.melox.ui.player.ArtworkDynamicPalette
import com.lladlam.melox.ui.player.ArtworkDynamicPaletteProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject

internal val LocalMeloXHomeArtworkPalettes = compositionLocalOf<Map<String, ArtworkDynamicPalette>> { emptyMap() }

internal fun playlistArtworkUrl(detailUrl: String?, cardUrl: String?): String? =
    (detailUrl?.takeIf(String::isNotBlank) ?: cardUrl?.takeIf(String::isNotBlank))?.let(::originalCoverUrl)

internal fun playlistThemeFallback(dark: Boolean): MeloXDetailPalette =
    if (dark) MeloXDetailPalette(Color.Black, true) else MeloXDetailPalette(Color.White, false)

internal object MeloXPlaylistArtworkPalettes {
    private const val MemoryLimit = 96
    private const val DiskLimit = 192
    private val memory = object : LinkedHashMap<String, ArtworkDynamicPalette>(MemoryLimit, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArtworkDynamicPalette>): Boolean =
            size > MemoryLimit
    }
    private val diskLock = Any()
    private val preparationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preparing = mutableSetOf<String>()
    private val detailSources = object : LinkedHashMap<Pair<String, String?>, String>(MemoryLimit, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String?>, String>): Boolean =
            size > MemoryLimit
    }
    // Identical URLs share a lock. Warming a list also has a bounded number of concurrent decodes.
    private val loaders = List(4) { Mutex() }

    fun cached(url: String?): ArtworkDynamicPalette? {
        val source = url?.takeIf(String::isNotBlank)?.let(::originalCoverUrl) ?: return null
        return cachedSource(source)
    }

    private fun cachedSource(source: String): ArtworkDynamicPalette? = synchronized(memory) { memory[source] }

    fun forOpening(
        entryKey: String,
        cardUrl: String?,
        detailUrl: String?,
        homePalettes: Map<String, ArtworkDynamicPalette>,
    ): ArtworkDynamicPalette? {
        val previousDetail = synchronized(detailSources) { detailSources[entryKey to cardUrl] }
        val source = detailUrl ?: previousDetail
        return source?.let { homePalettes[it] ?: cachedSource(it) }
            ?: cardUrl?.let { homePalettes[it] ?: cachedSource(it) }
    }

    fun prepareForNextOpening(context: Context, entryKey: String, cardUrl: String?, detailUrl: String?) {
        val lastDetail = synchronized(detailSources) {
            val key = entryKey to cardUrl
            if (detailUrl != null) detailSources[key] = detailUrl
            detailSources[key]
        }
        val source = lastDetail ?: cardUrl ?: return
        if (cachedSource(source) != null || !synchronized(preparing) { preparing.add(source) }) return
        val app = context.applicationContext
        // This job may finish after the detail leaves composition. It only writes the cache.
        preparationScope.launch {
            try {
                runCatching { load(app, source) }
            } finally {
                synchronized(preparing) { preparing.remove(source) }
            }
        }
    }

    suspend fun load(context: Context, url: String?): ArtworkDynamicPalette? {
        val source = url?.takeIf(String::isNotBlank)?.let(::originalCoverUrl) ?: return null
        cachedSource(source)?.let { return it }
        val loader = loaders[Math.floorMod(source.hashCode(), loaders.size)]
        return loader.withLock {
            cachedSource(source)?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val directory = File(context.cacheDir, "playlist_artwork_palettes_v1")
                val target = File(directory, source.encodeUtf8().sha256().hex())
                val file = AtomicFile(target)
                val diskPalette = synchronized(diskLock) {
                    runCatching { decodePlaylistArtworkPalette(file.readFully().decodeToString()) }.getOrNull()
                }
                val palette = diskPalette ?: ArtworkDynamicPaletteProvider.paletteFor(context, source)
                if (palette === ArtworkDynamicPalette.Fallback) return@withContext null
                synchronized(memory) { memory[source] = palette }
                if (diskPalette == null) synchronized(diskLock) {
                    runCatching {
                        val output = file.startWrite()
                        try {
                            output.write(encodePlaylistArtworkPalette(palette).encodeToByteArray())
                            file.finishWrite(output)
                        } catch (failure: Exception) {
                            file.failWrite(output)
                            throw failure
                        }
                        directory.listFiles().orEmpty().sortedByDescending(File::lastModified)
                            .drop(DiskLimit).forEach(File::delete)
                    }
                }
                palette
            }
        }
    }
}

@Composable
internal fun PrewarmPlaylistArtworkPalette(url: String?) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context, url) { MeloXPlaylistArtworkPalettes.load(context, url) }
}

internal fun encodePlaylistArtworkPalette(palette: ArtworkDynamicPalette): String = JSONObject()
    .put("average", palette.average.toArgb())
    .put("luma", palette.luma.toDouble())
    .put("cells", JSONArray(palette.cells.map(Color::toArgb)))
    .toString()

internal fun decodePlaylistArtworkPalette(json: String): ArtworkDynamicPalette? = runCatching {
    val record = JSONObject(json)
    val cells = record.getJSONArray("cells")
    val luma = record.getDouble("luma").toFloat()
    if (cells.length() != 9 || luma !in 0f..1f) return null
    ArtworkDynamicPalette(
        cells = List(cells.length()) { index -> Color(cells.getInt(index)) },
        average = Color(record.getInt("average")),
        luma = luma,
    )
}.getOrNull()
