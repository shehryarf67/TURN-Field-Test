package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** C block field round 2: compass map direction, Wi-Fi floor switch near links, the floor-change hold and prompt. */
class CBlockRound2Test {
    // ----- 1. Compass map direction -----

    @Test
    fun theCompassAnchorPointsUpWhenFacingMapUpAndRightAfterAQuarterTurnClockwise() {
        val offset = Math.toRadians(37.0) // the building's map-up is 37° east of magnetic north
        assertEquals(PI / 2, MapNorth.anchor(offset, offset), 1e-12, "facing map-up gives heading up")
        assertEquals(0.0, MapNorth.anchor(offset + PI / 2, offset), 1e-12, "90° clockwise gives right (+x)")
        assertEquals(PI, normalizeRadians(MapNorth.anchor(offset - PI / 2, offset)).let { kotlin.math.abs(it) }, 1e-12, "90° anticlockwise gives left")
        // The rose: compass north on the map is 37° anticlockwise of map-up.
        assertEquals(PI / 2 + offset, MapNorth.northOnMap(offset), 1e-12)
        // Averaging across north (359° and 1°) gives north, not south.
        assertEquals(0.0, assertNotNull(MapNorth.circularMean(listOf(Math.toRadians(359.0), Math.toRadians(1.0)))), 1e-9)
        assertNull(MapNorth.circularMean(listOf(0.0, PI)))
        val stored = mapOf("venue=1" to 0.5, "v2" to -1.25)
        assertEquals(stored, MapNorth.decode(MapNorth.encode(stored)))
        assertTrue(MapNorth.accuracyLow(1) && !MapNorth.accuracyLow(3))
    }

    // ----- topology: F3/F4 40 × 10 m, stairs west (2,5) and east (38,5), lift (20,8), radius 4 m -----

    private fun rectangle(left: Double, bottom: Double, right: Double, top: Double) = MetricPolygon(listOf(
        MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))
    private val twoFloors: List<MapFloor> = listOf("F3", "F4").map { id -> MapFloor(id, listOf(rectangle(0.0, 0.0, 40.0, 10.0))) }
    private val map: MetricMap = MetricMap(twoFloors.associateBy { f -> f.id })
    private fun link(id: String, kind: ConnectorKind, x: Double, y: Double) =
        FloorLinkInput(id, kind, "F3", MetricPoint(x, y), "F4", MetricPoint(x, y), 4.0, true, true, true, 15.0, id)
    private val topology: FloorTopology = FloorTopologyBuilder.build("F3", map.floors, mapOf("F3" to 3, "F4" to 4),
        listOf(link("west", ConnectorKind.STAIRS, 2.0, 5.0), link("east", ConnectorKind.STAIRS, 38.0, 5.0),
            link("lift", ConnectorKind.LIFT, 20.0, 8.0)), false).topology

    private fun cloudAt(x: Double, y: Double, floor: String = "F3") = ParticleFilter(map, ParticleFilterConfig(particleCount = 200), 3L, topology)
        .apply { initialize(AbsoluteFix(MetricPoint(x, y), floor, AbsoluteFixSource.MANUAL), 0.3) }
    private fun noBarometer() = FloorTrackingCoordinator(topology, barometerPresent = false, startFloorId = "F3")
    private val s = 1_000_000_000L

    /** A scan whose share for [floor] against [other] is exactly [share] (same inverse fourth-power weights). */
    private fun scan(floor: String, share: Double, other: String = if (floor == "F4") "F3" else "F4"): WifiFloorEvidence {
        val best = 10.0
        val second = best * (share / (1 - share)).pow(0.25)
        val e = WifiFloorEvidence(floor, mapOf(floor to best, other to second), share, share >= 0.8, 0.7)
        assertEquals(share, e.shares().getValue(floor), 1e-9)
        return e
    }

    // ----- 2. Floor change without a barometer -----

