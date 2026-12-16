package com.turn.fieldtest.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.data.export.PendingRestore
import com.turn.fieldtest.data.export.RestoreSummary
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.screens.RealDataExportScreen
import com.turn.fieldtest.ui.theme.TurnTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestoreUiTest {
    @get:Rule val compose = createComposeRule()

    private val summary = RestoreSummary(
        buildings = RestoreSummary.Counts(0, 1), floors = RestoreSummary.Counts(2, 1), wifiSpots = RestoreSummary.Counts(14, 0),
        wifiRecordings = RestoreSummary.Counts(0, 0), walks = RestoreSummary.Counts(3, 0), testRuns = RestoreSummary.Counts(0, 0))

    private fun show(state: TurnAppState, calls: MutableList<String>) = compose.setContent {
        TurnTheme { RealDataExportScreen(state, compact = true, onExport = { _, _ -> calls += "export" },
            onRestorePicked = { calls += "picked" }, onRestoreConfirmed = { calls += "confirm" }, onRestoreCancelled = { calls += "cancel" }) }
    }

    @Test fun restoreButtonIsThereAndEnabledInRealMode() {
        show(TurnAppState().apply { mode = DataMode.REAL_DEVICE }, mutableListOf())
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Restore adds to and updates", substring = true).assertExists()
    }

    @Test fun restoreIsOffWhileNavigating() {
        show(TurnAppState().apply { mode = DataMode.REAL_DEVICE; liveRunning = true }, mutableListOf())
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Stop recording Wi-Fi and navigation before restoring.").assertExists()
    }

    @Test fun dialogShowsTheSummaryAndCancelCallsNothingElse() {
        val calls = mutableListOf<String>()
        show(TurnAppState().apply { mode = DataMode.REAL_DEVICE; pendingRestore = PendingRestore("backup.json", summary) }, calls)
        compose.onNodeWithText("Restore this backup?").assertExists()
        compose.onNodeWithText("Adds 2 floors, 14 Wi-Fi spots and 3 walks. Updates 1 building and 1 floor already on this phone.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(listOf("cancel"), calls) }
    }

    @Test fun restoreButtonInTheDialogConfirms() {
        val calls = mutableListOf<String>()
        show(TurnAppState().apply { mode = DataMode.REAL_DEVICE; pendingRestore = PendingRestore("backup.json", summary) }, calls)
        compose.onNodeWithText("Restore").performClick()
        compose.runOnIdle { assertEquals(listOf("confirm"), calls) }
    }
}
