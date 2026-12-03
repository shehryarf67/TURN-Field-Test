package com.turn.fieldtest.ui

import android.Manifest
import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.data.local.WalkableRegionEntity
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.platform.permissions.PermissionText
import com.turn.fieldtest.platform.wifi.WifiScanThrottlePolicy
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.MapPointUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Group C: optional spots (11), Wi-Fi pacing (12), map setup toggles and precision (10), permission wording (15), D6. */
class FieldWorkflowFixesTest {
    @Test
    fun landingsAndMapperAnchorsAreOptionalAndNeverCountTowardsTheFloor() {
        assertTrue(isOptionalSpot("Stairs landing, C-F3 (1)") && isOptionalSpot("Lift landing, C-B1 (3)"))
        assertTrue(isOptionalSpot("Anchor-3") && isOptionalSpot("Door", "Mapper manual anchor; verify on site"))
        assertFalse(isOptionalSpot("RP-01") || isOptionalSpot("Anchor room") || isOptionalSpot("RP-02", "Quick floor survey"))
        data class Spot(val name: String, val done: Boolean)
        val spots = listOf(Spot("RP-01", true), Spot("RP-02", true), Spot("RP-03", true), Spot("RP-04", true), Spot("RP-05", true),
            Spot("Stairs landing, C-F3 (1)", true), Spot("Anchor-1", true), Spot("Anchor-2", false))
        val progress = floorSurveyProgress("f", "C-F3", 3, spots, { it.done }, { it.name })
        assertEquals("C-F3: 5/5 spots recorded (+2 optional)", progress.text())
        assertTrue(progress.done)
        // Without optional ones recorded the text is as before.
        assertEquals("C-F3: 1/2 spots recorded", FloorSurveyProgress("f", "C-F3", 3, 1, 2).text())
    }

    @Test
    fun theNextSpotIsTheNearestRequiredOneBeforeAnyOptionalOne() {
        val optional = setOf(2)
        // 2 is nearest to 1 but optional: 9 (required) comes first; once only optional ones are left, 2 is next.
        assertEquals(9, nextSurveySpot(listOf(1, 2, 9), setOf(1), 1, { it in optional }) { a, b -> kotlin.math.abs(a - b).toFloat() })
        assertEquals(2, nextSurveySpot(listOf(1, 2, 9), setOf(1, 9), 9, { it in optional }) { a, b -> kotlin.math.abs(a - b).toFloat() })
    }

    @Test
    fun quickSurveyCountsOnlyRequiredSpotsWhateverTheOptionalOnes() {
        val state = corridor().apply {
            referencePoints.add(MapPointUi("a1", floorName, Offset(10f, 3f), "Anchor-1"))
            referencePoints.add(MapPointUi("l1", floorName, Offset(40f, 3f), "Stairs landing, C-F3 (1)"))
            markMapSaved()
            suggestQuickSurvey()
        }
        // Only 10 fit in this corridor at 4 m; the optional anchor and landing do not count as required spots.
        assertEquals(10, state.suggestedSurveyPoints.size)
        assertTrue(state.editorStatus.startsWith("Only 10 fit on this floor"), state.editorStatus)
    }

    @Test
    fun theBulkQuickSurveyReportsEachFloor() {
        assertEquals("Quick survey: 3 spots added · C-B1 skipped: no walkable map · C-F3 added 3 (had 2) · C-F4 already had 5",
            quickSurveyOutcomeText(listOf(QuickSurveyFloorOutcome("C-B1", skipped = "no walkable map"),
                QuickSurveyFloorOutcome("C-F3", added = 3, alreadyHad = 2), QuickSurveyFloorOutcome("C-F4", alreadyHad = 5))))
        assertEquals("Quick survey: nothing added · C-F4 already had 6", quickSurveyOutcomeText(listOf(QuickSurveyFloorOutcome("C-F4", alreadyHad = 6))))
    }

    @Test
    fun navigationScansBackToBackWithoutThrottlingAndBurstsStayInsideTheBudget() {
        val policy = WifiScanThrottlePolicy()
        assertEquals(3_500L, policy.nextPermittedEpochMillis(0L, emptyList(), false, fast = false))
        // Navigation keeps 30 s pacing but never schedules a fifth scan inside two minutes (a burst used some).
        assertEquals(30_000L, policy.nextPermittedEpochMillis(0L, emptyList(), true, fast = false))
        assertEquals(121_000L, policy.nextPermittedEpochMillis(40_000L, listOf(0L, 6_500L, 13_000L), true, fast = false))
        // A floor change after one scan at 0 s: the next may go at 6.5 s instead of 30 s.
        assertEquals(6_500L, policy.burstPermittedEpochMillis(listOf(0L), true))
        // Budget used (4 in the window): no earlier than the oldest leaving it.
        assertEquals(121_000L, policy.burstPermittedEpochMillis(listOf(0L, 30_000L, 60_000L, 90_000L), true))
        assertEquals(95_000L, policy.burstPermittedEpochMillis(listOf(0L, 30_000L, 60_000L, 90_000L), false))
        assertNull(policy.burstPermittedEpochMillis(emptyList(), true))
        // Floor-change hold or near a link (urgent): survey pacing inside the budget with throttling on, back to back without.
        assertEquals(6_500L, policy.nextPermittedEpochMillis(0L, emptyList(), true, fast = false, urgent = true))
        assertEquals(121_000L, policy.nextPermittedEpochMillis(19_500L, listOf(0L, 6_500L, 13_000L), true, fast = false, urgent = true))
        assertEquals(3_500L, policy.nextPermittedEpochMillis(0L, emptyList(), false, fast = false, urgent = true))
    }

