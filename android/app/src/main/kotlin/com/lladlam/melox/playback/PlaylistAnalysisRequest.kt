package com.lladlam.melox.playback

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.lladlam.melox.R
import com.lladlam.melox.core.model.SearchSong

/** Same-process handoff: never put a potentially thousand-song list into Binder. */
internal object PlaylistAnalysisRequest {
    const val ACTION = "com.lladlam.melox.ANALYZE_SNAPSHOT"
    private var pending: List<SearchSong>? = null

    fun start(context: Context, songs: List<SearchSong>? = null) {
        if (pending != null || MeloXAudioAnalysisRuntime.progress.value.running) {
            Toast.makeText(context, R.string.queue_analysis_busy, Toast.LENGTH_SHORT).show()
            return
        }
        if (!MeloXAudioAnalysisPreferences.persistentEnabled(context)) {
            Toast.makeText(context, R.string.queue_cache_required, Toast.LENGTH_LONG).show()
            return
        }
        pending = songs?.toList()
        // Called from a visible activity. The service promotes itself if playback is idle.
        runCatching {
            context.startService(Intent(context, MeloXPlaybackService::class.java).apply {
                action = ACTION
                putExtra("current_queue", songs == null)
            })
        }.onFailure {
            pending = null
            Toast.makeText(context, R.string.queue_analysis_error, Toast.LENGTH_SHORT).show()
        }
    }

    fun take(): List<SearchSong>? = pending.also { pending = null }
}
