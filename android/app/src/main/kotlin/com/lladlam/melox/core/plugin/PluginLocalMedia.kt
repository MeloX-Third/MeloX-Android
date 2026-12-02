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
