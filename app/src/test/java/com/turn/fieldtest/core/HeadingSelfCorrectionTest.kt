package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** C block round 3, items 1+2: the forward-axis azimuth and heading self-correction (bias state, corridor, compass, Wi-Fi). */
class HeadingSelfCorrectionTest {
    private fun deg(d: Double) = d * PI / 180.0
    private fun rectangle(l: Double, b: Double, r: Double, t: Double) = MetricPolygon(listOf(
        MetricPoint(l, b), MetricPoint(r, b), MetricPoint(r, t), MetricPoint(l, t)))
    /** A 60 m corridor along +x, 2 m wide. */
    private val corridor = MapFloor("F", listOf(rectangle(0.0, 0.0, 60.0, 2.0)))
    private val map = MetricMap(mapOf("F" to corridor))

    // ----- root cause: the heading did not follow the phone's forward axis -----

    @Test
    fun theForwardAzimuthHoldsFromFlatToBeyondUprightWhereGetOrientationFlips() {
        // Row-major device-to-world (East, North, Up) matrices for a user facing north.
        val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertEquals(0.0, assertNotNull(ForwardAzimuth.fromMatrix(flat)), 1e-6)
        // Upright, screen toward the user: y is up, z points back at the user (south).
        val upright = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
        assertEquals(0.0, assertNotNull(ForwardAzimuth.fromMatrix(upright)), 1e-6)
        // Tipped 10° past upright: y leans back (north component negative). getOrientation's atan2(r[1], r[4]) says south.
        val a = deg(100.0)
        val y = doubleArrayOf(0.0, cos(a), sin(a))
        val z = doubleArrayOf(0.0, -sin(a), cos(a))
        val past = floatArrayOf(1f, y[0].toFloat(), z[0].toFloat(), 0f, y[1].toFloat(), z[1].toFloat(), 0f, y[2].toFloat(), z[2].toFloat())
        assertEquals(PI, abs(kotlin.math.atan2(past[1].toDouble(), past[4].toDouble())), 1e-6, "the old azimuth points backwards")
        assertEquals(0.0, assertNotNull(ForwardAzimuth.fromMatrix(past)), 1e-6, "the forward azimuth still points north")
        // Flat, turned to face east: azimuth 90° clockwise.
        val east = floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)
        assertEquals(PI / 2, assertNotNull(ForwardAzimuth.fromMatrix(east)), 1e-6)
    }

    // ----- (a) per-particle heading bias, selected by walls -----

    @Test
    fun wallsSelectTheHeadingBiasThatUndoesA15DegreeStartError() {
        val filter = ParticleFilter(map, ParticleFilterConfig.live(400), seed = 5L)
        filter.initialize(AbsoluteFix(MetricPoint(2.0, 1.0), "F", AbsoluteFixSource.MANUAL), 0.3)
        // Truth walks along +x; the compass anchor said 15° left of it, so every measured heading is +15°.
        repeat(45) { filter.predictStep(0.7, deg(15.0)) }
        val bias = Math.toDegrees(filter.headingBias())
        assertEquals(-15.0, bias, 6.0, "learned bias $bias°")
        assertTrue(assertNotNull(filter.summary()).position.x > 20.0, "the dot still went down the corridor")
    }

    @Test
    fun aWifiRelocalisationKeepsTheLearnedBiasInLiveSessions() {
        val live = ParticleFilter(map, ParticleFilterConfig.live(200).copy(initialHeadingOffsetStdRadians = 0.0), seed = 1L)
        live.initialize(AbsoluteFix(MetricPoint(2.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = deg(-12.0)), 0.3)
        live.correctWithWifi(match(40.0, 1.0, confidence = 0.9))
        assertEquals(-12.0, Math.toDegrees(live.headingBias()), 0.5)
        assertTrue(assertNotNull(live.summary()).position.x > 35.0)
    }

    // ----- (b) corridor alignment -----

    @Test
    fun walkingStraightPullsTheBiasOntoTheCorridorAxisOnlyWithin20Degrees() {
        val axes = CorridorAxes.near(corridor, MetricPoint(10.0, 1.0))
        assertTrue(axes.any { abs(normalizeRadians(2 * it)) < 1e-9 }, "the corridor runs along x: $axes")
        val exact = ParticleFilterConfig.live(100).copy(initialHeadingOffsetStdRadians = 0.0)
        val near = ParticleFilter(map, exact, 1L).apply {
            initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = deg(12.0)), 0.1)
        }
        repeat(30) { near.alignHeadingToAxes(0.0, axes, gain = 0.1) }
        assertEquals(0.0, Math.toDegrees(near.headingBias()), 0.6, "12° off the corridor is pulled onto it")
        // Walking the other way down the same corridor aligns to the axis too (it runs both ways).
        val back = ParticleFilter(map, exact, 1L).apply {
            initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = deg(-10.0)), 0.1)
        }
        repeat(30) { back.alignHeadingToAxes(PI, axes, gain = 0.1) }
        assertEquals(0.0, Math.toDegrees(back.headingBias()), 0.6)
        // 30° off is a real turn or a side corridor, not drift: untouched.
        val far = ParticleFilter(map, exact, 1L).apply {
            initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = deg(30.0)), 0.1)
        }
        assertEquals(0, far.alignHeadingToAxes(0.0, axes, gain = 0.1))
        assertEquals(30.0, Math.toDegrees(far.headingBias()), 1e-6)
    }

    @Test
    fun straightWalkingNeedsSteadyStepHeadings() {
        val d = StraightWalkDetector()
        listOf(0.0, 2.0, -3.0).forEach { d.onStep(deg(it)) }
        assertFalse(d.straight, "too few steps")
        d.onStep(deg(1.0))
        assertTrue(d.straight)
        d.onStep(deg(40.0))
        assertFalse(d.straight, "a turn")
    }

    // ----- (c) gated compass fusion -----

    @Test
    fun theCompassIsBlendedOnlyWhileTheFieldIsEarthLikeSteadyAndAccurate() {
        val s = 1_000_000_000L
        fun gate(magnitudes: List<Double>) = CompassFusionGate().apply {
            magnitudes.forEachIndexed { i, m -> onMagneticField(i * 100_000_000L, m, 0.0, 0.0) }
        }
        val steady = gate(List(20) { 47.0 + (it % 2) * 0.5 })
        assertNull(steady.rejection(2 * s, accuracy = 3))
        assertTrue(steady.open(2 * s, accuracy = 2), "medium is enough")
        assertEquals("compass accuracy low", steady.rejection(2 * s, accuracy = 1))
        assertTrue(assertNotNull(gate(List(20) { 85.0 }).rejection(2 * s, 3)).contains("not Earth's"), "steel nearby")
        assertEquals("field unsteady", gate(List(20) { if (it % 2 == 0) 40.0 else 54.0 }).rejection(2 * s, 3))
        assertEquals("no recent magnetometer readings", CompassFusionGate().rejection(2 * s, 3))
        assertEquals("no recent magnetometer readings", steady.rejection(60 * s, 3), "old readings do not count")
        // Blending is slow: a 20° gap closes by the gain each step, and a 60° outlier is ignored.
        val filter = ParticleFilter(map, ParticleFilterConfig.live(50).copy(initialHeadingOffsetStdRadians = 0.0), 1L)
        filter.initialize(AbsoluteFix(MetricPoint(5.0, 1.0), "F", AbsoluteFixSource.MANUAL), 0.1)
        filter.pullHeadingBias(0.0, deg(20.0), steady.gainPerStep, steady.maxErrorRadians)
        assertEquals(20.0 * steady.gainPerStep, Math.toDegrees(filter.headingBias()), 1e-6)
        assertEquals(0, filter.pullHeadingBias(0.0, deg(80.0), steady.gainPerStep, steady.maxErrorRadians))
    }

    // ----- (d) Wi-Fi track heading -----

    @Test
    fun wifiFixesMovingConsistentlyAnotherWayCorrectTheBias() {
        val track = WifiTrackHeading()
        var correction: Double? = null
        // Steps say +x; Wi-Fi fixes say the walk went 30° to the left over 21 m (the check needs 15 m, 4 fixes, 20°).
        for (i in 1..30) {
            track.onStep(0.7, 0.0)
            if (i % 4 == 0) correction = correction ?: track.onWifiFix(MetricPoint(0.7 * i * cos(deg(30.0)), 0.7 * i * sin(deg(30.0))))
        }
        track.onWifiFix(MetricPoint(0.0, 0.0)) // a later fix after the correction starts a new stretch
        assertEquals(7.5, Math.toDegrees(assertNotNull(correction)), 1.0, "a quarter of the 30° gap")
        // Agreeing tracks change nothing.
        val agree = WifiTrackHeading()
        var none: Double? = null
        for (i in 1..20) { agree.onStep(0.7, 0.0); if (i % 4 == 0) none = none ?: agree.onWifiFix(MetricPoint(0.7 * i, 0.3)) }
        assertNull(none)
    }

    private fun match(x: Double, y: Double, confidence: Double) = WifiMatchResult(MetricPoint(x, y), "F",
        listOf(WifiNeighbour("RP", "F", MetricPoint(x, y), 3.0, 1.0, 0.0, 5)), confidence, 2.0, 1.0, 3.0,
        WifiScanFreshness.FRESH, unlikeDatabase = false)
}
