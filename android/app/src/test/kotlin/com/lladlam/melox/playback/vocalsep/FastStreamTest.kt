package com.lladlam.melox.playback.vocalsep

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.*

class FastStreamTest {
    private val enabled = SeparationState(enabled = true, mode = VocalSeparationMode.VOCALS)

    @Test fun blockedWorkerCannotBlockOrReplayPlayback() {
        val latch = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val rate = 44100
        val stream = FastStream(rate) {
            entered.countDown()
            check(latch.await(10, TimeUnit.SECONDS))
            FastV2(rate) { _, y -> y.fill(0f) }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val data = FloatArray(rate * 8) { (it % 251) / 251f }
            stream.offer(data, data.size)
            val out = FloatArray(data.size)
            val n = stream.pull(out, enabled)
            assertEquals(rate * 2, n)
            assertArrayEquals(data.copyOf(n), out.copyOf(n), 0f)
            val tail = stream.pull(out, enabled.copy(enabled = false))
            assertEquals(data.size - n, tail)
            assertArrayEquals(data.copyOfRange(n,data.size), out.copyOf(tail), 0f)
        } finally { stream.close(); latch.countDown() }
    }

    @Test fun slowInitializationStartsAtUnreadPcmAndSurvivesAShortMiss() {
        val rate = 44100
        val open = CountDownLatch(1)
        val second = CountDownLatch(1)
        var blocks = 0
        val stream = FastStream(rate) {
            check(open.await(10, TimeUnit.SECONDS))
            FastV2(rate) { _, y ->
                if (++blocks == 2) check(second.await(10, TimeUnit.SECONDS))
                y.fill(0f)
            }
        }
        val data = FloatArray(4096) { .25f }
        val out = FloatArray(4096)
        try {
            // Delay opening past the old timeout and more than a full ring wrap.
            repeat(160) {
                stream.offer(data, data.size)
                val n = stream.pull(out, enabled)
                assertTrue((0 until n).all { out[it] == .25f })
            }
            assertFalse(stream.failed)
            open.countDown()
            fun awaitPrediction() {
                val limit = System.nanoTime() + 5_000_000_000L
                while (stream.bufferedVoice < data.size && System.nanoTime() < limit) Thread.sleep(2)
                assertTrue(stream.bufferedVoice >= data.size)
            }
            awaitPrediction()
            repeat(17) {
                stream.offer(data, data.size)
                assertEquals(data.size, stream.pull(out, enabled))
                if (it == 1) assertEquals(0f, out.last(), 1e-6f)
            }
            assertFalse(stream.failed)
            assertEquals(.25f, out.last(), 0f)
            second.countDown()
            awaitPrediction()
            stream.offer(data, data.size)
            stream.pull(out, enabled)
            assertEquals(0f, out.last(), 1e-6f)
        } finally { stream.close(); open.countDown(); second.countDown() }
    }

    @Test fun streamWrapModeSwitchAndTailPreserveSampleIndex() {
        val rate = 48000
        val stream = FastStream(rate) { FastV2(rate) { _,y -> y.fill(0f) } }
        var consumed = 0
        val out = FloatArray(4096)
        val data = FloatArray(rate * 16 + 248) { ((it % 503) - 251) / 512f }
        try {
            val music = enabled.copy(mode = VocalSeparationMode.ACCOMPANIMENT)
            for (offset in data.indices step out.size) {
                val chunk = data.copyOfRange(offset, min(data.size,offset+out.size))
                stream.offer(chunk,chunk.size)
                if (offset >= rate * 6) {
                    val limit = System.nanoTime() + 5_000_000_000L
                    while (stream.bufferedVoice < chunk.size && System.nanoTime() < limit) Thread.sleep(2)
                }
                val state = if (offset < rate * 9) music else enabled
                val n = stream.pull(out,state)
                for (i in 0 until n) {
                    if (state == music) assertEquals(data[consumed+i], out[i], 1e-6f)
                    else if (offset > rate * 10) assertEquals(0f,out[i],1e-6f)
                }
                consumed += n
            }
            stream.finish()
            val limit = System.nanoTime() + 6_000_000_000L
            while (!stream.finished && System.nanoTime() < limit) {
                val n = stream.pull(out,enabled)
                if (n == 0) Thread.sleep(2)
                for (i in 0 until n) assertEquals(0f,out[i],1e-6f)
                consumed += n
            }
            assertFalse(stream.failed)
            assertEquals(data.size,consumed)
        } finally { stream.close() }
    }

    @Test fun switchingOffKeepsSelectedStemAndLevel() {
        val old = Separation.state.value
        try {
            Separation.choose(VocalSeparationMode.VOCALS)
            Separation.adjust(.35f)
            Separation.toggle(false)
            Separation.toggle(false)
            assertTrue(Separation.state.value.enabled)
            assertEquals(VocalSeparationMode.VOCALS,Separation.state.value.mode)
            assertEquals(.35f,Separation.state.value.ratio,0f)
        } finally { Separation.state.value = old }
    }
}
