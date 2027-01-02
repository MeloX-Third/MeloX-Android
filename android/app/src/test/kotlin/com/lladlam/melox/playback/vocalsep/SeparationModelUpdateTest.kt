package com.lladlam.melox.playback.vocalsep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeparationModelUpdateTest {
    @Test fun downloadIsVersionedAndPinnedToOnAirWeights() {
        assertEquals("https://mdl.lladlam.top/models/urktv/v2/fast-64-fp16-refine.tflite", Separation.MODEL_URL)
        assertEquals("afde472ba77d3bb992b770cc7ad8221d6adea856b5645261298ef58e6862c326", FastV2.HASH)
        assertEquals(12187796L, FastV2.SIZE)
    }

    @Test fun installedOldModelsOfferAnUpdateWithoutBreakingCompatibility() {
        assertEquals(SeparationModelStatus.Missing, separationModelStatus(null))
        assertEquals(SeparationModelStatus.UpdateAvailable, separationModelStatus(FastV2.LEGACY_V1_HASH))
        assertEquals(SeparationModelStatus.UpdateAvailable, separationModelStatus(Separation.LEGACY_MSS_HASH))
        assertEquals(SeparationModelStatus.Current, separationModelStatus(FastV2.HASH))
        assertTrue(acceptsSeparationModelHash(FastV2.HASH, download = true))
        assertTrue(acceptsSeparationModelHash(FastV2.LEGACY_V1_HASH, download = false))
        assertFalse(acceptsSeparationModelHash(FastV2.LEGACY_V1_HASH, download = true))
        assertFalse(acceptsSeparationModelHash("bad", download = false))
    }
}
