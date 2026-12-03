package com.turn.fieldtest.core

import com.turn.fieldtest.core.replay.SyntheticPressure
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** C block field fixes: mirrored floors, barometer floor change via the nearest link, Wi-Fi floor identity from few spots. */
class CBlockFieldFixesTest {
    // ----- 1. Mirror left/right -----

    private fun walk(mirrored: Boolean, sensorTurnRadians: Double): MetricPoint {
        val anchor = PI / 2 // declared "Up" on the drawing
        // The phone turns left (counter-clockwise seen from above): Android azimuth falls by the turn.
        val sensor = MapHeading.fromRelativeAzimuth(anchor, 0.0, -sensorTurnRadians)
        val heading = MirroredFrame.mapHeading(anchor, sensor, mirrored)
        val pdr = PdrTracker(MetricPoint(10.0, 5.0), heading, StepProcessor(setOf(StepSource.STEP_DETECTOR)), StrideModel(1.0))
        return pdr.processStep(StepSignal(1_000_000_000, StepSource.STEP_DETECTOR), heading).stateAfter.position
    }

    @Test
    fun aLeftTurnMovesLeftOnAMirroredFloor() {
        // Unmirrored frame: a left turn while facing Up moves the dot to -x (the screen's left).
        assertEquals(9.0, walk(mirrored = false, sensorTurnRadians = PI / 2).x, 1e-9)
        // Mirrored drawing (left and right swapped against the building): the same real left turn must move the dot
        // to +x, which is the user's real left on that drawing.
        val left = walk(mirrored = true, sensorTurnRadians = PI / 2)
        assertEquals(11.0, left.x, 1e-9)
        assertEquals(5.0, left.y, 1e-9)
        // Forward and back are unchanged.
        assertEquals(6.0, walk(mirrored = true, sensorTurnRadians = 0.0).y, 1e-9)
        assertEquals(4.0, walk(mirrored = true, sensorTurnRadians = PI).y, 1e-9)
        // The declared direction itself is never reflected.
        assertEquals(PI / 2, MirroredFrame.mapHeading(PI / 2, PI / 2, mirrored = true), 1e-12)
    }

    @Test
    fun mirrorIsOffByDefaultEvenForCBlockFloorsAndOnlyAnExplicitChoiceTurnsItOn() {
        // Round 2: reflecting about a sideways start direction swapped up and down, so the default is off everywhere.
        assertFalse(MirroredFrame.defaultFor("C-F3", null))
        assertFalse(MirroredFrame.defaultFor("Renamed", "fast-isb-C-F4"))
        assertFalse(MirroredFrame.defaultFor("c-gf", null))
        assertFalse(MirroredFrame.isMirrored("f3", "C-F3", "fast-isb-C-F3", emptyMap()), "already-installed C floors: off")
        assertTrue(MirroredFrame.isMirrored("f3", "C-F3", null, mapOf("f3" to true)), "the switch still turns it on")
        assertFalse(MirroredFrame.defaultFor("A-F1", "fast-isb-A-F1"))
        assertFalse(MirroredFrame.defaultFor("Ground floor", null))
        assertFalse(MirroredFrame.isMirrored("f3", "C-F3", null, mapOf("f3" to false)))
        assertTrue(MirroredFrame.isMirrored("a1", "A-F1", null, mapOf("a1" to true)))
        val overrides = mapOf("floor=1" to true, "f2" to false)
        assertEquals(overrides, MirroredFrame.decode(MirroredFrame.encode(overrides)))
        assertEquals(emptyMap(), MirroredFrame.decode(setOf("garbage", "=true", "x=maybe")))
    }

    // ----- 2. Barometer floor change through the nearest link -----

    private fun rectangle(left: Double, bottom: Double, right: Double, top: Double) = MetricPolygon(listOf(
        MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))

    private val twoFloors: List<MapFloor> = listOf("F3", "F4").map { id -> MapFloor(id, listOf(rectangle(0.0, 0.0, 40.0, 10.0))) }
    private val map: MetricMap = MetricMap(twoFloors.associateBy { f -> f.id })
    private fun link(id: String, kind: ConnectorKind, x: Double, y: Double) =
        FloorLinkInput(id, kind, "F3", MetricPoint(x, y), "F4", MetricPoint(x, y), 4.0, true, true, true, 15.0, id)
    private val topology: FloorTopology = FloorTopologyBuilder.build("F3", map.floors, mapOf("F3" to 3, "F4" to 4),
        listOf(link("west", ConnectorKind.STAIRS, 2.0, 5.0), link("east", ConnectorKind.STAIRS, 38.0, 5.0),
            link("lift", ConnectorKind.LIFT, 20.0, 8.0)), false).topology

    private fun cloudAt(x: Double, y: Double) = ParticleFilter(map, ParticleFilterConfig(particleCount = 200), 3L, topology)
        .apply { initialize(AbsoluteFix(MetricPoint(x, y), "F3", AbsoluteFixSource.MANUAL), 0.3) }

    private fun up(kind: VerticalKindHint) = VerticalEvidence(VerticalDirection.UP, setOf(1), kind, 0.85, 0.1, 0.5)

