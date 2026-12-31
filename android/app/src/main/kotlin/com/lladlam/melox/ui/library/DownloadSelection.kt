package com.lladlam.melox.ui.library

/** Null follows the initial all-selected default; an explicit choice never grows with the list. */
internal class DownloadSelection<K>(private val available: Set<K>, requested: Set<K>?) {
    val selected: Set<K> = if (requested == null) available.toSet() else available.intersect(requested)
    val allSelected: Boolean = available.isNotEmpty() && selected.size == available.size

    fun toggleAll(): Set<K> = if (allSelected) emptySet() else available.toSet()

    fun toggle(key: K): Set<K> = when {
        key !in available -> selected
        key in selected -> selected - key
        else -> selected + key
    }
}
