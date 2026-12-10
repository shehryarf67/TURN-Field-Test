package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Batch B accuracy fixes: corridor alignment only in corridors, calmer Wi-Fi track heading. */
class AccuracyBatchBTest {
    private fun deg(d: Double) = d * PI / 180.0
    private fun rectangle(l: Double, b: Double, r: Double, t: Double) = MetricPolygon(listOf(
        MetricPoint(l, b), MetricPoint(r, b), MetricPoint(r, t), MetricPoint(l, t)))

    // ----- 8. Corridor alignment only where the walkable width is under 3 m -----

    @Test fun aCorridorStillAlignsToItsAxis() {
        val corridor = MapFloor("F", listOf(rectangle(0.0, 0.0, 60.0, 2.0)))
        val axes = CorridorAxes.alignmentAxes(corridor, MetricPoint(30.0, 1.0))
        assertTrue(axes.isNotEmpty(), "a 2 m corridor keeps its axes")
        assertEquals(2.0, assertNotNull(CorridorAxes.widthAcross(corridor, MetricPoint(30.0, 1.0), 0.0)), 1e-9)
    }

    @Test fun aWideHallGetsNoPull() {
        val hall = MapFloor("F", listOf(rectangle(0.0, 0.0, 60.0, 20.0)))
        assertTrue(CorridorAxes.near(hall, MetricPoint(30.0, 1.0)).isNotEmpty(), "the long edge is near")
        assertTrue(CorridorAxes.alignmentAxes(hall, MetricPoint(30.0, 1.0)).isEmpty(), "near one wall of a hall is not a corridor")
        assertTrue(CorridorAxes.alignmentAxes(hall, MetricPoint(30.0, 10.0)).isEmpty())
    }

    @Test fun aWideHallLeavesParticleHeadingsAlone() {
        val hall = MapFloor("F", listOf(rectangle(0.0, 0.0, 60.0, 20.0)))
        val map = MetricMap(mapOf("F" to hall))
        val filter = ParticleFilter(map, ParticleFilterConfig.live(50).copy(initialHeadingOffsetStdRadians = 0.0), 1L).apply {
            initialize(AbsoluteFix(MetricPoint(30.0, 1.0), "F", AbsoluteFixSource.MANUAL, initialHeadingOffsetRadians = deg(10.0)), 0.1)
        }
        val axes = CorridorAxes.alignmentAxes(hall, MetricPoint(30.0, 1.0))
        assertEquals(0, filter.alignHeadingToAxes(0.0, axes, gain = 0.1))
        assertEquals(10.0, Math.toDegrees(filter.headingBias()), 1e-6)
    }

    // ----- 9. Wi-Fi track heading: noisy fixes must not turn the heading -----

    @Test fun noisyFixesAlongAStraightWalkDoNotCorrectTheBias() {
        // The steps and the true walk agree (along +x); the Wi-Fi fixes are 3 m noisy.
        var corrected = 0
        repeat(20) { seed ->
            val rnd = Random(seed)
            val track = WifiTrackHeading()
            var correction: Double? = null
            for (i in 1..60) {
                track.onStep(0.7, 0.0)
                if (i % 4 == 0) {
                    val noisy = MetricPoint(0.7 * i + rnd.nextDouble(-3.0, 3.0), 5.0 + rnd.nextDouble(-3.0, 3.0))
                    correction = correction ?: track.onWifiFix(noisy)
                }
            }
            // The 3 m noise breaks the straightness check or keeps the apparent turn under the 20 degree bar.
            if (correction != null) corrected++
        }
        assertTrue(corrected <= 2, "noisy fixes corrected the heading in $corrected of 20 walks")
    }

    @Test fun aShortOrSmallDisagreementIsIgnored() {
        // 12 degrees over 14 m: below the 15 m, 20 degree bars.
        val track = WifiTrackHeading()
        var correction: Double? = null
        for (i in 1..30) {
            track.onStep(0.7, 0.0)
            if (i % 2 == 0) correction = correction ?: track.onWifiFix(MetricPoint(0.7 * i * cos(deg(12.0)), 0.7 * i * sin(deg(12.0))))
        }
        assertNull(correction)
        // 30 degrees over 8 m: too short.
        val short = WifiTrackHeading()
        var none: Double? = null
        for (i in 1..11) {
            short.onStep(0.7, 0.0)
            if (i % 2 == 0) none = none ?: short.onWifiFix(MetricPoint(0.7 * i * cos(deg(30.0)), 0.7 * i * sin(deg(30.0))))
        }
        assertNull(none)
    }
}