    @Test
    fun noParticleInALinkMovesTheCloudThroughTheNearestLinkOfTheRightKind() {
        val stairs = cloudAt(10.0, 5.0)
        assertFalse(stairs.applyVerticalEvidence(up(VerticalKindHint.STAIRS)).accepted, "no particle is in a link")
        val moved = stairs.moveThroughNearestLink(up(VerticalKindHint.STAIRS), "F3", MetricPoint(10.0, 5.0))
        assertTrue(moved.accepted)
        assertEquals(1.0, stairs.floorVotes()["F4"] ?: 0.0, 1e-9)
        val p = assertNotNull(stairs.summary()).position
        assertTrue(p.distanceTo(MetricPoint(2.0, 5.0)) <= 4.0, "landed at the west stairs: $p")

        val lift = cloudAt(10.0, 5.0)
        assertTrue(lift.moveThroughNearestLink(up(VerticalKindHint.LIFT), "F3", MetricPoint(10.0, 5.0)).accepted)
        assertTrue(assertNotNull(lift.summary()).position.distanceTo(MetricPoint(20.0, 8.0)) <= 4.0, "landed at the lift")

        // No link goes down from F3 here: nothing moves.
        val down = cloudAt(10.0, 5.0)
        assertFalse(down.moveThroughNearestLink(VerticalEvidence(VerticalDirection.DOWN, setOf(1), VerticalKindHint.STAIRS, 0.85, 0.1, 0.5),
            "F3", MetricPoint(10.0, 5.0)).accepted)
        assertEquals(1.0, down.floorVotes()["F3"] ?: 0.0, 1e-9)
    }

    @Test
    fun aConfidentBarometerClimbAwayFromTheLinksChangesFloorViaTheNearestLink() {
        val filter = cloudAt(30.0, 5.0)
        val coordinator = FloorTrackingCoordinator(topology, barometerPresent = true, startFloorId = "F3",
            config = FloorDetectionConfig(vertical = VerticalMotionConfig(floorHeightMetres = 3.81)))
        val trace = SyntheticPressure(5L, sampleHz = 10.0, noiseHpa = 0.04).stand(10.0).climb(3.81, 30.0, stepHz = 1.2).walk(20.0).build()
        var nextStep = 0
        for (sample in trace.samples) {
            while (nextStep < trace.stepNanos.size && trace.stepNanos[nextStep] <= sample.timestampNanos)
                coordinator.onStep(trace.stepNanos[nextStep++], filter)
            coordinator.onPressure(sample.timestampNanos, sample.hpa, filter)
        }
        val events = coordinator.drainEvents()
        assertTrue(events.any { it.type == FloorTrackingEventType.APPLIED && "nearest link" in it.detail }, events.joinToString("\n"))
        assertTrue(events.none { it.type == FloorTrackingEventType.REJECTED }, events.joinToString("\n"))
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
        // East stairs (38, 5) are nearer than the west ones from x = 30.
        assertTrue(assertNotNull(filter.summary()).position.distanceTo(MetricPoint(38.0, 5.0)) <= 4.0)
        val end = trace.samples.last().timestampNanos
        for (second in 1..30) coordinator.decide(filter, end + second * 1_000_000_000L)
        assertEquals("F4", coordinator.confirmedFloorId)
        assertEquals(FloorChangeSource.BAROMETER_NEAREST_LINK, coordinator.lastChangeSource)
        assertEquals("Barometer (nearest link)", FloorChangeSource.BAROMETER_NEAREST_LINK.label)
    }

    // ----- 7. No barometer: Wi-Fi switches floors -----

    private val s = 1_000_000_000L
    private fun vote(floor: String) = WifiFloorEvidence(floor, mapOf(floor to 5.0), 0.95, true, 0.8)
    private fun noBarometer() = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F3")

