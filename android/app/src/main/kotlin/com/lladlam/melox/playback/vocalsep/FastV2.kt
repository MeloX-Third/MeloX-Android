package com.lladlam.melox.playback.vocalsep

import org.jtransforms.fft.FloatFFT_1D
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*


internal class FastV2(private val rate: Int, private val predict: (FloatArray, FloatArray) -> Unit) {
    companion object {
        const val SIZE = 12187796L
        const val HASH = "afde472ba77d3bb992b770cc7ad8221d6adea856b5645261298ef58e6862c326"
        /** Previous URKTV Fast V2 weights kept valid for manual import and installed fallback. */
        const val LEGACY_V1_HASH = "152abc2cc56d785fba7d52458c26911d45dde255933923476a70dac7d5467385"
        private const val N = 6144
        private const val H = 1024
        private const val STEP = 32 * H
        private const val CONTEXT = 16 * H
        private const val B = 2048
        private const val ELEMENTS = 4 * B * 64

        fun open(rate: Int, file: File, context: android.content.Context? = null): FastV2 {
            val gpu = VocalSepBackend.GPU
            if (context != null && android.os.Build.VERSION.SDK_INT >= 26) {
                val guard = VocalSepAccelGuard.create(context, "${android.os.Build.FINGERPRINT}:$HASH", "_fast_v2")
                if (!guard.isBlacklisted(gpu)) {
                    val start = System.nanoTime()
                    val verified = guard.isVerified(gpu)
                    guard.beginProbe(gpu)
                    val attempt = runCatching {
                        val delegate = VocalSepModels.createGpuDelegate(context, file)
                        val model = try { create(rate, file, delegate) } catch (t: Throwable) {
                            delegate.close()
                            throw t
                        }
                        try {
                            separationLog("VSEP_PERF", "backend" to "GPU", "openMs" to (System.nanoTime()-start)/1000000)
                            if (!verified) model.probe()
                            guard.markVerified(gpu)
                            model
                        } catch (t: Throwable) {
                            model.close()
                            throw t
                        }
                    }
                    attempt.getOrNull()?.let { return it }
                    guard.markFailed(gpu)
                    val cause = attempt.exceptionOrNull()
                    if (cause is Error && cause !is LinkageError) throw cause
                    separationLog("VSEP_ERR", "gpuProbe" to cause?.javaClass?.simpleName)
                } else separationLog("VSEP_PERF", "gpu" to "blacklisted")
            }
            return create(rate, file, null)
        }

        private fun create(rate: Int, file: File, delegate: org.tensorflow.lite.Delegate?): FastV2 {
            val options = Interpreter.Options().setNumThreads(4).setUseXNNPACK(true)
            if (delegate != null) options.addDelegate(delegate)
            val interpreter = Interpreter(file, options)
            try {
                val shape = intArrayOf(1, 4, B, 64)
                require(interpreter.getInputTensor(0).shape().contentEquals(shape))
                require(interpreter.getOutputTensor(0).shape().contentEquals(shape))
                fun buffer() = ByteBuffer.allocateDirect(ELEMENTS * 4).order(ByteOrder.nativeOrder())
                val input = buffer()
                val output = buffer()
                return FastV2(rate) { x, y ->
                    input.rewind()
                    input.asFloatBuffer().put(x)
                    output.rewind()
                    interpreter.run(input, output)
                    output.rewind()
                    output.asFloatBuffer().get(y)
                }.also { model ->
                    model.backend = if (delegate == null) "CPU_XNNPACK_4" else "GPU+CPU"
                    model.release = { try { interpreter.close() } finally { delegate?.close() } }
                }
            } catch (e: Throwable) {
                interpreter.close()
                throw e
            }
        }
    }

    private var backend = "test"
    private fun probe() {
        val random = java.util.Random(42)
        for (i in input.indices) input[i] = random.nextFloat() - .5f
        repeat(2) { pass ->
            val start = System.nanoTime()
            predict(input, output)
            val elapsed = System.nanoTime() - start
            separationLog("VSEP_PERF", "backend" to backend, "probe" to pass, "inferMs" to elapsed / 1000000)
            check(output.all { it.isFinite() } && output.any { it != 0f })
            if (pass == 1) check(elapsed < 743_000_000L)
        }
    }

    private var release: () -> Unit = {}
    fun close() = release()
    private val fft = FloatFFT_1D(N.toLong())
    private val window = FloatArray(N) { (.5 - .5 * cos(2 * PI * it / N)).toFloat() }
    private val scratch = FloatArray(N)
    private val input = FloatArray(ELEMENTS)
    private val output = FloatArray(ELEMENTS)
    private val scale = rate / 44100.0
    private val left = ceil((CONTEXT + N / 2) * scale).toInt() + 2
    private val need = ceil((64 * H - CONTEXT + N / 2) * scale).toInt() + 2
    private val pcm = FloatArray((left + need) * 2)
    private var queued = 0
    private var origin = 0.0
    private var previous = 0f
    private var side = 0f
    private val vocal = FloatArray((STEP + 2 * H) * 2)
    private val weight = FloatArray(STEP + 2 * H)