    @Test
    fun theRouteLetsOneScanAt60PercentSwitchNearTheStairsBut55PercentDoesNot() {
        val weak = cloudAt(34.0, 5.0); val w = noBarometer()
        assertNull(w.onWifiFloorEvidence(scan("F4", 0.55), weak, 10 * s, routeTargetFloorId = "F4"), "0.55 is not enough")
        assertEquals("F3", assertNotNull(weak.summary()).floorId)

        val filter = cloudAt(34.0, 5.0); val c = noBarometer()
        // Without the route (and no cue) one scan at 0.6 does nothing.
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.6), filter, 10 * s))
        val moved = assertNotNull(c.onWifiFloorEvidence(scan("F4", 0.6), filter, 20 * s, routeTargetFloorId = "F4"))
        assertTrue(moved.accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
        for (t in 21..40) c.decide(filter, t * s)
        assertEquals("F4", c.confirmedFloorId)
        assertEquals("Route + Wi-Fi (nearest link)", assertNotNull(c.lastChangeSource).label)
    }

    @Test
    fun duringAHoldOneScanAt70PercentConfirmsTheFloor() {
        // Round 3 field bug: a hold started by a Wi-Fi lean was no hint, so confirming waited for two clear scans (~16 s).
        val filter = cloudAt(34.0, 5.0); val c = noBarometer()
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s), "the lean starts the hold but does not switch")
        assertTrue(c.holding)
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.65), filter, 13 * s), "0.65 is not enough during a hold")
        val moved = assertNotNull(c.onWifiFloorEvidence(scan("F4", 0.7), filter, 16 * s), "one scan at 0.7 during the hold")
        assertTrue(moved.accepted)
        assertEquals("F4", assertNotNull(filter.summary()).floorId)
        assertFalse(c.holding)
        // Without a hold, cue or route, one scan at 0.7 does nothing.
        val free = cloudAt(12.0, 1.0); val f = noBarometer()
        assertNull(f.onWifiFloorEvidence(scan("F4", 0.7), free, 10 * s))
        assertFalse(f.holding)
    }

    @Test
    fun delayedWifiSwitchesAutomaticallyAfterPdrResumesAndDismissesThePrompt() {
        val filter = cloudAt(37.0, 5.0)
        val c = noBarometer()
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s))
        c.onTick(14 * s, filter)
        assertNotNull(c.hold.prompt)
        c.onTick(19 * s, filter)
        assertFalse(c.holding)
        assertTrue(assertNotNull(c.onWifiFloorEvidence(scan("F4", 0.72), filter, 40 * s)).accepted)
        assertEquals("F4", c.confirmedFloorId)
        assertNull(c.hold.prompt)
        assertFalse(c.holding)
    }

    @Test
    fun sameFloorEvidenceClearsTheLandingHintAfterTheMovementHold() {
        val filter = cloudAt(37.0, 5.0)
        val c = noBarometer()
        c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s)
        c.onTick(19 * s, filter)
        c.onWifiFloorEvidence(scan("F3", 0.9), filter, 20 * s)
        c.onWifiFloorEvidence(scan("F3", 0.9), filter, 21 * s)
        assertNull(c.hold.prompt)
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.64), filter, 40 * s))
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.72), filter, 46 * s))
        assertEquals("F3", c.confirmedFloorId)
    }

    @Test
    fun theStairsCueCountsAWiderAreaButTheStrideStaysOnTheStrictRadius() {
        // 6.5 m from the east stairs: outside the 4 m link radius, inside radius + 3 m.
        val filter = cloudAt(31.5, 5.0); val c = noBarometer()
        var t = 10 * s
        repeat(6) { c.onStep(t, filter); t += 700_000_000L }
        assertFalse(c.stairsActive(filter, t), "stride shortening only inside the strict radius")
        assertEquals("stairs cue: up", c.cueText(t))
        // Farther out (8 m) nothing counts.
        val far = cloudAt(30.0, 1.0); val f = noBarometer()
        var u = 10 * s
        repeat(6) { f.onStep(u, far); u += 700_000_000L }
        assertEquals("stairs cue: none", f.cueText(u))
    }

    @Test
    fun wifiConfirmsAFloorTheCloudAlreadyReachedInsteadOfLookingForALinkFromThere() {
        // Field bug: a cue had seeded the cloud onto F4 while the display waited on F3 ("Finding your position…").
        val filter = cloudAt(36.0, 5.0, floor = "F4"); val c = noBarometer()
        assertNull(c.onWifiFloorEvidence(scan("F4", 0.95), filter, 10 * s))
        assertTrue(assertNotNull(c.onWifiFloorEvidence(scan("F4", 0.95), filter, 20 * s)).accepted)
        for (t in 21..40) c.decide(filter, t * s)
        assertEquals("F4", c.confirmedFloorId)
    }

    @Test
    fun theVoteLineShowsSharesScansAndTheHold() {
        val filter = cloudAt(35.0, 5.0); val c = noBarometer()
        c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s)
        val text = assertNotNull(c.wifiVoteText({ it }, 12 * s))
        assertTrue(text.startsWith("Wi-Fi floor vote: F4 62% · F3 38% (0 of 1 scans)"), text)
        assertTrue(text.contains("holding at the stairs 2 s"), "a 0.62 lean near the stairs starts the hold: $text")
    }

    // ----- 7. The floor-change hold -----

    @Test
    fun aCueNearTheStairsHoldsTheCloudWhileStepsContinue() {
        val filter = cloudAt(37.0, 5.0); val c = noBarometer()
        var t = 10 * s
        repeat(4) { c.onStep(t, filter); t += 700_000_000L }
        assertTrue(c.holding, "held once the stairs cue starts")
        assertTrue(c.floorChangePending(t))
        val before = c.hold.heldSteps
        repeat(8) { c.onStep(t, filter); t += 700_000_000L }
        assertTrue(c.holding)
        assertEquals(before + 8, c.hold.heldSteps, "steps still count while held")
    }

    @Test
    fun theAutomaticPromptFiresAfter3SecondsAndMotionResumesAfter8() {
        val filter = cloudAt(37.0, 5.0); val c = noBarometer()
        var t = 10 * s
        repeat(4) { c.onStep(t, filter); t += 700_000_000L }
        val start = c.hold.heldSinceNanos
        c.onTick(start + 2 * s, filter)
        assertNull(c.hold.prompt, "not before 3 s")
        c.onTick(start + 4 * s, filter)
        val prompt = assertNotNull(c.hold.prompt)
        assertEquals(listOf("F4"), prompt.targets, "only the floors the link connects")
        c.onTick(start + 9 * s, filter)
        assertFalse(c.holding, "resume walking while the floor prompt remains available")
        assertFalse(c.stairsActive(filter, start + 9 * s), "ordinary strides resume too")
        assertNotNull(c.hold.prompt)
        repeat(5) { c.onStep(start + (14L + it) * s, filter) }
        assertFalse(c.holding, "the same landing must not immediately re-arm the hold")
    }

    @Test
    fun approachingALandingAfterAFloorSwitchKeepsNormalPdr() {
        val filter = cloudAt(37.0, 5.0, floor = "F4")
        val c = noBarometer()
        c.onAbsoluteFix("F4", FloorFixSource.MANUAL, 10 * s)
        repeat(9) { i ->
            val t = 11 * s + i * 700_000_000L
            c.onStep(t, filter)
            assertFalse(c.holding)
            assertFalse(c.stairsActive(filter, t))
        }
    }

    @Test
    fun aConfirmedRoomCanClearAnAutomaticHoldWithRecentSameFloorWifi() {
        val filter = cloudAt(37.0, 5.0)
        val c = noBarometer()
        c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s)
        c.onWifiFloorEvidence(scan("F3", 0.79), filter, 15 * s)
        c.decide(filter, 15 * s)
        assertTrue(c.holding)
        assertTrue(c.roomArrivalCanEndHold("F3", 15 * s))
        assertFalse(c.roomArrivalCanEndHold("F4", 15 * s))
        assertFalse(c.roomArrivalCanEndHold("F3", 31 * s))
        c.stayOnCurrentFloor()
        assertFalse(c.holding)
        assertNull(c.hold.prompt)
    }

    @Test
    fun automaticHoldRequiresTheMappedLanding() {
        val filter = cloudAt(32.0, 5.0)
        val c = noBarometer()
        assertNotNull(c.nearLink(filter), "still close enough for hints or manual controls")
        c.onWifiFloorEvidence(scan("F4", 0.62), filter, 10 * s)
        repeat(6) { c.onStep(11 * s + it * 700_000_000L, filter) }
        assertFalse(c.holding)
    }

    @Test
    fun noHoldFartherFromALinkThanItsRadiusPlusFiveMetres() {
        val filter = cloudAt(12.0, 1.0); val c = noBarometer()
        c.onWifiFloorEvidence(scan("F4", 0.9), filter, 10 * s)
        assertFalse(c.holding)
        assertNull(c.nearLink(filter))
        assertNotNull(c.nearLink(cloudAt(30.0, 5.0)), "8 m from the east stairs is within 4 + 5 m")
        // A working barometer never holds.
        val baro = FloorTrackingCoordinator(topology, barometerPresent = true, startFloorId = "F3")
        var t = 0L
        while (t <= 10 * s) { baro.onPressure(t, 1000.0, null); t += 200_000_000L }
        val near = cloudAt(37.0, 5.0)
        repeat(6) { baro.onStep(10 * s + it * 700_000_000L, near) }
        assertFalse(baro.holding)
    }

    @Test
    fun aStairsChipTapStartsTheHoldAndOrdersThePrompt() {
        val filter = cloudAt(30.0, 5.0); val c = noBarometer()
        assertTrue(c.startManualHold(10 * s, filter, ConnectorKind.STAIRS, up = false))
        assertTrue(c.holding)
        val prompt = assertNotNull(c.hold.prompt, "manual stair choice shows the prompt immediately")
        assertEquals(false, prompt.preferUp)
        assertEquals(ConnectorKind.STAIRS, prompt.kind)
        // No lift within 15 m of a cloud at the west end.
        assertFalse(noBarometer().startManualHold(10 * s, cloudAt(1.0, 1.0), ConnectorKind.LIFT, up = true))
    }

    // ----- FloorChangeHold rules (item 6) -----

    private val link = NearLink("F3", ConnectorKind.STAIRS, MetricPoint(38.0, 5.0), listOf("F2", "F4"))

    @Test
    fun thePromptShowsOncePerVisitAndSameFloorSuppressesItUntilTheUserComesBack() {
        val h = FloorChangeHold()
        assertTrue(h.start(0, link))
        h.onTick(7 * s, link, cueActive = true)
        assertNotNull(h.prompt)
        h.answerSameFloor()
        assertNull(h.prompt); assertFalse(h.held)
        // Still in the area with the cue going: no new hold or prompt this visit.
        assertFalse(h.start(20 * s, link))
        h.onTick(40 * s, link, cueActive = true)
        assertNull(h.prompt)
        // Leave the area (no prompt on the way out after Same floor), come back: a new visit.
        h.onTick(50 * s, null, cueActive = false)
        assertNull(h.prompt)
        assertTrue(h.start(60 * s, link))
        h.onTick(73 * s, link, cueActive = true)
        assertNotNull(h.prompt)
    }

    @Test
    fun leavingTheStairsAfterACueAsksOnceAndAFloorSwitchClosesThePrompt() {
        val h = FloorChangeHold()
        h.onTick(0, link, cueActive = true) // in the area with a cue, not held
        h.onTick(5 * s, null, cueActive = false) // leaves the area
        assertNotNull(h.prompt)
        h.onFloorSwitched(6 * s)
        assertNull(h.prompt, "Wi-Fi switched first: the prompt goes away")
        // Never within 15 s of a switch.
        h.onTick(10 * s, link, cueActive = true)
        h.onTick(12 * s, null, cueActive = false)
        assertNull(h.prompt)
    }

    @Test
    fun wifiBackOnTheCurrentFloorTwiceEndsTheHold() {
        val h = FloorChangeHold()
        h.start(0, link)
        assertFalse(h.onWifi(0.85, cueActive = false))
        assertTrue(h.onWifi(0.9, cueActive = false))
        assertFalse(h.held)
        h.onTick(5 * s, null, cueActive = false)
        assertTrue(h.start(10 * s, NearLink("F3", ConnectorKind.STAIRS, MetricPoint(2.0, 5.0), listOf("F4"))))
        h.onWifi(0.9, cueActive = true); assertFalse(h.onWifi(0.9, cueActive = true), "not while a cue is active")
    }

    @Test
    fun aViewedFloorNeverChangesTrackingAndTheViewFollowsTheTrackedFloorAfterASwitch() {
        // Viewing F4 while tracking F3: the display keeps F4, tracking is untouched.
        val c = noBarometer(); val filter = cloudAt(10.0, 5.0)
        assertNull(com.turn.fieldtest.ui.liveFloorToShow("F4", "F3", viewingFloorId = "F4"))
        c.decide(filter, 1 * s)
        assertEquals("F3", c.confirmedFloorId, "viewing does not touch tracking")
        // Without viewing, the display follows the tracked floor after a switch.
        assertEquals("F4", com.turn.fieldtest.ui.liveFloorToShow("F3", "F4", viewingFloorId = null))
        assertNull(com.turn.fieldtest.ui.liveFloorToShow("F4", "F4", viewingFloorId = null))
        // A tap on the viewed floor re-seeds there and makes it the tracked floor ("Manual floor + position").
        val reseeded = ParticleFilter(map, ParticleFilterConfig(particleCount = 200), 4L, topology)
        reseeded.initialize(AbsoluteFix(MetricPoint(15.0, 5.0), "F4", AbsoluteFixSource.MANUAL), 1.0)
        c.onAbsoluteFix("F4", FloorFixSource.MANUAL, 2 * s, FloorChangeSource.MANUAL_FLOOR_POSITION)
        c.decide(reseeded, 3 * s)
        assertEquals("F4", c.confirmedFloorId)
        assertEquals("F4", assertNotNull(reseeded.summary()).floorId)
    }

    @Test
    fun promptButtonsListOnlyConnectedFloorsInTheCueDirection() {
        val levels = mapOf("F2" to 2, "F3" to 3, "F4" to 4)
        val both = com.turn.fieldtest.ui.floorPromptOptions(listOf("F2", "F4"), 3, levels, { "C-$it" }, preferUp = null)
        assertEquals(listOf("Up to C-F4", "Down to C-F2"), both.options.map { it.label })
        val down = com.turn.fieldtest.ui.floorPromptOptions(listOf("F2", "F4"), 3, levels, { "C-$it" }, preferUp = false)
        assertEquals(listOf("Down to C-F2", "Up to C-F4"), down.options.map { it.label })
        val upOnly = com.turn.fieldtest.ui.floorPromptOptions(listOf("F4"), 3, levels, { "C-$it" }, preferUp = false)
        assertEquals(listOf("Up to C-F4"), upOnly.options.map { it.label })
    }
}
