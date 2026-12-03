package com.turn.fieldtest.ui

import com.turn.fieldtest.core.AbsoluteFix
import com.turn.fieldtest.core.AbsoluteFixSource
import com.turn.fieldtest.core.BarometerHealth
import com.turn.fieldtest.core.ConnectorKind
import com.turn.fieldtest.core.FloorLinkInput
import com.turn.fieldtest.core.FloorState
import com.turn.fieldtest.core.FloorTopologyBuilder
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricMap
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.MultiFloorRouteResult
import com.turn.fieldtest.core.MultiFloorRouter
import com.turn.fieldtest.core.NavigationEdge
import com.turn.fieldtest.core.NavigationGraph
import com.turn.fieldtest.core.NavigationNode
import com.turn.fieldtest.core.ParticleFilter
import com.turn.fieldtest.core.ParticleFilterConfig
import com.turn.fieldtest.core.WalkLeg
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D1: step-free applies to every route on a floor; D2: turn instructions only from a fresh, confirmed estimate. */
class StepFreeAndGuidanceTest {
    private fun floor(id: String) = MapFloor(id, listOf(MetricPolygon(listOf(
        MetricPoint(0.0, 0.0), MetricPoint(30.0, 0.0), MetricPoint(30.0, 20.0), MetricPoint(0.0, 20.0)))))

    /**
     * From [from] to the place POI-[floorId] at [to]: a straight edge with a step (not accessible) and a longer
     * step-free detour through (15, 15). [detour] false leaves only the stepped edge.
     */
    private fun shortcutGraph(floorId: String, from: MetricPoint, to: MetricPoint, detour: Boolean = true): NavigationGraph {
        val a = NavigationNode("$floorId-a", floorId, from)
        val b = NavigationNode("$floorId-b", floorId, to, poiId = "POI-$floorId")
        val c = NavigationNode("$floorId-ramp", floorId, MetricPoint(15.0, 15.0))
        val edges = mutableListOf(NavigationEdge("$floorId-steps", a.id, b.id, from.distanceTo(to), accessible = false))
        if (detour) edges += listOf(NavigationEdge("$floorId-r1", a.id, c.id, from.distanceTo(c.point)),
            NavigationEdge("$floorId-r2", c.id, b.id, c.point.distanceTo(to)))
        return NavigationGraph(floor(floorId), if (detour) listOf(a, b, c) else listOf(a, b), edges)
    }

    private val start = MetricPoint(2.5, 2.0)

    @Test
    fun stepFreeTakesTheLongerAccessibleRouteInsteadOfTheShortcut() {
        val graph = shortcutGraph("GF", MetricPoint(2.0, 2.0), MetricPoint(28.0, 2.0))
        val withSteps = assertNotNull(sameFloorRoute(graph, start, "GF-b", stepFree = false).route)
        assertFalse("GF-ramp" in withSteps.nodeIds, "the shortcut is shorter")
        val stepFree = sameFloorRoute(graph, start, "GF-b", stepFree = true)
        val route = assertNotNull(stepFree.route)
        assertTrue("GF-ramp" in route.nodeIds, "the chosen route goes by the ramp")
        assertTrue(route.points.contains(MetricPoint(15.0, 15.0)))
        assertTrue(route.distanceMetres > withSteps.distanceMetres)
        assertFalse(stepFree.stepFreeBlocked)
    }

    @Test
    fun withoutAStepFreeAlternativeTheRouteIsAClearNoStepFreeRoute() {
        val graph = shortcutGraph("GF", MetricPoint(2.0, 2.0), MetricPoint(28.0, 2.0), detour = false)
        val result = sameFloorRoute(graph, start, "GF-b", stepFree = true)
        assertNull(result.route)
        assertTrue(result.stepFreeBlocked)
        assertEquals("No step-free route to Lab 1 · turn off Step-free routes to see the way with steps", noStepFreeRouteText("Lab 1"))
        // With steps allowed it routes, and a floor without any route is not "step-free" blocked.
        assertNotNull(sameFloorRoute(graph, start, "GF-b", stepFree = false).route)
        assertFalse(sameFloorRoute(graph, MetricPoint(29.5, 19.5), "GF-b", stepFree = true).stepFreeBlocked)
    }

