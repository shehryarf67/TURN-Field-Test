package com.turn.fieldtest.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * C block round 3, items 3 and 6: a consistent Wi-Fi fix pulls the blue dot (sensor-resetting MCL), one outlier does
 * not, and the dot stays put while you stand still with the phone in your hand.
 */
class WifiPullAndStationaryTest {
    private val floor = MapFloor("F", listOf(MetricPolygon(listOf(
        MetricPoint(0.0, 0.0), MetricPoint(40.0, 0.0), MetricPoint(40.0, 3.0), MetricPoint(0.0, 3.0)))))
    private val map = MetricMap(mapOf("F" to floor))

    private fun match(x: Double, y: Double = 1.5, confidence: Double = 0.75) = WifiMatchResult(MetricPoint(x, y), "F",
        listOf(WifiNeighbour("RP", "F", MetricPoint(x, y), 6.0, 1.0, 0.0, 5)), confidence, 3.0, 1.0, 6.0,
        WifiScanFreshness.FRESH, unlikeDatabase = false)

    private fun cloudAt(x: Double) = ParticleFilter(map, ParticleFilterConfig.live(300), 7L).apply {
        initialize(AbsoluteFix(MetricPoint(x, 1.5), "F", AbsoluteFixSource.MANUAL), 0.5)
    }

    /** The live view model's handling of one fresh scan (WifiRelocalizationGate, then the filter). */
    private fun scan(filter: ParticleFilter, gate: WifiRelocalizationGate, m: WifiMatchResult, stationary: Boolean = false): WifiGateDecision {
        val decision = gate.decide(m, filter.summary(), stationary = stationary)
        when (decision) {
            WifiGateDecision.HOLD -> filter.correctWithWifi(m, reweightOnly = true)
            WifiGateDecision.RECENTRE -> if (!filter.recentreOnWifi(m)) filter.correctWithWifi(m)
            WifiGateDecision.CORRECT -> filter.correctWithWifi(m)
            WifiGateDecision.IGNORE -> Unit
        }
        return decision
    }

    private fun x(filter: ParticleFilter) = filter.summary()!!.position.x

    @Test fun wifiSamplesNearAWallStayOnTheAnchorSide() {
        val divided = floor.copy(walls = listOf(WallSegment("wall", MetricPoint(20.0, 0.0), MetricPoint(20.0, 3.0))))
        val filter = ParticleFilter(MetricMap(mapOf("F" to divided)), ParticleFilterConfig.live(300), 7L)
        filter.initialize(AbsoluteFix(MetricPoint(19.9, 1.5), "F", AbsoluteFixSource.WIFI), 1.0)
        assertTrue(filter.particles.all { it.x < 20.0 })
        assertTrue(filter.recentreOnWifi(match(19.9)))
        assertTrue(filter.particles.all { it.x < 20.0 })
        filter.correctWithWifi(match(19.9))
        assertTrue(filter.particles.all { it.x < 20.0 })
    }

    @Test
    fun injectionGrowsWithConfidenceFrom10To30PercentInLiveSessions() {
        val live = ParticleFilter(map, ParticleFilterConfig.live(100))
        assertEquals(0.1, live.injectionFraction(0.4), 1e-9)
        assertEquals(0.3, live.injectionFraction(1.0), 1e-9)
        assertEquals(0.2, live.injectionFraction(0.7), 1e-9)
        assertEquals(0.1, ParticleFilter(map, ParticleFilterConfig(particleCount = 100)).injectionFraction(1.0), 1e-9, "default unchanged")
    }

    @Test
    fun aConsistentWifiFix10MetresAwayPullsTheDotWithinTwoScans() {
        val filter = cloudAt(5.0); val gate = WifiRelocalizationGate()
        assertEquals(WifiGateDecision.HOLD, scan(filter, gate, match(15.0)), "one far scan is held")
        assertTrue(x(filter) < 8.0, "not yet moved: ${x(filter)}")
        assertEquals(WifiGateDecision.RECENTRE, scan(filter, gate, match(15.4)), "two agreeing confident scans re-centre")
        assertEquals(15.2, x(filter), 1.5)
        // A third agreeing scan keeps it there (ordinary correction now).
        assertEquals(WifiGateDecision.CORRECT, scan(filter, gate, match(15.1)))
        assertEquals(15.2, x(filter), 1.5)
    }

    @Test
    fun aFixSixMetresAwayIsPulledInByInjectionWithinThreeScans() {
        val filter = cloudAt(10.0); val gate = WifiRelocalizationGate()
        repeat(3) { scan(filter, gate, match(15.5, confidence = 0.9)) }
        assertEquals(15.5, x(filter), 2.0, "the dot follows a consistent nearby Wi-Fi fix")
    }

