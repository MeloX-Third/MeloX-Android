package com.lladlam.melox.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackServiceOwnerTest {
    @Test
    fun repeatedStartAndDestroyOnlyInitializeAndReleaseOnce() {
        var starts = 0
        var stops = 0
        val owner = PlaybackServiceOwner<Any> { stops++ }
        val service = Any()
        repeat(4) { owner.start(service) { starts++ } }
        assertSame(service, owner.current)
        assertEquals(1, starts)
        assertEquals(0, stops)
        repeat(4) { owner.stop(service) }
        assertEquals(1, stops)
        assertNull(owner.current)
    }

    @Test
    fun replacementReleasesBeforeCreationAndLateDestroyCannotReleaseSuccessor() {
        val events = mutableListOf<String>()
        val owner = PlaybackServiceOwner<Any> { events += "release" }
        val first = Any()
        val second = Any()
        owner.start(first) { events += "create first" }
        owner.start(second) { events += "create second" }
        owner.stop(first)
        assertSame(second, owner.current)
        assertEquals(listOf("create first", "release", "create second"), events)
        owner.stop(second)
        assertEquals(2, events.count { it == "release" })
    }

    @Test
    fun failedStartupRollsBackWithoutWaitingForDestroy() {
        val released = mutableListOf<Any>()
        val owner = PlaybackServiceOwner<Any> { released += it }
        val failed = Any()
        val failure = IllegalStateException("startup failed after session creation")
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            owner.start(failed) { throw failure }
        })
        assertNull(owner.current)
        val retry = Any()
        owner.start(retry) {}
        owner.stop(failed)
        assertSame(retry, owner.current)
        assertEquals(listOf(failed), released)
    }
}
