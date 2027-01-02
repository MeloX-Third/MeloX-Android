package com.lladlam.melox.playback

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object MeloXAudioAnalysisPreferences {
    private const val NAME = "melox_audio_analysis"
    private const val PERSISTENT = "persistent_cache"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun persistentEnabled(context: Context): Boolean = prefs(context).getBoolean(PERSISTENT, true)
    fun setPersistentEnabled(context: Context, value: Boolean) = prefs(context).edit().putBoolean(PERSISTENT, value).apply()
    fun clearAll(context: Context) {
        prefs(context).edit().clear().apply()
        File(context.applicationContext.filesDir, "automix_analysis_index.json").delete()
        File(context.applicationContext.filesDir, "automix_analysis").deleteRecursively()
        File(context.applicationContext.cacheDir, "automix_analysis").deleteRecursively()
    }
}

/** Durable index for completed AutoMix analysis; audio files are never retained here. */
class MeloXAudioAnalysisStore(context: Context) {
    private val legacyFile = File(context.applicationContext.filesDir, "automix_analysis_index.json")
    private val directory = File(context.applicationContext.filesDir, "automix_analysis").apply { mkdirs() }
    private companion object {
        val stripes = Array(32) { Any() }
    }
    private fun lock(key: String) = stripes[key.hashCode() and 31]

    private fun publish(file: File, write: (File) -> Unit) {
        directory.mkdirs()
        val temp = File.createTempFile("mx-", ".part", directory)
        try {
            write(temp)
            check(temp.renameTo(file)) { "Unable to publish analysis" }
        } finally { temp.delete() }
    }

    internal fun summary(key: String, mediaId: String): QueueTrack? = synchronized(lock(key)) {
        val id = digest(key)
        val data = File(directory, "$id.bin")
        val index = File(directory, "$id.idx")
        if (index.isFile) {
            try { return AnalysisBinary.readIndex(index,data,mediaId) } catch (_: Exception) { index.delete() }
        }
        if (!data.isFile && !File(directory, "$id.json").isFile) return null
        val track = get(key)?.queueTrack(mediaId) ?: return null
        if (data.isFile && !index.isFile) runCatching { publish(index) { AnalysisBinary.writeIndex(it,data,track) } }
        track
    }

    // Old indexes have no flags. Read their segment summary once and upgrade atomically.
    internal fun spectrumMask(key: String): Int? = synchronized(lock(key)) {
        val track=summary(key, "") ?: return null
        if (track.spectrumMask>=0) return track.spectrumMask
        val map=segments(key) ?: return null
        val mask=if (map.hasSpectrum) SpectrumUpgrade.COMPLETE else 0
        val id=digest(key)
        val data=File(directory,"$id.bin")
        if (data.isFile) runCatching {
            publish(File(directory,"$id.idx")) { AnalysisBinary.writeIndex(it,data,track.copy(spectrumMask=mask)) }
        }
        mask
    }

    internal fun segments(key: String): SeamMap? = synchronized(lock(key)) {
        val id = digest(key)
        val data = File(directory,"$id.bin")
        val seg = File(directory,"$id.seg")
        if (seg.isFile) {
            try { return AnalysisBinary.readSegments(seg,data) } catch (_: Exception) { seg.delete() }
        }
        val map = get(key)?.seamMap() ?: return null
        if (data.isFile) runCatching { publish(seg) { AnalysisBinary.writeSegments(it,data,map) } }
        map
    }

    fun get(key: String): MeloXAutoMixTrackAnalysis? = synchronized(lock(key)) {
        val id = digest(key)
        val data = File(directory, "$id.bin")
        if (data.isFile) {
            try { return AnalysisBinary.readTrack(data) } catch (_: Exception) {
                File(directory, "$id.idx").delete()
                data.delete()
            }
        }
        val legacy = File(directory, "$id.json")
        if (!legacy.isFile) return null
        val track = runCatching { JSONObject(legacy.readText()).toAnalysis() }.getOrNull() ?: return null
        // Keep usable old data even when storage is full during migration.
        runCatching { put(key,track) }
        track
    }

    fun put(key: String, analysis: MeloXAutoMixTrackAnalysis) = synchronized(lock(key)) {
        val id = digest(key)
        val data = File(directory, "$id.bin")
        val index = File(directory, "$id.idx")
        index.delete()
        val seg = File(directory,"$id.seg")
        seg.delete()
        publish(data) { AnalysisBinary.writeTrack(it,analysis) }
        if (key.endsWith("|0|${Long.MAX_VALUE}")) runCatching {
            publish(seg) { AnalysisBinary.writeSegments(it,data,analysis.seamMap()) }
        }
        runCatching { publish(index) { AnalysisBinary.writeIndex(it,data,analysis.queueTrack("")) } }
        File(directory, "$id.json").delete()
        Unit
    }

    fun clear() {
        legacyFile.delete()
        directory.deleteRecursively()
    }

    private fun digest(value: String): String {
        val hex = "0123456789abcdef"
        return buildString(64) {
            for (byte in MessageDigest.getInstance("SHA-256").digest(value.toByteArray())) {
                append(hex[(byte.toInt() ushr 4) and 15]); append(hex[byte.toInt() and 15])
            }
        }
    }
}

private fun JSONObject.toAnalysis(): MeloXAutoMixTrackAnalysis {
    fun longArray(key: String) = LongArray(optJSONArray(key)?.length() ?: 0) { index ->
        optJSONArray(key)?.optLong(index) ?: 0L
    }
    val frameArray = optJSONArray("frames")
    val frames = List(frameArray?.length() ?: 0) { index ->
        val item = frameArray?.optJSONObject(index) ?: JSONObject()
        MeloXAutoMixFrame(
            timeMs = item.optLong("timeMs"),
            energy = item.optDouble("energy").toFloat(),
            lowRatio = item.optDouble("lowRatio").toFloat(),
            midRatio = item.optDouble("midRatio").toFloat(),
            highRatio = item.optDouble("highRatio").toFloat(),
            novelty = item.optDouble("novelty").toFloat(),
            onset = item.optDouble("onset").toFloat(),
            loudnessDb = item.optDouble("loudnessDb", -120.0).toFloat(),
        )
    }
    val powers = optJSONArray("kPower100ms")
    return MeloXAutoMixTrackAnalysis(
        tonalKey = optInt("tonalKey", -1).takeIf { it in 0..23 },
        silentLeadMs = optLong("silentLeadMs", 0L).coerceIn(0L, 2_000L),
        blockPowers = FloatArray(powers?.length() ?: 0) { i -> powers?.optDouble(i, 0.0)?.toFloat() ?: 0f },
        bpm = optDouble("bpm"),
        confidence = optDouble("confidence"),
        firstAudibleMs = optLong("firstAudibleMs"),
        lastAudibleMs = optLong("lastAudibleMs"),
        beatTimesMs = longArray("beatTimesMs"),
        downbeatTimesMs = longArray("downbeatTimesMs"),
        phraseBoundariesMs = longArray("phraseBoundariesMs"),
        frames = frames,
        durationMs = optLong("durationMs", optLong("lastAudibleMs")),
    )
}
