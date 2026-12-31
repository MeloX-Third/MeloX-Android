package com.lladlam.melox.core.download

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProviderLocalCopyTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun readExceptionCleansPartAndCanRetry() {
        val destination = temporaryFolder.newFile("audio.bin").apply { delete() }
        val firstInput = ReadFailingInputStream("partial".toByteArray())

        try {
            copyProviderLocalAudio(
                input = firstInput,
                destination = destination,
                maxBytes = 1024L,
                isActive = { true },
                onProgress = { _, _ -> },
            )
            fail("read failure should be propagated")
        } catch (error: IOException) {
            assertEquals("read failed", error.message)
        }

        assertTrue(firstInput.closed)
        assertFalse(destination.exists())

        val retry = "complete audio".toByteArray()
        copyProviderLocalAudio(
            input = ByteArrayInputStream(retry),
            destination = destination,
            maxBytes = retry.size.toLong(),
            isActive = { true },
            onProgress = { _, _ -> },
        )

        assertEquals(retry.toList(), destination.readBytes().toList())
    }

    @Test
    fun cancellationLeavesNoDestinationAndDoesNotDeleteOtherPartFiles() {
        val destination = temporaryFolder.newFile("audio.bin").apply { delete() }
        val unrelatedPart = File(temporaryFolder.root, "melox-provider-copy-unrelated.part")
            .apply { writeText("keep") }
        var active = true
        val progress = mutableListOf<Pair<Long, Long?>>()

        assertDownloadFailure("CANCELLED") {
            copyProviderLocalAudio(
                input = ByteArrayInputStream("audio".toByteArray()),
                destination = destination,
                maxBytes = 1024L,
                isActive = { active },
                onProgress = { received, expected ->
                    progress += received to expected
                    active = false
                },
            )
        }

        assertEquals(listOf(0L to null), progress)
        assertFalse(destination.exists())
        assertTrue(unrelatedPart.exists())
    }

    @Test
    fun successfulCopyReportsStartAndCompletedProgress() {
        val destination = temporaryFolder.newFile("audio.bin").apply { delete() }
        val bytes = "audio bytes".toByteArray()
        val progress = mutableListOf<Pair<Long, Long?>>()

        copyProviderLocalAudio(
            input = ByteArrayInputStream(bytes),
            destination = destination,
            maxBytes = bytes.size.toLong(),
            isActive = { true },
            onProgress = { received, expected -> progress += received to expected },
        )

        assertEquals(bytes.toList(), destination.readBytes().toList())
        assertEquals(
            listOf(0L to null, bytes.size.toLong() to bytes.size.toLong()),
            progress,
        )
    }

    @Test
    fun existingDestinationIsNotOverwritten() {
        val destination = temporaryFolder.newFile("audio.bin")
        val original = "old audio".toByteArray()
        destination.writeBytes(original)
        val input = TrackingInputStream("new audio".toByteArray())

        assertDownloadFailure("DOWNLOAD_FAILED") {
            copyProviderLocalAudio(
                input = input,
                destination = destination,
                maxBytes = 1024L,
                isActive = { true },
                onProgress = { _, _ -> },
            )
        }

        assertTrue(input.closed)
        assertEquals(original.toList(), destination.readBytes().toList())
    }

    @Test
    fun emptyAndOverLimitCopiesFailWithoutPublishing() {
        val emptyDestination = temporaryFolder.newFile("empty.bin").apply { delete() }
        assertDownloadFailure("DOWNLOAD_FAILED") {
            copyProviderLocalAudio(
                input = ByteArrayInputStream(ByteArray(0)),
                destination = emptyDestination,
                maxBytes = 1024L,
                isActive = { true },
                onProgress = { _, _ -> },
            )
        }
        assertFalse(emptyDestination.exists())

        val oversizedDestination = temporaryFolder.newFile("oversized.bin").apply { delete() }
        assertDownloadFailure("DOWNLOAD_FAILED") {
            copyProviderLocalAudio(
                input = ByteArrayInputStream("too large".toByteArray()),
                destination = oversizedDestination,
                maxBytes = 3L,
                isActive = { true },
                onProgress = { _, _ -> },
            )
        }
        assertFalse(oversizedDestination.exists())
    }

    @Test
    fun sourceCloseFailureDoesNotPublish() {
        val destination = temporaryFolder.newFile("audio.bin").apply { delete() }
        val input = CloseFailingInputStream("audio".toByteArray())

        try {
            copyProviderLocalAudio(
                input = input,
                destination = destination,
                maxBytes = 1024L,
                isActive = { true },
                onProgress = { _, _ -> },
            )
            fail("close failure should be propagated")
        } catch (error: IOException) {
            assertEquals("close failed", error.message)
        }

        assertTrue(input.closed)
        assertFalse(destination.exists())
    }

    private fun assertDownloadFailure(expected: String, block: () -> Unit) {
        try {
            block()
            fail("expected $expected")
        } catch (error: IllegalStateException) {
            assertEquals(expected, error.message)
        }
    }

    private open class TrackingInputStream(private val bytes: ByteArray) : InputStream() {
        private var position = 0
        var closed = false
            private set

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position == bytes.size) return -1
            val count = minOf(length, bytes.size - position)
            bytes.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun read(): Int {
            if (position == bytes.size) return -1
            return bytes[position++].toInt() and 0xff
        }

        override fun close() {
            closed = true
        }
    }

    private class ReadFailingInputStream(bytes: ByteArray) : TrackingInputStream(bytes) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count >= 0) return count
            throw IOException("read failed")
        }
    }

    private class CloseFailingInputStream(bytes: ByteArray) : TrackingInputStream(bytes) {
        override fun close() {
            super.close()
            throw IOException("close failed")
        }
    }
}
