package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Sweep 2, batch E: corridor alignment keeps the particles' own bias guesses; ring search respects walls; cached validation. */
class Sweep2BatchETest {
    private fun rectangle(l: Double, b: Double, r: Double, t: Double) = MetricPolygon(listOf(
        MetricPoint(l, b), MetricPoint(r, b), MetricPoint(r, t), MetricPoint(l, t)))
    private val corridor = MapFloor("F", listOf(rectangle(0.0, 0.0, 60.0, 2.0)))
    private val map = MetricMap(mapOf("F" to corridor))

    private fun biasSpread(filter: ParticleFilter): Double {
        val biases = filter.particles.map { it.headingOffsetRadians }
        val mean = biases.average()
        return sqrt(biases.sumOf { (it - mean) * (it - mean) } / biases.size)
    }

    @Test fun alignmentShiftsTheWholeCloudWithoutCollapsingItsBiasSpread() {
        val config = ParticleFilterConfig.live(300).copy(initialHeadingOffsetStdRadians = 4.0 * PI / 180.0)
        val filter = ParticleFilter(map, config, seed = 9L)
        filter.initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = 8.0 * PI / 180.0), 0.1)
        val before = biasSpread(filter)
        assertTrue(before > 0.02, "the cloud starts with different bias guesses ($before)")
        val meanBefore = Math.toDegrees(filter.headingBias())
        val axes = CorridorAxes.near(corridor, MetricPoint(10.0, 1.0))
        repeat(20) { filter.alignHeadingToAxes(0.0, axes, gain = 0.1) }
        val after = biasSpread(filter)
        assertEquals(before, after, before * 0.02, "the spread is kept (was $before, now $after)")
        assertTrue(abs(Math.toDegrees(filter.headingBias())) < abs(meanBefore) - 4.0, "the mean still moves toward the axis")
    }

    @Test fun headingOnlyChangesKeepTheCachedPositionSummary() {
        val filter = ParticleFilter(map, ParticleFilterConfig.live(100), seed = 2L)
        filter.initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL), 0.2)
        val first = assertNotNull(filter.summary())
        filter.shiftHeadingBias(0.05)
        assertSame(first, filter.summary(), "a bias shift moves no particle, so the summary is reused")
        filter.predictStep(0.7, 0.0)
        assertNotSame(first, filter.summary(), "a real step invalidates it")
    }

    @Test fun aWifiFixInsideAWallIsNotPlacedInTheRoomOnTheOtherSide() {
        // Two rooms with a wall (and a thin gap) at x = 10; a fix in the gap must land on its own side, not past the wall.
        val rooms = MapFloor("F", listOf(rectangle(0.0, 0.0, 9.9, 10.0), rectangle(10.1, 0.0, 20.0, 10.0)),
            walls = listOf(WallSegment("w", MetricPoint(10.0, 0.0), MetricPoint(10.0, 10.0))))
        val filter = ParticleFilter(MetricMap(mapOf("F" to rooms)), ParticleFilterConfig.live(100), seed = 4L)
        val method = ParticleFilter::class.java.getDeclaredMethod("nearestWalkable", MapFloor::class.java, MetricPoint::class.java)
        method.isAccessible = true
        val p = method.invoke(filter, rooms, MetricPoint(9.95, 5.0)) as MetricPoint?
        // Either side is fine for a point exactly on the wall; what must never happen is a candidate whose straight line
        // from the fix crosses the wall: such a point is on the far side.
        assertNotNull(p)
        assertTrue(!rooms.crossesWall(MetricPoint(9.95, 5.0), p), "the chosen spot is not across the wall from the fix")
        assertTrue(p.x < 10.0, "it stays on the fix's own side (x=${p.x})")
    }

    @Test fun validationErrorsAreBuiltOncePerGraph() {
        val graph = NavigationGraph(corridor, listOf(NavigationNode("a", "F", MetricPoint(1.0, 1.0)), NavigationNode("b", "F", MetricPoint(20.0, 1.0))),
            listOf(NavigationEdge("e", "a", "b", 19.0)))
        assertSame(graph.validationErrors(), graph.validationErrors())
        assertTrue(graph.validationErrors().isEmpty())
    }

    @Test fun whenRoomEdgesLieExactlyOnTheWallsTheFixStillFindsTheNearestWalkableSpot() {
        // AR-style map: the walkable polygon's edges are the wall segments themselves, so every ring point from outside
        // "crosses" a wall; the second pass must still give the plain nearest walkable spot instead of null.
        val room = rectangle(0.0, 0.0, 10.0, 10.0)
        val floor = MapFloor("F", listOf(room), walls = listOf(
            WallSegment("w1", MetricPoint(0.0, 0.0), MetricPoint(10.0, 0.0)), WallSegment("w2", MetricPoint(10.0, 0.0), MetricPoint(10.0, 10.0)),
            WallSegment("w3", MetricPoint(10.0, 10.0), MetricPoint(0.0, 10.0)), WallSegment("w4", MetricPoint(0.0, 10.0), MetricPoint(0.0, 0.0))))
        val filter = ParticleFilter(MetricMap(mapOf("F" to floor)), ParticleFilterConfig.live(50), seed = 1L)
        val method = ParticleFilter::class.java.getDeclaredMethod("nearestWalkable", MapFloor::class.java, MetricPoint::class.java)
        method.isAccessible = true
        val p = method.invoke(filter, floor, MetricPoint(10.3, 5.0)) as MetricPoint?
        assertNotNull(p, "falls back to the old behaviour instead of dropping the fix")
        assertTrue(floor.isWalkable(p))
    }
}
