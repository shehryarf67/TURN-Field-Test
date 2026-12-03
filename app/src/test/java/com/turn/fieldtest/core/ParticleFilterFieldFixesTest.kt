package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Field-test fixes to the filter: chains that cannot reach the floor count move nobody (item 5), a cloud whose every
 * step leaves the map is held instead of lost (item 6), Wi-Fi that may only reweight never relocalises (item 7), and
 * stairs count as active without a barometer (item 8). Frames as in ParticleFilterMultiFloorTest.
 */
class ParticleFilterFieldFixesTest {
    private fun rectangle(left: Double, bottom: Double, right: Double, top: Double) = MetricPolygon(listOf(
        MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))

    private val f1 = MapFloor("F1", listOf(rectangle(0.0, 0.0, 10.0, 10.0)),
        walls = listOf(WallSegment("w1", MetricPoint(3.0, 0.0), MetricPoint(3.0, 4.0))))
    private val f2 = MapFloor("F2", listOf(rectangle(8.0, 4.0, 28.0, 14.0)))
    private val f3 = MapFloor("F3", listOf(rectangle(0.0, 0.0, 20.0, 20.0)))
    private val levels = mapOf("F1" to 0, "F2" to 1, "F3" to 2)
    private val threeFloorMap = MetricMap(listOf(f1, f2, f3).associateBy { it.id })
    private val twoFloorMap = MetricMap(listOf(f1, f2).associateBy { it.id })

    private fun link(id: String, kind: ConnectorKind, from: String, fromPoint: MetricPoint, to: String, toPoint: MetricPoint) =
        FloorLinkInput(id, kind, from, fromPoint, to, toPoint, 2.0, true, true, true, 15.0, id)

    private val stairs12 = link("stairs-12", ConnectorKind.STAIRS, "F1", MetricPoint(2.0, 2.0), "F2", MetricPoint(15.0, 8.0))
    private val lift13 = link("lift-13", ConnectorKind.LIFT, "F1", MetricPoint(2.5, 2.0), "F3", MetricPoint(10.0, 10.0))

    private fun topology(map: MetricMap, vararg links: FloorLinkInput) =
        FloorTopologyBuilder.build("F1", map.floors, levels.filterKeys { it in map.floors }, links.toList(), false).topology

    private val exact = ParticleFilterConfig(particleCount = 20, initialPositionStdMetres = 0.0,
        initialHeadingOffsetStdRadians = 0.0, initialStrideScaleStd = 0.0, movementStdMetres = 0.0,
        headingNoiseStdRadians = 0.0, headingOffsetRandomWalkStdRadians = 0.0, strideScaleRandomWalkStd = 0.0)

    private fun up2() = VerticalEvidence(VerticalDirection.UP, setOf(2), VerticalKindHint.STAIRS, 0.85, outOfPortalLikelihood = 0.1, unverifiedFactor = 0.5)

    private fun ParticleFilter.start(x: Double, y: Double, floorId: String = "F1", std: Double = 0.2) = apply {
        initialize(AbsoluteFix(MetricPoint(x, y), floorId, AbsoluteFixSource.MANUAL), std)
    }

    @Test
    fun aStairsChainThatStopsShortOfTheFloorCountIsRejected() {
        // Two storeys up by stairs, but only F1-F2 stairs exist: the chain ends on F2, which the evidence rules out.
        val topology = topology(threeFloorMap, stairs12, lift13)
        val filter = ParticleFilter(threeFloorMap, ParticleFilterConfig(particleCount = 200), 7L, topology).start(2.0, 2.0)
        val result = filter.applyVerticalEvidence(up2())
        assertFalse(result.accepted)
        assertEquals(setOf("F1"), filter.particles.map { it.floorId }.toSet(), "nobody lands on F2")
        // The earlier behaviour moved them to F2 anyway.
        val legacy = ParticleFilter(threeFloorMap, ParticleFilterConfig(particleCount = 200, requireCompleteChains = false), 7L, topology).start(2.0, 2.0)
        assertTrue(legacy.applyVerticalEvidence(up2()).accepted)
        assertTrue(legacy.particles.any { it.floorId == "F2" })
    }

    @Test
    fun aCloudWhoseEveryStepLeavesTheMapIsHeldNotLost() {
        // Heading east from (1, 1) runs straight into the wall at x = 3.
        val held = ParticleFilter(twoFloorMap, exact.copy(holdOnTotalRejection = true), 1L).start(1.0, 1.0, std = 0.0)
        val result = held.predictStep(5.0, 0.0)
        assertFalse(result.accepted)
        assertTrue(result.offMap)
        assertFalse(held.isLost)
        assertEquals(1.0, assertNotNull(result.summary).position.x, 1e-9)
        // The next good step continues from there.
        assertTrue(held.predictStep(1.0, Math.PI / 2).accepted)
        // Without the flag the filter is lost, as before.
        val lost = ParticleFilter(twoFloorMap, exact, 1L).start(1.0, 1.0, std = 0.0)
        assertFalse(lost.predictStep(5.0, 0.0).offMap)
        assertTrue(lost.isLost)
    }