    fun reset() {
        pcm.fill(0f)
        queued = 0
        origin = 0.0
        previous = 0f
        side = 0f
    }

    private fun infer() {
        val startNs = System.nanoTime()
        for (c in 0..1) for (t in 0 until 64) {
            val start = left + origin + (t * H - CONTEXT - N / 2) * scale
            for (j in 0 until N) {
                val p = start + j * scale
                val k = p.toInt()
                val a = 2 * k + c
                scratch[j] = (pcm[a] + (pcm[a + 2] - pcm[a]) * (p - k).toFloat()) * window[j]
            }
            fft.realForward(scratch)
            for (f in 0 until B) {
                val p = (2 * c * B + f) * 64 + t
                input[p] = scratch[2 * f]
                input[p + B * 64] = if (f == 0) 0f else scratch[2 * f + 1]
            }
        }
        val fftNs = System.nanoTime()
        predict(input, output)
        val modelNs = System.nanoTime()
        require(output.all { it.isFinite() })
        vocal.fill(0f)
        weight.fill(0f)
        for (c in 0..1) for (t in 12..52) {
            scratch.fill(0f)
            for (f in 0 until B) {
                val p = (2 * c * B + f) * 64 + t
                scratch[2 * f] = output[p]
                if (f > 0) scratch[2 * f + 1] = output[p + B * 64]
            }
            fft.realInverse(scratch, true)
            val start = t * H - CONTEXT - N / 2 + H
            for (j in max(0,-start) until min(N,weight.size-start)) {
                val i = start + j
                vocal[i * 2 + c] += scratch[j] * window[j]
                if (c == 0) weight[i] += window[j] * window[j]
            }
        }
        val endNs = System.nanoTime()
        if (blocks++ % 8 < 2 || endNs - startNs > 743_000_000L) separationLog("VSEP_PERF",
            "fftMs" to (fftNs - startNs) / 1000000, "inferMs" to (modelNs - fftNs) / 1000000,
            "inverseMs" to (endNs - modelNs) / 1000000, "budgetMs" to 743,
            "backend" to backend, "block" to blocks, "rtf" to (endNs - startNs) / 743000000.0)
    }

    private var blocks = 0
    internal val inputNeeded get() = 2 * (need - queued)
    private val pureVoice = SeparationState(enabled = true, mode = VocalSeparationMode.VOCALS)
    internal fun extract(src: FloatArray, size: Int, end: Boolean): FloatArray {
        // The sink applies the only ramp, after aligning voice and original by sample index.
        previous = 1f
        side = 1f
        return process(src, pureVoice, end, size)
    }

    // Original PCM stays in the same queue as the inference window, including at 48 kHz.
    fun process(src: FloatArray, state: SeparationState, end: Boolean = false, size: Int = src.size): FloatArray {
        val result = FloatArray(2 * queued + size)
        var read = 0
        var written = 0
        while (read < size || (end && queued > 0)) {
            val take = min((need - queued) * 2, size - read)
            src.copyInto(pcm, (left + queued) * 2, read, read + take)
            read += take
            queued += take / 2
            if (queued < need && !end) break
            pcm.fill(0f, (left + queued) * 2)
            // The fade back to dry needs the current window, never the previous song segment.
            if (state.enabled || previous > 0f) {
                infer()
            }
            val count = min(queued, (STEP * scale + origin).roundToInt())
            val target = if (state.enabled) 1f - state.ratio else 0f
            val mode = if (state.mode == VocalSeparationMode.VOCALS) 1f else 0f
            if (previous == 0f) side = mode
            for (i in 0 until count) {
                val p = H + (i - origin) / scale
                val k = p.toInt()
                val a = (i * 50f / rate).coerceAtMost(1f)
                val wet = previous + a * (target - previous)
                val v = side + a * (mode - side)
                for (c in 0..1) {
                    val dry = pcm[2 * (left + i) + c]
                    val lo = vocal[2 * k + c] / weight[k].coerceAtLeast(1e-6f)
                    val hi = vocal[2 * k + 2 + c] / weight[k + 1].coerceAtLeast(1e-6f)
                    val voice = lo + (hi - lo) * (p - k).toFloat()
                    val stem = voice * v + (dry - voice) * (1f - v)
                    result[written++] = dry + wet * (stem - dry)
                }
            }
            previous = target
            side = mode
            origin += STEP * scale - count
            pcm.copyInto(pcm, 0, 2 * count, 2 * (left + queued))
            queued -= count
        }
        if (end) reset()
        return if (written == result.size) result else result.copyOf(written)
    }
}
