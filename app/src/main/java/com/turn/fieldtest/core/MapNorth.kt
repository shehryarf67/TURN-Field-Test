package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * "Set map direction": a one-time per-building compass calibration. Standing in a corridor facing the TOP of the map,
 * the absolute azimuth (TYPE_ROTATION_VECTOR, clockwise from magnetic north, radians) is stored as the building's
 * [offset]: the compass azimuth of map-up. At live start the declared direction is then not needed:
 * map heading = map-up − (azimuth − offset), with TURN's map heading counter-clockwise from +x (map-up = π/2).
 */
object MapNorth {
    const val MAP_UP = PI / 2

    /** Start heading (map frame) for a phone whose absolute azimuth is [azimuth], given the building's [offset]. */
    fun anchor(azimuth: Double, offset: Double): Double = normalizeRadians(MAP_UP - (azimuth - offset))

    /** Map heading (counter-clockwise from +x) of compass north, for the N/E/S/W rose: north is azimuth 0. */
    fun northOnMap(offset: Double): Double = anchor(0.0, offset)

    /** Circular mean of [angles] (radians); null when empty or the directions cancel out (spread over ±90°). */
    fun circularMean(angles: List<Double>): Double? {
        if (angles.isEmpty()) return null
        val s = angles.sumOf { sin(it) }; val c = angles.sumOf { cos(it) }
        if (hypot(s, c) / angles.size < 0.5) return null
        return atan2(s, c)
    }

    /** Compass accuracy words from SensorManager's status (0 unreliable … 3 high). */
    fun accuracyText(status: Int): String = when (status) {
        3 -> "high"; 2 -> "medium"; 1 -> "low"; else -> "unreliable"
    }

    /** Whether to warn: "move away from metal, wave the phone in a figure-8". */
    fun accuracyLow(status: Int): Boolean = status < 2

    /** Preferences encoding of the per-building offsets: "venueId=radians". */
    fun encode(offsets: Map<String, Double>): Set<String> = offsets.map { (id, v) -> "$id=$v" }.toSet()
    fun decode(stored: Set<String>?): Map<String, Double> = stored.orEmpty().mapNotNull { e ->
        val id = e.substringBeforeLast('=', ""); val v = e.substringAfterLast('=').toDoubleOrNull()
        if (id.isEmpty() || v == null || !v.isFinite()) null else id to v
    }.toMap()
}
