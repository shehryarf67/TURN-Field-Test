package com.turn.fieldtest.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** Tunables of [LiftMotionDetector]. Defaults fit a typical office lift (about 1 m/s, 0.3-1.2 m/s² ramps). */
@Serializable
data class LiftMotionConfig(
    /** Smoothing of the vertical acceleration (s); walking bounces at about 2 Hz are averaged out. */
    val smoothingSeconds: Double = 0.25,
    /** A start or stop pulse is at least this much vertical acceleration (m/s²) after smoothing. */
    val pulseMinimumMps2: Double = 0.25,
    /** Pulses above this are not a lift (a jump, a dropped phone). */
    val pulseMaximumMps2: Double = 2.0,
    val pulseMinimumSeconds: Double = 0.5,
    val pulseMaximumSeconds: Double = 3.0,
    /** No more than this many steps during the ride (from the start of the first pulse to the end of the second). */
    val maximumSteps: Int = 1,
    val minimumRideSeconds: Double = 2.0,
    val maximumRideSeconds: Double = 90.0,
    /** Assumed cruise speed (m/s): floors ≈ ride time × speed / storey, a hint only. */
    val liftSpeedMps: Double = 1.0,
    /**
     * The input's resting level (gravity, plus any sensor bias of a few tenths of m/s²) is followed this slowly while
     * nothing happens, and frozen during a pulse; a level shift longer than a pulse is caught up in [catchUpSeconds].
     */
    val baselineSeconds: Double = 8.0,
    val catchUpSeconds: Double = 1.5,
) {
    init {
        require(smoothingSeconds > 0.0)
        require(pulseMinimumMps2 > 0.0 && pulseMaximumMps2 > pulseMinimumMps2)
        require(pulseMinimumSeconds > 0.0 && pulseMaximumSeconds > pulseMinimumSeconds)
        require(maximumSteps >= 0)
        require(minimumRideSeconds > 0.0 && maximumRideSeconds > minimumRideSeconds)
        require(liftSpeedMps > 0.0)
        require(baselineSeconds > 0.0 && catchUpSeconds > 0.0)
    }
}

/** A lift ride seen by the accelerometer: its direction, the time between the start and stop pulses, and a floor hint. */
data class LiftRide(val direction: VerticalDirection, val rideSeconds: Double, val floorsHint: Int, val endNanos: Long) {
    /** Low-confidence floor counts: the hint and its neighbours (never 0). */
    fun floorCandidates(): Set<Int> = setOf(floorsHint - 1, floorsHint, floorsHint + 1).filter { it >= 1 }.toSet()
}

/**
 * Spots a lift ride from acceleration along gravity (positive = upwards; gravity and any constant bias are removed by
 * a slow running baseline, so raw accelerometer readings projected on gravity can be fed directly): a start pulse (speeding up), a quiet cruise, then a stop pulse of the opposite sign, all with (almost) no
 * steps. Going up starts with an upward pulse and ends with a downward one. Pure core, no clock: timestamps are
 * elapsed-realtime nanos.
 */
class LiftMotionDetector(private val config: LiftMotionConfig = LiftMotionConfig()) {
    private class Pulse(val sign: Int, val startNanos: Long, var endNanos: Long)

    private var smoothed = 0.0
    private var baseline = 0.0
    /** A level shift longer than any pulse: the baseline catches up and no pulse starts until it has. */
    private var catchingUp = false
    private var lastNanos = Long.MIN_VALUE
    private var pulse: Pulse? = null
    private var startPulse: Pulse? = null
    private val steps = ArrayDeque<Long>()

    fun onStep(tsNanos: Long) {
        steps.addLast(tsNanos)
        while (steps.size > 64) steps.removeFirst()
    }

    fun reset() {
        smoothed = 0.0; baseline = 0.0; catchingUp = false; lastNanos = Long.MIN_VALUE; pulse = null; startPulse = null; steps.clear()
    }

