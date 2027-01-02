package com.lladlam.melox.playback.vocalsep

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class SeparationState(
    val enabled: Boolean = false,
    val mode: VocalSeparationMode = VocalSeparationMode.ACCOMPANIMENT,
    val ratio: Float = 0f,
    val revision: Int = 0,
    val track: String? = null,
    val error: Boolean = false,
)

internal enum class SeparationModelStatus { Missing, UpdateAvailable, Current }

internal fun separationModelStatus(hash: String?): SeparationModelStatus = when {
    hash == null -> SeparationModelStatus.Missing
    hash == FastV2.HASH -> SeparationModelStatus.Current
    else -> SeparationModelStatus.UpdateAvailable
}

internal fun acceptsSeparationModelHash(hash: String, download: Boolean): Boolean =
    hash == FastV2.HASH || (!download && (hash == FastV2.LEGACY_V1_HASH || hash == Separation.LEGACY_MSS_HASH))

internal object Separation {
    val state = MutableStateFlow(SeparationState())

    fun saveChoice(context: Context) {
        val choice = state.value
        context.getSharedPreferences("vocal_mix", Context.MODE_PRIVATE).edit()
            .putBoolean("voice", choice.mode == VocalSeparationMode.VOCALS)
            .putFloat("dry", choice.ratio).apply()
    }

    fun restoreChoice(context: Context) {
        val prefs = context.getSharedPreferences("vocal_mix", Context.MODE_PRIVATE)
        val mode = if (prefs.getBoolean("voice", false)) VocalSeparationMode.VOCALS else VocalSeparationMode.ACCOMPANIMENT
        state.update { if (it.enabled) it else it.copy(mode = mode, ratio = prefs.getFloat("dry", 0f).coerceIn(0f, .97f)) }
    }

    fun trackChanged(id: String?) = state.update {
        if (it.track == id && id != null) it else SeparationState(mode = it.mode, track = id, revision = it.revision + 1, ratio = it.ratio)
    }

    fun toggle(long: Boolean) = state.update {
        val vocals = long && (!it.enabled || it.mode != VocalSeparationMode.VOCALS)
        it.copy(enabled = long || !it.enabled, error = false,
            mode = if (!long) it.mode else if (vocals) VocalSeparationMode.VOCALS else VocalSeparationMode.ACCOMPANIMENT)
    }

    fun choose(mode: VocalSeparationMode?) = state.update {
        it.copy(enabled = mode != null, mode = mode ?: it.mode, error = false)
    }

    fun adjust(ratio: Float) = state.update { it.copy(enabled = true, ratio = ratio.coerceIn(0f, 1f), error = false) }

    fun finish(previous: Float) = state.update {
        if (it.ratio >= .98f) it.copy(enabled = false, ratio = previous) else it
    }

    internal const val MODEL_URL = "https://mdl.lladlam.top/models/urktv/v2/fast-64-fp16-refine.tflite"
    /** Imported legacy mss-model.tflite; downloaded/installed Fast V2 has its own pinned hash. */
    internal const val LEGACY_MSS_HASH = "5c26862181c29cc24d0f39c247910195eaf1fa685451b88748c497dba7b664e5"

    fun modelStatus(context: Context): SeparationModelStatus {
        val file = VocalSepModels.modelFile(context)
        if (!file.isFile) return SeparationModelStatus.Missing
        return separationModelStatus(runCatching { sha256(file) }.getOrNull())
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun download(context: Context) {
        val url = java.net.URL(MODEL_URL)
        val connection = url.openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 60000
            require(connection.responseCode == 200)
            connection.inputStream.use { input -> replace(context, input, true) }
        } finally {
            connection.disconnect()
        }
    }

    fun install(context: Context, uri: Uri?) {
        if (uri == null) replace(context, null, false)
        else checkNotNull(context.contentResolver.openInputStream(uri)).use { replace(context, it, false) }
    }

    @Synchronized
    private fun replace(context: Context, input: java.io.InputStream?, download: Boolean) {
        val target = VocalSepModels.modelFile(context)
        if (input == null) {
            check(!target.exists() || target.delete())
        } else {
            val temp = File.createTempFile("mss", ".tmp", target.parentFile)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        var size = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            size += count
                            require(size <= FastV2.SIZE)
                            digest.update(buffer, 0, count)
                            out.write(buffer, 0, count)
                        }
                    }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                require(acceptsSeparationModelHash(hash, download))
                try {
                    android.system.Os.rename(temp.absolutePath, target.absolutePath)
                } catch (error: Exception) {
                    // Keep the previous installed model if the atomic replacement is unavailable.
                    temp.delete()
                    throw java.io.IOException("无法替换本地分离模型", error)
                }
            } finally {
                temp.delete()
            }
        }
        state.update { it.copy(enabled = false, error = false, revision = it.revision + 1) }
    }
}

// Estimate a common centre in the vocal band. Preserve low bass and stereo side information.
internal class StereoCentre : MssModel {
    override val stateSizes = IntArray(0)
    override fun close() = Unit
    override fun run(spectrumIn: FloatArray, states: Array<FloatArray>, spectrumOut: FloatArray) {
        val n = MssEngine.BINS
        for (t in 0 until MssEngine.FRAMES) for (f in 0 until n) {
            val i = t * 4 * n + f
            val lr = spectrumIn[i]
            val li = spectrumIn[i + n]
            val rr = spectrumIn[i + 2 * n]
            val ri = spectrumIn[i + 3 * n]
            val power = lr * lr + li * li + rr * rr + ri * ri
            val coherence = (2f * (lr * rr + li * ri) / (power + 1e-12f)).coerceIn(0f, 1f)
            val mask = coherence * ((f - 4) / 5f).coerceIn(0f, 1f) * ((480 - f) / 120f).coerceIn(0f, 1f)
            for (plane in 0..3) {
                val index = i + plane * n
                val out = t * 16 * n + f + plane * n
                val centre = (spectrumIn[index] + spectrumIn[index xor (2 * n)]) * .5f * mask
                spectrumOut[out] = centre
                spectrumOut[out + 4 * n] = spectrumIn[index] - centre
            }
        }
    }
}

internal fun separationLog(tag: String, vararg fields: Pair<String, Any?>) {
    if (tag == "VSEP_PERF") runCatching { Log.i(tag, fields.contentToString()) }
    if (tag == "VSEP_FAIL" || tag == "VSEP_ERR") runCatching { Log.w(tag, fields.contentToString()) }
}

@UnstableApi
internal fun vocalsepFactory(context: Context, isPrimary: () -> Boolean = { true }): VocalSeparationProcessor {
    val app = context.applicationContext
    val idle = SeparationState(revision = -1)
    return VocalSeparationProcessor(
        fastContext = app,
        fastFile = { VocalSepModels.modelFile(app).takeIf { it.length() == FastV2.SIZE } },
        engineProvider = {
            if (VocalSepModels.modelFile(app).isFile) VocalSepModels.loadModel(app)?.let(::MssEngine)
            else MssEngine(StereoCentre())
        },
        fallbackEngineProvider = { VocalSepModels.loadModel(app, forceCpu = true)?.let(::MssEngine) },
        onHardwareFallback = { backend, why -> VocalSepModels.markBackendFailed(app, backend, why) },
        onUnavailable = { Separation.state.update { it.copy(enabled = false, error = true, revision = it.revision + 1) } },
        controls = { if (isPrimary()) Separation.state.value else idle },
    )
}
