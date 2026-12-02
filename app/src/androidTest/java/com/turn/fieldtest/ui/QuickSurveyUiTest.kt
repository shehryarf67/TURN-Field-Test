package com.turn.fieldtest.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.data.local.NavigationEdgeEntity
import com.turn.fieldtest.data.local.NavigationNodeEntity
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.ui.model.*
import com.turn.fieldtest.ui.theme.TurnTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Quick floor survey (Map setup → Wi-Fi spots) and the survey's auto-advance to the next spot. */
@RunWith(AndroidJUnit4::class)
class QuickSurveyUiTest {
    @get:Rule val compose = createComposeRule()

    /** A 60 × 6 m corridor with a path along it. */
    private fun corridor() = TurnAppState().apply {
        mode = DataMode.REAL_DEVICE; realMapReady = true; activeProject = ProjectContext("v", "f")
        destination = TurnDestination.FLOOR_EDITOR; venueName = "Test"; floorName = "C-F3"
        clearMapDraft(force = true); floorWidthMetres = 60f; floorHeightMetres = 6f
        draftWalkablePolygon.addAll(listOf(Offset.Zero, Offset(60f, 0f), Offset(60f, 6f), Offset(0f, 6f)))
        navigationNodes.addAll((0..6).map { NavigationNodeEntity("n$it", "f", 2.0 + it * 9.0, 3.0) })
        navigationEdges.addAll((0..5).map { NavigationEdgeEntity("e$it", "f", "n$it", "n${it + 1}", 9.0) })
        mapSetupSection = "Points"
        markMapSaved()
    }

    @Test fun quickSurveySuggestsFiveSpotsAndAddAllKeepsThem() {
        val s = corridor()
        compose.setContent { TurnTheme { com.turn.fieldtest.ui.screens.MapSetupScreen(s, TurnAppActions()) } }
        compose.onNodeWithText("Suggest 5 spots on this floor").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(5, s.suggestedSurveyPoints.size) }
        compose.onNodeWithText("Add all 5").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(5, s.referencePoints.size)
            assertTrue(s.hasUnsavedMapChanges)
        }
    }

    @Test fun afterASpotIsSavedTheNextOneIsReadyWithOneStart() {
        val s = corridor().apply {
            destination = TurnDestination.SURVEY
            referencePoints.add(com.turn.fieldtest.ui.model.MapPointUi("a", floorName, Offset(2f, 3f), "RP-01"))
            referencePoints.add(com.turn.fieldtest.ui.model.MapPointUi("b", floorName, Offset(20f, 3f), "RP-02"))
            markMapSaved()
            surveyPointProgress = mapOf("a" to SurveyPointProgress("COMPLETED", 4, 4, 12))
            selectedSurveyReferencePointId = "b"; surveyAdvancedFrom = "RP-01"
        }
        var started: SurveyCaptureMetadata? = null
        compose.setContent { TurnTheme { com.turn.fieldtest.ui.screens.FieldSurveyScreen(s, TurnAppActions(onRealSurveyStarted = { started = it })) } }
        compose.onNodeWithText("RP-01 saved").performScrollTo().assertExists()
        compose.onNodeWithText("Next spot: RP-02, walk there").assertExists()
        compose.onNodeWithText("C-F3: 1/2 spots recorded").assertExists()
        compose.onNodeWithText("I'm at RP-02 · Start").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("b", started?.referencePointId) }
    }

    @Test fun aPartlyRecordedSpotOffersToFinishAndCanBeRemoved() {
        val s = corridor().apply {
            referencePoints.add(com.turn.fieldtest.ui.model.MapPointUi("a", floorName, Offset(2f, 3f), "RP-01"))
            markMapSaved()
            surveyPointProgress = mapOf("a" to SurveyPointProgress("PARTIAL", 2, 4, 9))
        }
        compose.runOnIdle { assertTrue(s.canRemoveReferencePoint("a")) }
        s.destination = TurnDestination.SURVEY; s.selectedSurveyReferencePointId = "a"
        compose.setContent { TurnTheme { com.turn.fieldtest.ui.screens.FieldSurveyScreen(s, TurnAppActions()) } }
        compose.onNodeWithText("Partly recorded (2 of 4)", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Start · finish this spot").assertIsDisplayed()
    }

    @Test fun compactSurveyKeepsCollectionVisibleAndLetsTheMapExpand() {
        val state = corridor().apply {
            referencePoints.add(MapPointUi("a", floorName, Offset(2f, 3f), "RP-01"))
            selectedSurveyReferencePointId = "a"
            destination = TurnDestination.SURVEY
        }
        compose.setContent { TurnTheme {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(320.dp, 340.dp)) {
                com.turn.fieldtest.ui.screens.FieldSurveyScreen(state, TurnAppActions())
            }
        } }
        compose.onNodeWithText("Begin collection").assertIsDisplayed()
        compose.onNodeWithContentDescription("Floor map").assertIsDisplayed()
        compose.onNodeWithContentDescription("Expand survey map").performClick()
        compose.onNodeWithContentDescription("Floor map").assertIsDisplayed()
        compose.onNodeWithContentDescription("Exit expanded map").performClick()
        compose.onNodeWithText("Begin collection").assertIsDisplayed()
        compose.runOnIdle { assertEquals("a", state.selectedSurveyReferencePointId) }
    }
}
