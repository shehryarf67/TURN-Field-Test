package com.turn.fieldtest.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.data.export.PendingRestore
import com.turn.fieldtest.data.export.RestoreSummary
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.screens.RealDataExportScreen
import com.turn.fieldtest.ui.screens.RestoreConfirmDialog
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

    private fun showScreen(state: TurnAppState) = compose.setContent {
        TurnTheme { RealDataExportScreen(state, compact = true, onExport = { _, _ -> }, onRestorePicked = {}) }
    }

    private fun showDialog(state: TurnAppState, calls: MutableList<String>) = compose.setContent {
        TurnTheme { RestoreConfirmDialog(state, onConfirm = { calls += "confirm" }, onCancel = { calls += "cancel" }) }
    }

    private fun pressBack() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)

    private fun pending() = TurnAppState().apply { mode = DataMode.REAL_DEVICE; pendingRestore = PendingRestore("backup.json", summary) }

    @Test fun restoreButtonIsThereAndEnabledInRealMode() {
        showScreen(TurnAppState().apply { mode = DataMode.REAL_DEVICE })
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Restore adds to and updates", substring = true).assertExists()
    }

    @Test fun restoreIsOffWhileNavigating() {
        showScreen(TurnAppState().apply { mode = DataMode.REAL_DEVICE; liveRunning = true })
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Stop recording Wi-Fi and navigation before restoring.").assertExists()
    }

    @Test fun restoreIsOffWhileAMagneticWalkRuns() {
        showScreen(TurnAppState().apply { mode = DataMode.REAL_DEVICE; magneticWalkRunning = true })
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Finish the magnetic walk first.").assertExists()
    }

    @Test fun dialogShowsTheSummaryAndCancelCallsNothingElse() {
        val calls = mutableListOf<String>()
        showDialog(pending(), calls)
        compose.onNodeWithText("Restore this backup?").assertExists()
        compose.onNodeWithText("Adds 2 floors, 14 Wi-Fi spots and 3 walks. Updates 1 building and 1 floor already on this phone.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(listOf("cancel"), calls) }
    }

    @Test fun restoreButtonInTheDialogConfirms() {
        val calls = mutableListOf<String>()
        showDialog(pending(), calls)
        compose.onNodeWithText("Restore").performClick()
        compose.runOnIdle { assertEquals(listOf("confirm"), calls) }
    }
    @Test fun whileRestoringCancelBackAndTapOutsideDoNothing() {
        val calls = mutableListOf<String>()
        showDialog(pending().apply { restoreBusy = true }, calls)
        compose.onNodeWithText("Restoring…").assertExists()
        compose.onNodeWithText("Cancel").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Restore").assertIsNotEnabled().performClick()
        pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Restoring…").assertExists()   // still open
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }

    @Test fun whenNotBusyBackCancels() {
        val calls = mutableListOf<String>()
        showDialog(pending(), calls)
        pressBack()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf("cancel"), calls) }
    }

    @Test fun exportsAreOffWhileARestoreIsPending() {
        showScreen(pending())
        compose.onNodeWithText("Save complete database JSON").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Finish or cancel the restore before exporting.").assertExists()
    }

    @Test fun restoreIsOffDuringAnExport() {
        showScreen(TurnAppState().apply { mode = DataMode.REAL_DEVICE; realExportBusy = true })
        compose.onNodeWithText("Restore from a backup").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Wait for the export to finish before restoring.").assertExists()
    }
}
