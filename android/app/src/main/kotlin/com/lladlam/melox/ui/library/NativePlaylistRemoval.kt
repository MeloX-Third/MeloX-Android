package com.lladlam.melox.ui.library

/** A presentation ID from another provider must never become a native playlist mutation target. */
internal class NativePlaylistRemoval private constructor(
    val playlistId: Long,
    val accountId: Long,
    val unsubscribe: Boolean,
) {
    // Confirmation authorizes only this action, never a fallback from unsubscribe to delete.
    private val sent = java.util.concurrent.atomic.AtomicBoolean(false)

    suspend fun dispatch(
        stillCurrent: () -> Boolean,
        confirmed: Boolean,
        send: suspend (NativePlaylistRemoval) -> Unit,
    ) {
        check(confirmed) { "请先确认移除歌单" }
        check(stillCurrent()) { "账号或歌单已变化，请刷新后重试" }
        if (sent.compareAndSet(false, true)) send(this) // Never retry an unknown outcome.
    }

    companion object {
        fun select(
            nativeSource: Boolean, rowId: Long, providerBacked: Boolean, appOwned: Boolean,
            likedPlaylistId: Long?, specialType: Int?, accountId: Long?, creatorId: Long?,
            subscriptionOnly: Boolean = false,
        ): NativePlaylistRemoval? {
            if (!nativeSource || providerBacked || appOwned || rowId <= 0 || rowId == likedPlaylistId ||
                specialType == 5 || accountId == null || accountId <= 0) return null
            if (subscriptionOnly && creatorId == accountId) return null
            // The native delete path independently proves ownership and ordinary playlist type.
            val unsubscribe = subscriptionOnly || (creatorId != null && creatorId != accountId)
            return NativePlaylistRemoval(rowId, accountId, unsubscribe)
        }
    }
}
