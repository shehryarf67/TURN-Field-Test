package com.turn.fieldtest.core

import kotlin.math.sqrt

data class MotionGateConfig(
    /** A step must follow the previous detector event within this cadence window (seconds). */
    val minimumStepIntervalSeconds: Double = 0.3,
    val maximumStepIntervalSeconds: Double = 2.0,
    /** Peak of |acceleration| − g within [peakWindowSeconds] before the step; a hand wobble stays under it. */
    val minimumPeakMs2: Double = 1.2,
    val peakWindowSeconds: Double = 0.6,
    /** Stationary: |acceleration| standard deviation under this over [stationarySeconds] and no accepted step. */
    val stationaryStdMs2: Double = 0.35,
    val stationarySeconds: Double = 1.5,
) {
    init {
        require(minimumStepIntervalSeconds in 0.0..maximumStepIntervalSeconds)
        require(minimumPeakMs2 >= 0.0 && peakWindowSeconds > 0.0 && stationaryStdMs2 > 0.0 && stationarySeconds > 0.0)
    }
}

/**
 * Stops the dot drifting while you stand still.
 *
 * Steps: Android's step detector also fires on hand movements (picking the phone up, gesturing). A detector event
 * counts only when the accelerometer peaked at walking strength just before it (when the accelerometer is available)
 * and it belongs to a walking cadence: the first event after a pause is held until a second one follows within
 * 0.3–2.0 s, then both count; an isolated event never moves the dot.
 *
 * Stationary: low accelerometer variance and no accepted step for 1.5 s. While stationary the caller applies no
 * displacement, accepts only confident and consistent Wi-Fi, and holds the drawn dot inside a 0.5 m deadband.
 */
class MotionGate(private val config: MotionGateConfig = MotionGateConfig()) {
    private val samples = ArrayDeque<Pair<Long, Double>>()
    private var pendingStepNanos: Long? = null
    private var lastStepEventNanos: Long? = null
    private var lastAcceptedNanos: Long? = null
    private var firstSampleNanos: Long? = null

    /** One accelerometer reading (m/s², including gravity). */
    fun onAcceleration(timestampNanos: Long, x: Double, y: Double, z: Double) {
        val magnitude = sqrt(x * x + y * y + z * z)
        if (!magnitude.isFinite()) return
        if (firstSampleNanos == null) firstSampleNanos = timestampNanos
        samples.addLast(timestampNanos to magnitude)
        val keep = nanos(maxOf(config.stationarySeconds, config.peakWindowSeconds) + 0.5)
        while (samples.isNotEmpty() && timestampNanos - samples.first().first > keep) samples.removeFirst()
    }

    /**
     * A step-detector event at [timestampNanos]; returns the timestamps of the steps to apply now (none, this one, or
     * the held one and this one).
     */
    fun onStepDetected(timestampNanos: Long): List<Long> {
        val previous = lastStepEventNanos
        lastStepEventNanos = timestampNanos
        if (!peakOk(timestampNanos)) return emptyList()
        val interval = previous?.let { (timestampNanos - it) / 1e9 }
        val inCadence = interval != null && interval >= config.minimumStepIntervalSeconds && interval <= config.maximumStepIntervalSeconds
        val walking = lastAcceptedNanos?.let { (timestampNanos - it) / 1e9 <= config.maximumStepIntervalSeconds } == true
        if (walking && inCadence) { accept(timestampNanos); return listOf(timestampNanos) }
        val held = pendingStepNanos
        if (held != null && inCadence && held == previous) {
            pendingStepNanos = null
            accept(timestampNanos)
            return listOf(held, timestampNanos)
        }
        pendingStepNanos = timestampNanos
        return emptyList()
    }

    /** Standing still: steady accelerometer and no accepted step for [MotionGateConfig.stationarySeconds]. */
    fun stationary(nowNanos: Long): Boolean {
        val window = nanos(config.stationarySeconds)
        if (lastAcceptedNanos?.let { nowNanos - it < window } == true) return false
        val first = firstSampleNanos ?: return false
        if (nowNanos - first < window) return false
        val recent = samples.filter { nowNanos - it.first in 0..window }.map { it.second }
        if (recent.size < 3) return false
        val mean = recent.average()
        return sqrt(recent.sumOf { (it - mean) * (it - mean) } / recent.size) < config.stationaryStdMs2
    }

    fun reset() {
        samples.clear(); pendingStepNanos = null; lastStepEventNanos = null; lastAcceptedNanos = null; firstSampleNanos = null
    }

    private fun accept(t: Long) { lastAcceptedNanos = t }

    /** Without accelerometer readings around the step the peak check cannot run, so it passes. */
    private fun peakOk(t: Long): Boolean {
        val window = nanos(config.peakWindowSeconds)
        val around = samples.filter { it.first in (t - window)..(t + 100_000_000L) }.map { it.second }
        if (around.isEmpty()) return true
        return around.max() - GRAVITY >= config.minimumPeakMs2 || GRAVITY - around.min() >= config.minimumPeakMs2
    }

    private fun nanos(seconds: Double) = (seconds * 1e9).toLong()

    companion object { const val GRAVITY = 9.80665 }
}

/** Holds the drawn dot still for changes under [deadbandMetres] while stationary, so noise does not creep it. */
object DisplayDeadband {
    fun apply(previous: MetricPoint?, next: MetricPoint, stationary: Boolean, deadbandMetres: Double = 0.5): MetricPoint =
        if (stationary && previous != null && previous.distanceTo(next) < deadbandMetres) previous else next
}
