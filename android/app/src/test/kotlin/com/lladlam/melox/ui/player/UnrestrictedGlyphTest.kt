package com.lladlam.melox.ui.player

import com.lladlam.melox.core.lyrics.*
import org.junit.Assert.*
import org.junit.Test
import com.lladlam.melox.ui.settings.MeloXLyricsGroupingMode

class UnrestrictedGlyphTest {
    @Test fun clustersUseFullIntervalsWithoutSurrogateOrAccentSplits() {
        val mode = MeloXLyricsGroupingMode.Character
        val text = "我👩‍💻e\u0301?"
        val line = LyricLine(0, 4000, text, listOf(LyricSyllable(text,0,4000)))
        val cells = sourceGlyphTimings(line, mode, mode, 950).filterNotNull()
        assertEquals(listOf(0,1,6,8), cells.map { it.textOffset })
        assertEquals(listOf(0f,1000f,2000f,3000f), cells.map { it.start })
        assertTrue(cells.all { it.end - it.start == 1000f })
    }
    @Test fun mixedLongToneActuallyGlowsAndMovesButReducedMotionStaysStill() {
        val mode = MeloXLyricsGroupingMode.Character
        for (word in listOf("音?", "A–a", "啊a", "1?", "e\u0301", "👩‍💻")) {
            val line = LyricLine(0, 1800, word, listOf(LyricSyllable(word,0,1800)))
            val timings = sourceGlyphTimings(line, mode, mode, 950)
            val tone = checkNotNull(timings.first())
            assertTrue(tone.isLongTone)
            val fx = sourceGlyphVisual(tone, 425, 3f, false, 1f, MeloXGlyphVisual())
            assertTrue(fx.glow > 0f)
            assertTrue(fx.shakeXPx != 0f || fx.shakeYPx != 0f)
            val still = sourceGlyphVisual(tone, 425, 3f, true, 1f, MeloXGlyphVisual())
            assertEquals(0f,still.glow,0f)
            assertEquals(0f,still.shakeXPx,0f)
            assertEquals(0f,still.shakeYPx,0f)
        }
    }
}
