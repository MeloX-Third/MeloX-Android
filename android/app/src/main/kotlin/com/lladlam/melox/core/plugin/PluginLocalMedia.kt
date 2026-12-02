package com.lladlam.melox.core.plugin

import android.content.Context
import android.net.Uri
import com.lladlam.melox.core.provider.local.LocalMusicRepository
import org.json.JSONArray
import org.json.JSONObject

internal class PluginLocalMedia(context: Context) {
    private val repository = LocalMusicRepository(context)

    fun playbackUri(id: String): Uri? {
        if (!id.matches(Regex("[a-f0-9]{64}"))) return null
        return repository.track(id)?.contentUri?.let(Uri::parse)?.takeIf { it.scheme == "content" }
    }

    fun isFavorite(id: String): Boolean = repository.track(id)?.isFavorite == true

    fun setFavorite(id: String, favorite: Boolean) = repository.setFavorite(id, favorite)

    fun lyrics(trackId: String): JSONObject {
        val document = repository.track(trackId)?.cachedLyrics
        val lines = JSONArray()
        val result = JSONObject().put("lines", lines)
        if (document == null) return result
        result.put("isUnsynchronized", document.isUnsynchronized)
        var bytes = 0
        var syllableCount = 0
        for (line in document.lines.sortedBy { it.timeMs }.take(2000)) {
            if (line.timeMs !in 0..86_400_000) continue
            val entry = JSONObject().put("timeMs", line.timeMs).put("text", line.text.take(4096))
            val duration = line.durationMs?.takeIf { it in 0..86_400_000 }
            entry.put("durationMs", duration)
            entry.put("translation", line.translation?.take(4096))
            entry.put("romanization", line.romanization?.take(4096))
            if (!document.isUnsynchronized) {
                val timing = line.syllables.asSequence().filter {
                    it.startTimeMs >= line.timeMs && it.endTimeMs > it.startTimeMs &&
                        it.endTimeMs <= 86_400_000 && (duration == null || it.endTimeMs <= line.timeMs + duration)
                }.take(minOf(512, 8000 - syllableCount)).sortedBy { it.startTimeMs }.toList()
                if (timing.isNotEmpty()) {
                    entry.put("syllables", JSONArray(timing.map {
                        JSONObject().put("text", it.text.take(4096)).put("startTimeMs", it.startTimeMs).put("endTimeMs", it.endTimeMs)
                    }))
                    syllableCount += timing.size
                }
            }
            var size = entry.toString().toByteArray(Charsets.UTF_8).size + 1
            if (bytes + size > 120 * 1024) {
                entry.remove("syllables")
                size = entry.toString().toByteArray(Charsets.UTF_8).size + 1
            }
            if (bytes + size > 120 * 1024) break
            bytes += size
            lines.put(entry)
        }
        return result
    }

    fun search(input: JSONObject): JSONObject {
        val query = input.opt("query") as? String ?: error("INVALID_ARGUMENT")
        val page = input.opt("page") as? Number ?: error("INVALID_ARGUMENT")
        val size = input.opt("pageSize") as? Number ?: error("INVALID_ARGUMENT")
        require(query.length <= 1024 && page.toDouble() == page.toInt().toDouble() && page.toInt() > 0 &&
            size.toDouble() == size.toInt().toDouble() && size.toInt() in 1..100) { "INVALID_ARGUMENT" }
        val keyword = query.trim()
        val records = repository.tracks().filter { record ->
            listOf(record.recognizedTitle, record.recognizedArtist, record.recognizedAlbum,
                record.title, record.displayName, record.artist, record.album)
                .any { it?.contains(keyword, ignoreCase = true) == true }
        }
        val offset = ((page.toLong() - 1) * size.toInt()).coerceAtMost(records.size.toLong()).toInt()
        val items = records.drop(offset).take(size.toInt()).map { record ->
            JSONObject().put("id", record.fileKey)
                .put("title", (record.recognizedTitle ?: record.title).ifBlank { record.displayName }.ifBlank { "未知歌曲" }.take(512))
                .put("artists", JSONArray().put(JSONObject().put("name", (record.recognizedArtist ?: record.artist).ifBlank { "未知歌手" }.take(256))))
                .apply {
                    (record.recognizedAlbum ?: record.album).takeIf(String::isNotBlank)?.let { put("album", JSONObject().put("name", it.take(256))) }
                    record.durationMs.takeIf { it in 1..86_400_000 }?.let { put("durationMs", it) }
                }
        }
        return JSONObject().put("items", JSONArray(items)).put("page", page.toInt()).put("pageSize", size.toInt())
            .put("total", records.size).put("hasMore", offset + items.size < records.size)
    }
}
