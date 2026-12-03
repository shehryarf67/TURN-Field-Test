package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.CBlockConnector
import com.turn.fieldtest.core.CBlockLinkTable
import com.turn.fieldtest.core.CBlockLinks
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.NavigationEdge
import com.turn.fieldtest.core.NavigationNode
import com.turn.fieldtest.core.WallSegment
import com.turn.fieldtest.core.QuickSurveyPlanner
import com.turn.fieldtest.data.local.NavigationNodeEntity
import com.turn.fieldtest.data.local.NavigationEdgeEntity
import com.turn.fieldtest.data.local.WalkableRegionEntity
import com.turn.fieldtest.data.local.ReferencePointEntity
import com.turn.fieldtest.data.local.SurveySessionEntity
import com.turn.fieldtest.data.repository.MapperPackage
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.ui.model.MapPointUi
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.platform.wifi.WifiScanThrottlePolicy
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Section 4: quick floor survey planner, scan pacing, partial-session resume and survey progress wording. */
class QuickSurveyTest {
    private val table = CBlockLinkTable.parse(File("src/main/assets/${CBlockLinks.ASSET}").readText())

    @Test
    fun quickSurveyGivesFifteenWalkableWellSpreadSpotsNearTheStairsAndLiftOnEveryCFloor() {
        listOf("C-B1", "C-GF", "C-F1", "C-F2", "C-F3", "C-F4", "C-F5").forEach { name ->
            val p = MapperPackage.parse(File("src/main/assets/mapper/$name.json").readText())
            val floor = MapFloor(p.floorId, p.regions, p.walls)
            val east = table.landing(name, CBlockConnector.EAST_STAIRS)!!.point
            val west = table.landing(name, CBlockConnector.WEST_STAIRS)!!.point
            val lift = table.landing(name, CBlockConnector.LIFT)!!.point
            val spots = QuickSurveyPlanner.plan(floor, p.nodes, p.edges, listOf(east, west, lift),
                count = QUICK_SURVEY_SPOTS, minSpacingMetres = QUICK_SURVEY_SPACING_METRES).map { it.position }
            // C-F2 and C-F5 hold fewer at 4 m with room to stand ("only N fit on this floor"); the others hold all 15.
            if (name in setOf("C-F2", "C-F5")) assertTrue(spots.size in 9 until QUICK_SURVEY_SPOTS, "$name ${spots.size}")
            else assertEquals(QUICK_SURVEY_SPOTS, spots.size, name)
            spots.forEach { assertTrue(floor.isWalkable(it), "$name $it walkable") }
            spots.forEachIndexed { i, a -> spots.drop(i + 1).forEach { b -> assertTrue(a.distanceTo(b) >= QUICK_SURVEY_SPACING_METRES, "$name $a $b spread") } }
            assertTrue(spots.any { it.distanceTo(east) <= 5.0 }, "$name: a spot near the east stairs")
            assertTrue(spots.any { it.distanceTo(west) <= 5.0 || it.distanceTo(lift) <= 5.0 }, "$name: a spot near the west stairs or lift")
            listOf(east, west, lift).forEach { l -> assertTrue(spots.none { it.distanceTo(l) < 1.0 }, "$name: not on the landing itself") }
        }
    }

