package com.lladlam.melox.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Test

class GlassCapabilityTest {
    @Test fun androidSevenThroughElevenNeverConstructRenderEffects() {
        for (sdk in 24..30) assertEquals(GlassCapability.Solid, glassCapability(sdk, true))
    }

    @Test fun androidTwelveAndTwelveLKeepBlurWithoutRuntimeShaders() {
        for (sdk in 31..32) assertEquals(GlassCapability.Blur, glassCapability(sdk, true))
    }

    @Test fun androidThirteenAndLaterKeepLiquidGlass() {
        for (sdk in 33..37) assertEquals(GlassCapability.Liquid, glassCapability(sdk, true))
    }

    @Test fun softwareWindowsAlwaysUseSolidMaterial() {
        for (sdk in 24..37) assertEquals(GlassCapability.Solid, glassCapability(sdk, false))
    }
}
