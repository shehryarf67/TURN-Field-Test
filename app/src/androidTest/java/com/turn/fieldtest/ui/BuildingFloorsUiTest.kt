package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.data.repository.ProjectSummary
import com.turn.fieldtest.ui.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BuildingFloorsUiTest {
    @get:Rule val compose = createComposeRule()

    private fun summary(floor: String, level: Int, venue: String = "uni", venueName: String = "University") =
        ProjectSummary(venue, "f-$floor", venueName, floor, 0, 0, 0, 0, floorLevel = level)

    /** An open C-F4 inside a building that also holds C-F3, plus an unrelated single-floor building. */
    private fun state() = TurnAppState().apply {
        mode = DataMode.REAL_DEVICE; realMapReady = true
        projects = listOf(summary("C-F3", 3), summary("C-F4", 4), summary("Ground", 0, venue = "lib", venueName = "Library"))
        activeProject = ProjectContext("uni", "f-C-F4"); venueName = "University"; floorName = "C-F4"
        clearMapDraft(force = true); floorWidthMetres = 20f; floorHeightMetres = 20f
        draftWalkablePolygon.addAll(listOf(Offset.Zero, Offset(20f, 0f), Offset(20f, 20f), Offset(0f, 20f)))
        markMapSaved()
    }

    @Test fun buildingsGroupFloorsAndAddAnEmptyFloor() {
        val s = state().apply { destination = TurnDestination.VENUES }
        var added: Triple<String, String, Int>? = null
        compose.setContent { TurnApp(s, TurnAppActions(onFloorAdded = { v, n, l -> added = Triple(v, n, l) })) }
        compose.onNodeWithText("Your buildings").assertExists()
        compose.onNodeWithText("2 floors").assertExists()
        compose.onNodeWithText("1 floor").assertExists()
        compose.onNodeWithText("Open now").assertExists() // C-F4 is the open floor
        compose.onAllNodesWithText("Add floor").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Floor name").performTextInput("c-f3") // clashes, case-insensitively
        compose.onNodeWithText("This building already has a floor with that name").assertExists()
        compose.onNodeWithText("Floor name").performTextClearance()
        compose.onNodeWithText("Floor name").performTextInput("C-F5")
        compose.onNodeWithText("Level (0 = ground, -1 = basement)").performTextInput("5")
        compose.onAllNodesWithText("Add floor").filterToOne(hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.runOnIdle { assertEquals(Triple("uni", "C-F5", 5), added) }
    }

    @Test fun importingABlockFloorDefaultsToItsBuildingAndNeverReplaces() {
        val s = state().apply { destination = TurnDestination.VENUES }
        var intoBuilding: Pair<String, String>? = null; var replaced = false
        compose.setContent { TurnApp(s, TurnAppActions(onBundledFloorAddedToBuilding = { f, v -> intoBuilding = f to v },
            onBundledMapperImport = { _, _ -> replaced = true })) }
        // Bundled order is C-F4, C-F3, B-GF, B-F1, C-F2, C-F5…; the first two are already added ("Re-import").
        compose.onNodeWithText(com.turn.fieldtest.ui.screens.UNIVERSITY_FLOORS).performScrollTo().performClick()
        compose.onAllNodesWithText("Add")[3].performScrollTo().performClick()
        compose.onNodeWithText("Floor: C-F5 · Change").assertExists()
        compose.onNodeWithText("Add to University").assertIsSelected()
        compose.onNodeWithText("Replace all existing maps and fingerprints").assertDoesNotExist()
        compose.onNodeWithText("Add C-F5").performClick()
        compose.runOnIdle { assertEquals("C-F5" to "uni", intoBuilding); assertFalse(replaced) }
    }

    @Test fun anAddedFloorIsNotOfferedAgainAndPickingItNeverReplaces() {
        val s = state().apply { destination = TurnDestination.VENUES }
        var intoBuilding: Pair<String, String>? = null; var imported: Pair<String, Boolean>? = null
        compose.setContent { TurnApp(s, TurnAppActions(onBundledFloorAddedToBuilding = { f, v -> intoBuilding = f to v },
            onBundledMapperImport = { f, r -> imported = f to r })) }
        compose.onNodeWithText(com.turn.fieldtest.ui.screens.UNIVERSITY_FLOORS).performScrollTo().performClick()
        compose.onNodeWithText("Re-import").assertDoesNotExist()
        compose.onAllNodesWithText("Added").assertCountEquals(2) // C-F4 and C-F3
        // Choosing an added floor from the picker falls back to a new building, still without replacing anything.
        compose.onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Floor: B-GF · Change").performClick()
        compose.onAllNodesWithText("C-F4").filterToOne(hasClickAction() and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithText("New building").assertIsSelected()
        compose.onNodeWithText("Add to University (already has C-F4)").assertIsNotEnabled()
        compose.onNodeWithText("Import C-F4").performClick()
        compose.runOnIdle { assertEquals("C-F4" to false, imported); assertNull(intoBuilding) }
    }

    @Test fun importAllCBlockFloorsFillsTheBuildingThatHasThem() {
        val s = state().apply { destination = TurnDestination.VENUES }
        var requested = false
        compose.setContent { TurnApp(s, TurnAppActions(onCBlockImportAll = { requested = true })) }
        compose.onNodeWithText("Adds C-B1, C-GF, C-F1, C-F2, C-F5 to University", substring = true).assertExists()
        compose.onNodeWithText(com.turn.fieldtest.ui.screens.IMPORT_ALL_C_BLOCK).performScrollTo().performClick()
        compose.runOnIdle { assertTrue(requested) }
    }

    @Test fun addFloorFlagsATakenLevel() {
        val s = state().apply { destination = TurnDestination.VENUES }
        compose.setContent { TurnApp(s) }
        compose.onAllNodesWithText("Add floor").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Floor name").performTextInput("Mezzanine")
        compose.onNodeWithText("Level (0 = ground, -1 = basement)").performTextInput("3")
        compose.onNodeWithText("Another floor already uses this level").assertExists()
        compose.onAllNodesWithText("Add floor").filterToOne(hasClickAction() and hasAnyAncestor(isDialog())).assertIsNotEnabled()
    }

    @Test fun movingStandaloneScanDistinguishesBuildingCopiesAndSelectsAFreeLevel() {
        val ground = summary("Ground", 0, "home-ground", "Home · mapped layout").copy(standaloneArFloor = true)
        val upper = summary("Upstairs", 0, "home-upper", "Home · mapped layout").copy(standaloneArFloor = true)
        val s = state().apply {
            projects = listOf(ground, upper)
            activeProject = ground.context
            destination = TurnDestination.VENUES
        }
        var moved: Pair<ProjectContext, Triple<String, String, Int>>? = null
        compose.setContent { TurnApp(s, TurnAppActions(onArFloorMoved = { source, venue, name, level ->
            moved = source to Triple(venue, name, level)
        })) }
        compose.onAllNodesWithText("Move to building").onLast().performScrollTo().performClick()
        compose.onNodeWithText("Move Upstairs to a building").assertExists()
        compose.onNodeWithText("Move floor").assertIsNotEnabled()
        compose.onNodeWithText("Home · mapped layout · Ground").performClick()
        compose.onNodeWithText("Move floor").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(upper.context to Triple("home-ground", "Upstairs", 1), moved) }
    }

    @Test fun floorEditorRejectsDuplicateLevelsAndConfirmsTargetedDeletion() {
        val s = state().apply { destination = TurnDestination.VENUES }
        val floor = ProjectContext("uni", "f-C-F3")
        var edit: Triple<ProjectContext, String, Int>? = null
        var deleted: ProjectContext? = null
        compose.setContent { TurnApp(s, TurnAppActions(onFloorEdited = { context, name, level ->
            edit = Triple(context, name, level)
        }, onFloorDeleted = { deleted = it })) }
        val editor = compose.onNodeWithContentDescription("Edit floor C-F3")
        editor.performScrollTo().performClick()
        compose.onNodeWithText("Level").performTextReplacement("4")
        compose.onNodeWithText("C-F4 already uses this level").assertExists()
        compose.onNodeWithText("Save floor details").assertIsNotEnabled()
        compose.onNodeWithText("Level").performTextReplacement("0")
        compose.onNodeWithText("Save floor details").performClick()
        compose.runOnIdle { assertEquals(Triple(floor, "C-F3", 0), edit) }

        editor.performScrollTo().performClick()
        compose.onNodeWithText("Delete floor").performScrollTo().performClick()
        compose.onNodeWithText("Delete C-F3?").assertExists()
        compose.runOnIdle { assertNull(deleted) }
        compose.onNodeWithText("Delete floor").performClick()
        compose.runOnIdle { assertEquals(floor, deleted) }
    }

    @Test fun exploreOffersThreeDimensionsBeforeNavigation() {
        val s = state().apply { destination = TurnDestination.LIVE_LOCATE }
        compose.setContent { TurnApp(s) }
        compose.onNodeWithContentDescription("Map options").performClick()
        compose.onNodeWithContentDescription("3D map view").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { assertTrue(s.navigationTiltEnabled); assertFalse(s.liveRunning) }
    }

    @Test fun floorSwitcherOpensAnotherFloorOfTheSameBuilding() {
        val s = state().apply { destination = TurnDestination.LIVE_LOCATE }
        var opened: ProjectContext? = null
        compose.setContent { TurnApp(s, TurnAppActions(onProjectOpened = { c, _ -> opened = c })) }
        compose.onNodeWithContentDescription("Floor C-F4, change floor").performClick()
        compose.onNodeWithText("Ground", substring = true).assertDoesNotExist() // other buildings' floors are not offered
        compose.onNodeWithText("4 · C-F4").assertIsNotEnabled()
        compose.onNodeWithText("3 · C-F3").performClick()
        compose.runOnIdle { assertEquals(ProjectContext("uni", "f-C-F3"), opened) }
    }

    @Test fun floorSwitcherProtectsUnsavedEditsAndRunningSessions() {
        val s = state().apply { destination = TurnDestination.LIVE_LOCATE; draftWalkablePolygon[0] = Offset(1f, 1f) }
        var opened: ProjectContext? = null
        compose.setContent { TurnApp(s, TurnAppActions(onProjectOpened = { c, _ -> opened = c })) }
        compose.onNodeWithContentDescription("Floor C-F4, change floor").performClick()
        compose.onNodeWithText("Save map changes before switching floors").assertExists()
        compose.onNodeWithText("3 · C-F3").assertIsNotEnabled()
        compose.runOnIdle { assertNull(opened) }
    }

    @Test fun floorSwitcherIsLockedWhileASessionIsRecording() {
        val s = state().apply { sessionLocked = true; surveyRunning = true }
        compose.setContent { com.turn.fieldtest.ui.theme.TurnTheme { com.turn.fieldtest.ui.screens.FloorSwitcher(s, TurnAppActions()) } }
        // Locked: the chip stays tappable but only says why floors cannot be opened now.
        compose.onNodeWithContentDescription("Floor C-F4. Finish recording Wi-Fi to open another floor").performClick()
        compose.onNodeWithText("Finish recording Wi-Fi to open another floor").assertExists()
        compose.onNodeWithText("All buildings").assertDoesNotExist()
        compose.runOnIdle { s.sessionLocked = false; s.surveyRunning = false }
        compose.onNodeWithContentDescription("Floor C-F4, change floor").assertIsEnabled()
    }
}
