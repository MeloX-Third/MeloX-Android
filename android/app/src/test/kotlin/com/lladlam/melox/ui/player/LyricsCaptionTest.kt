package com.lladlam.melox.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsCaptionTest {
    @Test fun togglesOnlyAvailableTracks() {
        assertEquals(0, captionToggle(3, 3, 1))
        assertEquals(3, captionToggle(0, 3, 3))
        assertEquals(1, captionToggle(2, 1, 2))
        assertEquals(2, captionToggle(0, 2, 1))
        assertEquals(0, captionToggle(0, 0, 2))
    }
}
