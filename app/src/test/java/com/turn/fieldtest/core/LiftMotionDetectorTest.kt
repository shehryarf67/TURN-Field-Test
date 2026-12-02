package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Accelerometer lift rides on synthetic traces: start pulse, cruise, opposite stop pulse, no steps. */
class LiftMotionDetectorTest {
    private val hz = 16.0
    private fun nanos(s: Double) = (s * 1e9).toLong()

    /** Vertical acceleration of a ride: [pulse] m/s² for [ramp] s, cruise for [cruise] s, then the opposite pulse. */
    private fun ride(up: Boolean, cruise: Double, pulse: Double = 0.7, ramp: Double = 1.0, noise: Double = 0.08, seed: Int = 1,
        before: Double = 3.0, after: Double = 3.0): List<Pair<Double, Double>> {
        val rnd = Random(seed); val sign = if (up) 1.0 else -1.0
        val total = before + ramp + cruise + ramp + after
        return (0 until (total * hz).toInt()).map { i ->
            val t = i / hz
            val a = when {
                t < before -> 0.0
                t < before + ramp -> sign * pulse
                t < before + ramp + cruise -> 0.0
                t < before + 2 * ramp + cruise -> -sign * pulse
                else -> 0.0
            }
            t to a + (rnd.nextDouble() - 0.5) * 2 * noise
        }
    }

    private fun run(samples: List<Pair<Double, Double>>, steps: List<Double> = emptyList(), d: LiftMotionDetector = LiftMotionDetector()): List<LiftRide> {
        val events = (samples.map { it.first to it.second } + steps.map { it to Double.NaN }).sortedBy { it.first }
        return events.mapNotNull { (t, a) -> if (a.isNaN()) { d.onStep(nanos(t)); null } else d.onVerticalAcceleration(nanos(t), a) }
    }

    @Test
    fun aLiftRideUpTwoFloorsIsSeenWithItsDirectionAndTime() {
        val rides = run(ride(up = true, cruise = 6.0))
        val r = rides.single()
        assertEquals(VerticalDirection.UP, r.direction)
        assertTrue(r.rideSeconds in 6.5..7.5, "ride ${r.rideSeconds}")
        assertEquals(2, LiftMotionDetector().floorsFor(r, 3.81).floorsHint)
        assertEquals(setOf(1, 2, 3), LiftMotionDetector().floorsFor(r, 3.81).floorCandidates())
    }

    @Test
    fun aRideDownIsDown() {
        listOf(1, 2, 3).forEach { seed ->
            val r = run(ride(up = false, cruise = 2.5, seed = seed)).single()
            assertEquals(VerticalDirection.DOWN, r.direction, "seed $seed")
            assertEquals(1, LiftMotionDetector().floorsFor(r, 3.81).floorsHint, "seed $seed")
        }
    }

    @Test
    fun walkingIsNeverALiftRide() {
        // About 2 steps a second: a 2 Hz bounce of ±2.5 m/s² with a step event each half cycle.
        val samples = (0 until (40 * hz).toInt()).map { i -> val t = i / hz; t to 2.5 * sin(2 * PI * 2.0 * t) }
        val steps = (0 until 80).map { it * 0.5 + 0.1 }
        assertTrue(run(samples, steps).isEmpty())
        assertTrue(run(samples).isEmpty(), "even without step events, the bounce averages out")
    }

    @Test
    fun aRideShapeWithStepsBetweenThePulsesIsNotALift() {
        val steps = (0 until 8).map { 5.0 + it * 0.5 } // walking during the "cruise"
        assertTrue(run(ride(up = true, cruise = 6.0), steps).isEmpty())
    }

    @Test
    fun noiseAndAJoltAloneGiveNothing() {
        assertTrue(run(ride(up = true, cruise = 6.0, pulse = 0.0, noise = 0.15)).isEmpty())
        // A dropped phone: one huge spike.
        val jolt = (0 until (10 * hz).toInt()).map { i -> val t = i / hz; t to if (t in 4.0..4.2) 15.0 else 0.0 }
        assertTrue(run(jolt).isEmpty())
    }

    @Test
    fun aConstantBiasWithWalkingNoiseGivesNoRide() {
        listOf(0.3, -0.3).forEach { bias ->
            // Walking bounce, then a fused-gravity bias of ±0.3 m/s² appears at 5 s and stays (no step events at all).
            val samples = (0 until (60 * hz).toInt()).map { i -> val t = i / hz
                t to 2.5 * sin(2 * PI * 2.0 * t) + (if (t >= 5.0) bias else 0.0) }
            assertTrue(run(samples).isEmpty(), "bias $bias with walking")
            // The same bias while standing still: a level shift, not a pulse pair.
            val still = (0 until (60 * hz).toInt()).map { i -> val t = i / hz; t to if (t >= 5.0) bias else 0.0 }
            assertTrue(run(still).isEmpty(), "bias $bias standing")
        }
    }

    @Test
    fun gravityAndABiasAreRemovedSoARideIsStillSeen() {
        // Raw acceleration along gravity: 9.81 m/s² plus a 0.3 m/s² bias that appears at 2 s, then a ride from 20 s.
        val d = LiftMotionDetector()
        val samples = (0 until (20 * hz).toInt()).map { i -> val t = i / hz; t to 9.81 + if (t >= 2.0) 0.3 else 0.0 } +
            ride(up = true, cruise = 6.0, before = 0.0).map { (t, a) -> t + 20.0 to 9.81 + 0.3 + a }
        val r = run(samples, d = d).single()
        assertEquals(VerticalDirection.UP, r.direction)
        assertTrue(r.rideSeconds in 6.5..7.5, "ride ${r.rideSeconds}")
    }

    @Test
    fun resetForgetsAHalfSeenRide() {
        val d = LiftMotionDetector()
        val samples = ride(up = true, cruise = 6.0)
        val half = samples.filter { it.first < 8.0 }
        assertTrue(run(half, d = d).isEmpty())
        d.reset()
        assertNull(samples.filter { it.first >= 8.0 }.mapNotNull { (t, a) -> d.onVerticalAcceleration(nanos(t), a) }.firstOrNull())
        assertNotNull(run(ride(up = true, cruise = 6.0), d = LiftMotionDetector()).singleOrNull())
    }
}
