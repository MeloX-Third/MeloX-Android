package com.lladlam.melox.playback

/** A notification can change without a lyric transition (visibility, pause, artwork). */
internal class LyricsNotificationState {
    private var postedIndex: Int? = null
    private var postedPlaying = false
    private var dirty = false
    private var retryAt = 0L

    fun invalidate() {
        dirty = true
        retryAt = 0L
    }

    fun dismiss(cancel: () -> Unit) {
        val wasPosted = postedIndex != null
        postedIndex = null
        retryAt = 0L
        if (wasPosted) cancel()
    }

    fun update(
        now: Long, index: Int?, enabled: Boolean, playing: Boolean,
        backgroundOnly: Boolean, foreground: Boolean, dismissPaused: Boolean,
        cancel: () -> Unit, post: (Int) -> Boolean,
    ) {
        if (index == null || !enabled || (backgroundOnly && foreground) || (dismissPaused && !playing)) {
            dismiss(cancel)
            return
        }
        if (!dirty && postedIndex == index && postedPlaying == playing) return
        if (now < retryAt) return
        if (post(index)) {
            postedIndex = index
            postedPlaying = playing
            dirty = false
            retryAt = 0L
        } else {
            retryAt = now + 5_000L
        }
    }
}
