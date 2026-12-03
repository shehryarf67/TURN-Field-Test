package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.CBlockConnector
import com.turn.fieldtest.core.CBlockLinkTable
import com.turn.fieldtest.core.CBlockLinks
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricGeometry
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.QuickSurveyPlanner
import com.turn.fieldtest.data.local.NavigationEdgeEntity
import com.turn.fieldtest.data.local.NavigationNodeEntity
import com.turn.fieldtest.data.local.WalkableRegionEntity
import com.turn.fieldtest.data.repository.MapperPackage
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.MapPointUi
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** C block field fixes, items 5 and 6: 15-spot quick survey that only adds, 6 scans with a turn-around, centreline spots. */
class QuickSurveyFifteenTest {
    private val table = CBlockLinkTable.parse(File("src/main/assets/${CBlockLinks.ASSET}").readText())

    private fun stateFor(name: String, existing: List<MapPointUi>): TurnAppState {
        val p = MapperPackage.parse(File("src/main/assets/mapper/$name.json").readText())
        return TurnAppState().apply {
            mode = DataMode.REAL_DEVICE
            realMapReady = true
            activeProject = ProjectContext("building", p.floorId)
            floorName = name
            clearMapDraft(force = true)
            val regions = p.regions.mapIndexed { index, polygon ->
                WalkableRegionEntity("r$index", p.floorId, "Walkable",
                    polygon.vertices.joinToString(",", "[", "]") { "{\"x\":${it.x},\"y\":${it.y}}" }, updatedAtEpochMillis = 1)
            }
            editedRegionId = regions.first().id
            editedRegionOriginal = regions.first()
            otherWalkableRegions.addAll(regions.drop(1))
            draftWalkablePolygon.addAll(p.regions.first().vertices.map { Offset(it.x.toFloat(), it.y.toFloat()) })
            draftWalls.addAll(p.walls.map { Offset(it.start.x.toFloat(), it.start.y.toFloat()) to Offset(it.end.x.toFloat(), it.end.y.toFloat()) })
            referencePoints.addAll(p.anchors.mapIndexed { index, point ->
                MapPointUi("landing-$index", name, Offset(point.x.toFloat(), point.y.toFloat()), "Stairs landing $index")
            })
            referencePoints.addAll(existing)
            navigationNodes.addAll(p.nodes.map { NavigationNodeEntity(it.id, p.floorId, it.point.x, it.point.y) })
            navigationEdges.addAll(p.edges.map { NavigationEdgeEntity(it.id, p.floorId, it.from, it.to,
                it.distanceMetres, bidirectional = it.bidirectional, accessible = it.accessible) })
            navigationPreviewGraph = p.graph
            markMapSaved()
        }
    }

    @Test
    fun aFloorWithFiveRecordedSpotsGetsExactlyTenMoreAndTheFiveStayAsTheyAre() {
        listOf("C-F3", "C-F4").forEach { name ->
            val p = MapperPackage.parse(File("src/main/assets/mapper/$name.json").readText())
            val floor = MapFloor(p.floorId, p.regions, p.walls)
            // Five recorded spots where an earlier 5-spot survey put them (6 m apart).
            val five = QuickSurveyPlanner.plan(floor, p.nodes, p.edges, emptyList(), count = 5, minSpacingMetres = 6.0)
                .mapIndexed { i, s -> MapPointUi("RP-orig-$i", name, Offset(s.position.x.toFloat(), s.position.y.toFloat()), "RP-0${i + 1}") }
            assertEquals(5, five.size)
            val state = stateFor(name, five)
            state.surveyPointProgress = five.associate { it.id to SurveyPointProgress("COMPLETED", 6, 6, 20, 8) }
            val sessionsBefore = state.surveyPointProgress
            state.suggestQuickSurvey()
            assertEquals(10, state.suggestedSurveyPoints.size, "$name: ${state.editorStatus}")
            state.acceptAllSuggestedSurveyPoints()
            val spots = state.referencePoints.filterNot { isLandingName(it.label) }
            assertEquals(15, spots.size, name)
            // The original five keep their IDs, coordinates and labels, and their recorded sessions are untouched.
            five.forEach { original -> assertTrue(spots.contains(original), "$name: $original kept") }
            assertEquals(sessionsBefore, state.surveyPointProgress, "$name: recorded scans untouched")
            val added = spots.filterNot { it in five }
            assertEquals(10, added.size)
            spots.forEachIndexed { i, a -> spots.drop(i + 1).forEach { b ->
                assertTrue((a.metres - b.metres).getDistance() >= QUICK_SURVEY_SPACING_METRES - 0.01, "$name ${a.label} ${b.label} spacing")
            } }
            // A second run finds the floor full and adds nothing.
            state.suggestQuickSurvey()
            assertEquals(0, state.suggestedSurveyPoints.size)
        }
    }

