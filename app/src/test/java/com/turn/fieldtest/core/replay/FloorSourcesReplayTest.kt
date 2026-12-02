package com.turn.fieldtest.core.replay

import com.turn.fieldtest.core.AbsoluteFix
import com.turn.fieldtest.core.AbsoluteFixSource
import com.turn.fieldtest.core.ConnectorKind
import com.turn.fieldtest.core.FloorChangeSource
import com.turn.fieldtest.core.FloorDetectionConfig
import com.turn.fieldtest.core.FloorFixSource
import com.turn.fieldtest.core.FloorLinkInput
import com.turn.fieldtest.core.FloorSources
import com.turn.fieldtest.core.FloorTopologyBuilder
import com.turn.fieldtest.core.FloorTrackingCoordinator
import com.turn.fieldtest.core.FloorTrackingEventType
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricMap
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.ParticleFilter
import com.turn.fieldtest.core.ParticleFilterConfig
import com.turn.fieldtest.core.WifiCorrectionKind
import com.turn.fieldtest.core.WifiMatchResult
import com.turn.fieldtest.core.WifiNeighbour
import com.turn.fieldtest.core.WifiScanFreshness
import com.turn.fieldtest.platform.sensors.TraceRow
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each floor-detection source switch gates its own evidence (section 2 of the C block plan): replays with only that
 * source on. Same building as [MultiFloorReplayTest]: F1 (0,0)-(50,10), F2 (100,0)-(140,10), F3 (50,50)-(90,60); stairs
 * F1 (37,5) <-> F2 (135,5), lift F1 (4,5) <-> F3 (56,55).
 */
class FloorSourcesReplayTest {
    private fun rectangle(left: Double, bottom: Double, right: Double, top: Double) = MetricPolygon(listOf(
        MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))

    private val map = MetricMap(listOf(MapFloor("F1", listOf(rectangle(0.0, 0.0, 50.0, 10.0))),
        MapFloor("F2", listOf(rectangle(100.0, 0.0, 140.0, 10.0))), MapFloor("F3", listOf(rectangle(50.0, 50.0, 90.0, 60.0)))).associateBy { it.id })
    private fun link(id: String, kind: ConnectorKind, from: String, a: MetricPoint, to: String, b: MetricPoint, travel: Double) =
        FloorLinkInput(id, kind, from, a, to, b, 2.0, true, true, true, travel, id)
    private val topology = FloorTopologyBuilder.build("F1", map.floors, mapOf("F1" to 0, "F2" to 1, "F3" to 2), listOf(
        link("stairs-12", ConnectorKind.STAIRS, "F1", MetricPoint(37.0, 5.0), "F2", MetricPoint(135.0, 5.0), 15.0),
        link("lift-13", ConnectorKind.LIFT, "F1", MetricPoint(4.0, 5.0), "F3", MetricPoint(56.0, 55.0), 10.0),
    ), useUnverifiedLinks = false).topology
    private val seeds = listOf(11L, 23L)
    private val east = 0.0
    private val west = PI

    private fun only(barometer: Boolean = false, wifi: Boolean = false, cues: Boolean = false, lift: Boolean = false) =
        FloorSources(barometer, wifi, cues, lift)

    private fun matcher(scan: TraceRow.WifiScan): WifiMatchResult? {
        val ap = scan.accessPoints.maxByOrNull { it.rssiDbm } ?: return null
        val (floor, position) = when (ap.bssid) { F2_AP -> "F2" to MetricPoint(120.0, 5.0); F1_AP -> "F1" to MetricPoint(15.0, 5.0); else -> return null }
        return WifiMatchResult(position, floor, listOf(WifiNeighbour("rp-${ap.bssid}", floor, position, 1.0, 1.0, 0.0, 1)),
            0.96, 2.0, floorAgreement = 1.0, weightedMatchDistance = 1.0, freshness = WifiScanFreshness.FRESH, unlikeDatabase = false)
    }

    private fun stairsWalk(seed: Long, barometer: Boolean, scans: Boolean) = SyntheticWalk(seed, barometer = barometer).arrived("F1")
        .walk(19.8, east).stairs(1, "F2", headingA = east).also { b ->
            repeat(6) { if (scans) b.walk(3.0, west).wifi(F2_AP to -42) else b.walk(3.0, west) }
        }.walk(4.0, west).build()

