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

/** Building presence is a firm decision: the banner offers Retry, never an "I'm here anyway" override. */
@RunWith(AndroidJUnit4::class)
class BuildingPresenceUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun notInTheBuildingOffersRetryAndNoOverride() {
        var retried = 0; var relocalised = 0
        compose.setContent { TurnTheme { PresenceBanner("You don't seem to be in C block. TURN can't track you here.",
            out = true, retry = true, onRetry = { retried++ }, onSetPosition = { relocalised++ }) } }
        compose.onNodeWithText("TURN can't track you here", substring = true).assertExists()
        compose.onNodeWithText("I'm in the building").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1 to 0, retried to relocalised) }
    }

    @Test fun checkingAndNoRecordingOfferNoAction() {
        compose.setContent { TurnTheme { PresenceBanner("Record Wi-Fi in this building first · TURN can't tell whether you're in C block without it",
            out = true, retry = false, onRetry = {}, onSetPosition = {}) } }
        compose.onNodeWithText("Record Wi-Fi in this building first", substring = true).assertExists()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.onNodeWithText("I'm in the building").assertDoesNotExist()
    }

    @Test fun backInTheBuildingOffersSetMyPosition() {
        var relocalised = 0
        compose.setContent { TurnTheme { PresenceBanner("Back in C block · finding your position from Wi-Fi", out = false, retry = false,
            onRetry = {}, onSetPosition = { relocalised++ }) } }
        compose.onNodeWithText("Set my position").performClick()
        compose.runOnIdle { assertEquals(1, relocalised) }
    }

    @Test fun theNormalFloorSourcesHaveNoPresenceSwitch() {
        val s = TurnAppState().apply { mode = DataMode.REAL_DEVICE }
        compose.setContent { TurnTheme { FloorSourcesCard(s) } }
        compose.onNodeWithContentDescription("Check I'm in the building").assertDoesNotExist()
        compose.onNodeWithText("Check I'm in the building").assertDoesNotExist()
        compose.runOnIdle { assertFalse("the testing override is off by default", s.allowTrackingOutsideBuilding) }
    }
}
