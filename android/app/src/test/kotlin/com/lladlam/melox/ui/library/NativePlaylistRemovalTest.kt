package com.lladlam.melox.ui.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NativePlaylistRemovalTest {
    private fun row(native: Boolean = true, id: Long = 12, provider: Boolean = false, app: Boolean = false,
        liked: Long? = null, type: Int? = null, uid: Long? = 7, creator: Long? = 7) =
        NativePlaylistRemoval.select(native, id, provider, app, liked, type, uid, creator)

    @Test fun onlyNativeAccountAndOrdinaryNativeRowsCanOfferAction() {
        listOf(row(native = false), row(provider = true), row(id = -44), row(id = 0), row(app = true),
            row(liked = 12), row(type = 5), row(uid = null), row(uid = 0)).forEach { assertNull(it) }
        assertFalse(row()!!.unsubscribe)
        assertFalse(row(creator = null)!!.unsubscribe) // native client still checks the authoritative owner
        assertTrue(row(creator = 8)!!.unsubscribe)
    }
    @Test fun withdrawnActionNeverInvokesAndUnknownOutcomeIsNotRetried() = runBlocking {
        val plan = row()!!
        var calls = 0
        assertTrue(runCatching { plan.dispatch({ false }, confirmed = true) { calls++ } }.isFailure)
        assertEquals(0, calls)
        assertTrue(runCatching {
            plan.dispatch({ true }, confirmed = true) { assertEquals(12L, it.playlistId); assertEquals(7L, it.accountId); calls++; error("unknown") }
        }.isFailure)
        plan.dispatch({ true }, confirmed = true) { calls++ }
        assertEquals(1, calls)
    }

    @Test fun ownAndUnknownPlaylistsCannotBeDeletedWithoutConfirmation() = runBlocking {
        for (action in listOf(row()!!, row(creator = null)!!)) {
            var sent = 0
            assertTrue(runCatching { action.dispatch({ true }, confirmed = false) { sent++ } }.isFailure)
            assertEquals(0, sent)
            repeat(2) { action.dispatch({ true }, confirmed = true) { sent++ } }
            assertEquals(1, sent)
        }
    }

    @Test fun removingAnotherUsersPlaylistOnlyUnsubscribes() = runBlocking {
        val action = row(creator = 8)!!
        var unsubscribed = false
        assertTrue(runCatching { action.dispatch({ true }, confirmed = false) { unsubscribed = true } }.isFailure)
        assertFalse(unsubscribed)
        action.dispatch({ true }, confirmed = true) { unsubscribed = it.unsubscribe }
        assertTrue(unsubscribed)
    }

    @Test fun aSubscriptionConfirmationCannotAuthorizeDeletionAfterCreatorChanges() {
        fun subscription(creator: Long?) = NativePlaylistRemoval.select(
            true, 12, false, false, null, 0, 7, creator, subscriptionOnly = true,
        )
        assertTrue(subscription(null)!!.unsubscribe)
        assertTrue(subscription(8)!!.unsubscribe)
        assertNull(subscription(7))
    }
}
