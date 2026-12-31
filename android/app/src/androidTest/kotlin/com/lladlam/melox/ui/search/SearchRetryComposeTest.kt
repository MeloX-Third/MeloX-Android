package com.lladlam.melox.ui.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.lladlam.melox.R
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.SourceId
import com.lladlam.melox.core.network.MeloXSearchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SearchRetryComposeTest {
    @get:Rule val compose = createComposeRule()

    private val initial = SubmittedSearchKey(
        query = "夜曲", kind = MeloXSearchKind.Songs, source = MusicSource.QQMusic,
        unifiedEnabled = false, unifiedSources = setOf(SourceId.fromBuiltIn(MusicSource.QQMusic)),
        trigger = 3, selectedPlugin = null, page = 2, pluginGeneration = 1L,
        neteasePluginSearchEnabled = false,
    )
    private val label get() = InstrumentationRegistry.getInstrumentation()
        .targetContext.getString(R.string.search_retry)

    @Test fun retriesPreserveTheSubmittedRequestAndDisableUntilCompletion() {
        var request by mutableStateOf(initial)
        var state by mutableStateOf(SubmittedSearchState(initial, "连接超时"))
        val sent = mutableListOf<SubmittedSearchKey>()
        compose.setContent {
            val displayed = request
            MaterialTheme {
                state.error?.let { message ->
                    SearchErrorState(message, loading = state.isRetry(displayed)) {
                        state.nextAttempt(displayed, request.trigger)?.let { next ->
                            sent += next
                            request = next
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("连接超时").assertIsDisplayed()
        compose.onNodeWithText(label).assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText(label).assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf(initial.copy(trigger = 4)), sent)
            // A second tap delivered to the stale callback must not send another request.
            assertNull(state.nextAttempt(initial, request.trigger))
            state = SubmittedSearchState(request, "仍然离线")
        }
        compose.onNodeWithText("连接超时").assertDoesNotExist()
        compose.onNodeWithText("仍然离线").assertIsDisplayed()
        compose.onNodeWithText(label).assertIsEnabled().performClick()
        compose.onNodeWithText(label).assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf(initial.copy(trigger = 4), initial.copy(trigger = 5)), sent)
            state = SubmittedSearchState(request)
        }
        compose.onNodeWithText(label).assertDoesNotExist()
        compose.onNodeWithText("仍然离线").assertDoesNotExist()
    }
}