    @Test
    fun aLiftTripUsesTheStepFreeFinalLegOnTheDestinationFloor() {
        val floors = listOf("GF", "F1").associateWith { floor(it) }
        val lift = MetricPoint(25.0, 2.0)
        val gfWest = NavigationNode("GF-west", "GF", MetricPoint(2.0, 2.0))
        val gfLift = NavigationNode("GF-lift", "GF", lift)
        val gf = NavigationGraph(floors.getValue("GF"), listOf(gfWest, gfLift), listOf(NavigationEdge("GF-c", gfWest.id, gfLift.id, 23.0)))
        val f1 = shortcutGraph("F1", lift, MetricPoint(2.0, 2.0))
        val graphs = mapOf("GF" to gf, "F1" to f1)
        val link = FloorLinkInput("lift", ConnectorKind.LIFT, "GF", lift, "F1", lift, 1.5, true, true, true, 20.0, "Lift")
        val router = MultiFloorRouter(graphs, FloorTopologyBuilder.build("GF", floors, mapOf("GF" to 0, "F1" to 1), listOf(link), false).topology,
            floors = floors)
        fun finalLeg(stepFree: Boolean): WalkLeg {
            val found = assertIs<MultiFloorRouteResult.Found>(routeToPlace(router, floors.keys, graphs, "GF", start, "POI-F1", "F1", stepFree))
            return found.route.legs.filterIsInstance<WalkLeg>().last { it.floorId == "F1" }
        }
        assertTrue(finalLeg(stepFree = true).points.contains(MetricPoint(15.0, 15.0)), "the accessible final leg by the ramp")
        assertFalse(finalLeg(stepFree = false).points.contains(MetricPoint(15.0, 15.0)), "without step-free the shortcut is taken")
    }

    private fun tracking(state: FloorState) = LiveFloorUi("F1", "Floor 1", 1, 0.9, state, BarometerHealth.OK, null, emptyList(), "F1")

    @Test
    fun instructionsNeedAFreshEstimateOnAConfirmedFloor() {
        assertTrue(guidanceReady(true, 3, null, lastKnown = false))
        assertTrue(guidanceReady(true, 3, tracking(FloorState.CONFIRMED), lastKnown = false))
        assertFalse(guidanceReady(true, GUIDANCE_FRESH_SECONDS + 1, null, lastKnown = false), "stale")
        assertFalse(guidanceReady(true, null, null, lastKnown = false), "no estimate time")
        assertFalse(guidanceReady(true, 3, tracking(FloorState.CHANGING), lastKnown = false))
        assertFalse(guidanceReady(true, 3, tracking(FloorState.UNCERTAIN), lastKnown = false))
        assertFalse(guidanceReady(true, 3, null, lastKnown = true), "a last-known position")
        assertFalse(guidanceReady(false, 3, null, lastKnown = false))
        assertEquals("Finding your position…", FINDING_POSITION_TEXT)
    }

    @Test
    fun theConfirmedFloorNeverShowsAnotherFloorsPosition() {
        val map = MetricMap(listOf("F1", "F2").associateWith { floor(it) })
        val filter = ParticleFilter(map, ParticleFilterConfig(particleCount = 50), 1L)
        filter.initialize(AbsoluteFix(MetricPoint(10.0, 10.0), "F2", AbsoluteFixSource.MANUAL), 0.5)
        // Every particle is on F2 while F1 is the confirmed floor: the last known position, not F2's.
        assertEquals(ConfirmedFloorEstimate.LastKnown, confirmedFloorEstimate(filter, "F1"))
        val onF2 = assertIs<ConfirmedFloorEstimate.OnFloor>(confirmedFloorEstimate(filter, "F2"))
        assertEquals("F2", onF2.summary.floorId)
    }
}
