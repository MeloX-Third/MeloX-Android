package com.lladlam.melox.ui.player

import com.lladlam.melox.core.lyrics.LyricLine
import com.lladlam.melox.core.lyrics.LyricSyllable
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricPendingGainTest {
    @Test fun firstFrameAndFocusRampNeverDoubleDimUnsungText() {
        val sweep = LyricSweep(listOf(SweepSpan(500,1500,0f,100f)),1,18f)
        for (time in listOf(499L,500L,501L,516L,560L,620L,499L)) {
            val phase = leadSweepPhase(time,500,1500)
            val active = phase == LeadSweepPhase.Sweeping
            val focus = ((time - 500) / 120f).coerceIn(0f,1f)
            val parent = lyricLeadGain(.4f + .6f * focus, phase == LeadSweepPhase.Pending,1f,0f,active)
            val mask = if (active) sweep.mask(time,90f) else 1f
            assertEquals("time=$time",.2f,parent * mask,.0001f)
        }
        assertEquals(LeadSweepPhase.Finished,leadSweepPhase(1500,500,1500))
        assertEquals(LeadSweepPhase.Finished,leadSweepPhase(500,500,500))
    }

    @Test fun earlyFocusDoesNotLightTheLeadBeforeItsFirstVocal() {
        val line = LyricLine(100, 1600, " A", listOf(LyricSyllable(" ",100,500),LyricSyllable("A",500,1700)))
        assertEquals(500L, lyricLeadOnset(line,true))
        assertEquals(100L, lyricLeadOnset(line,false))
        assertEquals(100L, lyricLeadOnset(line.copy(syllables = emptyList()),true))
        for (normal in listOf(.4f,1f)) {
            assertEquals(.2f,lyricLeadGain(normal,true,1f,0f),.0001f)
            assertEquals(normal,lyricLeadGain(normal,false,1f,0f),.0001f)
        }
    }
    @Test fun visibilityAndPreviewSurviveTheCap() {
        assertEquals(.1f,lyricLeadGain(.4f,true,.5f,0f),.0001f)
        assertEquals(.72f,lyricLeadGain(.72f,true,1f,1f),.0001f)
        assertEquals(.05f,lyricLeadGain(.05f,true,1f,0f),.0001f)
    }
    @Test fun haloPeakIsLowerWithoutChangingSweep() {
        assertEquals(.75f,lyricHaloGain(1f,1f,1f),.0001f)
        assertEquals(0f,lyricHaloGain(1f,1f,0f),.0001f)
        assertEquals(1f,sweepAlpha(1f,.65f),.0001f)
    }
}
