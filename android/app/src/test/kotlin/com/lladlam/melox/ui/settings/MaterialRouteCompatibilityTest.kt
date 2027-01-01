package com.lladlam.melox.ui.settings

import org.junit.Assert.*
import org.junit.Test

class MaterialRouteCompatibilityTest {
    @Test fun materialHiddenAndUnreachableBeforeAndroid12() {
        for (sdk in 24..30) {
            assertFalse(SettingsRoute.Material.supportedOn(sdk))
            assertNull(availableSettingsRoute("Material", sdk))
        }
    }

    @Test fun android12AndAboveRetainMaterialControls() {
        for (sdk in 31..37) assertEquals(SettingsRoute.Material, availableSettingsRoute("Material", sdk))
    }

    @Test fun appearanceIsStillAccessibleAndBadRoutesAreIgnored() {
        for (sdk in listOf(24, 28, 30, 31, 37)) {
            assertEquals(SettingsRoute.PlayerAppearance, availableSettingsRoute("PlayerAppearance", sdk))
            assertNull(availableSettingsRoute(null, sdk))
            assertNull(availableSettingsRoute("Unknown", sdk))
        }
    }
}
