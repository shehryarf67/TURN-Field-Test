package com.turn.fieldtest.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.core.FloorSources
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.screens.FloorSourcesCard
import com.turn.fieldtest.ui.theme.TurnTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Diagnostics "Floor detection sources": switches change the saved choice, and lock to the session's while navigating. */
@RunWith(AndroidJUnit4::class)
class FloorSourcesUiTest {
    @get:Rule val compose = createComposeRule()

    private fun switchFor(title: String) = compose.onNode(isToggleable() and hasAnySibling(hasAnyDescendant(hasText(title))))

    @Test fun switchingASourceOffIsSavedAndSummarised() {
        val s = TurnAppState().apply { mode = DataMode.REAL_DEVICE }
        compose.setContent { TurnTheme { FloorSourcesCard(s) } }
        compose.onNodeWithText("All on").assertExists()
        switchFor("Wi-Fi floor detection").assertIsOn().performClick()
        switchFor("Step and pause cues").performClick()
        switchFor("Lift motion (accelerometer)").performClick()
        compose.runOnIdle { assertEquals(FloorSources(barometer = true, wifi = false, stepCues = false, liftMotion = false), s.floorSources) }
        compose.onNodeWithText("Testing: Barometer only").assertExists()
        switchFor("Barometer (air pressure)").performClick()
        compose.onNodeWithText("No floor source is on", substring = true).assertExists()
    }

    @Test fun aRunningSessionShowsItsOwnSourcesLocked() {
        val s = TurnAppState().apply {
            mode = DataMode.REAL_DEVICE; liveRunning = true
            sessionFloorSources = FloorSources(wifi = false)
        }
        compose.setContent { TurnTheme { FloorSourcesCard(s) } }
        switchFor("Wi-Fi floor detection").assertIsOff().assertIsNotEnabled()
        switchFor("Barometer (air pressure)").assertIsOn().assertIsNotEnabled()
        compose.onNodeWithText("Locked while navigating", substring = true).assertExists()
    }
}
