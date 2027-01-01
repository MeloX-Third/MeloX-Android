package com.lladlam.melox.ui.player.sheet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize

// Strict motion includes the release spring but not the idle mini bar's press effect.
internal fun GlasmioBottomSheetState.passesClosingInput(moving: Boolean): Boolean =
    moving && !isDragging && targetAnchor != expandedAnchor

/**
 * The outer node shares the hit with the page/chrome underneath. The innermost
 * hit is exclusive only among the player's children, so neither the flying sheet
 * nor the warming mini can take the DOWN. Only a completed tap at the return
 * destination is consumed. Drags can still scroll the page underneath.
 * Keep both attached through UP: detaching a node in Compose's hit path would
 * cancel a list drag or a button press that outlasted the closing spring.
 */
internal class PlayerClosingInput {
    private var pressed by mutableStateOf(false)
    fun active(closing: Boolean) = closing || pressed
    val outer: Modifier = Hit(owner = this)

    fun Modifier.shield(touchSlop: Float, tapTimeoutMillis: Long, destination: () -> Rect, onReopen: () -> Unit): Modifier =
        then(Hit(touchSlop = touchSlop, tapTimeoutMillis = tapTimeoutMillis, destination = destination, onReopen = onReopen))

    private data class Hit(
        val owner: PlayerClosingInput? = null,
        val touchSlop: Float = 0f,
        val tapTimeoutMillis: Long = 0L,
        val destination: () -> Rect = { Rect.Zero },
        val onReopen: () -> Unit = {},
    ) : ModifierNodeElement<HitNode>() {
        override fun create() = HitNode(this)
        override fun update(node: HitNode) { node.hit = this }
    }

    private class HitNode(var hit: Hit) : Modifier.Node(), PointerInputModifierNode, GlobalPositionAwareModifierNode {
        private var coordinates: LayoutCoordinates? = null
        private val tap = PlayerClosingTap()

        override fun onGloballyPositioned(coordinates: LayoutCoordinates) { this.coordinates = coordinates }
        override fun sharePointerInputWithSiblings() = hit.owner != null

        override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
            if (pass != PointerEventPass.Initial) return
            hit.owner?.let {
                it.pressed = pointerEvent.changes.any { change -> change.pressed }
                return
            }
            val change = pointerEvent.changes.singleOrNull()
            if (change == null || change.isConsumed) {
                tap.cancel()
                return
            }
            val position = coordinates?.takeIf { it.isAttached }?.localToRoot(change.position) ?: Offset.Unspecified
            if (change.changedToDownIgnoreConsumed()) {
                tap.begin(position, hit.destination(), change.uptimeMillis)
                return
            }
            if (tap.update(position, change.uptimeMillis, hit.touchSlop, hit.tapTimeoutMillis, change.changedToUpIgnoreConsumed())) {
                change.consume()
                hit.onReopen()
            }
        }

        override fun onCancelPointerInput() {
            hit.owner?.pressed = false
            tap.cancel()
        }
    }
}

internal class PlayerClosingTap {
    private var down: Offset? = null
    private var downMillis = 0L

    fun begin(position: Offset, destination: Rect, timeMillis: Long) {
        down = position.takeIf { it != Offset.Unspecified && destination.contains(it) }
        downMillis = timeMillis
    }

    fun update(position: Offset, timeMillis: Long, touchSlop: Float, timeoutMillis: Long, released: Boolean): Boolean {
        val start = down ?: return false
        if (position == Offset.Unspecified || timeMillis - downMillis >= timeoutMillis ||
            (position - start).getDistanceSquared() > touchSlop * touchSlop) {
            cancel()
            return false
        }
        if (released) cancel()
        return released
    }

    fun cancel() { down = null }
}
