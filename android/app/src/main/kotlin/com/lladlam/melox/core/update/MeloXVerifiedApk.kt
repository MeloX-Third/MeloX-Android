package com.lladlam.melox.core.update

import java.io.File
import java.io.IOException
import java.io.InputStream

internal const val MaxUpdateBytes = 256L * 1024 * 1024
internal fun MeloXRelease.hasApkIntegrity(): Boolean = apkBytes in 1L..MaxUpdateBytes &&
    apkSha256?.matches(Regex("[a-fA-F0-9]{64}")) == true

// Never expose a partial download or overwrite a different version while an
// installer still has its URI. Read back the bytes actually stored on disk.
internal fun verifiedApkFile(dir: File, size: Long, hash: String, stream: InputStream,
    checkActive: () -> Unit = {}): File {
    require(size in 1L..MaxUpdateBytes && hash.matches(Regex("[a-fA-F0-9]{64}")))
    dir.mkdirs()
    val temp = File.createTempFile("update-", ".part", dir)
    try {
        temp.outputStream().use { output ->
            val buffer = ByteArray(65536)
            var written = 0L
            while (true) {
                checkActive()
                val n = stream.read(buffer)
                if (n < 0) break
                written += n
                if (written > size) throw IOException("APK too large")
                output.write(buffer, 0, n)
            }
            output.fd.sync()
        }
        checkActive()
        if (temp.length() != size || !MeloXApkDelta.sha256(temp).equals(hash, true)) {
            throw IOException("APK integrity mismatch")
        }
        val dest = File(dir, "update-${hash.lowercase()}.apk")
        if (!temp.renameTo(dest)) throw IOException("Cannot publish APK")
        return dest
    } finally {
        temp.delete()
    }
}
