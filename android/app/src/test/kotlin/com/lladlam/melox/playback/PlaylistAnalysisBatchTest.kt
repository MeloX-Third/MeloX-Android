package com.lladlam.melox.playback

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PlaylistAnalysisBatchTest {
    @Test fun boundedWorkAndFailureIsolation() = runBlocking {
        val done = mutableListOf<Int>()
        val failures = mutableListOf<Int>()
        var active = 0
        var peak = 0
        runAnalysisBatch((1..1000).toList(), process = { i ->
            active++
            peak = maxOf(peak, active)
            yield()
            active--
            if (i == 7) error("unavailable")
        }) { i, failure ->
            done += i
            if (failure != null) failures += i
        }
        assertEquals(2, peak)
        assertEquals((1..1000).toList(), done.sorted())
        assertEquals(listOf(7), failures)
    }

    @Test fun cancellationIsNotCountedAsFailure() = runBlocking {
        var finished = 0
        val job = launch {
            runAnalysisBatch(listOf(1,2,3), process = { awaitCancellation() }) { _, _ -> finished++ }
        }
        yield()
        yield()
        job.cancelAndJoin()
        assertEquals(0, finished)
    }
}
