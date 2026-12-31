package com.lladlam.melox.playback

import kotlin.random.Random

// UI shuffle happens before MediaItems exist. Keep the position of each occurrence,
// not its media ID: the same song can occur more than once in a playlist.
private class ShuffledPlaybackList<T>(val entries: List<IndexedValue<T>>) : AbstractList<T>() {
    override val size: Int get() = entries.size
    override fun get(index: Int): T = entries[index].value
}

internal fun List<*>.playbackSourceIndex(index: Int): Int =
    if (this is ShuffledPlaybackList<*>) entries[index].index else index

internal fun <T> List<T>.shuffledForPlayback(random: Random = Random.Default): List<T> =
    ShuffledPlaybackList(indices.shuffled(random).map { IndexedValue(playbackSourceIndex(it), this[it]) })

/** Preserve the source positions across the SearchSong -> provider track conversion. */
internal fun <T, R : Any> List<T>.mapPlaybackTracks(convert: (T) -> R?): List<R> {
    if (this !is ShuffledPlaybackList<T>) return mapNotNull(convert)
    return ShuffledPlaybackList(entries.mapNotNull { item ->
        convert(item.value)?.let { IndexedValue(item.index, it) }
    })
}
