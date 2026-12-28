package com.lladlam.melox.ui.search

import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchBackTest {
    @Test fun activeEmptyFieldClosesBeforeLeavingSearch() {
        for (query in listOf("", "  ")) {
            assertEquals(SearchBackAction.ClearQuery,
                searchBackAction(hasOverlay = false, searchActive = true, query = query))
            assertEquals(SearchBackAction.SwitchToHome,
                searchBackAction(hasOverlay = false, searchActive = false, query = query))
        }
    }

    @Test fun overlayWinsOverEditingAndSubmittedResults() {
        for (active in listOf(true, false)) {
            for (query in listOf("", "song")) {
                assertEquals(SearchBackAction.ClearOverlay,
                    searchBackAction(hasOverlay = true, searchActive = active, query = query))
            }
        }
    }

    @Test fun repeatedBackRequestsAreConsumedOncePerPress() {
        val signal = mutableStateOf(SearchBackAction.SwitchToHome)
        val cleared = mutableListOf<SearchBackAction>()
        fun consume() = signal.consumeSearchBack(
            clearOverlay = { cleared.add(SearchBackAction.ClearOverlay) },
            clearQuery = { cleared.add(SearchBackAction.ClearQuery) },
        )

        for (overlay in listOf(true, true, false, false)) {
            signal.value = searchBackAction(hasOverlay = overlay, searchActive = false, query = "song")
            consume()
            assertEquals(SearchBackAction.SwitchToHome, signal.value)
            consume() // The idle recomposition must not replay the previous action.
        }
        assertEquals(
            listOf(SearchBackAction.ClearOverlay, SearchBackAction.ClearOverlay,
                SearchBackAction.ClearQuery, SearchBackAction.ClearQuery),
            cleared,
        )
    }
}
