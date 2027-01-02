package com.lladlam.melox.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SeamlessTest {
    private val settings = MeloXAutoMixSettings(queueActive=true)
    private fun track(lead: Int=0, tail: Int=1800): MeloXAutoMixTrackAnalysis {
        val powers = FloatArray(1800) { if (it in lead until tail) .02f else 0f }
        return MeloXAutoMixTrackAnalysis(120.0,.95,lead*100L,tail*100L,
            LongArray(360){ it*500L },LongArray(90){ it*2000L },LongArray(23){ it*8000L },
            List(1800){ i -> MeloXAutoMixFrame(i*100L,if (powers[i]>0) .6f else 0f,
                .35f,.4f,.25f,.14f,if (i%5==0) .9f else .05f,if(powers[i]>0) -17f else -120f) },
            180000,powers,lead*100L,0,List(180){ FloatArray(19){ if(it==0) 1f else .1f } })
    }
    @Test fun optInAndExplicitStyles() {
        assertEquals(QueueStyle.Seamless,MeloXAutoMixSettings().queueStyle)
        assertFalse(MeloXAutoMixSettings().seamless)
        assertFalse(settings.copy(mode=MeloXAutoMixMode.Fixed).seamless)
        assertEquals(90000L,settings.effectivePreloadMs)
        assertEquals(75000L,settings.copy(preloadLeadMs=30000).effectivePreloadMs)
        for (style in QueueStyle.entries.drop(1)) {
            val explicit=settings.copy(queueStyle=style,preloadLeadMs=30000)
            assertFalse(explicit.seamless)
            assertEquals(30000L,explicit.effectivePreloadMs)
        }
    }
    @Test fun windowsAndSilence() {
        val a=track().seamMap()
        val cues=SeamSearch.shortlist(a,a,130000)
        assertTrue(cues.size in 1..16 && cues.any { it.entry==0L })
        assertTrue(cues.all { it.start>=130000 && it.entry in 0..30000 && it.span in 1500..32000 && it.start+it.span<=179300 })
        assertTrue(SeamSearch.shortlist(a,track(1800).seamMap()).isEmpty())
        assertTrue(SeamSearch.shortlist(a,a.copy(duration=11000)).isEmpty())
        assertEquals(40000L,SeamSearch.earliest(60000))
        assertEquals(12000L,SeamSearch.latestEntry(60000))
        assertTrue(SeamSearch.shortlist(a,a,179900).isEmpty())
    }
    @Test fun breathAndWordGuards() {
        val lines=listOf(500L..1400L,1900L..2500L,4000L..4500L)
        for (t in listOf(550L,1600L,2550L,3900L)) assertFalse(SeamPlanner.cutAllowed(t,lines))
        assertTrue(SeamPlanner.cutAllowed(3000,lines))
        assertTrue(SeamPlanner.cutAllowed(0,lines))
    }
    @Test fun phaseAndOverlap() {
        val a=track(tail=1650); val b=track(80)
        val cue=SeamCue(128060,8000,16000,.95,.9,1.0,true,1.0,1.0)
        val result=requireNotNull(SeamPlanner.choose(settings,a,b,emptyList(),emptyList(),cues=listOf(cue)))
        println(result.diagnostic)
        assertEquals(128000L,result.plan.outgoingStartMs)
        assertEquals(8000L,result.plan.incomingStartMs)
        assertTrue(result.diagnostic.contains("driftMs=0.0"))
        assertNull(SeamPlanner.choose(settings,a,b,emptyList(),listOf(7000L..9500L),cues=listOf(cue)))
        assertNull(SeamPlanner.choose(settings,a,b,listOf(120000L..155000L),listOf(8200L..28000L),cues=listOf(cue)))
        assertNull(SeamPlanner.choose(settings,a,b,listOf(128000L..143000L),listOf(8200L..24000L),cues=listOf(cue)))
    }
    @Test fun planningAndReuse() = runBlocking {
        val a=track(tail=1650); val b=track(80)
        val queue=SeamQueue()
        val all=mapOf("a" to a,"b" to b,"c" to b,"d" to b,"e" to b)
        val path=queue.path(all.map { it.value.queueTrack(it.key) },settings,0,7,0,
            { all.getValue(it).seamMap() },{ all[it] },{ emptyList() },{ println(it) })
        assertEquals(4,path.distinct().size)
        fun decision(after: Long=0,lines: List<LongRange> = emptyList(),s: MeloXAutoMixSettings=settings)=
            queue.decision(s,"a",path.first(),a,b,emptyList(),lines,after)
        val result=requireNotNull(decision())
        println(result.diagnostic)
        assertTrue(result.diagnostic.startsWith("cache=hit"))
        assertTrue(result.plan.incomingStartMs in 8000L..30000L)
        assertTrue(result.plan.outgoingStartMs in 120000L..165000L)
        assertNull(decision(179900))
        // Late lyrics cover every nonzero cue. The untouched opening is still safe.
        val revised=requireNotNull(decision(lines=listOf(1L..31000L)))
        assertFalse(revised.diagnostic.startsWith("cache=hit"))
        assertEquals(0L,revised.plan.incomingStartMs)
        assertNull(decision(s=settings.copy(queueActive=false)))
    }
    @Test fun lowConfidenceKeepsOriginalSpeed() {
        val a=track().copy(confidence=.01)
        val cue=SeamCue(128000,8000,16000,.95,.9,1.025,true,1.0,1.0)
        val p=requireNotNull(SeamPlanner.choose(settings,a,a,emptyList(),emptyList(),cues=listOf(cue))).plan
        assertEquals(1f,p.incomingStartRate,0f)
        assertEquals(1f,p.outgoingEndRate,0f)
        assertNull(p.profile?.bassSwap)
    }
    @Test fun bassSwap() {
        val p=AutoMixProfile(.5,0.0,1.0,.5,.5,spanMs=16000,bassSwap=.5)
        assertEquals(0.0,p.eq(0.0).first.low,.001)
        assertEquals(-6.0,p.eq(.5).first.low,.001)
        assertEquals(-6.0,p.eq(.5).second.low,.001)
        assertEquals(0.0,p.eq(1.0).second.low,.001)
    }
    @Test fun segmentIntegrityAndLegacy() {
        val dir=Files.createTempDirectory("seam").toFile()
        try {
            val data=dir.resolve("a.bin"); val seg=dir.resolve("a.seg"); val a=track()
            AnalysisBinary.writeTrack(data,a)
            val restored=AnalysisBinary.readTrack(data)
            assertArrayEquals(a.localSpectrum[10],restored.localSpectrum[10],0f)
            AnalysisBinary.writeSegments(seg,data,restored.seamMap())
            assertTrue(seg.length() in 4096..12288)
            val points=AnalysisBinary.readSegments(seg,data).points
            assertArrayEquals(a.localSpectrum[10],points[10].spectrum,.001f)
            seg.writeBytes(seg.readBytes().apply { this[90]=(this[90]+1).toByte() })
            assertTrue(runCatching { AnalysisBinary.readSegments(seg,data) }.isFailure)
            AnalysisBinary.writeTrack(data,a.copy(localSpectrum=emptyList()))
            assertTrue(AnalysisBinary.readTrack(data).seamMap().points.all { it.spectrum==null })
        } finally { dir.deleteRecursively() }
    }
    @Test fun firstLineBeforeCover() {
        assertTrue(seamLyricsReady(false,-4100,200,.50f))
        assertTrue(seamLyricsReady(false,-4300,-22,.52f))
        assertFalse(seamLyricsReady(true,100,10,.6f))
        assertFalse(seamLyricsReady(false,1200,10,.6f))
        assertFalse(seamLyricsReady(false,-2000,3124,.52f))
        assertFalse(seamLyricsReady(false,-2000,20,.01f))
    }
    @Test fun observedTempoPairs() {
        val shift=SeamPlanner.commonShift(156.0858/164.8122,.03)
        assertEquals(-.0272,shift,.0001)
        assertEquals(156.0858*(1-shift),164.8122*(1+shift),.00001)
        assertEquals(0.0,SeamPlanner.commonShift(84.2839*2/156.0858,.03),0.0)
        assertEquals(0.0,SeamPlanner.commonShift(156.0858/164.8122,.01),0.0)
    }
    @Test fun sharedClockIntegral() {
        for ((from,to) in listOf(1f to 1.027f,.973f to 1f)) {
            var sum=0.0
            for (i in 1..16000) {
                sum+=MeloXAutoMixEnvelope.rate(from,to,(i-.5)/16000,true)
                if (i%400==0) {
                    val t=i/16000.0
                    assertEquals(sum,MeloXAutoMixEnvelope.contentDuration(16000,from,to,t,true),.01)
                    assertEquals(t,MeloXAutoMixEnvelope.progress(sum.toLong(),16000,from,to,true),.0001)
                }
            }
        }
    }
    @Test fun startupRejectsPollutedSamples() {
        val startup=SeamStartup()
        startup.observe(1,0,197,true)
        assertEquals(75L,startup.lead(1))
        assertEquals(0L,startup.lead(2))
        startup.observe(1,75,111,false)
        startup.observe(1,75,800,true)
        assertEquals(75L,startup.lead(1))
        repeat(10) { startup.observe(1,startup.lead(1),190-startup.lead(1),true) }
        assertEquals(160L,startup.lead(1))
        val meter=MixRunMeter()
        meter.discontinuity(); meter.underrun(160)
        assertFalse(meter.cleanClock)
    }
    @Test fun newAnchorsRespectBothSingers() {
        val a=track().seamMap()
        val left=listOf(120000L..156000L,157100L..180000L)
        val right=listOf(500L..9100L,10400L..29000L)
        val cues=SeamSearch.vocalCues(a,a,130000,left,right)
        assertTrue(cues.any { it.entry in 9300..10240 })
        assertTrue(cues.all { it.start+it.span in 156200..156940 && SeamPlanner.cutAllowed(it.entry,right) })
    }
    @Test fun missingSpectrumIsNotMeasuredHarmony() {
        val a=track().seamMap()
        val legacy=track().copy(localSpectrum=emptyList()).seamMap()
        assertFalse(legacy.hasSpectrum)
        assertTrue(a.hasSpectrum)
        assertEquals(0,SeamSearch.shortlist(a,legacy).first().harmonicSlices)
        assertEquals(5,SeamSearch.shortlist(a,a).first().harmonicSlices)
    }
}
