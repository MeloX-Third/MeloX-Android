package com.lladlam.melox.core.download

import java.io.File
import java.io.InputStream

private const val PROVIDER_LOCAL_COPY_BUFFER_SIZE = 64 * 1024

/** Copies provider-local audio without exposing an incomplete destination file. */
internal fun copyProviderLocalAudio(
    input: InputStream,
    destination: File,
    maxBytes: Long,
    isActive: () -> Boolean,
    onProgress: (Long, Long?) -> Unit,
) {
    val parent = destination.parentFile ?: File(".")
    var temporary: File? = null
    var published = false

    try {
        input.use {
            check(isActive()) { "CANCELLED" }
            check(!Thread.currentThread().isInterrupted) { "CANCELLED" }
            check(!destination.exists()) { "DOWNLOAD_FAILED" }

            val part = File.createTempFile("melox-provider-copy-", ".part", parent)
            temporary = part
            part.outputStream().buffered().use { output ->
                val buffer = ByteArray(PROVIDER_LOCAL_COPY_BUFFER_SIZE)
                var received = 0L
                onProgress(0L, null)
                while (true) {
                    check(isActive() && !Thread.currentThread().isInterrupted) { "CANCELLED" }
                    val count = input.read(buffer)
                    if (count < 0) break
                    received += count
                    check(received <= maxBytes) { "DOWNLOAD_FAILED" }
                    output.write(buffer, 0, count)
                }
                check(received > 0) { "DOWNLOAD_FAILED" }
                onProgress(received, received)
            }
        }

        // Do not publish data that was read successfully but became stale while
        // either stream was closing. The part is still private to this attempt.
        check(isActive() && !Thread.currentThread().isInterrupted) { "CANCELLED" }
        check(!destination.exists()) { "DOWNLOAD_FAILED" }
        val part = checkNotNull(temporary)
        check(part.renameTo(destination)) { "DOWNLOAD_FAILED" }
        published = true
    } finally {
        if (!published) temporary?.delete()
    }
}
