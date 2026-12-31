package com.lladlam.melox.core.lyrics

import com.lladlam.melox.core.lyrics.SharedLyricsLookups.Reply
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SharedLyricsLookupsTest {
    private val miss = Reply(404, """{"ok":false,"error":"not_found"}""")
    private val hit = Reply(200, "lyrics")
    private val disk = mutableMapOf<String, Long>()
    private var clock = 1_800_000_000_000L
    private fun cache(scope: kotlinx.coroutines.CoroutineScope) =
        SharedLyricsLookups(scope, disk.toMutableMap(), { key, time ->
            if (time == null) disk.remove(key) else disk[key] = time
        }, { clock })

    @Test fun persistsOnlyDigestAndExpiresAt24Hours() = runTest {
        cache(this).lookup("private song") { miss }
        assertTrue(disk.keys.single().matches(Regex("[0-9a-f]{64}")))
        clock += SharedLyricsLookups.TTL - 1
        val restored = cache(this)
        assertNull(restored.lookup("private song") { error("duplicate") })
        clock++
        assertEquals("lyrics", restored.lookup("private song") { hit })
        assertTrue(disk.isEmpty())
    }

    @Test fun errorsAreRetried() = runTest {
        val c = cache(this)
        for (reply in listOf(Reply(0, null), Reply(429, null), Reply(503, miss.body),
            Reply(404, "bad gateway"), Reply(404, """{"error":"not_found"}"""), Reply(404, null))) {
            assertNull(c.lookup("a") { reply })
            assertEquals("lyrics", c.lookup("a") { hit })
        }
        assertTrue(disk.isEmpty())
    }

    @Test fun joinsWaitersAndSurvivesFirstCancellation() = runTest {
        val c = cache(this)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val tasks = List(30) { async {
            c.lookup("a") { calls++; started.complete(Unit); gate.await(); hit }
        } }
        started.await()
        tasks.first().cancel()
        assertEquals("other", c.lookup("b") { Reply(200, "other") })
        gate.complete(Unit)
        tasks.drop(1).forEach { assertEquals("lyrics", it.await()) }
        assertEquals(1, calls)
    }

    @Test fun uploadInvalidatesMissAndLate404() = runTest {
        val c = cache(this)
        c.lookup("a") { miss }
        c.invalidate("a")
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val late = async { c.lookup("a") { started.complete(Unit); gate.await(); miss } }
        started.await()
        c.invalidate("a")
        assertEquals("lyrics", c.lookup("a") { hit })
        gate.complete(Unit)
        late.await()
        assertTrue(disk.isEmpty())
    }

    @Test fun evictsOldestAndHandlesClockRollback() = runTest {
        val c = cache(this)
        repeat(SharedLyricsLookups.MAX + 1) { clock++; c.lookup("song-$it") { miss } }
        assertEquals(SharedLyricsLookups.MAX, disk.size)
        assertEquals("lyrics", c.lookup("song-0") { hit })
        clock -= 10000
        assertEquals("lyrics", c.lookup("song-1") { hit })
    }
}
