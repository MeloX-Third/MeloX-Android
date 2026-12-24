package com.lladlam.melox.playback

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import com.lladlam.melox.MainActivity
import com.lladlam.melox.ui.settings.MeloXSettingsPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal const val OpenPlayerOnPlayKey = "playback_open_player_on_play"
private val manualStarts = MutableSharedFlow<String>(extraBufferCapacity = 1)
internal val manualPlaybackStarts = manualStarts.asSharedFlow()

// 换队列会短暂进入缓冲。要在切歌之前读播放意图，不能用 isPlaying 的瞬时变化判断点歌。
internal fun shouldOpenOnSelection(userInitiated: Boolean, playWhenReady: Boolean, ended: Boolean) =
    userInitiated && (!playWhenReady || ended)

internal inline fun Player.playSelection(
    context: Context,
    userInitiated: Boolean = true,
    prepareSelection: () -> Unit = {},
) {
    val fromPause = shouldOpenOnSelection(userInitiated, playWhenReady, playbackState == Player.STATE_ENDED)
    prepareSelection()
    play()
    if (fromPause) currentMediaItem?.mediaId?.let { requestPlayerForSelection(context, it) }
}

private fun requestPlayerForSelection(context: Context, mediaId: String) {
    if (!MeloXSettingsPreferences.boolean(context, OpenPlayerOnPlayKey, true)) return
    val host = context.playbackActivity()
    if (host != null && !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
    if (host == null || host is MainActivity) {
        manualStarts.tryEmit(mediaId)
        return
    }
    // 账号、历史日推等独立窗口覆盖着主界面。复用现有播放页入口，保留原窗口的返回历史。
    host.startActivity(Intent(host, MainActivity::class.java).apply {
        action = MainActivity.ACTION_OPEN_NOW_PLAYING
        flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
    })
}

private tailrec fun Context.playbackActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.playbackActivity()
    else -> null
}
