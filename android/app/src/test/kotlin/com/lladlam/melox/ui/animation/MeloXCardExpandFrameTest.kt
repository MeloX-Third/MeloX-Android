package com.lladlam.melox.ui.animation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeloXCardExpandFrameTest {
    @Test
    fun measuredHeroCanAnimateBeforeItsArtworkFinishesLoading() {
        val card = Rect(40f, 200f, 320f, 530f)
        val opening = meloXCardExpandFrame(
            out = MeloXCardExpandFrame(),
            e = 0.16f,
            start = card,
            rootOrigin = Offset.Zero,
            rootSize = IntSize(400, 900),
            hero = Rect(80f, 155f, 320f, 395f),
            startCornerPx = 16f,
            midCornerPx = 42f,
        )
        assertTrue(opening.visible)
        assertFalse(opening.settled)
        assertTrue(opening.winWidth > card.width)
    }

    @Test
    fun captionReturnsToItsOriginalSizeAndOpacityAtTheCard() {
        assertEquals(0f, meloXCardCaptionAlpha(1f), 0.001f)
        assertTrue(meloXCardCaptionAlpha(0.22f) in 0.1f..0.9f)
        assertEquals(1f, meloXCardCaptionAlpha(0f), 0.001f)
        assertTrue(meloXCardCaptionScale(0.22f) > meloXCardCaptionScale(0.04f))
        assertEquals(1f, meloXCardCaptionScale(0f), 0.001f)
    }

    private val hero = Rect(80f, 155f, 320f, 395f)
    private fun frame(start: Rect, current: Rect, e: Float, heroVisible: Boolean = true) =
        meloXCardExpandFrame(
            out = MeloXCardExpandFrame(), e = e, start = start,
            currentBounds = current, hero = hero, heroVisible = heroVisible,
            rootOrigin = Offset.Zero, rootSize = IntSize(400, 900),
            startCornerPx = 14f, midCornerPx = 42f,
        )

    @Test
    fun libraryRailReturnsToTheSameRoundCornersAndCrop() {
        val card = Rect(20f, 190f, 152f, 322f)
        val f = frame(card, card, 0f)
        assertEquals(14f, f.cornerPx, 0.001f)
        assertEquals(0f, f.smoothing, 0.001f)
        assertEquals(card.left, hero.left * f.scale + f.offsetX, 0.001f)
        assertEquals(card.top, hero.top * f.scale + f.offsetY, 0.001f)
        assertEquals(card.width, hero.width * f.scale, 0.001f)
    }

    @Test
    fun parallelCardsUseTheirOwnCurrentScaleAndLandingPosition() {
        val first = Rect(20f, 190f, 152f, 322f)
        val second = Rect(175f, 223f, 307f, 355f)
        val firstSunk = Rect(36.2f, 223.4f, 156.32f, 343.52f)
        val secondRestored = Rect(166f, 190f, 298f, 322f)
        val a = frame(first, firstSunk, 0f)
        val b = frame(second, secondRestored, 0f)
        assertEquals(14f * 0.91f, a.cornerPx, 0.001f)
        assertEquals(firstSunk.left, a.winLeft, 0.001f)
        assertEquals(firstSunk.width, hero.width * a.scale, 0.001f)
        assertEquals(secondRestored.top, b.winTop, 0.001f)
        assertEquals(secondRestored.left, hero.left * b.scale + b.offsetX, 0.001f)
        assertEquals(14f, b.cornerPx, 0.001f)
    }

    @Test
    fun scrollMovesCoverAndCaptionWindowTogetherIncludingPartlyOffscreenCards() {
        val start = Rect(20f, 420f, 170f, 598f)
        val moved = start.translate(Offset(-65f, -460f))
        for (e in listOf(0.3f, 0.08f, 0.002f, 0f)) {
            val original = frame(start, start, e)
            val now = frame(start, moved, e)
            val fallback = frame(start, moved, e, heroVisible = false)
            val dy = -460f * (1f - e)
            assertEquals(dy, now.winTop - original.winTop, 0.001f)
            assertEquals(dy, now.offsetY - original.offsetY, 0.001f)
            assertEquals(now.winTop, fallback.winTop, 0.001f)
            assertEquals(now.winLeft, fallback.winLeft, 0.001f)
            assertEquals(-65f * (1f - e), now.offsetX - original.offsetX, 0.001f)
            assertEquals(original.scale, now.scale, 0.001f)
        }
    }

    @Test
    fun fallbackCardKeepsItsInsetWhileTheListReturnsFromBackgroundScale() {
        val anchor = PlaylistArtworkAnchor(14.dp)
        val source = PlaylistArtworkSource(
            anchor, Rect(40f, 300f, 240f, 500f), Rect(40f, 300f, 220f, 480f),
        )
        val home = Rect(32.8f, 292.8f, 248.8f, 552.8f)
        val current = Rect(20f, 60f, 220f, 260f)
        val card = source.cardBounds(home, current)
        assertEquals(12f, card.left, 0.001f)
        assertEquals(52f, card.top, 0.001f)
        assertEquals(216f, card.width, 0.001f)
        source.heroMeasured = true
        assertFalse(source.canHideOriginal)
    }
}
