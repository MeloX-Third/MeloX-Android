package com.lladlam.melox.playback

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import com.lladlam.melox.R
import com.lladlam.melox.core.audio.MusicQuality
import com.lladlam.melox.core.model.SearchSong

/** Main-thread handoff to the private same-process foreground service. */
internal object PlaylistAnalysisRequest {
    private var pending: (() -> List<MediaItem>)? = null
    var busy = false
        private set

    fun start(context: Context, songs: List<SearchSong>? = null) {
        fun message(id: Int) = Toast.makeText(context,id,Toast.LENGTH_LONG).show()
        if (busy) return message(R.string.queue_analysis_busy)
        if (!MeloXAudioAnalysisPreferences.persistentEnabled(context)) return message(R.string.queue_cache_required)
        val snapshot = songs?.toList()
        val queue = if (snapshot == null) MeloXPlaybackService.analysisQueue() else emptyList()
        if (snapshot.isNullOrEmpty() && queue.isEmpty()) return message(R.string.queue_analysis_error)
        pending = { snapshot?.map { PlaybackCommands.mediaItemFor(it,MusicQuality.Standard) } ?: queue }
        busy = true
        runCatching {
            ContextCompat.startForegroundService(context,Intent(context,PlaylistAnalysisService::class.java))
        }.onFailure { finish(); message(R.string.queue_analysis_error) }
    }

    fun take() = pending.also { pending = null }
    fun finish() { pending = null; busy = false }
}