    @Test
    fun importedCBlockDraftValidatesAndAcceptsFifteenSavableSpotsOnEveryFloor() {
        listOf("C-B1", "C-GF", "C-F1", "C-F2", "C-F3", "C-F4", "C-F5").forEach { name ->
            val p = MapperPackage.parse(File("src/main/assets/mapper/$name.json").readText())
            val state = TurnAppState().apply {
                mode = DataMode.REAL_DEVICE
                realMapReady = true
                activeProject = ProjectContext("building", p.floorId)
                floorName = name
                clearMapDraft(force = true)
                val regions = p.regions.mapIndexed { index, polygon ->
                    WalkableRegionEntity("r$index", p.floorId, "Walkable",
                        polygon.vertices.joinToString(",", "[", "]") { "{\"x\":${it.x},\"y\":${it.y}}" },
                        updatedAtEpochMillis = 1)
                }
                editedRegionId = regions.first().id
                editedRegionOriginal = regions.first()
                otherWalkableRegions.addAll(regions.drop(1))
                draftWalkablePolygon.addAll(p.regions.first().vertices.map { Offset(it.x.toFloat(), it.y.toFloat()) })
                draftWalls.addAll(p.walls.map { Offset(it.start.x.toFloat(), it.start.y.toFloat()) to
                    Offset(it.end.x.toFloat(), it.end.y.toFloat()) })
                referencePoints.addAll(p.anchors.mapIndexed { index, point ->
                    MapPointUi("landing-$index", name, Offset(point.x.toFloat(), point.y.toFloat()), "Stairs landing $index")
                })
                navigationNodes.addAll(p.nodes.map { NavigationNodeEntity(it.id, p.floorId, it.point.x, it.point.y) })
                navigationEdges.addAll(p.edges.map { NavigationEdgeEntity(it.id, p.floorId, it.from, it.to,
                    it.distanceMetres, bidirectional = it.bidirectional, accessible = it.accessible) })
                navigationPreviewGraph = p.graph
                markMapSaved()
                suggestQuickSurvey()
                acceptAllSuggestedSurveyPoints()
            }
            val graph = state.draftNavigationGraph()
            assertEquals(emptyList(), graph.validationErrors(), "$name graph must pass the map-save check")
            val newSpots = state.referencePoints.filterNot { isLandingName(it.label) }
            if (name in setOf("C-F2", "C-F5")) assertTrue(newSpots.size in 9 until QUICK_SURVEY_SPOTS, "$name ${newSpots.size}")
            else assertEquals(QUICK_SURVEY_SPOTS, newSpots.size, name)
            assertTrue(newSpots.all {
                graph.floor.isWalkable(MetricPoint(it.metres.x.toDouble(), it.metres.y.toDouble()))
            }, "$name new spots must pass the map-save check")
        }
    }

    @Test
    fun quickSurveyPrefersTheCorridorInteriorEvenWithPathNodesOnAWall() {
        val floor = MapFloor("generic", listOf(rectangle(0.0, 30.0, 0.0, 4.0)),
            listOf(WallSegment("wall", MetricPoint(12.0, 0.0), MetricPoint(12.0, 1.4))))
        val nodes = listOf(NavigationNode("a", floor.id, MetricPoint(0.0, 0.0)),
            NavigationNode("b", floor.id, MetricPoint(30.0, 0.0)))
        val result = QuickSurveyPlanner.plan(floor, nodes, listOf(NavigationEdge("edge", "a", "b", 30.0)), emptyList(), count = 5, minSpacingMetres = 6.0)
        assertEquals(5, result.size)
        assertTrue(result.all { it.position.y in 1.0..3.0 && it.position.x in 0.85..29.15 }, result.toString())
    }

    @Test
    fun quickSurveyFindsMiddleOfNarrowConnectedRegionsWithoutAGraph() {
        val floor = MapFloor("generic", listOf(rectangle(0.0, 30.0, 0.0, 0.5),
            rectangle(0.0, 30.0, 0.5, 1.0)))
        val result = QuickSurveyPlanner.plan(floor, emptyList(), emptyList(), emptyList(), count = 5, minSpacingMetres = 6.0)
        assertEquals(5, result.size)
        assertTrue(result.all { it.position.y in 0.4..0.6 }, result.toString())
    }

    @Test
    fun quickSurveyReturnsFewerSpotsWhenOnlyOneFits() {
        val floor = MapFloor("small", listOf(rectangle(0.0, 2.0, 0.0, 2.0)))
        assertEquals(1, QuickSurveyPlanner.plan(floor, emptyList(), emptyList(), emptyList()).size)
    }

    private fun rectangle(left: Double, right: Double, bottom: Double, top: Double) =
        MetricPolygon(listOf(MetricPoint(left, bottom), MetricPoint(right, bottom),
            MetricPoint(right, top), MetricPoint(left, top)))

    @Test
    fun quickSurveyRespectsExistingSpotsAndTheCount() {
        val p = MapperPackage.parse(File("src/main/assets/mapper/C-F3.json").readText())
        val floor = MapFloor(p.floorId, p.regions, p.walls)
        val existing = listOf(MetricPoint(30.0, 11.5))
        val spots = QuickSurveyPlanner.plan(floor, p.nodes, p.edges, emptyList(), existing, count = 3, minSpacingMetres = 6.0).map { it.position }
        assertEquals(3, spots.size)
        assertTrue(spots.all { s -> existing.all { it.distanceTo(s) >= 6.0 } })
    }

