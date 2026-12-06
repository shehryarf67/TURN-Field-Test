package com.turn.fieldtest.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.TurnApplication
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.mapper.WalkMapperViewModel
import com.turn.fieldtest.mapper.core.ScanDocument
import com.turn.fieldtest.mapper.core.CornerProvenance
import com.turn.fieldtest.mapper.core.P2
import com.turn.fieldtest.mapper.data.ScanRepository
import com.turn.fieldtest.mapper.ui.WalkMapperScreen
import com.turn.fieldtest.mapper.ui.MapperDetailsScreen
import com.turn.fieldtest.ui.theme.TurnTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WalkMapperWorkflowTest {
    @get:Rule val compose=createComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val app get()=instrumentation.targetContext.applicationContext as TurnApplication
    private val name="turn-mapper-ui-${UUID.randomUUID()}.db"
    private var db: TurnDatabase?=null
    private val store=ViewModelStore()
    private var image: File?=null
    private fun waitForKeyboardLayout() {
        // IME/window resizing is driven by Android, outside Compose's test clock.
        instrumentation.waitForIdleSync()
        instrumentation.uiAutomation.waitForIdle(200L,5_000L)
        compose.waitForIdle()
    }
    @After fun clean() {instrumentation.runOnMainSync {store.clear()}; db?.close(); app.deleteDatabase(name); image?.delete()}
    @Test fun twoWallCaptureRejectsRepeatedSamplesAndPlacesOneCorner(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        database.venueDao().upsert(VenueEntity("v","Home",createdAtEpochMillis=1,updatedAtEpochMillis=1))
        database.floorPlanDao().upsertFloor(FloorEntity("f","v","Ground floor",0,20.0,20.0,createdAtEpochMillis=1,updatedAtEpochMillis=1))
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {
            vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),ScanRepository(database,app))
            store.put("mapper",vm)
        }
        compose.waitUntil(10_000) {vm.doc!=null}
        instrumentation.runOnMainSync {
            vm.addRoom("Kitchen")
            vm.chooseTool("WALL_CORNER")
            vm.measuredPoint(1.0,0.0)
            vm.measuredPoint(1.02,0.0)
            assertEquals(1,vm.hiddenWallA.size)
            assertNotNull(vm.hiddenCornerFeedback)
            vm.measuredPoint(1.15,0.0)
            vm.nextHiddenWall()
            assertNull(vm.hiddenWallB)
            vm.measuredPoint(2.0,0.0)
            vm.nextHiddenWall()
            vm.measuredPoint(0.0,1.0)
            vm.measuredPoint(0.0,2.0)
            vm.placeHiddenCorner()
            val corner=vm.room!!.corners.single()
            assertTrue(corner.p.distance(P2(0.0,0.0))<1e-9)
            assertEquals(CornerProvenance.INFERRED,corner.provenance)
            assertTrue(vm.hiddenDraft.isEmpty)
        }
    }
    @Test fun floorPlansCanBeOpenedDeletedAndClearedIndependently(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        database.venueDao().upsert(VenueEntity("v","Home",createdAtEpochMillis=1,updatedAtEpochMillis=1))
        database.floorPlanDao().upsertFloor(FloorEntity("f","v","Ground floor",0,20.0,20.0,createdAtEpochMillis=1,updatedAtEpochMillis=1))
        val repository=ScanRepository(database,app)
        val previous=ScanDocument(id="first",venueId="v",floorId="f",name="First layout",updatedAt=1)
        val current=previous.copy(id="second",name="Second layout",updatedAt=2)
        repository.save(previous)
        repository.save(current)
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {
            vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),repository)
            store.put("mapper",vm)
        }
        compose.waitUntil(10_000) {vm.doc?.id==current.id}
        compose.setContent {TurnTheme {WalkMapperScreen(vm,null,"Measured mode",false,{},{},{},{},{},{})}}
        compose.onNodeWithText("Floor plans").performClick()
        compose.onNodeWithText("Editing").assertExists()
        compose.onNodeWithText("Open").performClick()
        compose.waitUntil(10_000) {vm.doc?.id==previous.id && !vm.busy}
        compose.onNodeWithText("Floor plans").performClick()
        compose.onAllNodesWithText("Delete draft").onFirst().performClick()
        compose.onNodeWithText("Delete First layout?").assertExists()
        compose.onNodeWithText("Keep draft").performClick()
        compose.runOnIdle {assertEquals(previous.id,vm.doc?.id)}
        compose.onAllNodesWithText("Delete draft").onFirst().performClick()
        compose.onNodeWithText("Delete draft").performClick()
        compose.waitUntil(10_000) {vm.doc?.id!=previous.id && !vm.busy}
        assertNull(repository.load(previous.id))
        assertEquals(current,repository.load(current.id))
        assertNotNull(database.floorPlanDao().getFloor("f"))

        compose.onNodeWithText("New floor plan").performClick()
        compose.onNodeWithText("Floor plan name").performTextInput("Kitchen")
        compose.onNodeWithText("Create draft").performClick()
        compose.waitUntil(10_000) {vm.doc?.name=="Kitchen" && !vm.busy}
        val kitchenId=vm.doc!!.id
        compose.onNodeWithText("Enter measurements").performScrollTo().performClick()
        compose.runOnIdle {vm.addRoom("Kitchen"); vm.measuredPoint(1.0,1.0)}
        compose.onNodeWithText("Floor plans").performClick()
        compose.onNodeWithText("Clear plan").performClick()
        compose.onNodeWithText("Clear Kitchen?").assertExists()
        compose.onNodeWithText("Clear plan").performClick()
        compose.waitUntil(10_000) {vm.doc?.rooms?.isEmpty()==true && !vm.busy}
        compose.onNodeWithText("Step 1 of 6").assertExists()
        val cleared=repository.load(kitchenId)!!
        assertEquals("Kitchen",cleared.name)
        assertTrue(cleared.points().isEmpty() && cleared.segments.isEmpty())
        assertEquals(current,repository.load(current.id))
    }

    @Test fun supportedPhoneCanRequestCameraBeforeCreatingRoom(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {
            vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),ScanRepository(database,app))
            store.put("mapper",vm)
        }
        compose.waitUntil(10_000) {vm.doc!=null}
        var requests=0
        compose.setContent {TurnTheme {WalkMapperScreen(vm,null,"This phone can map with the camera",true,
            {requests++},{},{},{},{},{})}}
        compose.onNodeWithText("Step 1 of 6").assertExists()
        compose.onNodeWithText("Set the starting point").assertExists()
        compose.onNodeWithText("Start camera").assertIsEnabled().performClick()
        compose.runOnIdle {assertEquals(1,requests); assertNull(vm.room)}
    }
    @Test fun firstStepExplainsWhyTheFloorIsUsed(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {
            vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),ScanRepository(database,app))
            store.put("mapper",vm)
        }
        compose.waitUntil(10_000) {vm.doc!=null}
        compose.setContent {TurnTheme {WalkMapperScreen(vm,null,"This phone can map with the camera",true,{},{},{},{},{},{})}}
        compose.onNodeWithText("This spot becomes the corner of your map (0,0).").assertExists()
        compose.onNodeWithText("Why the floor?",substring=true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show help").performClick()
        compose.onNodeWithText("Why the floor?",substring=true).assertExists()
        // The measured alternative skips the camera steps and goes straight to marking corners.
        compose.onNodeWithText("No camera? Enter measurements instead").performScrollTo().performClick()
        compose.onNodeWithText("Step 3 of 6").assertExists()
        compose.onNodeWithText("Name the room").assertExists()
        compose.onNodeWithText("What to do now").assertExists()
    }
    @Test fun guidedMeasuredCaptureLeadsToReviewAndMeasuredChecks(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {
            vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),ScanRepository(database,app))
            store.put("mapper",vm)
        }
        compose.waitUntil(10_000) {vm.doc!=null}
        compose.setContent {TurnTheme {WalkMapperScreen(vm,null,"This phone can't map with the camera",false,{},{},{},{},{},{})}}
        compose.onNodeWithText("Start camera").assertDoesNotExist()
        compose.onNodeWithText("Enter measurements").performScrollTo().performClick()
        compose.onNodeWithText("Step 3 of 6").assertExists()
        compose.onAllNodesWithText("Name room").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Room name").performTextInput("Lab")
        compose.onNodeWithText("Start room").performClick()
        // Supply known geometry through the same ViewModel API exercised by the measured fields.
        compose.runOnIdle {vm.measuredPoint(0.0,0.0); vm.measuredPoint(4.0,0.0); vm.measuredPoint(4.0,3.0); vm.measuredPoint(0.0,3.0)}
        // Without AR support the corner step still offers to re-check it once corners exist.
        compose.onNodeWithText("Check camera support again").performScrollTo().assertExists()
        // Room loop: corners → doorways → Room done → next room or finish.
        compose.onNodeWithText("Corners and doorways of Lab").assertExists()
        compose.onNodeWithText("Mark a doorway").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Room done").performScrollTo().performClick()
        compose.onNodeWithText("Lab is done").assertExists()
        compose.onNodeWithText("Map the next room").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("All rooms are mapped").performScrollTo().performClick()
        compose.onNodeWithText("Step 4 of 6").assertExists()
        compose.onNodeWithText("Map another room").performScrollTo().assertExists()
        compose.onNodeWithText("Next: check the size").performScrollTo().performClick()
        compose.onNodeWithText("Step 5 of 6").assertExists()
        compose.onNodeWithText("Next: name and save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("From corner: Choose").performScrollTo().assertExists()
        compose.runOnIdle {assertTrue(vm.room!!.confirmed); assertEquals(4,vm.room!!.corners.size)}
        compose.runOnIdle {val points=vm.doc!!.points(); vm.measurement(points[0].id,points[1].id,4.0,"VALIDATION")}
        compose.onNodeWithText("Next: name and save").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Step 6 of 6").assertExists()
        compose.onNodeWithText("Save floor plan").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("Back to the tape check").performScrollTo().performClick()
        compose.onNodeWithText("Step 5 of 6").assertExists()
    }
    @Test fun measuredFallbackCapturesVerifiesAndPublishesAnActualTurnFloor(): Unit=runBlocking {
        val database=TurnDatabase.build(app,name).also {db=it}
        database.venueDao().upsert(VenueEntity("v","Test",createdAtEpochMillis=1,updatedAtEpochMillis=1))
        database.floorPlanDao().upsertFloor(FloorEntity("f","v","Source",0,20.0,20.0,createdAtEpochMillis=1,updatedAtEpochMillis=1))
        lateinit var vm: WalkMapperViewModel
        instrumentation.runOnMainSync {vm=WalkMapperViewModel(app,SavedStateHandle(mapOf("venueId" to "v","floorId" to "f")),ScanRepository(database,app)); store.put("mapper",vm)}
        compose.waitUntil(10_000) {vm.doc!=null}
        var published: String?=null
        compose.setContent {TurnTheme {MapperDetailsScreen(vm,null,"This phone can't map with the camera",false,{}, {}, {},{vm.publish {published=it}},{},{})}}
        compose.onNodeWithText("Start camera").assertIsNotEnabled()
        compose.onNodeWithText("Room name").performScrollTo().performTextInput("Bedroom")
        compose.onNodeWithText("Room name").assertTextContains("Bedroom")
        compose.onNodeWithText("Room name").performImeAction()
        waitForKeyboardLayout()
        compose.onNodeWithText("Room name").performScrollTo()
        // Tool rows scroll horizontally; explicitly address the page's vertical scroll semantics.
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f,320f) }
        try {
            compose.onNodeWithText("Start new room").assertIsDisplayed().assertIsEnabled().performClick()
        } catch(error: AssertionError) {
            File(app.getExternalFilesDir(null),"mapper-ui-failure.txt").writeText(compose.onRoot(useUnmergedTree=true).printToString())
            instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
                File(app.getExternalFilesDir(null),"mapper-ui-failure.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }; bitmap.recycle()
            }
            throw error
        }
        compose.runOnIdle { assertNotNull("Room must be created: ${vm.status}; busy=${vm.busy}; current=${vm.currentRoomId}; rooms=${vm.doc!!.rooms.map {it.id to it.name}}",vm.room) }
        compose.onNodeWithText("X (m)").performScrollTo().performTextInput("0")
        compose.onNodeWithText("Y (m)").performScrollTo().performTextInput("0")
        compose.onNodeWithText("Y (m)").performImeAction()
        waitForKeyboardLayout()
        compose.onNodeWithText("Add measured corner").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("First measured corner: ${vm.status}; tool=${vm.tool}",1,vm.doc!!.points().size)
            vm.measuredPoint(4.0,0.0); vm.measuredPoint(4.0,3.0); vm.measuredPoint(0.0,3.0)
            assertEquals("Complete measured outline: ${vm.status}",4,vm.doc!!.points().size)
        }
        compose.onNodeWithText("Finish room").performScrollTo().performClick()
        compose.runOnIdle {
            val points=vm.doc!!.points()
            vm.measurement(points[0].id,points[1].id,2.0,"CALIBRATION"); vm.applyCalibration(vm.doc!!.measurements.single().id)
            vm.unconfirmRoom(); vm.measuredPoint(2.0,1.5)
            // This is the existing scaled corner: numeric entry must not apply that scale a second time.
            assertEquals(4,vm.doc!!.points().size); vm.finishRoom()
            vm.measurement(points[1].id,points[2].id,1.5,"VALIDATION")
        }
        compose.onNodeWithText("Measure & save",useUnmergedTree=true).performScrollTo().performClick()
        compose.onNodeWithText("Save floor plan").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(15_000) {published!=null}
        // An empty floor (e.g. one just added with Add floor) is saved into in place, not copied to a new building.
        assertEquals("f",published)
        val map=com.turn.fieldtest.data.repository.ProjectRepository(database).load(com.turn.fieldtest.data.repository.ProjectContext(vm.doc!!.publishedVenueId!!,published!!))
        assertEquals("Bedroom",map.regions.single().name); assertTrue(map.nodes.isNotEmpty())
        image=File(android.net.Uri.parse(map.asset!!.contentUri).path!!)
        assertTrue(image!!.isFile)
        compose.onNodeWithText("Open saved floor").performScrollTo().assertIsDisplayed()
    }
}