    @Test
    fun twoAgreeingScansSwitchTheFloorThroughTheNearestLink() {
        val filter = cloudAt(30.0, 5.0); val c = noBarometer()
        assertNull(c.onWifiFloorEvidence(vote("F4"), filter, 10 * s), "one scan is not enough")
        val moved = assertNotNull(c.onWifiFloorEvidence(vote("F4"), filter, 20 * s))
        assertTrue(moved.accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
        assertTrue(assertNotNull(filter.summary()).position.distanceTo(MetricPoint(38.0, 5.0)) <= 4.0, "through the east stairs")
        for (t in 21..40) c.decide(filter, t * s)
        assertEquals("F4", c.confirmedFloorId)
        assertEquals(FloorChangeSource.WIFI_NEAREST_LINK, c.lastChangeSource)
        assertEquals("Wi-Fi (nearest link)", FloorChangeSource.WIFI_NEAREST_LINK.label)
        // Straight back needs two scans again and at least 15 s.
        assertNull(c.onWifiFloorEvidence(vote("F3"), filter, 41 * s))
    }

    @Test
    fun alternatingScansNeverSwitch() {
        val filter = cloudAt(30.0, 5.0); val c = noBarometer()
        listOf("F4", "F3", "F4", "F3", "F4", null).forEachIndexed { i, f ->
            assertNull(c.onWifiFloorEvidence(f?.let(::vote), filter, (10L + 10 * i) * s), "scan $i")
        }
        assertEquals("F3", assertNotNull(filter.summary()).floorId)
        // With the Wi-Fi floor source off nothing switches either.
        val off = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F3", sources = FloorSources(wifi = false))
        val other = cloudAt(30.0, 5.0)
        repeat(3) { assertNull(off.onWifiFloorEvidence(vote("F4"), other, (10L + 10 * it) * s)) }
    }

    private fun stairsCue(c: FloorTrackingCoordinator, filter: ParticleFilter): Long {
        var t = 10 * s
        repeat(12) { c.onStep(t, filter); t += 700_000_000L }
        assertTrue(c.drainEvents().any { it.type == FloorTrackingEventType.DWELL_CUE }, "a stairs dwell cue")
        return t
    }

    @Test
    fun aStairsCuePlusOneAgreeingScanSwitchesButTheCueAloneDoesNot() {
        val alone = cloudAt(38.0, 5.0); val a = noBarometer()
        val end = stairsCue(a, alone)
        for (t in 0..30) a.decide(alone, end + t * s)
        assertEquals("F3", a.confirmedFloorId, "a cue alone never switches")

        val filter = cloudAt(38.0, 5.0); val c = noBarometer()
        val after = stairsCue(c, filter)
        val moved = assertNotNull(c.onWifiFloorEvidence(vote("F4"), filter, after + 2 * s))
        assertTrue(moved.accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
        for (t in 3..30) c.decide(filter, after + t * s)
        assertEquals("F4", c.confirmedFloorId)
        assertEquals(FloorChangeSource.WIFI_CUE_NEAREST_LINK, c.lastChangeSource)
    }

    // ----- 3. Wi-Fi floor identity with few spots -----

    @Test
    fun fiveSimilarSpotsOnF3AndFiveDistinctOnF4GiveAClearF4VoteFromAnF4Scan() {
        val aps = listOf("a", "b", "c", "d", "e", "f")
        // F3: five spots that all look the same (one open area, strong a-c, weak d-f).
        val f3 = (0 until 5).map { i ->
            WifiFingerprint("F3-$i", "F3", MetricPoint(5.0 + 8.0 * i, 5.0),
                mapOf("a" to -50.0 - i * 0.5, "b" to -55.0, "c" to -60.0 + i * 0.5, "d" to -80.0, "e" to -82.0, "f" to -85.0))
        }
        // F4: five distinct spots along the corridor (strong d-f, each a different mix).
        val f4 = (0 until 5).map { i ->
            WifiFingerprint("F4-$i", "F4", MetricPoint(5.0 + 8.0 * i, 5.0),
                aps.mapIndexed { j, ap -> ap to (if (j < 3) -82.0 else -52.0 - 6.0 * ((i + j) % 5)) }.toMap())
        }
        // An F4 scan between two distant F4 spots that resemble each other: the position is unclear, the floor is not.
        val scan = mapOf("a" to -83.0, "b" to -81.0, "c" to -82.0, "d" to -55.0, "e" to -61.0, "f" to -64.0)
        val match = WeightedKnnWifiMatcher(WifiMatcherConfig(k = 4, minimumSharedBssids = 3)).match(scan, f3 + f4)
        val evidence = assertNotNull(match.floorEvidence)
        assertEquals("F4", evidence.floorId)
        assertTrue(evidence.clear, "$evidence")
        val floorOnly = assertNotNull(match.copy(spatiallyAmbiguous = true).floorOnly())
        assertEquals("F4", floorOnly.estimatedFloorId)
        assertFalse(floorOnly.spatiallyAmbiguous)
        assertTrue(floorOnly.neighbours.all { it.floorId == "F4" })

        // An F3 scan against five look-alike F3 spots is still clearly F3.
        val f3Scan = mapOf("a" to -51.0, "b" to -56.0, "c" to -59.0, "d" to -81.0, "e" to -83.0, "f" to -84.0)
        assertEquals("F3", assertNotNull(WeightedKnnWifiMatcher(WifiMatcherConfig(minimumSharedBssids = 3)).match(f3Scan, f3 + f4).floorEvidence).floorId)
    }

    @Test
    fun aScanBetweenFloorsGivesNoClearFloor() {
        val f3 = listOf(WifiFingerprint("F3-0", "F3", MetricPoint(1.0, 1.0), mapOf("a" to -60.0, "b" to -60.0, "c" to -60.0)))
        val f4 = listOf(WifiFingerprint("F4-0", "F4", MetricPoint(1.0, 1.0), mapOf("a" to -62.0, "b" to -61.0, "c" to -60.0)))
        val match = WeightedKnnWifiMatcher(WifiMatcherConfig(minimumSharedBssids = 3)).match(mapOf("a" to -61.0, "b" to -60.5, "c" to -60.0), f3 + f4)
        assertFalse(assertNotNull(match.floorEvidence).clear)
        assertNull(match.copy(spatiallyAmbiguous = true).floorOnly())
    }
}