    @Test
    fun surveyPacingUsesTheWholeBudgetThenWaits() {
        val policy = WifiScanThrottlePolicy()
        // Fast (survey) with throttling on: 6.5 s apart until 4 scans fall in 2 minutes.
        assertEquals(6_500L, policy.nextPermittedEpochMillis(0L, emptyList(), true, fast = true))
        assertEquals(13_000L + 6_500L, policy.nextPermittedEpochMillis(13_000L, listOf(0L, 6_500L), true, fast = true))
        // The fourth scan in the window: wait until the first leaves it (+1 s margin).
        assertEquals(121_000L, policy.nextPermittedEpochMillis(19_500L, listOf(0L, 6_500L, 13_000L), true, fast = true))
        // Old scans outside the window do not count.
        assertEquals(206_500L, policy.nextPermittedEpochMillis(200_000L, listOf(0L, 6_500L, 13_000L, 19_500L), true, fast = true))
        // Throttling off in Developer options: every 5 s while surveying, every 3.5 s while navigating (back to back).
        assertEquals(5_000L, policy.nextPermittedEpochMillis(0L, listOf(-1L, -2L, -3L, -4L), false, fast = true))
        assertEquals(3_500L, policy.nextPermittedEpochMillis(0L, emptyList(), false, fast = false))
        // Navigation with throttling on (or unknown) keeps today's even 30 s pacing.
        assertEquals(30_000L, policy.nextPermittedEpochMillis(0L, emptyList(), true, fast = false))
        assertEquals(30_000L, policy.nextPermittedEpochMillis(0L, emptyList(), null, fast = false))
        // Four scans at fast pacing take about 20 s, against 90 s before.
        var t = 0L; val history = mutableListOf<Long>()
        repeat(3) { t = policy.nextPermittedEpochMillis(t, history.toList(), true, fast = true).also { history += t } }
        assertTrue(t <= 20_000L, "fourth scan at $t ms")
    }

    private fun session(id: String, status: String, started: Long, x: Double = 1.0) = SurveySessionEntity(id, "v", "f", "rp", x, 2.0,
        "m", "d", "14", "1", dataMode = "REAL_DEVICE", startedAtEpochMillis = started, targetSnapshotCount = 4, completionStatus = status)
    private val point = ReferencePointEntity("rp", "f", "RP-01", 1.0, 2.0, true, updatedAtEpochMillis = 1)

    private fun resume(sessions: List<SurveySessionEntity>, p: ReferencePointEntity) = surveySessionToResume(sessions, p, "m", "d")

    @Test
    fun aPartlyRecordedSpotResumesItsOwnSession() {
        assertNull(surveySessionToResume(listOf(session("b", "PARTIAL", 2)), point, "m", "other phone"), "another phone starts its own session")
        assertEquals("b", resume(listOf(session("a", "COMPLETED", 1), session("b", "PARTIAL", 2)), point)?.id)
        assertEquals("c", resume(listOf(session("c", "COLLECTING", 3)), point)?.id, "an interrupted run resumes too")
        assertNull(resume(listOf(session("b", "PARTIAL", 2), session("d", "COMPLETED", 3)), point), "the latest is complete")
        assertNull(resume(listOf(session("e", "PARTIAL", 2, x = 9.0)), point), "the spot moved: start afresh")
        assertNull(resume(emptyList(), point))
    }

    @Test
    fun progressWordingAndNextSpot() {
        val floors = listOf(FloorSurveyProgress("a", "C-F3", 3, 5, 5), FloorSurveyProgress("b", "C-F4", 4, 2, 5))
        assertEquals("C-F3: 5/5 spots recorded", floors[0].text())
        assertEquals("1 of 2 floors fully recorded · 7/10 spots", buildingSurveySummary(floors))
        assertEquals("Every floor recorded · 10 spots on 2 floors", buildingSurveySummary(floors.map { it.copy(recorded = 5) }))
        assertNull(buildingSurveySummary(listOf(FloorSurveyProgress("a", "G", 0, 0, 0))))
        assertTrue(surveyWaitText(5, 1, 4).startsWith("Turn a quarter turn · next scan in 5s"))
        assertTrue(surveyWaitText(90, 4, 4).startsWith("Android allows 4 scans every 2 minutes"))
        assertEquals(3, nextSurveySpot(listOf(1, 3, 9), setOf(1), 1) { a, b -> kotlin.math.abs(a - b).toFloat() })
        assertNull(nextSurveySpot(listOf(1), setOf(1), 1) { _, _ -> 0f })
        assertTrue(isLandingName("Stairs landing, C-F3 (1)") && isLandingName("Lift landing, C-B1 (3)") && !isLandingName("RP-01"))
    }
}
