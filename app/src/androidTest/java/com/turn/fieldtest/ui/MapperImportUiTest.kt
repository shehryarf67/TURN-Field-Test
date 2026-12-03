package com.turn.fieldtest.ui
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.turn.fieldtest.data.repository.ProjectSummary
import com.turn.fieldtest.ui.model.*
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class MapperImportUiTest {
 @get:Rule val compose=createComposeRule()
 private fun state()=TurnAppState().apply {mode=DataMode.REAL_DEVICE;destination=TurnDestination.VENUES
  projects=listOf(ProjectSummary("lib","f-ground","Library","Ground",0,0,0,0,floorLevel=0))}

 @Test fun importNeverReplacesByDefault() {
  val state=state()
  var selected="";var replace:Boolean?=null
  compose.setContent {TurnApp(state,TurnAppActions(onBundledMapperImport={f,r->selected=f;replace=r}))}
  // The bundled floors sit in a collapsed section; the first row is C-F4.
  compose.onNodeWithText(com.turn.fieldtest.ui.screens.UNIVERSITY_FLOORS).performScrollTo().performClick()
  compose.onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
  compose.onNodeWithText("New building").performClick()
  compose.onNodeWithText("This also deletes linked survey/positioning recordings and AR drafts on this device. Export anything you want to keep first.").assertDoesNotExist()
  compose.onNodeWithText("Import C-F4").performClick()
  compose.runOnIdle {assertEquals("C-F4",selected);assertEquals(false,replace)}
 }

 @Test fun replacingNeedsASecondConfirmationThatNamesTheBuildings() {
  val state=state()
  var selected="";var replace:Boolean?=null
  compose.setContent {TurnApp(state,TurnAppActions(onBundledMapperImport={f,r->selected=f;replace=r}))}
  compose.onNodeWithText(com.turn.fieldtest.ui.screens.UNIVERSITY_FLOORS).performScrollTo().performClick()
  compose.onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
  compose.onNodeWithText("New building").performClick()
  compose.onNodeWithText("Replace all existing maps and fingerprints").performScrollTo().performClick()
  compose.onNodeWithText("This also deletes linked survey/positioning recordings and AR drafts on this device. Export anything you want to keep first.").performScrollTo().assertIsDisplayed()
  compose.onNodeWithText("Import C-F4").performClick()
  compose.runOnIdle {assertNull(replace)}
  compose.onNodeWithText("(Library)",substring=true).assertExists()
  compose.onNodeWithText("Delete all and import C-F4").performClick()
  compose.runOnIdle {assertEquals("C-F4",selected);assertEquals(true,replace)}
 }

 @Test fun reopeningTheDialogResetsReplace() {
  val state=state()
  var replace:Boolean?=null
  compose.setContent {TurnApp(state,TurnAppActions(onBundledMapperImport={_,r->replace=r}))}
  compose.onNodeWithText(com.turn.fieldtest.ui.screens.UNIVERSITY_FLOORS).performScrollTo().performClick()
  compose.onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
  compose.onNodeWithText("New building").performClick()
  compose.onNodeWithText("Replace all existing maps and fingerprints").performScrollTo().performClick()
  compose.onNodeWithText("Cancel").performClick()
  compose.onAllNodesWithText("Add").onFirst().performScrollTo().performClick()
  compose.onNodeWithText("New building").performClick()
  compose.onNodeWithText("Import C-F4").performClick()
  compose.runOnIdle {assertEquals(false,replace)}
 }
}
