package com.lladlam.melox.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PortraitQueueInsetTest {
    @Test fun fixedHeaderClearsQueueModesWithoutVolumeDependentOffset() {
        assertEquals(32.dp, PortraitHeaderTop)
        val coverBottom = PortraitHeaderTop + PortraitHeaderSize
        val buttonsTop = PortraitGrabberHeight + PortraitQueueTopInset + 16.dp
        assertEquals(14.dp, buttonsTop - coverBottom)
    }
}
