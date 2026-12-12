package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Building presence as a firm decision (C block round 3, item 5), and the GPS distance check. */
class BuildingPresenceTest {
    private val known = setOf("aa:01", "aa:02", "aa:03", "aa:04", "aa:05")
    /** At home: the home router and a neighbour's, strong, none of the building's. */
    private val home = listOf("ff:01" to -45, "ff:02" to -60, "ff:03" to -75)
    /** In C block: four known networks strong, one unknown hotspot. */
    private val building = listOf("AA:01" to -55, "aa:02" to -62, "aa:03" to -70, "aa:04" to -78, "ff:09" to -40)
    private val good = 12.0

    @Test
    fun aScanLooksLikeTheBuildingOnlyWithThreeKnownStrongNetworksAShareAndAGoodMatch() {
        val p = BuildingPresenceTracker(known)
        assertTrue(p.judge(building, good).present)
        assertEquals(4, p.judge(building, good).knownStrong)
        assertFalse(p.judge(home, null).present, "home")
        assertFalse(p.judge(building, 40.0).present, "known networks but a poor match")
        assertFalse(p.judge(building, null).present, "no match at all")
        // Only two known networks strong: the rest are faint (below -80 dBm), as next door or outside.
        assertFalse(p.judge(listOf("aa:01" to -70, "aa:02" to -75, "aa:03" to -88, "aa:04" to -90), good).present)
        // Three known among many strong unknown ones (a busy street): under 30 % known.
        val street = listOf("aa:01" to -70, "aa:02" to -72, "aa:03" to -74) + (1..8).map { "ff:$it" to -50 }
        assertFalse(p.judge(street, good).present)
    }

    @Test
    fun trackingStartsOnlyAfterTwoFreshScansConfirmTheBuilding() {
        val p = BuildingPresenceTracker(known)
        assertTrue(p.active)
        assertEquals(PresenceState.CHECKING, p.state, "a real session starts by checking")
        assertNull(p.onScan(building, good))
        val inside = assertNotNull(p.onScan(building, good))
        assertEquals(PresenceState.IN_BUILDING, inside.state)
        assertTrue(inside.reason.startsWith("building Wi-Fi on 2 scans"), inside.reason)
    }

    @Test
    fun atHomeTrackingDoesNotStartAndThereIsNoOverrideOnlyRetry() {
        val p = BuildingPresenceTracker(known)
        assertNull(p.onScan(home, null))
        val out = assertNotNull(p.onScan(home, null))
        assertEquals(PresenceState.OUT_OF_BUILDING, out.state)
        assertNull(p.onScan(building, good), "one good scan is not enough to come back")
        assertNull(p.onScan(home, null), "and the run starts again")
        assertEquals(PresenceState.CHECKING, assertNotNull(p.retry()).state, "Retry checks again from scratch")
        assertNull(p.onScan(home, null))
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onScan(home, null)?.state)
    }

    @Test
    fun duringNavigationThreeLostScansPauseAndTwoGoodOnesResume() {
        val p = BuildingPresenceTracker(known)
        p.onScan(building, good); p.onScan(building, good)
        assertNull(p.onScan(home, null)); assertNull(p.onScan(home, null))
        assertNull(p.onScan(building, good), "a good scan resets the count")
        assertNull(p.onScan(home, null)); assertNull(p.onScan(home, null))
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onScan(home, null)?.state)
        assertNull(p.onScan(building, good))
        assertEquals(PresenceState.IN_BUILDING, p.onScan(building, good)?.state, "resumes by itself")
        assertNull(p.retry(), "nothing to retry while inside")
    }

    @Test
    fun anEmptyScanIsAFailedScanNotAnotherPlace() {
        val p = BuildingPresenceTracker(known)
        repeat(5) { assertNull(p.onScan(emptyList(), null)) }
        assertEquals(PresenceState.CHECKING, p.state)
    }

    @Test
    fun withoutAWifiRecordingOrInDemoTheCheckCannotRun() {
        listOf(BuildingPresenceTracker(emptySet()), BuildingPresenceTracker(setOf("aa:01", "aa:02")), BuildingPresenceTracker(known, enabled = false)).forEach { p ->
            assertFalse(p.active)
            repeat(5) { assertNull(p.onScan(home, null)) }
            assertNull(p.onLocation(5_000.0, 30.0, 300.0), "GPS alone never switches an inactive check")
            assertEquals(PresenceState.IN_BUILDING, p.state, "the caller blocks a real session with no recording")
        }
    }

    @Test
    fun theLeaveThresholdIsConfigurable() {
        val p = BuildingPresenceTracker(known, PresenceConfig(emptyScansToLeave = 1))
        p.onScan(building, good); p.onScan(building, good)
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onScan(home, null)?.state)
    }

    @Test
    fun gpsFarAwaySwitchesOutAndOnlyKnownWifiBringsItBack() {
        val p = BuildingPresenceTracker(known)
        p.onScan(building, good); p.onScan(building, good)
        assertNull(p.onLocation(250.0, 40.0, 300.0), "inside the radius")
        assertNull(p.onLocation(320.0, 40.0, 300.0), "within the radius plus the fix's accuracy")
        assertEquals(PresenceState.OUT_OF_BUILDING, p.onLocation(5_000.0, 30.0, 300.0)?.state)
        assertNull(p.onScan(building, good))
        assertEquals(PresenceState.IN_BUILDING, p.onScan(building, good)?.state)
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

    @Test fun spacesAroundAnAddressDoNotHideAKnownNetwork() {
        val p = BuildingPresenceTracker(setOf(" aa:01 ", "AA:02", "aa:03"))
        assertEquals(3, p.judge(listOf(" aa:01" to -50, "aa:02 " to -50, "aa:03" to -50), good).knownStrong)
    }
}
