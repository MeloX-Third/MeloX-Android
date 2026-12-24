package com.lladlam.melox.ui.player.sheet

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSheetArtworkOwnershipTest {
    private val mini = Rect(20f, 708f, 52f, 740f)
    private val full = Rect(50f, 100f, 350f, 400f)
    private val host = Rect(0f, 0f, 400f, 800f)
    private val foreground = listOf("miniHost", "miniContent", "fullContent")

    @Test fun firstOpeningAndClosingCanShareWithoutAnyArtworkRecording() {
        val captures = PlayerSheetCaptures<String>()
        repeat(2) {
            captures.clear()
            assertTrue(playerSharesArtwork(true, true, true, mini, full, host))
            foreground.forEach { layer ->
                assertTrue(captures.shouldCapture(layer, sharedArtwork = true))
            }
        }
    }

    @Test fun bothPlayerStylesAndLyricHeaderUseTheSameOwnershipContract() {
        val targets = listOf(full, Rect(65f, 115f, 335f, 385f), Rect(24f, 76f, 70f, 122f))
        targets.forEach { target ->
            assertTrue(playerSharesArtwork(true, true, true, mini, target, host))
        }
    }

    @Test fun settledOrUnavailableOverlayLeavesEndpointArtworkVisible() {
        assertFalse(playerSharesArtwork(false, true, true, mini, full, host))
        assertFalse(playerSharesArtwork(true, false, true, mini, full, host))
        assertFalse(playerSharesArtwork(true, true, false, mini, full, host))
        assertFalse(playerSharesArtwork(true, true, true, Rect.Zero, full, host))
        assertFalse(playerSharesArtwork(true, true, true, mini, Rect.Zero, host))
        assertFalse(playerSharesArtwork(true, true, true, mini, full, Rect.Zero))
    }

    @Test fun lateImageHostReplacesSnapshotsContainingTheEndpointCopy() {
        val captures = PlayerSheetCaptures<String>()
        val fallback = playerSharesArtwork(true, true, false, mini, full, host)
        foreground.forEach { captures.markCaptured(it, fallback) }

        val shared = playerSharesArtwork(true, true, true, mini, full, host)
        foreground.forEach {
            assertTrue(captures.shouldCapture(it, shared))
            captures.markCaptured(it, shared)
            assertFalse(captures.shouldCapture(it, shared))
        }
    }

    @Test fun removedImageSourceRestoresFallbackSnapshots() {
        val captures = PlayerSheetCaptures<String>()
        foreground.forEach { captures.markCaptured(it, sharedArtwork = true) }
        val shared = playerSharesArtwork(true, true, false, mini, full, host)
        foreground.forEach { assertTrue(captures.shouldCapture(it, shared)) }
    }

    @Test fun shadowIsAlreadySettledOnBothSidesOfThePortraitHandoff() {
        // Opening, reversing and reopening must not restart a timed fade.
        for (p in listOf(.978f, .998f, .999f, 1f, .999f, .978f, 1f)) {
            assertEquals(1f, playerArtworkShadowHandoff(p), 0f)
        }
        assertEquals(0f, playerArtworkShadowHandoff(.8f), 0f)
        assertEquals(.5f, playerArtworkShadowHandoff(.895f), .0001f)
    }

    @Test fun shadowTracksTheMovingCoverAfterThePageTransformIsApplied() {
        val capsule = Rect(12f, 700f, 388f, 748f)
        for (viewport in listOf(host, Rect(12f, 36f, 812f, 436f))) {
            for (target in listOf(full, Rect(65f, 115f, 335f, 385f))) {
                for (p in listOf(.84f, .9f, .97f, .998f, 1f)) {
                    val shell = playerContainerRect(capsule, viewport, p)
                    val flight = playerContainerAnchoredArtworkRect(mini, target, capsule, viewport, p, shell)
                    val shadow = playerArtworkShadowBounds(flight, shell, viewport)
                    val content = playerFullContentRect(shell, viewport)
                    val scale = content.width / viewport.width
                    assertEquals(flight.left, content.left + (shadow.left - viewport.left) * scale, .001f)
                    assertEquals(flight.top, content.top + (shadow.top - viewport.top) * scale, .001f)
                    assertEquals(flight.width, shadow.width * scale, .001f)
                    assertEquals(flight.height, shadow.height * scale, .001f)
                }
            }
        }
    }

    @Test fun autoOpenFollowsPlaybackScaleEvenWithAPausedFirstMeasurement() {
        val frozen = PlayerArtworkGeometry(Rect(89f, 139f, 311f, 361f), IntSize(222, 222))
        val shell = Rect(10f, 700f, 390f, 750f)
        for (scale in listOf(.74f, .79f, .92f, 1.01f, 1f)) {
            val target = playerArtworkTargetGeometry(null, host, PlaybackArtworkSize(300, scale)) { frozen }
            assertEquals(full.center, target.bounds.center)
            assertEquals(300f * scale, target.bounds.width, .001f)
            assertEquals(IntSize(300, 300), target.layoutSize)
            if (scale == 1f) {
                val last = playerContainerAnchoredArtworkRect(mini, target.bounds, shell, host, .999f)
                assertEquals(full.width, last.width, .5f)
                assertEquals(full, playerContainerAnchoredArtworkRect(mini, target.bounds, shell, host, 1f))
            }
        }
    }

    @Test fun pausedCoverIsNotScaledTwiceAndCompactHeaderKeepsItsLayout() {
        val paused = PlayerArtworkGeometry(Rect(89f, 139f, 311f, 361f), IntSize(222, 222))
        val pausedTarget = playerArtworkTargetGeometry(null, host, PlaybackArtworkSize(300, .74f)) { paused }
        assertEquals(paused.bounds, pausedTarget.bounds)
        val compact = PlayerArtworkGeometry(Rect(32f, 40f, 104f, 112f), IntSize(72, 72))
        assertEquals(compact, playerArtworkTargetGeometry(null, host) { compact })
        assertEquals(compact, playerArtworkTargetGeometry(compact, host, PlaybackArtworkSize(300, 1f)) {
            error("explicit geometry must win")
        })
    }
}
