package com.lladlam.melox.core.plugin

import android.content.Context
import android.net.Uri
import com.lladlam.melox.core.provider.local.LocalMusicRepository
import com.lladlam.melox.core.provider.local.LocalPlaylist
import com.lladlam.melox.core.provider.local.LocalTrackRecord
import com.lladlam.melox.core.music.provider.MeloXUnifiedFavorites
import java.util.UUID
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
        return page(records, page.toInt(), size.toInt(), ::track)
    }

    fun playlists(method: String, args: JSONArray): Any = repository.transaction {
        val playlists = repository.playlists().filter { it.id != MeloXUnifiedFavorites.PlaylistId }
        fun lookup(index: Int = 0): LocalPlaylist = playlists.firstOrNull { it.id == args.getString(index) } ?: error("NOT_FOUND")
        fun name(index: Int): String = args.getString(index).trim().also { require(it.isNotEmpty() && it.length <= 4096) }
        when (method) {
            "playlists", "writablePlaylists" -> page(playlists, args.getInt(0), args.getInt(1), ::summary)
            "searchPlaylists" -> page(playlists.filter { it.name.contains(args.getString(0).trim(), ignoreCase = true) }, args.getInt(1), args.getInt(2), ::summary)
            "playlistDetail" -> {
                val playlist = lookup()
                val indexed = repository.tracks().associateBy { it.fileKey }
                val members = playlist.trackKeys.distinct().mapNotNull(indexed::get)
                val tracks = page(members, args.getInt(1), args.getInt(2), ::track)
                val items = tracks.getJSONArray("items")
                val memberIds = JSONArray()
                for (i in 0 until items.length()) memberIds.put(items.getJSONObject(i).getString("id"))
                JSONObject().put("summary", summary(playlist).put("trackCount", members.size)).put("tracks", tracks).put("memberIds", memberIds)
            }
            "createPlaylist" -> LocalPlaylist(UUID.randomUUID().toString(), name(0)).also(repository::savePlaylist).let(::summary)
            "renamePlaylist" -> lookup().let { repository.savePlaylist(it.copy(name = name(1))); JSONObject.NULL }
            "deletePlaylist" -> lookup().let { repository.removePlaylist(it.id); JSONObject.NULL }
            "addTrackToPlaylist" -> {
                val playlist = lookup(1)
                val id = args.getJSONObject(0).getString("id")
                require(repository.track(id) != null) { "NOT_FOUND" }
                repository.savePlaylist(playlist.copy(trackKeys = (playlist.trackKeys + id).distinct()))
                JSONObject.NULL
            }
            "removePlaylistMember" -> lookup().let {
                repository.savePlaylist(it.copy(trackKeys = it.trackKeys.filterNot { key -> key == args.getString(1) }))
                JSONObject.NULL
            }
            "movePlaylistMember" -> lookup().let {
                val keys = it.trackKeys.toMutableList()
                val member = args.getString(1)
                val anchorId = args.getString(2)
                require(member != anchorId && keys.count { key -> key == member } == 1 &&
                    keys.count { key -> key == anchorId } == 1) { "INVALID_ARGUMENT" }
                keys.remove(member)
                val anchor = keys.indexOf(anchorId)
                keys.add(anchor + if (args.getBoolean(3)) 0 else 1, member)
                repository.savePlaylist(it.copy(trackKeys = keys))
                JSONObject.NULL
            }
            else -> error("UNSUPPORTED_OPERATION")
        }
    }

    private fun summary(playlist: LocalPlaylist): JSONObject = JSONObject().put("id", playlist.id)
        .put("title", playlist.name.take(4096)).put("trackCount", playlist.trackKeys.size).put("isEditable", true)

    private fun track(record: LocalTrackRecord): JSONObject =
        JSONObject().put("id", record.fileKey)
            .put("title", (record.recognizedTitle ?: record.title).ifBlank { record.displayName }.ifBlank { "未知歌曲" }.take(512))
            .put("artists", JSONArray().put(JSONObject().put("name", (record.recognizedArtist ?: record.artist).ifBlank { "未知歌手" }.take(256))))
            .apply {
                (record.recognizedAlbum ?: record.album).takeIf(String::isNotBlank)?.let { put("album", JSONObject().put("name", it.take(256))) }
                record.durationMs.takeIf { it in 1..86_400_000 }?.let { put("durationMs", it) }
            }

    private fun <T> page(records: List<T>, page: Int, size: Int, encode: (T) -> JSONObject): JSONObject {
        require(page > 0 && size in 1..100)
        val offset = ((page.toLong() - 1) * size).coerceAtMost(records.size.toLong()).toInt()
        val items = records.drop(offset).take(size).map(encode)
        return JSONObject().put("items", JSONArray(items)).put("page", page).put("pageSize", size)
            .put("total", records.size).put("hasMore", offset + items.size < records.size)
    }

    companion object {
        val playlistMethods = setOf("playlists", "writablePlaylists", "searchPlaylists", "playlistDetail", "createPlaylist",
            "renamePlaylist", "deletePlaylist", "addTrackToPlaylist", "removePlaylistMember", "movePlaylistMember")
    }
}
