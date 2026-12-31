package com.lladlam.melox.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FlowingLightBrightnessComposeTest {
    @get:Rule val compose = createComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "flowing_brightness_test_" + System.nanoTime()
    private val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
    private val prefKey = "player_flowing_brightness"
    private val original = MeloXSettingsRuntime.flowingLightBrightness
    private val generation = mutableIntStateOf(0)
    // The preference helper follows applicationContext. Redirect both calls to this test file.
    private val isolated = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
    }

    @After fun cleanUp() {
        compose.runOnIdle { MeloXSettingsRuntime.flowingLightBrightness = original }
        app.deleteSharedPreferences(file)
    }

    private fun openSlider() {
        compose.setContent {
            MaterialTheme {
                Column {
                    key(generation.intValue) { FlowingLightBrightnessPreference(isolated) }
                }
            }
        }
    }

    private fun change(value: Float, expected: String, saved: Float) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        compose.onNodeWithText(expected).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(saved, prefs.getFloat(prefKey, -1f), .0001f)
            assertEquals(saved, MeloXSettingsRuntime.flowingLightBrightness, .0001f)
        }
    }

    @Test fun noPreferenceShowsEightyAndReopeningReadsTheCommittedValue() {
        openSlider()
        compose.onNodeWithText("80%").assertIsDisplayed()
        assertFalse(prefs.contains(prefKey))
        change(1.2f, "120%", 1.2f)
        // Drop the remembered slider state rather than just triggering recomposition.
        compose.runOnIdle {
            MeloXSettingsRuntime.flowingLightBrightness = .8f
            generation.intValue++
        }
        compose.onNodeWithText("120%").assertIsDisplayed()
    }

    @Test fun resetUpdatesLabelAndThumbWithoutReopeningTheSlider() {
        openSlider()
        change(1.2f, "120%", 1.2f)
        compose.runOnIdle { MeloXSettingsPreferences.clearPlayerPreferences(prefs) }

        compose.onNodeWithText("80%").assertIsDisplayed()
        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val progress = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(.8f, progress.current, .0001f)
        assertFalse(prefs.contains(prefKey))
        change(.4f, "40%", .4f)
    }

    @Test fun existingValueIsDisplayedAndProgressIsClampedAtBothEnds() {
        assertTrue(prefs.edit().putFloat(prefKey, 1.2f).commit())
        openSlider()
        compose.onNodeWithText("120%").assertIsDisplayed()
        change(0f, "40%", .4f)
        change(2f, "160%", 1.6f)
    }
}
