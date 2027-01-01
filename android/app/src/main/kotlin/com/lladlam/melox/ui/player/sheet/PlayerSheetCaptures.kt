package com.lladlam.melox.ui.player.sheet

import androidx.compose.ui.unit.IntSize

/** Replace a snapshot when cover ownership or the recorded layout changes. */
internal class PlayerSheetCaptures<Layer> {
    private data class Capture(val sharedArtwork: Boolean, val layoutSize: IntSize)
    private val recorded = mutableMapOf<Layer, Capture>()

    fun shouldCapture(
        layer: Layer,
        sharedArtwork: Boolean,
        layoutSize: IntSize = IntSize.Zero,
        live: Boolean = false,
    ): Boolean {
        val capture = recorded[layer] ?: return true
        return live || capture.sharedArtwork != sharedArtwork || capture.layoutSize != layoutSize
    }

    fun markCaptured(layer: Layer, sharedArtwork: Boolean, layoutSize: IntSize = IntSize.Zero) {
        recorded[layer] = Capture(sharedArtwork, layoutSize)
    }

    fun clear() = recorded.clear()
}
