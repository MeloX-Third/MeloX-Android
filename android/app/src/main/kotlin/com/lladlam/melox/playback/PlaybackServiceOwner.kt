package com.lladlam.melox.playback

/**
 * Android delivers service lifecycle callbacks on the main thread. Media3 reserves a
 * session ID process-wide, not per Service instance. Retire the old owner synchronously
 * before constructing its replacement, even if its onDestroy arrives much later.
 */
internal class PlaybackServiceOwner<T : Any>(private val release: (T) -> Unit) {
    var current: T? = null
        private set

    fun start(service: T, initialize: () -> Unit) {
        if (current === service) return
        current?.let(::stop)
        current = service
        try {
            initialize()
        } catch (failure: Throwable) {
            // Android need not deliver onDestroy when onCreate throws.
            runCatching { stop(service) }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    fun stop(service: T) {
        if (current !== service) return
        current = null
        release(service)
    }
}