    @Test
    fun mapTapsChangeTheOutlineOrAddSpotsOnlyWhileTheirToggleIsOn() {
        val state = corridor()
        val corners = state.draftWalkablePolygon.size
        state.mapSetupTap("Layout", Offset(30f, 5f))
        assertEquals(corners, state.draftWalkablePolygon.size, "an existing outline needs Edit outline first")
        assertFalse(state.hasUnsavedMapChanges)
        state.mapSetupTap("Points", Offset(30f, 3f))
        assertTrue(state.referencePoints.isEmpty(), "Add spot is off")
        state.spotAdding = true
        state.mapSetupTap("Points", Offset(30f, 3f))
        assertEquals(1, state.referencePoints.size)
        // An empty outline starts in edit mode.
        assertTrue(corridor().apply { draftWalkablePolygon.clear() }.outlineEditingOn)
    }

    @Test
    fun untouchedImportedCornersKeepTheirFullPrecisionWhenAnotherCornerMoves() {
        val exact = listOf(0.123456789 to 0.987654321, 60.000000123 to 0.000000456, 60.0 to 6.0, 0.0 to 6.0)
        val state = corridor().apply {
            val region = WalkableRegionEntity("r", "f", "Walkable",
                exact.joinToString(",", "[", "]") { "{\"x\":${it.first},\"y\":${it.second}}" }, updatedAtEpochMillis = 1)
            editedRegionId = region.id; editedRegionOriginal = region
            draftWalkablePolygon.clear()
            draftWalkablePolygon.addAll(exact.map { Offset(it.first.toFloat(), it.second.toFloat()) })
            draftWalkablePolygon[2] = Offset(59f, 6f) // one corner moved
        }
        val vertices = state.draftWalkableRegions().first().vertices
        assertEquals(0.123456789, vertices[0].x, 0.0); assertEquals(0.000000456, vertices[1].y, 0.0)
        assertEquals(59.0, vertices[2].x, 0.0)
    }

    @Test
    fun permissionDenialsExplainPreciseLocationAndSettings() {
        val approximateOnly = PermissionText.wifiDenied(setOf(Manifest.permission.ACCESS_FINE_LOCATION), blocked = false)
        assertTrue(approximateOnly.contains("Approximate") && approximateOnly.contains("Precise"))
        assertTrue(PermissionText.wifiDenied(setOf(Manifest.permission.ACCESS_FINE_LOCATION), blocked = true).contains("Use precise location"))
        assertTrue(PermissionText.wifiDenied(setOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), true)
            .contains("Open app settings"))
        assertTrue(PermissionText.motionDenied(false).startsWith("Allow Physical activity"))
        val granted = setOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA)
        val rows = PermissionText.rows({ it in granted }, 34, locationOn = false).associateBy { it.label }
        assertEquals("Approximate only · choose Precise for Wi-Fi scans", rows.getValue("Location").detail)
        assertFalse(rows.getValue("Location services").ok)
        assertFalse(rows.getValue("Nearby Wi-Fi").ok); assertFalse(rows.getValue("Physical activity").ok)
        assertTrue(rows.getValue("Camera").ok)
        // Older Android: no Nearby or Physical activity rows.
        assertEquals(setOf("Location", "Location services", "Camera", "Bluetooth scan"), PermissionText.rows({ true }, 28, true).map { it.label }.toSet())
    }

    private fun corridor() = TurnAppState().apply {
        mode = DataMode.REAL_DEVICE; realMapReady = true; activeProject = ProjectContext("v", "f")
        venueName = "Test"; floorName = "C-F3"
        clearMapDraft(force = true); floorWidthMetres = 60f; floorHeightMetres = 6f
        draftWalkablePolygon.addAll(listOf(Offset.Zero, Offset(60f, 0f), Offset(60f, 6f), Offset(0f, 6f)))
        navigationNodes.addAll((0..6).map { com.turn.fieldtest.data.local.NavigationNodeEntity("n$it", "f", 2.0 + it * 9.0, 3.0) })
        navigationEdges.addAll((0..5).map { com.turn.fieldtest.data.local.NavigationEdgeEntity("e$it", "f", "n$it", "n${it + 1}", 9.0) })
        markMapSaved()
    }
}
