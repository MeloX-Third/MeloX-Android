package com.lladlam.melox.playback.vocalsep

import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import kotlin.math.min

/** One timeline of interleaved samples. The decoder owns written/read, the worker owns
 * ready. Publication via volatile cursors; a worker never holds a lock during inference.
 * A seek abandons the entire generation, including any in-flight prediction. */
internal class FastStream(private val rate: Int, open: () -> FastV2) {
    private val lead = rate * 6 // 3s stereo decoder lookahead, not inserted silence
    private val dry = FloatArray(rate * 10)
    private val voice = FloatArray(dry.size)
    private val wake = Semaphore(0)
    @Volatile private var written = 0L
    @Volatile private var ready = 0L
    @Volatile private var closed = false
    @Volatile private var broken = false
    @Volatile private var ending = false
    @Volatile private var read = 0L
    @Volatile private var initialized = false
    private val created = System.nanoTime()
    private var mix = 0f
    private var side = 0f
    private var started = false
    private var stalled = 0
    private var deadline = 0L
    val pending get() = (written - read).toInt()
    val bufferedVoice get() = (ready - read).coerceAtLeast(0L).toInt()
    val failed get() = broken
    val finished get() = ending && pending == 0

    companion object {
        // At most one native graph alive across rapid seeks and deck changes.
        private val executor = Executors.newSingleThreadExecutor { Thread(it, "MeloX-FastV2").apply { isDaemon = true } }
    }

    init {
        executor.execute {
            if (closed) return@execute
            try {
                val model = open()
                try { runModel(model) } finally { model.close() }
            } catch (e: Exception) {
                broken = true
                separationLog("VSEP_ERR", "worker" to e.javaClass.simpleName)
            }
        }
    }

    private fun runModel(model: FastV2) {
        // Compilation may outlive several dry blocks. Start at the current timeline,
        // not at stale (possibly overwritten) PCM from the beginning of the song.
        var cursor = read
        ready = cursor
        initialized = true
        separationLog("VSEP_PERF", "initMs" to (System.nanoTime()-created)/1000000, "skipSamples" to cursor)
        val block = FloatArray(model.inputNeeded)
        while (!closed && !broken) {
            val end = ending
            val available = (written - cursor).toInt()
            if (available < model.inputNeeded && !end) {
                wake.acquire()
                continue
            }
            val n = min(available, model.inputNeeded)
            val last = end && n == available
            val start = (cursor % dry.size).toInt()
            val part = min(n, dry.size - start)
            dry.copyInto(block, 0, start, start + part)
            dry.copyInto(block, part, 0, n - part)
            cursor += n
            val samples = model.extract(block, n, last)
            if (closed || broken) return
            val dst = (ready % voice.size).toInt()
            val first = min(samples.size, voice.size - dst)
            samples.copyInto(voice, dst, 0, first)
            samples.copyInto(voice, 0, first)
            ready += samples.size
            if (last) return
        }
    }

    fun offer(src: FloatArray, size: Int) {
        require(size <= dry.size - pending && size % 2 == 0)
        val start = (written % dry.size).toInt()
        val part = min(size, dry.size - start)
        src.copyInto(dry, start, 0, part)
        src.copyInto(dry, 0, part, size)
        written += size
        if (wake.availablePermits() == 0) wake.release()
    }

    fun finish() {
        deadline = System.nanoTime() + 2_000_000_000L
        ending = true
        wake.release()
    }

    fun close() {
        closed = true
        wake.release()
    }

    // Never block the sink or replay a late prediction at a new sample position.
    fun pull(dst: FloatArray, state: SeparationState): Int {
        val drain = ending || !state.enabled || broken
        var n = min(dst.size, (pending - if (drain) 0 else lead).coerceAtLeast(0))
        val valid = bufferedVoice
        if (ending && !broken && state.enabled && valid < n && System.nanoTime() < deadline) n = valid
        if (n == 0) return 0
        if (!drain && valid < n) {
            if (initialized) stalled += n - valid
            val initTimeout = !initialized && System.nanoTime() - created > 12_000_000_000L
            if (initTimeout || stalled >= (if (started) rate * 2 else rate * 5)) {
                broken = true
                separationLog("VSEP_ERR", "lateSamples" to stalled, "rate" to rate)
            }
        } else if (valid >= n) stalled = 0
        val targetSide = if (state.mode == VocalSeparationMode.VOCALS) 1f else 0f
        val step = 50f / rate
        if (!started && valid > 0 && state.enabled && state.ratio < 1f && !broken) {
            separationLog("VSEP_PERF", "firstWetMs" to (System.nanoTime()-created)/1000000,
                "aheadMs" to valid * 500L / rate, "pendingMs" to pending * 500L / rate)
        }
        if (!started) side = targetSide
        var j = (read % dry.size).toInt()
        for (i in 0 until n step 2) {
            val target = if (!broken && state.enabled && i < valid) 1f - state.ratio else 0f
            mix += (target - mix).coerceIn(-step, step)
            side += (targetSide - side).coerceIn(-step, step)
            if (mix > 0f) started = true
            for (c in 0..1) {
                val original = dry[j]
                val v = if (i < valid) voice[j] else 0f
                val stem = v * side + (original - v) * (1f - side)
                dst[i + c] = if (i < valid) original + mix * (stem - original) else original
                if (++j == dry.size) j = 0
            }
        }
        read += n
        return n
    }
}