    @Test
    fun aFloorThatHoldsFewerSaysOnlyNFit() {
        assertEquals("Quick survey: 3 spots added · C-F3 added 3 (had 5), only 8 fit on this floor",
            quickSurveyOutcomeText(listOf(QuickSurveyFloorOutcome("C-F3", added = 3, alreadyHad = 5, wanted = 10))))
        assertEquals("Quick survey: 10 spots added · C-F4 added 10 (had 5)",
            quickSurveyOutcomeText(listOf(QuickSurveyFloorOutcome("C-F4", added = 10, alreadyHad = 5, wanted = 10))))
    }

    @Test
    fun sixScansByDefaultAndTurnAroundAtHalfTheTarget() {
        assertEquals(6, TurnAppState().surveyTargetSnapshots)
        assertEquals(3, surveyTurnAroundAt(6))
        assertEquals(4, surveyTurnAroundAt(8))
        assertEquals(3, surveyTurnAroundAt(5))
        assertTrue(surveyWaitText(5, 4, 8).startsWith("Turn around to face the other way"))
        assertTrue(surveyWaitText(5, 3, 8).startsWith("Turn a quarter turn"))
        assertTrue(surveyWaitText(5, 3, 6).startsWith("Turn around to face the other way"))
        assertEquals("6 scans · 23 access points · 9 strong (≥ -75 dBm)", surveySpotQualityText(6, 23, 9))
    }

    private fun rectangle(left: Double, right: Double, bottom: Double, top: Double) =
        MetricPolygon(listOf(MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))

    private fun clearance(floor: MapFloor, p: MetricPoint) =
        QuickSurveyPlanner.obstacles(floor).minOf { MetricGeometry.project(p, it).distanceMetres }

    @Test
    fun aNarrowCorridorPutsEverySpotOnItsCentreline() {
        val floor = MapFloor("corridor", listOf(rectangle(0.0, 40.0, 0.0, 2.4)))
        val spots = QuickSurveyPlanner.plan(floor, emptyList(), emptyList(), emptyList()).map { it.position }
        assertTrue(spots.size >= 5, spots.toString())
        spots.forEach { assertTrue(abs(it.y - 1.2) <= 0.3, "$it is on the centreline") }
        val snapped = QuickSurveyPlanner.snapToCentreline(floor, QuickSurveyPlanner.obstacles(floor), MetricPoint(10.0, 0.3))
        assertTrue(abs(snapped.y - 1.2) <= 0.3, snapped.toString())
    }

    @Test
    fun anLShapedCorridorKeepsEverySpotInside() {
        val l = MetricPolygon(listOf(MetricPoint(0.0, 0.0), MetricPoint(20.0, 0.0), MetricPoint(20.0, 20.0),
            MetricPoint(17.6, 20.0), MetricPoint(17.6, 2.4), MetricPoint(0.0, 2.4)))
        val floor = MapFloor("l", listOf(l))
        val spots = QuickSurveyPlanner.plan(floor, emptyList(), emptyList(), emptyList()).map { it.position }
        assertTrue(spots.size >= 5, spots.toString())
        spots.forEach {
            assertTrue(floor.isWalkable(it), "$it inside")
            assertTrue(clearance(floor, it) >= 0.9, "$it clear of the walls")
        }
        // The inside corner itself stays inside after snapping.
        val corner = QuickSurveyPlanner.snapToCentreline(floor, QuickSurveyPlanner.obstacles(floor), MetricPoint(17.9, 2.1))
        assertTrue(floor.isWalkable(corner) && clearance(floor, corner) >= 0.25, corner.toString())
    }

    @Test
    fun stockCF3AndCF4SuggestionsAreAllInsideWithClearance() {
        listOf("C-F3", "C-F4").forEach { name ->
            val p = MapperPackage.parse(File("src/main/assets/mapper/$name.json").readText())
            val floor = MapFloor(p.floorId, p.regions, p.walls)
            val landings = listOf(CBlockConnector.EAST_STAIRS, CBlockConnector.WEST_STAIRS, CBlockConnector.LIFT)
                .map { table.landing(name, it)!!.point }
            val spots = QuickSurveyPlanner.plan(floor, p.nodes, p.edges, landings).map { it.position }
            assertEquals(QUICK_SURVEY_SPOTS, spots.size, name)
            spots.forEach {
                assertTrue(floor.isWalkable(it), "$name $it inside")
                assertTrue(clearance(floor, it) >= 0.5, "$name $it clearance ${clearance(floor, it)}")
            }
        }
    }
}