    @Test
    fun barometerOnlyChangesFloorAndSaysSo() {
        seeds.forEach { seed ->
            val walk = stairsWalk(seed, barometer = true, scans = true)
            val run = FloorReplayHarness(map, topology, sources = only(barometer = true))
                .replay(walk.trace, ReplayStart("F1", MetricPoint(12.0, 5.0)), seed, walk::headingAt, ::matcher)
            assertEquals(listOf("F1", "F2"), run.confirmed.map { it.floorId }, "seed $seed: ${run.describe()}")
            assertTrue(run.events.single { it.type == FloorTrackingEventType.CONFIRMED }.detail.contains("source=Barometer"), run.describe())
            assertTrue(run.events.first { it.type == FloorTrackingEventType.CONFIG }.detail
                .endsWith("; sources=barometer=on, wifi=off, cues=off, lift=off"))
            assertEquals(0, run.events.count { it.type == FloorTrackingEventType.WIFI_CROSS_FLOOR_RELOCALIZATION }, "seed $seed")
        }
    }

    @Test
    fun barometerOffIgnoresPressureEvenOnAPhoneThatHasOne() {
        seeds.forEach { seed ->
            val walk = stairsWalk(seed, barometer = true, scans = false)
            val run = FloorReplayHarness(map, topology, sources = only(wifi = true))
                .replay(walk.trace, ReplayStart("F1", MetricPoint(12.0, 5.0)), seed, walk::headingAt, ::matcher)
            assertEquals(0, run.events.count { it.type == FloorTrackingEventType.VERTICAL_EVENT }, "seed $seed")
            assertEquals(listOf("F1"), run.confirmed.map { it.floorId }.distinct(), "seed $seed: no source saw the stairs")
        }
    }

    @Test
    fun wifiOnlyMovesTheFloorAfterRepeatedStrongScans() {
        seeds.forEach { seed ->
            val walk = stairsWalk(seed, barometer = true, scans = true)
            val run = FloorReplayHarness(map, topology, sources = only(wifi = true))
                .replay(walk.trace, ReplayStart("F1", MetricPoint(12.0, 5.0)), seed, walk::headingAt, ::matcher)
            assertEquals("F2", run.decisions.last().second.floorId, "seed $seed: ${run.describe()}")
            assertEquals(0, run.events.count { it.type == FloorTrackingEventType.VERTICAL_EVENT || it.type == FloorTrackingEventType.DWELL_CUE }, "seed $seed")
        }
    }

    @Test
    fun wifiOffNeverChangesFloorNorMarksItUncertain() {
        seeds.forEach { seed ->
            val builder = SyntheticWalk(seed, barometer = false).arrived("F1").walk(4.0, east)
            repeat(5) { i -> builder.wifi(F2_AP to -42).walk(6.0, if (i % 2 == 0) east else west) }
            val walk = builder.walk(10.0, west).build()
            val run = FloorReplayHarness(map, topology, sources = only(cues = true))
                .replay(walk.trace, ReplayStart("F1", MetricPoint(15.0, 5.0)), seed, walk::headingAt, ::matcher)
            assertEquals(listOf("F1"), run.confirmed.map { it.floorId }.distinct(), "seed $seed")
            assertTrue(run.wifiResults.none { it == WifiCorrectionKind.GLOBAL_RELOCALIZATION }, "seed $seed: ${run.wifiResults}")
            assertEquals(0, run.events.count { it.type == FloorTrackingEventType.WIFI_CROSS_FLOOR_VETOED || it.type == FloorTrackingEventType.UNCERTAIN }, "seed $seed")
            assertTrue(run.filter.particles.all { it.floorId == "F1" }, "seed $seed")
        }
    }

