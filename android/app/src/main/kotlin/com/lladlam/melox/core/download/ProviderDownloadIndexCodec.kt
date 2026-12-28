package com.lladlam.melox.core.download

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Unknown rows and per-record fields survive writes. Only explicit removal drops an identity. */
internal object ProviderDownloadIndexCodec {
    // Length prefix scopes an opaque ID even when source and resource both contain colons.
    fun key(source: String, resource: String) = "download/v2/${source.length}:$source$resource"
    fun identity(value: JSONObject): String? = if (value.opt("source") is String && value.opt("id") is String)
        key(value.getString("source"), value.getString("id")) else null

    /** Positive, unique ownership is required before treating a retry as complete. */
    fun uniqueOwner(rows: JSONArray, key: String, fileName: String, uri: String?): Boolean {
        var found = false
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: return false
            val owner = identity(row) ?: return false
            val file = row.opt("fileName") as? String ?: return false
            val external = when (val v = row.opt("storageUri")) {
                null, "" -> null
                is String -> v
                else -> return false
            }
            if (row.has("track") && row.optJSONObject("track")?.let(::identity) != owner) return false
            if (owner == key) {
                if (found || file != fileName || external != uri) return false
                found = true
            } else if (file == fileName || (uri != null && uri == external)) return false
        }
        return found
    }

    /** Read-only legacy lyric lookup: refuse duplicate stems/aliases, opaque rows or uncertain names. */
    fun legacyLyricOwners(rows: JSONArray, tasks: JSONArray = JSONArray()): Map<String, String> {
        val entries = (0 until rows.length()).map { i ->
            val row = rows.optJSONObject(i) ?: return emptyMap()
            val owner = identity(row) ?: return emptyMap()
            if (row.has("track") && row.optJSONObject("track")?.let(::identity) != owner) return emptyMap()
            val file = row.opt("fileName") as? String ?: return emptyMap()
            Triple(owner, row.getString("source") + ":" + row.getString("id"), file.substringBefore('.'))
        }
        val aliases = entries.groupingBy { it.second }.eachCount()
        val files = entries.groupingBy { it.third }.eachCount()
        val taskOwners = (0 until tasks.length()).map { i ->
            val row = tasks.optJSONObject(i) ?: return emptyMap()
            val owner = identity(row) ?: return emptyMap()
            if (row.optJSONObject("track")?.let(::identity) != owner) return emptyMap()
            row.getString("source") + ":" + row.getString("id") to owner
        }.groupBy({ it.first }, { it.second })
        return entries.filter {
            aliases[it.second] == 1 && files[it.third] == 1 && taskOwners[it.second].orEmpty().all { owner -> owner == it.first }
        }.associate { it.first to it.second }
    }

    fun unclaimed(rows: JSONArray, key: String, fileName: String): Boolean = (0 until rows.length()).all {
        val row = rows.optJSONObject(it) ?: return@all false
        val owner = identity(row) ?: return@all false
        val path = row.opt("fileName") as? String ?: return@all false
        owner != key && path != fileName
    }

    /** A retry may replace only an unambiguous, missing private file. Never drop its
     * index row before the replacement has been downloaded and committed. */
    fun missingPrivateRow(rows: JSONArray, key: String, directory: File): String? {
        val row = (0 until rows.length()).asSequence().mapNotNull { rows.optJSONObject(it) }
            .firstOrNull { identity(it) == key } ?: return null
        val name = row.opt("fileName") as? String ?: return null
        if (!name.matches(Regex("[a-f0-9]{64}\\.(mp3|m4a|ogg|audio)")) ||
            row.has(ProviderDownloadTaskStore.DELETE_FIELD) || !uniqueOwner(rows, key, name, null) ||
            !directory.isDirectory || !directory.canRead() || File(directory, name).exists()
        ) return null
        return row.toString()
    }

    /** Recheck the observed generation on promotion and rollback. A change of format
     * must not let this retry take a different record's output path. */
    fun canPublish(rows: JSONArray, key: String, fileName: String, missingRow: String?): Boolean {
        if (missingRow == null) return unclaimed(rows, key, fileName)
        val name = JSONObject(missingRow).getString("fileName")
        if (!uniqueOwner(rows, key, name, null)) return false
        return (0 until rows.length()).all {
            val row = rows.getJSONObject(it)
            if (identity(row) == key) row.toString() == missingRow else row.getString("fileName") != fileName
        }
    }

    fun merge(previous: JSONArray, updates: JSONArray, removed: Set<String>): JSONArray {
        val replacements = linkedMapOf<String, JSONObject>()
        for (i in 0 until updates.length()) {
            val value = updates.getJSONObject(i)
            replacements[requireNotNull(identity(value))] = value
        }
        val counts = mutableMapOf<String, Int>()
        for (i in 0 until previous.length()) previous.optJSONObject(i)?.let(::identity)?.let { counts[it] = (counts[it] ?: 0) + 1 }
        require((removed + replacements.keys).none { (counts[it] ?: 0) > 1 }) { "ambiguous download records" }
        val output = JSONArray()
        for (i in 0 until previous.length()) {
            val original = previous.opt(i)
            val key = (original as? JSONObject)?.let(::identity)
            if (key != null && key in removed) continue
            val replacement = key?.let(replacements::remove)
            if (replacement == null) output.put(original)
            else {
                val merged = JSONObject(original.toString())
                replacement.keys().forEach { merged.put(it, replacement.get(it)) }
                output.put(merged)
            }
        }
        replacements.filterKeys { it !in removed }.values.forEach { output.put(it) }
        return output
    }
}