    @Test
    fun oneOutlierScanDoesNotJumpTheDot() {
        val filter = cloudAt(5.0); val gate = WifiRelocalizationGate()
        scan(filter, gate, match(5.5))
        scan(filter, gate, match(30.0, confidence = 0.9))
        scan(filter, gate, match(5.2))
        scan(filter, gate, match(4.8))
        assertEquals(5.0, x(filter), 1.5)
    }

    @Test
    fun aLowConfidenceFarScanNeverCountsTowardARecentre() {
        val filter = cloudAt(5.0); val gate = WifiRelocalizationGate()
        assertEquals(WifiGateDecision.HOLD, scan(filter, gate, match(15.0, confidence = 0.3)))
        assertEquals(WifiGateDecision.HOLD, scan(filter, gate, match(15.0)))
        assertEquals(WifiGateDecision.RECENTRE, scan(filter, gate, match(15.0)))
    }

    // ----- item 6: standing still -----

    private val s = 1_000_000_000L

    @Test
    fun standingStillWithHandJitterDriftsLessThanHalfAMetreIn60Seconds() {
        val rnd = Random(3)
        val motion = MotionGate()
        val filter = cloudAt(20.0); val gate = WifiRelocalizationGate()
        val start = filter.summary()!!.position
        var drawn: MetricPoint? = null
        var applied = 0
        var t = 0L
        while (t < 60 * s) {
            // 50 Hz accelerometer: gravity plus small hand tremor, and a gesture bump every 7 s.
            val bump = if ((t / s) % 7 == 3L && (t % s) < 300_000_000L) 0.8 * sin(t / 1e9 * 20) else 0.0
            motion.onAcceleration(t, 0.0, 0.0, MotionGate.GRAVITY + rnd.nextGaussian() * 0.05 + bump)
            // The step detector fires on the gestures now and then.
            if (t % (5 * s) == 2 * s + 900_000_000L) motion.onStepDetected(t).forEach { _ -> filter.predictStep(0.7, 0.0); applied++ }
            // A fresh Wi-Fi scan every 4 s, noisy around the truth.
            if (t % (4 * s) == 0L && t > 0) {
                scan(filter, gate, match(20.0 + rnd.nextGaussian() * 1.5, 1.5 + rnd.nextGaussian() * 0.3), stationary = motion.stationary(t))
            }
            if (t % (500_000_000L) == 0L) drawn = DisplayDeadband.apply(drawn, filter.summary()!!.position, motion.stationary(t))
            t += 20_000_000L
        }
        assertEquals(0, applied, "no false step moved the cloud")
        assertTrue(drawn!!.distanceTo(start) < 0.5, "drawn dot drifted ${drawn!!.distanceTo(start)} m")
    }

    @Test
    fun aNormalWalkIsUnaffected() {
        val motion = MotionGate()
        var t = 0L
        var steps = 0
        var nextStep = 2 * s
        var events = 0
        while (t < 30 * s) {
            val walking = t >= 2 * s
            val a = if (walking) 2.5 * sin(2 * PI * 1.8 * t / 1e9) else 0.0
            motion.onAcceleration(t, 0.0, 0.0, MotionGate.GRAVITY + a)
            if (walking && t >= nextStep) { steps += motion.onStepDetected(t).size; events++; nextStep += 550_000_000L }
            if (walking && t > 4 * s) assertTrue(!motion.stationary(t), "walking is not stationary at ${t / 1e9} s")
            t += 20_000_000L
        }
        assertEquals(events, steps, "every walking step counts (the first one once the second confirms it)")
        assertTrue(!motion.stationary(t) )
        // Then standing still for 2 s: stationary.
        repeat(100) { motion.onAcceleration(t, 0.0, 0.0, MotionGate.GRAVITY); t += 20_000_000L }
        assertTrue(motion.stationary(t))
    }

    @Test
    fun anIsolatedOrWeakStepEventNeverMoves() {
        val motion = MotionGate()
        var t = 0L
        repeat(50) { motion.onAcceleration(t, 0.0, 0.0, MotionGate.GRAVITY + 0.2); t += 20_000_000L }
        assertTrue(motion.onStepDetected(t).isEmpty(), "a weak event")
        t += 600_000_000L
        assertTrue(motion.onStepDetected(t).isEmpty(), "still weak, even in cadence")
        val strong = MotionGate()
        strong.onAcceleration(0L, 0.0, 0.0, MotionGate.GRAVITY + 3.0)
        assertTrue(strong.onStepDetected(100_000_000L).isEmpty(), "an isolated step is held")
        strong.onAcceleration(2_500_000_000L, 0.0, 0.0, MotionGate.GRAVITY + 3.0)
        assertTrue(strong.onStepDetected(2_600_000_000L).isEmpty(), "two and a half seconds later is not a cadence")
        strong.onAcceleration(3_100_000_000L, 0.0, 0.0, MotionGate.GRAVITY + 3.0)
        assertEquals(listOf(2_600_000_000L, 3_200_000_000L), strong.onStepDetected(3_200_000_000L), "a cadence releases the held step")
    }
}