    private fun wifi(floorId: String, position: MetricPoint, confidence: Double = 0.9, ambiguous: Boolean = false) = WifiMatchResult(
        position, floorId, listOf(WifiNeighbour("rp", floorId, position, 2.0, 1.0, 0.0, 4)), confidence, 2.0, 1.0, 2.0,
        WifiScanFreshness.FRESH, unlikeDatabase = false, spatiallyAmbiguous = ambiguous)

    @Test
    fun reweightOnlyWifiNeverMovesTheCloud() {
        val far = MetricPoint(18.0, 18.0)
        val filter = ParticleFilter(MetricMap(mapOf("F3" to f3)), ParticleFilterConfig(particleCount = 200), 3L).start(2.0, 2.0, "F3", std = 0.5)
        val result = filter.correctWithWifi(wifi("F3", far, ambiguous = true), reweightOnly = true)
        assertEquals(WifiCorrectionKind.APPLIED, result.kind)
        assertTrue(filter.particles.all { it.position.distanceTo(MetricPoint(2.0, 2.0)) < 3.0 }, "no relocalisation, no injection")
        // The same match without the flag is ignored as ambiguous, and an unambiguous one relocalises.
        assertEquals(WifiCorrectionKind.IGNORED_NO_ESTIMATE, filter.correctWithWifi(wifi("F3", far, ambiguous = true)).kind)
        assertEquals(WifiCorrectionKind.GLOBAL_RELOCALIZATION, filter.correctWithWifi(wifi("F3", far)).kind)
    }

    @Test
    fun reweightOnlyPullsWeightTowardsTheMatchWithinTheCloud() {
        val filter = ParticleFilter(MetricMap(mapOf("F3" to f3)), ParticleFilterConfig(particleCount = 400), 5L).start(10.0, 10.0, "F3", std = 2.0)
        val before = filter.summary()!!.position
        filter.correctWithWifi(wifi("F3", MetricPoint(12.0, 10.0)), reweightOnly = true)
        assertTrue(filter.summary()!!.position.x > before.x, "the estimate leans towards the match")
    }

    @Test
    fun withoutABarometerStairsAreActiveWhileTheCloudIsOnTheStairsAndStepsGoOn() {
        val topology = topology(twoFloorMap, stairs12)
        val onStairs = ParticleFilter(twoFloorMap, ParticleFilterConfig(particleCount = 100), 1L, topology).start(2.0, 2.0)
        val away = ParticleFilter(twoFloorMap, ParticleFilterConfig(particleCount = 100), 1L, topology).start(8.0, 8.0)
        assertTrue(onStairs.stairsWeight() > 0.9)
        assertEquals(0.0, away.stairsWeight())
        val coordinator = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F1")
        val s = 1_000_000_000L
        assertFalse(coordinator.stairsActive(onStairs, 10 * s), "no steps yet")
        listOf(10 * s, 10 * s + s / 2, 11 * s).forEach { coordinator.onStep(it, onStairs) }
        assertFalse(coordinator.stairsActive(onStairs, 11 * s + s / 4), "3 steps on the stairs are not yet enough")
        coordinator.onStep(11 * s + s / 2, onStairs)
        assertTrue(coordinator.stairsActive(onStairs, 11 * s + 3 * s / 4))
        assertFalse(coordinator.stairsActive(away, 11 * s + 3 * s / 4), "steps alone are not stairs")
        assertFalse(coordinator.stairsActive(onStairs, 30 * s), "steps have stopped")
    }

    @Test
    fun walkingPastALandingDoesNotShortenTheStride() {
        val ramp = link("ramp-12", ConnectorKind.RAMP, "F1", MetricPoint(8.0, 8.0), "F2", MetricPoint(20.0, 10.0))
        val topology = topology(twoFloorMap, stairs12, ramp)
        val s = 1_000_000_000L
        // A corridor 2.5 m from the stairs' centre: outside its 2 m radius (the old 1 m slack counted it).
        val passing = ParticleFilter(twoFloorMap, ParticleFilterConfig(particleCount = 100), 1L, topology).start(2.0, 4.5, std = 0.1)
        assertEquals(0.0, passing.stairsWeight())
        // On the ramp: not a staircase.
        assertEquals(0.0, ParticleFilter(twoFloorMap, ParticleFilterConfig(particleCount = 100), 1L, topology).start(8.0, 8.0).stairsWeight())
        // Two steps across the landing itself, then on along the corridor: never active.
        val onLanding = ParticleFilter(twoFloorMap, ParticleFilterConfig(particleCount = 100), 1L, topology).start(2.0, 2.0)
        val coordinator = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F1")
        coordinator.onStep(10 * s, onLanding); coordinator.onStep(10 * s + s / 2, onLanding)
        listOf(11 * s, 11 * s + s / 2, 12 * s, 12 * s + s / 2).forEach {
            coordinator.onStep(it, passing)
            assertFalse(coordinator.stairsActive(passing, it + s / 4))
            assertFalse(coordinator.stairsActive(onLanding, it + s / 4), "the run on the landing was too short")
        }
    }
}
