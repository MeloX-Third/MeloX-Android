package com.lladlam.melox.playback

import androidx.media3.common.MediaItem

/** Generation barrier for delayed analysis across playQueue submissions. */
object MeloXSmartQueueBuilder {
    private val lock = Any()
    private var generation = 0L
    private val analyses = mutableSetOf<String>()
    private val failedIds = mutableSetOf<String>()
    private val analysisTargets = mutableSetOf<String>()
    fun generation(): Long = synchronized(lock) { generation }
    fun begin(items: List<MediaItem>, selectedIndex: Int): MediaItem {
        reset()
        return items[selectedIndex.coerceIn(items.indices)]
    }
    data class Snapshot(val generation: Long)
    fun snapshot() = Snapshot(generation())

    fun setAnalysisTargets(expectedGeneration: Long, mediaIds: Collection<String>) = synchronized(lock) {
        if (generation == expectedGeneration) {
            failedIds.clear()
            analyses.clear()
            analysisTargets.clear()
            analysisTargets += mediaIds
        }
    }

    /** 该候选是否还需要「下载 + 算 BPM」：在分析范围内，且尚未成功、也没失败过。 */
    fun needsAnalysis(expectedGeneration: Long, mediaId: String): Boolean = synchronized(lock) {
        generation == expectedGeneration &&
            mediaId in analysisTargets &&
            mediaId !in analyses &&
            mediaId !in failedIds
    }

    fun recordAnalysis(expectedGeneration: Long, mediaId: String, analysis: MeloXAutoMixTrackAnalysis) = synchronized(lock) {
        if (generation == expectedGeneration && analysis.confidence.isFinite()) analyses.add(mediaId)
    }

    fun recordFailure(expectedGeneration: Long, mediaId: String) = synchronized(lock) {
        if (generation == expectedGeneration) failedIds.add(mediaId)
    }

    fun reset() = synchronized(lock) {
        generation++
        analyses.clear()
        failedIds.clear()
        analysisTargets.clear()
    }
}
