package com.lladlam.melox.ui.library

import androidx.compose.ui.graphics.Color
import com.lladlam.melox.ui.player.ArtworkDynamicPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeloXPlaylistArtworkPalettesTest {
    @Test
    fun missingDetailCoverKeepsTheCardArtwork() {
        val card = "https://p1.music.126.net/cover/42.jpg?param=480y480"
        val original = "https://p1.music.126.net/cover/42.jpg"
        assertEquals(original, playlistArtworkUrl(null, card))
        assertEquals(original, playlistArtworkUrl(" ", card))
        assertEquals(original, playlistArtworkUrl(original, card))
        assertNull(playlistArtworkUrl(null, null))
    }

    @Test
    fun refreshedCoverUsesItsOwnIdentity() {
        val card = "https://p1.music.126.net/cover/42.jpg"
        val fresh = "https://p1.music.126.net/cover/43.jpg"
        assertEquals(fresh, playlistArtworkUrl(fresh, card))
    }

    @Test
    fun roundTripsArtworkColorsAndLuminance() {
        val palette = ArtworkDynamicPalette(
            cells = List(9) { Color(0xFF604020 + it) },
            average = Color(0xFF977957),
            luma = 0.51f,
        )
        assertEquals(palette, decodePlaylistArtworkPalette(encodePlaylistArtworkPalette(palette)))
    }

    @Test
    fun rejectsMissingOrIncompletePalette() {
        assertNull(decodePlaylistArtworkPalette("{}"))
        assertNull(decodePlaylistArtworkPalette("""{"average":0,"luma":0.5,"cells":[0,0]}"""))
    }

    @Test
    fun coverLuminanceSetsDetailContrastAndPreservesHue() {
        val average = Color(0xFFAF8050)
        val dark = MeloXDetailPalette.fromArtwork(average, 0.51f)
        val light = MeloXDetailPalette.fromArtwork(average, 0.52f)
        assertTrue(dark.prefersDarkAppearance)
        assertFalse(light.prefersDarkAppearance)
        assertTrue(dark.background.red > dark.background.blue)
        assertTrue(light.background.red > light.background.blue)
    }

    @Test
    fun missingArtworkUsesSolidThemeColors() {
        assertEquals(MeloXDetailPalette(Color.White, false), playlistThemeFallback(dark = false))
        assertEquals(MeloXDetailPalette(Color.Black, true), playlistThemeFallback(dark = true))
    }

    @Test
    fun eachOpeningUsesOnlyThePaletteThatIsAlreadyAvailable() {
        val artwork = "https://p1.music.126.net/test/opening.jpg"
        val palette = ArtworkDynamicPalette(List(9) { Color.Red }, Color.Red, 0.22f)
        val cached = mutableMapOf<String, ArtworkDynamicPalette>()

        val firstOpening = MeloXPlaylistArtworkPalettes.forOpening("test", artwork, null, cached)
        cached[artwork] = palette
        val nextOpening = MeloXPlaylistArtworkPalettes.forOpening("test", artwork, null, cached)

        assertNull(firstOpening)
        assertEquals(palette, nextOpening)
    }
}
