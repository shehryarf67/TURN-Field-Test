package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Without a barometer, two agreeing Wi-Fi scans far from any link are not enough to change floor. */
class WifiFloorSwitchGateTest {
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
    /** Default 0.8: clear, but below the 0.9 that lets two scans switch the floor without a cue. */
    private fun vote(share: Double = 0.8) = WifiFloorEvidence("F4", mapOf("F4" to 5.0), share, true, 0.8)
    private fun coordinator() = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F3")

    @Test fun twoClearScansFarFromAnyLinkDoNotSwitch() {
        val filter = cloudAt(80.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(), filter, 10 * s))
        assertNull(c.onWifiFloorEvidence(vote(), filter, 20 * s))
        assertEquals("F3", assertNotNull(filter.summary()).floorId)
    }

    @Test fun threeClearScansFarFromAnyLinkSwitch() {
        val filter = cloudAt(80.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(), filter, 10 * s))
        assertNull(c.onWifiFloorEvidence(vote(), filter, 20 * s))
        val moved = assertNotNull(c.onWifiFloorEvidence(vote(), filter, 30 * s))
        assertTrue(moved.accepted)
    }

    @Test fun twoClearScansWithinFifteenMetresOfALinkSwitch() {
        val filter = cloudAt(12.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(), filter, 10 * s))
        assertTrue(assertNotNull(c.onWifiFloorEvidence(vote(), filter, 20 * s)).accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
    }

    @Test fun twoClearScansJustBeyondFifteenMetresDoNot() {
        val filter = cloudAt(25.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(), filter, 10 * s))
        assertNull(c.onWifiFloorEvidence(vote(), filter, 20 * s))
    }

    @Test fun twoVeryStrongScansSwitchEvenFarFromAnyLinkWithNoCue() {
        val filter = cloudAt(80.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(0.95), filter, 10 * s))
        assertTrue(assertNotNull(c.onWifiFloorEvidence(vote(0.95), filter, 20 * s)).accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
    }

    @Test fun twoScansJustBelowTheStrongShareStillNeedACue() {
        val filter = cloudAt(80.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(0.89), filter, 10 * s))
        assertNull(c.onWifiFloorEvidence(vote(0.95), filter, 20 * s))
    }

    @Test fun aSkippedScanBreaksTheAgreeingRun() {
        val filter = cloudAt(80.0); val c = coordinator()
        assertNull(c.onWifiFloorEvidence(vote(0.95), filter, 10 * s))
        c.onWifiScanSkipped()
        assertNull(c.onWifiFloorEvidence(vote(0.95), filter, 20 * s), "one strong scan after a skipped one is not two in a row")
        assertEquals("F3", assertNotNull(filter.summary()).floorId)
    }
}