    @Test
    fun stepCuesOnlyFireWhenSwitchedOn() {
        seeds.forEach { seed ->
            val walk = stairsWalk(seed, barometer = false, scans = false)
            val start = ReplayStart("F1", MetricPoint(12.0, 5.0))
            val withCues = FloorReplayHarness(map, topology, sources = only(cues = true)).replay(walk.trace, start, seed, walk::headingAt)
            val without = FloorReplayHarness(map, topology, sources = only(wifi = true)).replay(walk.trace, start, seed, walk::headingAt)
            assertTrue(withCues.events.any { it.type == FloorTrackingEventType.DWELL_CUE }, "seed $seed: ${withCues.describe()}")
            assertEquals(0, without.events.count { it.type == FloorTrackingEventType.DWELL_CUE }, "seed $seed")
        }
    }

    @Test
    fun allOffKeepsTheFloorUntilYouRelocalise() {
        seeds.forEach { seed ->
            val walk = stairsWalk(seed, barometer = true, scans = true)
            val run = FloorReplayHarness(map, topology, sources = only())
                .replay(walk.trace, ReplayStart("F1", MetricPoint(12.0, 5.0)), seed, walk::headingAt, ::matcher)
            assertEquals(listOf("F1"), run.confirmed.map { it.floorId }.distinct(), "seed $seed: ${run.describe()}")
        }
        assertTrue(only().noneOn)
    }

    /** Lift motion only, fed straight to the coordinator: a ride from the F1 lift seeds F3 through the lift link. */
    @Test
    fun liftMotionGatesItsCue() {
        fun ride(sources: FloorSources, pressure: Boolean): Pair<FloorTrackingCoordinator, ParticleFilter> {
            val filter = ParticleFilter(map, ParticleFilterConfig(particleCount = 300), 3L, topology)
            filter.initialize(AbsoluteFix(MetricPoint(4.0, 5.0), "F1", AbsoluteFixSource.MANUAL), 0.3)
            val c = requireNotNull(FloorTrackingCoordinator.createOrNull(topology, FloorDetectionConfig(), pressure, "F1", sources = sources))
            c.onAbsoluteFix("F1", FloorFixSource.MANUAL, 0L)
            val hz = 16.0
            (0 until (16 * hz).toInt()).forEach { i ->
                val t = i / hz; val ts = (t * 1e9).toLong()
                if (pressure && i % 4 == 0) c.onPressure(ts, 1000.0, filter) // flat: a healthy barometer that saw nothing
                val a = when { t < 3.0 -> 0.0; t < 4.0 -> 0.7; t < 11.0 -> 0.0; t < 12.0 -> -0.7; else -> 0.0 }
                c.onVerticalAcceleration(ts, a, filter)
                if (i % 16 == 0) c.onTick(ts, filter)
            }
            return c to filter
        }
        val (on, onFilter) = ride(only(lift = true), pressure = false)
        val events = on.drainEvents()
        assertTrue(events.any { it.type == FloorTrackingEventType.DWELL_CUE && it.detail.startsWith("lift motion UP") }, "$events")
        assertTrue(events.any { it.type == FloorTrackingEventType.APPLIED }, "$events")
        assertTrue((onFilter.floorVotes()["F3"] ?: 0.0) > 0.05, "${onFilter.floorVotes()}")

        val (off, offFilter) = ride(only(), pressure = false)
        assertTrue(off.drainEvents().none { it.type == FloorTrackingEventType.DWELL_CUE })
        assertEquals(1.0, offFilter.floorVotes().getValue("F1"), 1e-9)

        // With a healthy barometer the ride is only logged: the barometer judges the floors.
        val (checked, checkedFilter) = ride(only(barometer = true, lift = true), pressure = true)
        val logged = checked.drainEvents()
        assertTrue(logged.any { it.type == FloorTrackingEventType.DWELL_CUE && it.detail.endsWith("barometer judges the floors") }, "$logged")
        assertTrue(logged.none { it.type == FloorTrackingEventType.APPLIED })
        assertEquals(1.0, checkedFilter.floorVotes().getValue("F1"), 1e-9)
        assertNull(checked.lastChangeSource)
        assertEquals("Lift motion", FloorChangeSource.LIFT_MOTION.label)
    }

    private companion object {
        const val F2_AP = "02:00:00:00:02:01"
        const val F1_AP = "02:00:00:00:01:01"
    }
}
