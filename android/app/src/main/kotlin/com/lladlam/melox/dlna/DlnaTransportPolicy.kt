package com.lladlam.melox.dlna

import java.util.concurrent.CancellationException

internal fun shouldRestartDlnaTrack(positionMs: Long, restartAfterFiveSeconds: Boolean): Boolean =
    restartAfterFiveSeconds && positionMs >= 5_000L

/** Called under the session command lock. A stale playing flag must never turn a pause into Play. */
internal fun pauseDlnaForSleepTimer(call: (String) -> Map<String, String>) {
    try {
        call("Pause")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Some renderers reject Pause both when already paused and when unsupported.
        val state = try {
            call("GetTransportInfo")["CurrentTransportState"]
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        when (state) {
            "PAUSED_PLAYBACK", "STOPPED", "NO_MEDIA_PRESENT" -> return
            else -> call("Stop")
        }
    }
}
