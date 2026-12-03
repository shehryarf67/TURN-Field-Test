package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.NavigationEdge
import com.turn.fieldtest.core.NavigationGraph
import com.turn.fieldtest.core.NavigationNode
import com.turn.fieldtest.core.WallSegment
import com.turn.fieldtest.ui.screens.nextInstruction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Item 9: routes are string-pulled after routing, so door nodes on both corridor walls no longer zigzag. */
class RouteSmoothingTest {
    private fun p(x: Double, y: Double) = MetricPoint(x, y)
    private fun floor(vararg outline: MetricPoint, walls: List<WallSegment> = emptyList()) = MapFloor("F", listOf(MetricPolygon(outline.toList())), walls)
    private fun graph(floor: MapFloor, points: List<MetricPoint>, inaccessible: Set<Int> = emptySet(), extra: List<Pair<Int, Int>> = emptyList()): NavigationGraph {
        val nodes = points.mapIndexed { i, pt -> NavigationNode("n$i", floor.id, pt, if (i == points.lastIndex) "dest" else null) }
        val pairs = points.indices.zipWithNext() + extra
        val edges = pairs.mapIndexed { k, (a, b) ->
            NavigationEdge("e$k", "n$a", "n$b", points[a].distanceTo(points[b]), accessible = k !in inaccessible)
        }
        return NavigationGraph(floor, nodes, edges)
    }
    private fun offsets(points: List<MetricPoint>) = points.map { Offset(it.x.toFloat(), it.y.toFloat()) }
    private fun assertNeverCrosses(floor: MapFloor, points: List<MetricPoint>) = points.zipWithNext().forEach { (a, b) ->
        assertTrue(floor.isPathInsideWalkableSpace(a, b), "$a→$b leaves the map"); assertFalse(floor.crossesWall(a, b), "$a→$b crosses a wall")
    }

    private val corridor = floor(p(0.0, 0.0), p(40.0, 0.0), p(40.0, 3.0), p(0.0, 3.0),
        walls = listOf(WallSegment("s", p(0.0, 0.0), p(40.0, 0.0)), WallSegment("n", p(0.0, 3.0), p(40.0, 3.0))))

    @Test fun doorNodesOnAlternatingWallsGiveAStraightRouteWithNoTurns() {
        val doors = listOf(p(1.0, 1.5), p(5.0, 0.3), p(10.0, 2.7), p(15.0, 0.3), p(20.0, 2.7), p(25.0, 0.3), p(30.0, 1.5))
        val g = graph(corridor, doors)
        val raw = assertNotNull(g.route(p(1.0, 1.5), "n6"))
        assertTrue(raw.points.size >= 7, "the stored graph still zigzags")
        val route = assertNotNull(sameFloorRoute(g, p(1.0, 1.5), "n6", stepFree = false).route)
        assertEquals(listOf(p(1.0, 1.5), p(30.0, 1.5)), route.points)
        assertEquals(29.0, route.distanceMetres, 1e-9, "the remaining distance follows the straight line")
        assertTrue(route.distanceMetres < raw.distanceMetres)
        assertEquals("then arrive at Lab", assertNotNull(nextInstruction(offsets(route.points), "Lab")).then)
    }

    @Test fun anLCornerKeepsExactlyOneTurn() {
        val l = floor(p(0.0, 0.0), p(20.0, 0.0), p(20.0, 20.0), p(17.0, 20.0), p(17.0, 3.0), p(0.0, 3.0))
        val nodes = listOf(p(1.0, 1.5), p(6.0, 0.3), p(11.0, 2.7), p(18.5, 1.5), p(19.7, 8.0), p(17.3, 13.0), p(18.5, 19.0))
        val route = assertNotNull(sameFloorRoute(graph(l, nodes), nodes.first(), "n6", stepFree = false).route)
        assertEquals(listOf(p(1.0, 1.5), p(18.5, 1.5), p(18.5, 19.0)), route.points)
        assertNeverCrosses(l, route.points)
        val first = assertNotNull(nextInstruction(offsets(route.points), "Lab"))
        assertEquals("then turn left", first.then)
        assertEquals(17.5, first.distanceMetres, 1e-6)
        assertEquals("then arrive at Lab", assertNotNull(nextInstruction(offsets(route.points.drop(1)), "Lab")).then)
    }

    @Test fun theSmoothedRouteNeverCrossesAWall() {
        // A wall juts out of the south side; the path goes round its end through the 1 m gap.
        val f = floor(p(0.0, 0.0), p(40.0, 0.0), p(40.0, 3.0), p(0.0, 3.0), walls = listOf(WallSegment("w", p(10.0, 0.0), p(10.0, 2.0))))
        val nodes = listOf(p(1.0, 1.0), p(4.0, 0.4), p(8.0, 2.5), p(12.0, 2.5), p(16.0, 0.4), p(20.0, 1.0))
        val route = assertNotNull(sameFloorRoute(graph(f, nodes), nodes.first(), "n5", stepFree = false).route)
        assertNeverCrosses(f, route.points)
        assertTrue(route.points.size < nodes.size, "it still drops the zigzag: ${route.points}")
        assertEquals(nodes.first(), route.points.first()); assertEquals(nodes.last(), route.points.last())
    }

    @Test fun stepFreeRoutesStillGoViaTheRamp() {
        val hall = floor(p(0.0, 0.0), p(20.0, 0.0), p(20.0, 20.0), p(0.0, 20.0))
        // n0 → n1 → n3 has steps (edges 0 and 1); n0 → n2 (ramp) → n3 is step-free.
        val nodes = listOf(p(1.0, 1.0), p(10.0, 1.0), p(10.0, 15.0), p(19.0, 1.0))
        val g = NavigationGraph(hall, nodes.mapIndexed { i, pt -> NavigationNode("n$i", "F", pt, if (i == 3) "dest" else null) }, listOf(
            NavigationEdge("s1", "n0", "n1", 9.0, accessible = false), NavigationEdge("s2", "n1", "n3", 9.0, accessible = false),
            NavigationEdge("r1", "n0", "n2", nodes[0].distanceTo(nodes[2])), NavigationEdge("r2", "n2", "n3", nodes[2].distanceTo(nodes[3]))))
        val stepFree = assertNotNull(sameFloorRoute(g, nodes[0], "n3", stepFree = true).route)
        assertTrue(p(10.0, 15.0) in stepFree.points, "the ramp stays on the route: ${stepFree.points}")
        assertEquals("n3", stepFree.nodeIds.last()); assertTrue("n1" !in stepFree.nodeIds)
        val any = assertNotNull(sameFloorRoute(g, nodes[0], "n3", stepFree = false).route)
        assertEquals(listOf(p(1.0, 1.0), p(19.0, 1.0)), any.points, "with steps allowed it is the straight way")
    }
}
