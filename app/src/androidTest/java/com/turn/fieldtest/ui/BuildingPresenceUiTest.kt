package com.turn.fieldtest.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.screens.FloorSourcesCard
import com.turn.fieldtest.ui.screens.PresenceBanner
import com.turn.fieldtest.ui.theme.TurnTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Not in this building": the banner's actions, and the "Check I'm in the building" switch. */
@RunWith(AndroidJUnit4::class)
class BuildingPresenceUiTest {
    @get:Rule val compose = createComposeRule()

    private fun switchFor(title: String) = compose.onNode(isToggleable() and hasAnySibling(hasAnyDescendant(hasText(title))))

    @Test fun outOfTheBuildingOffersImInTheBuilding() {
        var confirmed = 0; var relocalised = 0
        compose.setContent { TurnTheme { PresenceBanner("You don't seem to be in C block. Your position is paused until its Wi-Fi is seen again.",
            out = true, onConfirmInside = { confirmed++ }, onSetPosition = { relocalised++ }) } }
        compose.onNodeWithText("You don't seem to be in C block", substring = true).assertExists()
        compose.onNodeWithText("I'm in the building").performClick()
        compose.runOnIdle { assertEquals(1 to 0, confirmed to relocalised) }
    }

    @Test fun backInTheBuildingOffersSetMyPosition() {
        var relocalised = 0
        compose.setContent { TurnTheme { PresenceBanner("Back in C block · finding your position from Wi-Fi", out = false,
            onConfirmInside = {}, onSetPosition = { relocalised++ }) } }
        compose.onNodeWithText("Set my position").performClick()
        compose.runOnIdle { assertEquals(1, relocalised) }
    }

    @Test fun theSwitchIsSavedLockedWhileNavigatingAndOffInDemo() {
        val s = TurnAppState().apply { mode = DataMode.REAL_DEVICE; presenceHint = "Record Wi-Fi to let the app check you're in the building" }
        compose.setContent { TurnTheme { FloorSourcesCard(s) } }
        switchFor("Check I'm in the building").assertIsOn().performClick()
        compose.runOnIdle { assertFalse(s.presenceCheckEnabled) }
        compose.onNodeWithText("Record Wi-Fi to let the app check you're in the building").assertExists()
        compose.runOnIdle { s.presenceCheckEnabled = true; s.liveRunning = true }
        switchFor("Check I'm in the building").assertIsNotEnabled()
        compose.runOnIdle { s.liveRunning = false; s.mode = DataMode.DEMO }
        switchFor("Check I'm in the building").assertIsOff().assertIsNotEnabled()
    }
}