    /** One sample of acceleration along gravity (m/s², up positive). Returns a ride when its stop pulse completes. */
    fun onVerticalAcceleration(tsNanos: Long, verticalMps2: Double): LiftRide? {
        if (!verticalMps2.isFinite()) return null
        if (lastNanos == Long.MIN_VALUE || tsNanos <= lastNanos) {
            if (lastNanos == Long.MIN_VALUE) { smoothed = verticalMps2; baseline = verticalMps2 }
            lastNanos = maxOf(lastNanos, tsNanos)
            return null
        }
        val dt = (tsNanos - lastNanos) / 1e9
        lastNanos = tsNanos
        if (dt > 1.0) { pulse = null; smoothed = verticalMps2; return null } // a sensor gap breaks any pulse
        val alpha = (dt / (config.smoothingSeconds + dt)).coerceIn(0.0, 1.0)
        smoothed += alpha * (verticalMps2 - smoothed)
        expireStart(tsNanos)
        val a = smoothed - baseline
        var sign = when {
            a >= config.pulseMinimumMps2 && a <= config.pulseMaximumMps2 -> 1
            a <= -config.pulseMinimumMps2 && a >= -config.pulseMaximumMps2 -> -1
            abs(a) > config.pulseMaximumMps2 -> 2 // too strong: not a lift
            else -> 0
        }
        if (catchingUp) {
            baseline += (dt / (config.catchUpSeconds + dt)) * (smoothed - baseline)
            if (sign == 0) catchingUp = false else sign = 0
        } else if (sign == 0 && pulse == null) baseline += (dt / (config.baselineSeconds + dt)) * (smoothed - baseline)
        val current = pulse
        if (current != null && sign == current.sign) {
            current.endNanos = tsNanos
            // Longer than any lift pulse: a bias or a change of grip, not a ride. Let the baseline catch up.
            if (seconds(current.endNanos - current.startNanos) > config.pulseMaximumSeconds) { pulse = null; startPulse = null; catchingUp = true }
            return null
        }
        // The running pulse (if any) has ended.
        pulse = if (sign == 1 || sign == -1) Pulse(sign, tsNanos, tsNanos) else null
        if (sign == 2) startPulse = null
        if (current == null) return null
        val length = seconds(current.endNanos - current.startNanos)
        if (length < config.pulseMinimumSeconds || length > config.pulseMaximumSeconds) return null
        val start = startPulse
        if (start == null || start.sign == current.sign) {
            // First pulse of a ride (a repeated same-sign pulse restarts it).
            startPulse = current
            return null
        }
        startPulse = null
        val rideSeconds = seconds(mid(current) - mid(start))
        if (rideSeconds < config.minimumRideSeconds || rideSeconds > config.maximumRideSeconds) return null
        if (steps.count { it in start.startNanos..current.endNanos } > config.maximumSteps) return null
        val direction = if (start.sign > 0) VerticalDirection.UP else VerticalDirection.DOWN
        return LiftRide(direction, rideSeconds, 0, current.endNanos)
    }

    /** The floor hint for a ride with a [storeyMetres] storey: ride time × speed / storey, at least 1. */
    fun floorsFor(ride: LiftRide, storeyMetres: Double): LiftRide =
        ride.copy(floorsHint = (ride.rideSeconds * config.liftSpeedMps / storeyMetres).roundToInt().coerceAtLeast(1))

    private fun expireStart(tsNanos: Long) {
        val s = startPulse ?: return
        if (seconds(tsNanos - s.endNanos) > config.maximumRideSeconds) startPulse = null
        // Walking away between the pulses means it was not a ride.
        if (steps.count { it > s.startNanos && it <= tsNanos } > config.maximumSteps) startPulse = null
    }

    private fun mid(p: Pulse) = (p.startNanos + p.endNanos) / 2
    private fun seconds(nanos: Long) = nanos / 1e9
}
