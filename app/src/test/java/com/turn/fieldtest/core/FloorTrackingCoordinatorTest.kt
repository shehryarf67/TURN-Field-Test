package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The coordinator's Wi-Fi switch gates, the cross-floor veto and the expiry of an unexplained height. */
class FloorTrackingCoordinatorTest {
    private fun rectangle(right: Double) = MetricPolygon(listOf(
        MetricPoint(0.0, 0.0), MetricPoint(right, 0.0), MetricPoint(right, 10.0), MetricPoint(0.0, 10.0)))
    private val floors: List<MapFloor> = listOf("F3", "F4").map { MapFloor(it, listOf(rectangle(100.0))) }
    private val map = MetricMap(floors.associateBy { it.id })
    private val topology: FloorTopology = FloorTopologyBuilder.build("F3", map.floors, mapOf("F3" to 3, "F4" to 4),
        listOf(FloorLinkInput("west", ConnectorKind.STAIRS, "F3", MetricPoint(2.0, 5.0), "F4", MetricPoint(2.0, 5.0),
            4.0, true, true, true, 15.0, "west")), false).topology
    private val s = 1_000_000_000L

    private fun cloudAt(x: Double) = ParticleFilter(map, ParticleFilterConfig(particleCount = 200), 3L, topology)
        .apply { initialize(AbsoluteFix(MetricPoint(x, 5.0), "F3", AbsoluteFixSource.MANUAL), 0.3) }

    private fun match(floor: String = "F4", confidence: Double = 0.95, agreement: Double = 1.0) = WifiMatchResult(
        estimatedPosition = MetricPoint(50.0, 5.0), estimatedFloorId = floor, neighbours = emptyList(), confidence = confidence,
        uncertaintyRadiusMetres = 3.0, floorAgreement = agreement, weightedMatchDistance = 4.0,
        freshness = WifiScanFreshness.FRESH, unlikeDatabase = false)

    private fun coordinator(barometer: Boolean) = requireNotNull(
        FloorTrackingCoordinator.createOrNull(topology, FloorDetectionConfig(), barometer, "F3"))

    @Test fun withoutABarometerThreeStrongScansAreNeededBeforeAnotherFloorIsAllowed() {
        val c = coordinator(barometer = false); val filter = cloudAt(50.0)
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(), filter.summary(), 10 * s))
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(), filter.summary(), 12 * s))
        assertEquals(CrossFloorWifi.ALLOW, c.crossFloorWifi(match(), filter.summary(), 14 * s))
    }

    @Test fun aWeakScanOrOneOnTheCurrentFloorStartsTheCountAgain() {
        val c = coordinator(barometer = false); val filter = cloudAt(50.0)
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(), filter.summary(), 10 * s))
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(), filter.summary(), 12 * s))
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(confidence = 0.2), filter.summary(), 14 * s), "weak scan")
        assertEquals(CrossFloorWifi.DEFER, c.crossFloorWifi(match(), filter.summary(), 16 * s), "count restarted: 1 of 3")
        assertEquals(CrossFloorWifi.ALLOW, c.crossFloorWifi(match("F3"), filter.summary(), 18 * s), "a match on the current floor needs no permission")
    }

    @Test fun aHealthyFlatBarometerVetoesWifiThatPointsToAnotherFloorAndEventuallyMarksTheFloorUncertain() {
        val c = coordinator(barometer = true); val filter = cloudAt(50.0)
        for (i in 0..70) c.onPressure(i * s, 1013.25, filter) // the barometer stays healthy while readings keep coming
        c.drainEvents()
        repeat(4) { i -> assertEquals(CrossFloorWifi.VETO, c.crossFloorWifi(match(), filter.summary(), (71 + i) * s), "scan $i") }
        val events = c.drainEvents().map { it.type }
        assertEquals(4, events.count { it == FloorTrackingEventType.WIFI_CROSS_FLOOR_VETOED }, "$events")
        assertTrue(c.decide(filter, 76 * s).floorId == "F3", "the confirmed floor stays")
    }

    @Test fun anUnexplainedHeightAwayFromAnyLinkExpiresAndIsAnchoredAway() {
        val c = coordinator(barometer = true); val filter = cloudAt(80.0) // far from the stairs at x = 2
        for (i in 0..60) c.onPressure(i * s, 1013.25, filter)
        for (i in 1..12) c.onPressure((60 + i) * s, 1013.25 - 0.04 * i, filter) // about 4 m of height in 12 s
        for (i in 13..40) c.onPressure((60 + i) * s, 1013.25 - 0.48, filter)
        c.onTick(105 * s, filter)
        assertTrue(c.heightPending, "the height change was not near a link, so it waits as unexplained")
        c.onTick(105 * s + 130 * s, filter)
        assertTrue(!c.heightPending)
        assertTrue(c.drainEvents().any { it.type == FloorTrackingEventType.PENDING_EXPIRED })
    }
}
