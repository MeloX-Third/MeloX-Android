package com.lladlam.melox.core.autosync

import android.content.Context
import android.util.Log
import com.lladlam.melox.core.lyrics.LyricSyllable
import com.lladlam.melox.core.lyrics.LyricTimingKind
import com.lladlam.melox.core.lyrics.LyricsDocument
import com.lladlam.melox.core.lyrics.LyricQuality
import com.lladlam.melox.ui.settings.MeloXSettingsRuntime

internal object AutoSyncCoordinator {

    private const val TAG = "MeloXAutoSync"
    /**
     * @return the stored document upgraded with generated word timing, or
     *   `null` when nothing was cached for this exact lyric.
     */
    fun applyStored(
        context: Context,
        document: LyricsDocument,
        trackKey: String,
        audioKey: String? = null,
    ): LyricsDocument? {
        if (!MeloXSettingsRuntime.autoSyncWordLyricsEnabled || document.lines.any { it.syllables.isNotEmpty() }) return null
        val stored = AutoSyncTimelineStore.load(context, trackKey) ?: return null
        if (stored.sourceHash != AutoSyncTimelineStore.sourceHash(document)) return null
        // 音频被换掉（不同码率重下等）时旧时间轴不再适用；拿不到音频身份时按可用处理。
        if (audioKey != null && stored.audioKey.isNotBlank() && stored.audioKey != audioKey) {
            Log.i(TAG, "stored timeline ignored: audio identity changed")
            return null
        }
        // 多语言时间轴的 language 形如 "en+zh"，按组合键校验，别把命中缓存误判为失效。
        val storedLanguages = stored.language.split('+').filter { it.isNotBlank() }
        if (stored.modelKey.isBlank() ||
            stored.modelKey != AutoSyncModelStore.timelineModelKey(context, storedLanguages)
        ) {
            return null
        }
        return merge(document, stored)
    }

    private fun merge(document: LyricsDocument, timeline: AutoSyncTimeline): LyricsDocument? {
        val byIndex = timeline.lines.associateBy { it.index }
        var changed = false
        val lines = document.lines.mapIndexed { index, line ->
            val timing = byIndex[index]?.takeIf { it.units.isNotEmpty() } ?: return@mapIndexed line
            changed = true
            line.copy(
                syllables = timing.units.map { unit ->
                    LyricSyllable(unit.text, unit.startMs, unit.endMs.coerceAtLeast(unit.startMs + 1L))
                },
                timingKind = LyricTimingKind.Precise,
            )
        }
        if (!changed) return null
        return document.copy(
            lines = lines,
            quality = LyricQuality.WordSynchronized,
            // Lines the model could not align keep provider line timing; never let a
            // renderer fill those with an even split that looks model-generated.
            pseudoTimingAllowed = false,
            autoSyncModelKey = timeline.modelKey,
        )
    }
}

object AutoSyncPlaybackBridge {
    @Volatile
    var isCurrentTrack: (suspend (String) -> Boolean)? = null
}
