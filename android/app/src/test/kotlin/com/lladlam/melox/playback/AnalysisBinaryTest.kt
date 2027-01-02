package com.lladlam.melox.playback

import org.junit.Assert.*
import org.junit.Test
import java.io.RandomAccessFile
import java.nio.file.Files

class AnalysisBinaryTest {
    @Test fun roundTripAndRejectDamagedEntries() {
        val dir = Files.createTempDirectory("mx-cache").toFile()
        try {
            val data = dir.resolve("sample.bin")
            val index = dir.resolve("sample.idx")
            val track = MeloXAutoMixTrackAnalysis(119.9,.8,20,240000,longArrayOf(23,42),longArrayOf(23),longArrayOf(42),
                List(12000) { MeloXAutoMixFrame(it*20L,.2f,.3f,.5f,.2f,.1f,.6f,-16.7f) },241000,floatArrayOf(.25f,.43f),100,19)
            AnalysisBinary.writeTrack(data,track)
            val restored = AnalysisBinary.readTrack(data)
            assertEquals(track, restored.copy(beatTimesMs=track.beatTimesMs,downbeatTimesMs=track.downbeatTimesMs,
                phraseBoundariesMs=track.phraseBoundariesMs,blockPowers=track.blockPowers))
            assertArrayEquals(track.beatTimesMs,restored.beatTimesMs)
            assertArrayEquals(track.downbeatTimesMs,restored.downbeatTimesMs)
            assertArrayEquals(track.phraseBoundariesMs,restored.phraseBoundariesMs)
            assertArrayEquals(track.blockPowers,restored.blockPowers,0f)
            val expected = track.queueTrack("id")
            AnalysisBinary.writeIndex(index,data,expected)
            assertEquals(expected,AnalysisBinary.readIndex(index,data,"id"))
            assertTrue(index.length() < 200)
            RandomAccessFile(data,"rw").use { it.seek(1000); it.writeInt(123) }
            assertTrue(runCatching { AnalysisBinary.readTrack(data) }.isFailure)
            data.writeBytes(byteArrayOf(1))
            assertTrue(runCatching { AnalysisBinary.readIndex(index,data,"id") }.isFailure)
            assertTrue(runCatching { AnalysisBinary.readTrack(data) }.isFailure)
        } finally { dir.deleteRecursively() }
    }
}
