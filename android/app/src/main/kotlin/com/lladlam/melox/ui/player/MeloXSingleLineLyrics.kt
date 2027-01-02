package com.lladlam.melox.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.core.lyrics.*
import com.lladlam.melox.ui.settings.MeloXSettingsRuntime as Settings
import com.lladlam.melox.ui.settings.MeloXPlayerBackgroundMode

/** One active timestamp group, not a one-line truncation of long lyrics. */
@Composable
internal fun MeloXSingleLineLyrics(
    document: LyricsDocument?, artwork: String?, title: String, fontSize: Int,
    playing: Boolean, position: () -> Long,
) {
    val pseudo = Settings.lyricPseudoTimingEnabled
    val bracket = Settings.qqBracketBackingVocals
    val rendered = remember(document, pseudo, bracket) {
        val grouped = if (bracket) document?.withQqBracketBackingVocals() else document
        if (pseudo) grouped?.withPseudoTiming() else grouped
    }
    val timed = Settings.lyricWordByWordEnabled && remember(rendered) { rendered?.lines?.any { it.syllables.isNotEmpty() } == true }
    val offset = if (timed && !Settings.lyricAdvanceAppliesToWordByWord) 0 else Settings.lyricAdvanceMs
    val clock = remember(position, offset) { { (position() + offset).coerceAtLeast(0L) } }
    val index by remember(rendered, clock) { derivedStateOf {
        rendered?.highlightedIndex(clock(), LyricHighlightStrategy.FirstSyllableOrLineStart)
    } }
    val line = index?.let { rendered?.lines?.getOrNull(it) }
    val mode = Settings.playerBackgroundMode
    val light = mode == MeloXPlayerBackgroundMode.FlowingLight || mode == MeloXPlayerBackgroundMode.AppleLyrics
    val sung = rememberLyricSungColor(artwork)
    Box(Modifier.fillMaxWidth().heightIn(min = 106.dp).clip(RoundedCornerShape(20.dp))
        .background(Color(0xff29252a)), contentAlignment = Alignment.CenterStart) {
        when (mode) {
            MeloXPlayerBackgroundMode.FlowingLight -> MeloXFlowingLightBackdrop(artwork, playing,
                modifier = Modifier.matchParentSize(), overlayVisible = true)
            MeloXPlayerBackgroundMode.AppleLyrics -> MeloXLyricsArtworkBackdrop(artwork, playing,
                Modifier.matchParentSize(), overlayVisible = true)
            else -> MeloXBlurredArtworkBackdrop(artwork, Modifier.matchParentSize())
        }
        Box(Modifier.fillMaxWidth().lyricLight(light).padding(horizontal = 12.dp, vertical = 20.dp)) {
            if (line == null || line.text.isBlank()) {
                Text(title.ifBlank { "•••" }, Modifier.padding(horizontal = 8.dp), color = Color.White.copy(alpha = .65f),
                    fontSize = fontSize.sp, maxLines = 2)
            } else key(line.timeMs, line.text) {
                val translation = Settings.showLyricTranslation && !line.translation.isNullOrBlank()
                val roma = Settings.showLyricRomanization && !line.romanization.isNullOrBlank()
                val lead = remember(line) { line.copy(accompaniment = emptyList()) }
                MeloXUpstreamLyricLine(
                    line = lead, playbackTimeProvider = clock, sungColor = sung,
                    supportsTimedLyrics = timed && lead.syllables.isNotEmpty(), fontScale = fontSize / 34f,
                    reduceMotion = Settings.lyricReduceMotion, focusProgress = 1f,
                    timingEffectsStrength = if (timed) 1f else 0f, visualScale = 1f, visualOffsetPx = 0f,
                    rowAlpha = 1f, distanceBlurDp = 0f, focusBlurDp = 0f, renderingQuality = Settings.lyricRenderingQuality,
                    showTranslation = translation, reserveTranslation = translation, showRomanization = roma,
                    reserveRomanization = roma, tapSeekEnabled = false, longPressShareEnabled = false,
                    onClick = {}, onMeasured = {}, onLongClick = {},
                )
            }
        }
    }
}
