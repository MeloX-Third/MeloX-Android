package com.lladlam.melox.core.update

import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VerifiedApkTest {
    @get:Rule val temp = TemporaryFolder()
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    @Test fun onlyCompleteMatchingBytesArePublished() {
        val apk = verifiedApkFile(temp.root, 3, sha, "abc".byteInputStream())
        assertEquals("abc", apk.readText())
        for (bad in listOf("", "ab", "abx", "abcd")) {
            val failure = runCatching { verifiedApkFile(temp.root, 3, sha, bad.byteInputStream()) }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertEquals(listOf(apk), temp.root.listFiles()!!.toList())
            assertEquals("abc", apk.readText())
        }
    }
    @Test fun cancellationNeverLeavesAPartialFile() {
        val e = runCatching { verifiedApkFile(temp.root, 3, sha, "abc".byteInputStream()) {
            throw kotlinx.coroutines.CancellationException()
        } }.exceptionOrNull()
        assertTrue(e is kotlinx.coroutines.CancellationException)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }
    @Test fun malformedManifestCannotStartWriting() {
        for ((n,h) in listOf(0L to sha, MaxUpdateBytes + 1 to sha, 3L to "")) {
            assertTrue(runCatching { verifiedApkFile(temp.root,n,h,"abc".byteInputStream()) }.isFailure)
        }
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }
}
