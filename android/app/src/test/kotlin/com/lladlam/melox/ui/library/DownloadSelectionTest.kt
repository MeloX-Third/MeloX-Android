package com.lladlam.melox.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSelectionTest {
    @Test fun selectAllOnlyIncludesTheVisibleGroup() {
        val group = linkedSetOf(32L, 17L)
        val all = DownloadSelection(group, emptySet()).toggleAll()
        assertEquals(listOf(32L, 17L), all.toList())
        assertTrue(DownloadSelection(group, all).allSelected)
        assertTrue(DownloadSelection(group, all).toggleAll().isEmpty())
    }

    @Test fun staleIdsCannotReachDeleteOrExportEvenWhenCountsMatch() {
        val visible = setOf(11L, 22L)
        val selection = DownloadSelection(visible, setOf(22L, 33L))
        assertEquals(setOf(22L), selection.selected)
        assertFalse(selection.allSelected)
        assertEquals(visible, selection.toggleAll())
        assertEquals(setOf(22L), selection.toggle(33L))
    }

    @Test fun switchingGroupsOrEmptyingAGroupCannotKeepHiddenIds() {
        val previous = setOf(1L, 2L)
        assertTrue(DownloadSelection(setOf(3L), previous).selected.isEmpty())
        val empty = DownloadSelection(emptySet(), previous)
        assertFalse(empty.allSelected)
        assertTrue(empty.toggleAll().isEmpty())
        assertTrue(empty.selected.isEmpty())
    }

    @Test fun enteringSelectionDefaultsToTheCurrentVisibleGroup() {
        val visible = linkedSetOf(32L, 17L)
        val selection = DownloadSelection(visible, null)
        assertEquals(visible, selection.selected)
        assertTrue(selection.allSelected)
    }

    @Test fun onlyTheInitialDefaultIncludesNewlyLoadedItems() {
        val first = setOf("local:1", "local:2")
        val more = first + "local:3"
        val initial = DownloadSelection(first, null)
        assertEquals(more, DownloadSelection(more, null).selected)
        assertTrue(DownloadSelection(more, initial.toggleAll()).selected.isEmpty())
        val manual = initial.toggle("local:1")
        assertEquals(setOf("local:2"), DownloadSelection(more, manual).selected)
    }

    @Test fun manualSelectionUsesVisibleOrderAndNeverAliasesTheLoadingSet() {
        val visible = linkedSetOf(7L, 3L)
        val requested = DownloadSelection(visible, emptySet()).toggleAll()
        visible.add(8L)
        assertEquals(listOf(7L, 3L), DownloadSelection(visible, requested).selected.toList())
        val reordered = linkedSetOf(3L, 8L, 7L)
        assertEquals(listOf(3L, 7L), DownloadSelection(reordered, requested).selected.toList())
    }

    @Test fun revisitingTheSameGroupKeepsOnlyCheckedDeleteAndExportTargets() {
        val songs = linkedSetOf(10L, 20L, 30L)
        val requested = DownloadSelection(songs, null).toggle(20L)
        val revisited = DownloadSelection(songs, requested)
        assertEquals(listOf(10L, 30L), revisited.selected.toList())
        assertTrue(DownloadSelection(songs, emptySet()).selected.isEmpty())
    }

    @Test fun explicitSelectAllIsASnapshotNotAnOpenEndedSubscription() {
        val first = setOf("qq:7", "local:7")
        val requested = DownloadSelection(first, emptySet()).toggleAll()
        val next = DownloadSelection(setOf("qq:8", "local:7", "qq:7"), requested)
        assertFalse(next.allSelected)
        assertEquals(first, next.selected)
        assertEquals(setOf("local:7"), next.toggle("qq:7"))
    }

    @Test fun unavailableTargetsAreExcludedWithoutFallingBackToAll() {
        val requested = setOf("qq:1", "local:1")
        assertEquals(setOf("local:1"), DownloadSelection(setOf("local:1", "local:2"), requested).selected)
        assertTrue(DownloadSelection(setOf("local:2"), requested).selected.isEmpty())
    }
}
