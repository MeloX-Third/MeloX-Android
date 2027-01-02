package com.lladlam.melox.playback

/** The UI animation can end before MediaController has applied MediaSession.setPlayer.
 * Only override an empty/outgoing snapshot while the promoted entry still owns playback.
 * Index matters: the queue may contain the very same recording twice. */
internal data class AutoMixHandoff(
    val sourceId: String, val sourceIndex: Int,
    val targetId: String, val targetIndex: Int,
) {
    fun needsSnapshot(controllerId: String?, controllerIndex: Int, deckId: String?, deckIndex: Int): Boolean =
        deckId == targetId && deckIndex == targetIndex &&
            (controllerId == null || (controllerId == sourceId && controllerIndex == sourceIndex)) &&
            (controllerId != targetId || controllerIndex != targetIndex)
}
