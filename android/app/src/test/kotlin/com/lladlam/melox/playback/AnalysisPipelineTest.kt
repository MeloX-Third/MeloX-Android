package com.lladlam.melox.playback

import java.io.Closeable
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AnalysisPipelineTest {
    private class Lease : Closeable {
        var closes = 0
        override fun close() { closes++ }
    }

    @Test fun budgetRespondsToThermalPowerMemoryPlaybackAndNetwork() {
        fun budget(thermal: Int = 0, saver: Boolean = false, low: Boolean = false, playing: Boolean = false,
                   metered: Boolean = false, charging: Boolean = true) =
            analysisBudget(8,charging,saver,thermal,low,playing,metered)
        assertEquals(AnalysisBudget(2,4),budget())
        assertEquals(AnalysisBudget(2,3),budget(charging=false))
        assertEquals(2,budget(playing=true).decoders)
        assertEquals(1,budget(metered=true).downloads)
        assertEquals(AnalysisBudget(1,1),budget(thermal=2))
        assertEquals(AnalysisBudget(1,1),budget(low=true))
        assertEquals(AnalysisBudget(1,1),budget(saver=true))
    }

    @Test fun overlapFailureIsolationAndCachedSkip() = runBlocking {
        val fetched = mutableMapOf<Int,Lease>()
        val errors = mutableSetOf<Int>()
        val done = mutableListOf<Int>()
        val firstDecode = CompletableDeferred<Unit>()
        val nextFetch = CompletableDeferred<Unit>()
        withTimeout(5000) {
            analysisPipeline((0..12).toList(),{ AnalysisBudget(1,1) },{ it == 0 },fetch = { i ->
                if (i == 2) { firstDecode.await(); nextFetch.complete(Unit) }
                if (i == 6) error("network")
                Lease().also { fetched[i] = it }
            },decode = { i,_ ->
                if (i == 1) { firstDecode.complete(Unit); nextFetch.await() }
                if (i == 9) error("decode")
            }) { i,failure,cached ->
                assertEquals(i == 0,cached)
                if (failure != null) errors += i
                done += i
            }
        }
        assertFalse(fetched.containsKey(0))
        assertEquals(setOf(6,9),errors)
        assertEquals((0..12).toList(),done.sorted())
        assertTrue(fetched.values.all { it.closes == 1 })
    }

    @Test fun cancellationReleasesQueuedAndActiveFiles() = runBlocking {
        val allocated = mutableListOf<Lease>()
        val job = launch {
            analysisPipeline((1..1000).toList(),{ AnalysisBudget(2,1) },{ false },
                fetch = { Lease().also { allocated += it } },decode = { _,_ -> awaitCancellation() }) { _,_,_ -> fail() }
        }
        withTimeout(4000) { while (allocated.size < 6) yield() }
        job.cancelAndJoin()
        assertTrue(allocated.size <= 7)
        assertTrue(allocated.all { it.closes == 1 })
    }
    @Test fun stagedUpgradePolicy() {
        val space=1024L*1024*1024
        assertTrue(stageAnalysisFile(false,space,243147))
        assertFalse(stageAnalysisFile(true,space,243147))
        assertFalse(stageAnalysisFile(false,space,420000))
        assertFalse(stageAnalysisFile(false,1024,243147))
        assertFalse(stageAnalysisFile(false,space,0))
    }
    @Test fun independentDownloadDuringStagedDecode() = runBlocking {
        val decoding=CompletableDeferred<Unit>()
        val fetched=CompletableDeferred<Unit>()
        val leases=List(3) { Lease() }
        withTimeout(3000) {
            analysisPipeline(listOf(0,1,2),{ AnalysisBudget(1,1) },{ false },fetch={ i ->
                if (i==1) { decoding.await(); fetched.complete(Unit) }
                leases[i]
            },decode={ i,_ -> if (i==0) { decoding.complete(Unit); fetched.await() } },
                networkDuringDecode={ false }) { _,failure,_ -> assertNull(failure) }
        }
        assertTrue(leases.all { it.closes==1 })
    }
    @Test fun heartbeatSeparatesSleepFromAwakeDispatchDelay() {
        val clock=com.lladlam.melox.core.diagnostics.AnalysisHeartbeat(0,0,0)
        assertNull(clock.tick(3000,3000,1))
        val resume=requireNotNull(clock.tick(491000,491000,1))
        assertEquals(485000L,resume.awakeDelay)
        assertEquals(0L,resume.sleep)
        assertEquals(0,resume.progress)
        val sleep=requireNotNull(clock.tick(591000,494000,3))
        assertEquals(97000L,sleep.sleep)
        assertEquals(0L,sleep.awakeDelay)
        assertEquals(2,sleep.progress)
    }
}
