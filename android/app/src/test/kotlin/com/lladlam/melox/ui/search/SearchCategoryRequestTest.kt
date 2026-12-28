package com.lladlam.melox.ui.search

import com.lladlam.melox.core.library.NeteasePlaylistSummary
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCategoryRequestTest {
    @Test fun lateSuccessOrFailureCannotPublishIntoTheNextPage() = runBlocking {
        val expected = listOf(NeteasePlaylistSummary(2L, "B", null, 1, creatorName = "author"))
        for (fail in listOf(false, true)) {
            val previous = SearchCategoryRequest()
            val finish = CompletableDeferred<Unit>()
            val old = launch(start = CoroutineStart.UNDISPATCHED) {
                previous.load {
                    finish.await()
                    if (fail) throw IOException()
                    emptyList()
                }
            }
            val current = SearchCategoryRequest()
            assertTrue(current.loading)
            current.load { expected }
            finish.complete(Unit)
            old.join()
            assertEquals(fail, previous.error != null)
            assertFalse(current.loading)
            assertNull(current.error)
            assertEquals(expected, current.values)
        }
    }
}
