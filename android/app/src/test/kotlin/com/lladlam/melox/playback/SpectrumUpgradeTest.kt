package com.lladlam.melox.playback

import java.nio.file.Files
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class SpectrumUpgradeTest {
    private fun base(ms: Long)=MeloXAutoMixTrackAnalysis(124.0,.86,0,ms,longArrayOf(100,590),
        longArrayOf(100),longArrayOf(100),listOf(MeloXAutoMixFrame(0,.4f,.3f,.4f,.3f,.02f,.5f,-20f)),ms,
        floatArrayOf(.1f),0,8)

    @Test fun skipsOnlyUnusedMiddle() {
        assertEquals(13*MeloXBeatNet.SAMPLE_RATE,SpectrumUpgrade.firstChunk(179000))
        assertEquals(MeloXBeatNet.SAMPLES,SpectrumUpgrade.firstChunk(192000))
        assertEquals(listOf(0L until 24000L),SpectrumUpgrade.ranges(24000))
        assertEquals(listOf(0L until 123999L),SpectrumUpgrade.ranges(123999))
        assertEquals(listOf(0L until 63000L,180000L until 240570L),SpectrumUpgrade.ranges(240570))
        assertTrue(runCatching { SpectrumUpgrade.ranges(0) }.isFailure)
    }
    @Test fun sparseRoundTripPreservesTimingAndFeatures() {
        val dir=Files.createTempDirectory("sparse").toFile()
        try {
            val input=base(240570)
            val parts=SpectrumUpgrade.ranges(input.durationMs).map { r ->
                r.first to List(((r.last-r.first+1000)/1000).toInt()) { i -> FloatArray(19) { (r.first/1000+i).toFloat() } }
            }
            assertTrue(runCatching { SpectrumUpgrade.merge(input,parts.take(1)) }.isFailure)
            val merged=SpectrumUpgrade.merge(input,parts)
            assertSame(input.frames,merged.frames)
            assertSame(input.beatTimesMs,merged.beatTimesMs)
            assertSame(input.blockPowers,merged.blockPowers)
            val bin=dir.resolve("x.bin"); val index=dir.resolve("x.idx")
            AnalysisBinary.writeTrack(bin,merged)
            val read=AnalysisBinary.readTrack(bin)
            assertEquals(241,read.localSpectrum.size)
            assertTrue(read.localSpectrum[120].isEmpty())
            assertEquals(180f,read.localSpectrum[180][0],0f)
            assertEquals(240f,read.localSpectrum[240][0],0f)
            assertEquals(62f,read.localSpectrum[62][0],0f)
            assertEquals(3,read.queueTrack("x").spectrumMask)
            assertEquals(0,input.queueTrack("x").spectrumMask)
            assertEquals(1,SpectrumUpgrade.coverage(240570,parts.first().second))
            assertTrue(read.seamMap().points.all { it.spectrum?.size==19 })
            for (mask in listOf(-1,0,1,2,3)) {
                AnalysisBinary.writeIndex(index,bin,read.queueTrack("x").copy(spectrumMask=mask))
                assertEquals(mask,AnalysisBinary.readIndex(index,bin,"x").spectrumMask)
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun samePcmSameSpectrumWithoutInference() {
        val pcm=FloatArray(MeloXBeatNet.SAMPLES) { i -> (.3*sin(i*.17)+.2*sin(i*.13)+.03*sin(i*.0021)).toFloat() }
        var calls=0
        fun regular(n: Int)=MeloXBeatNet.analyze(pcm,n,0) { calls++; FloatArray(3200) }.spectra
        fun fast(n: Int)=MeloXBeatNet.spectrumOnly(pcm,n)
        for (n in listOf(1,22050,77881,pcm.size)) {
            val old=regular(n);val before=calls;val upgraded=fast(n)
            assertEquals(before,calls)
            assertEquals(old.size,upgraded.size)
            old.indices.forEach { i -> assertArrayEquals(old[i],upgraded[i],0f) }
        }
        val normal=LongArray(5); val sparse=LongArray(5)
        repeat(5) { i ->
            normal[i]=kotlin.system.measureNanoTime { regular(pcm.size) }
            sparse[i]=kotlin.system.measureNanoTime { fast(pcm.size) }
        }
        println("FFT_BENCH samples=${pcm.size} fullFrontendUs=${normal.sorted()[2]/1000} spectrumUs=${sparse.sorted()[2]/1000} model=stub")
    }
    @Test fun rangeChecks() {
        assertEquals(5000L,rangeTotal("bytes 1024-4999/5000",1024))
        assertNull(rangeTotal(null,0))
        assertNull(rangeTotal("bytes 0-4999/5000",1024))
        assertNull(rangeTotal("bytes 0-5000/5000",0))
        assertNull(rangeTotal("bytes 55-20/90",55))
        assertNull(rangeTotal("bytes 0-10/*",0))
    }
    @Test fun admissionBacksOffAndRecovers() {
        val throttle=AnalysisThrottle(); val max=AnalysisBudget(2,4)
        assertEquals(max,throttle.adjust(max,0,0))
        assertEquals(max,throttle.adjust(max,12000,10))
        assertEquals(3,throttle.adjust(max,24000,13).decoders)
        assertEquals(4,throttle.adjust(max,41000,22).decoders)
        assertEquals(AnalysisBudget(1,1),analysisBudget(8,true,false,0,false,true,false,mixing=true))
        assertEquals(AnalysisBudget(1,1),analysisBudget(8,true,false,0,false,true,false,backoff=true))
    }
}
