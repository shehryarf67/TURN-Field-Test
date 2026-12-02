package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Section 6: the "not in this building" presence state machine and the GPS distance check. */
class BuildingPresenceTest {
    private val known = setOf("aa:01", "aa:02", "aa:03", "aa:04")
    private val home = listOf("ff:01" to -50, "ff:02" to -60)
    private val building = listOf("AA:01" to -60, "aa:02" to -70, "aa:03" to -80, "ff:09" to -40)

    @Test
    fun threeScansWithoutAKnownNetworkMeanYouLeft() {
        val p = BuildingPresenceTracker(known)
        assertTrue(p.active)
        assertNull(p.onScan(home)); assertNull(p.onScan(home))
        val left = assertNotNull(p.onScan(home))
        assertEquals(PresenceState.OUT_OF_BUILDING, left.state)
        assertEquals(PresenceState.OUT_OF_BUILDING, p.state)
        assertNull(p.onScan(home), "no repeated change while out")
    }

    @Test
    fun anEmptyScanIsAFailedScanNotAnotherPlace() {
        val p = BuildingPresenceTracker(known)
        repeat(5) { assertNull(p.onScan(emptyList())) }
        assertEquals(PresenceState.IN_BUILDING, p.state)
    }

    @Test
    fun oneKnownNetworkAtAnyStrengthMeansStillInside() {
        val p = BuildingPresenceTracker(known)
        p.onScan(home); p.onScan(home)
        assertNull(p.onScan(listOf("aa:01" to -85)), "heard: still inside")
        p.onScan(home); p.onScan(home)
        // A basement or an unsurveyed wing may hear the building only faintly: still inside.
        assertNull(p.onScan(listOf("aa:01" to -97, "ff:01" to -40)))
        assertEquals(PresenceState.IN_BUILDING, p.state)
        p.onScan(home); p.onScan(home)
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onScan(home)?.state)
    }

    @Test
    fun comingBackNeedsEnoughKnownNetworks() {
        val p = BuildingPresenceTracker(known)
        repeat(3) { p.onScan(home) }
        assertNull(p.onScan(listOf("aa:01" to -60, "aa:02" to -60)), "two known networks are not enough")
        val back = assertNotNull(p.onScan(building))
        assertEquals(PresenceState.IN_BUILDING, back.state)
        assertTrue(back.reason.startsWith("3 known"))
        assertNull(p.onScan(home)); assertNull(p.onScan(home)) // the count starts afresh
    }

    @Test
    fun withoutFingerprintsOrWithTheSwitchOffNothingChanges() {
        listOf(BuildingPresenceTracker(emptySet()), BuildingPresenceTracker(setOf("aa:01", "aa:02")), BuildingPresenceTracker(known, enabled = false)).forEach { p ->
            assertFalse(p.active)
            repeat(10) { assertNull(p.onScan(home)) }
            assertNull(p.onLocation(5_000.0, 30.0, 300.0), "GPS alone never switches an inactive check")
            assertEquals(PresenceState.IN_BUILDING, p.state)
        }
    }

    @Test
    fun theThresholdIsConfigurable() {
        val p = BuildingPresenceTracker(known, PresenceConfig(emptyScansToLeave = 1))
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onScan(home)?.state)
    }

    @Test
    fun gpsFarAwaySwitchesOutAndOnlyKnownWifiOrYouBringItBack() {
        val p = BuildingPresenceTracker(known)
        assertNull(p.onLocation(250.0, 40.0, 300.0), "inside the radius")
        assertNull(p.onLocation(320.0, 40.0, 300.0), "within the radius plus the fix's accuracy")
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onLocation(5_000.0, 30.0, 300.0)?.state)
        assertNull(p.onScan(home))
        assertEquals(PresenceState.IN_BUILDING, p.onScan(building)?.state)
        // "I'm in the building" also brings it back.
        assertNotNull(p.onLocation(5_000.0, 30.0, 300.0))
        assertEquals(PresenceState.IN_BUILDING, p.confirmInside()?.state)
        assertNull(p.confirmInside())
    }

    @Test
    fun distanceAndOutsideRule() {
        // FAST Islamabad to about 1 km north: 0.009 degrees of latitude ≈ 1.0 km.
        val d = BuildingPresenceTracker.distanceMetres(33.6560, 73.0130, 33.6650, 73.0130)
        assertEquals(1_000.0, d, 10.0)
        assertEquals(0.0, BuildingPresenceTracker.distanceMetres(33.0, 73.0, 33.0, 73.0), 1e-6)
        assertTrue(BuildingPresenceTracker.gpsOutside(400.0, 50.0, 300.0))
        assertFalse(BuildingPresenceTracker.gpsOutside(340.0, 50.0, 300.0))
        assertFalse(BuildingPresenceTracker.gpsOutside(Double.NaN, 5.0, 300.0))
    }

    @Test
    fun theFloorChangeLogRecordsPresenceAndTheConfigNamesTheCheck() {
        val map = MetricMap(listOf("G", "F1").associateWith { id ->
            MapFloor(id, listOf(MetricPolygon(listOf(MetricPoint(0.0, 0.0), MetricPoint(10.0, 0.0), MetricPoint(10.0, 10.0), MetricPoint(0.0, 10.0)))))
        })
        val topology = FloorTopologyBuilder.build("G", map.floors, mapOf("G" to 0, "F1" to 1), listOf(FloorLinkInput("s", ConnectorKind.STAIRS,
            "G", MetricPoint(5.0, 5.0), "F1", MetricPoint(5.0, 5.0), 2.0, true, true, true, 15.0, "Stairs")), useUnverifiedLinks = false).topology
        val c = requireNotNull(FloorTrackingCoordinator.createOrNull(topology, FloorDetectionConfig(), true, "G", presence = "on, 4 known networks"))
        c.onPresence(PresenceChange(PresenceState.OUT_OF_BUILDING, "no known Wi-Fi in 3 scans"), 1L)
        c.onPresence(PresenceChange(PresenceState.IN_BUILDING, "3 known Wi-Fi networks seen again"), 2L)
        val events = c.drainEvents()
        assertTrue(events.first().detail.endsWith("; presence=on, 4 known networks"))
        assertEquals(listOf(FloorTrackingEventType.PRESENCE_LOST, FloorTrackingEventType.PRESENCE_RESTORED), events.drop(1).map { it.type })
        // Without a presence description the CONFIG row reads as before.
        assertFalse(requireNotNull(FloorTrackingCoordinator.createOrNull(topology, FloorDetectionConfig(), true, "G")).drainEvents().first().detail.contains("presence"))
    }
}
