package com.turn.fieldtest.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Heading of the phone's forward direction from a rotation matrix (row-major, device to world East-North-Up, as
 * SensorManager.getRotationMatrixFromVector gives it, after any display remap).
 *
 * Field bug: Android's getOrientation azimuth is the horizontal direction of the device's y axis alone. Held flat that
 * is forward, but as the phone tilts up toward the face the y axis points at the sky, its horizontal part shrinks to
 * noise and, past vertical, flips by 180 degrees: the arrow pointed backwards mid-walk. The forward direction of a phone
 * in front of you is y when flat and -z (out of the back) when upright, so the horizontal part of (y - z) is forward
 * at every tilt from flat to beyond upright. Clockwise from north, radians; null when it is undefined (face down).
 */
object ForwardAzimuth {
    fun fromMatrix(r: FloatArray): Double? {
        require(r.size >= 9)
        val east = (r[1] - r[2]).toDouble()
        val north = (r[4] - r[5]).toDouble()
        if (hypot(east, north) < 0.2) return null
        return atan2(east, north)
    }
}

/** Gated compass fusion settings: the absolute compass may only nudge the heading bias while these hold. */
data class CompassGateConfig(
    /** Earth's field where the building is, microtesla (25–65 worldwide; about 45–50 in Pakistan). */
    val expectedMicroTesla: Double = 47.0,
    val toleranceMicroTesla: Double = 12.0,
    /** The magnitude must be this steady (standard deviation) over [windowSeconds]: steel nearby makes it wander. */
    val maxStdMicroTesla: Double = 2.5,
    val windowSeconds: Double = 2.0,
    val minimumSamples: Int = 5,
    /** SensorManager accuracy: 2 = medium. */
    val minimumAccuracy: Int = 2,
    /** Share of the gap closed per accepted step: slow, so one disturbed patch cannot swing the heading. */
    val gainPerStep: Double = 0.03,
    /** A compass this far from the particles' heading is not trusted at all (disturbance, not drift). */
    val maxErrorRadians: Double = 45.0 * PI / 180.0,
)

/**
 * Accepts the absolute compass only while the magnetic field magnitude is steady and near Earth's expected value and
 * Android rates the compass at least medium. Indoors (steel, wiring) the field magnitude moves or sits far off, and the
 * azimuth with it, so the compass is then rejected.
 */
class CompassFusionGate(private val config: CompassGateConfig = CompassGateConfig()) {
    private val magnitudes = ArrayDeque<Pair<Long, Double>>()

    fun onMagneticField(timestampNanos: Long, x: Double, y: Double, z: Double) {
        val m = sqrt(x * x + y * y + z * z)
        if (!m.isFinite()) return
        magnitudes.addLast(timestampNanos to m)
        val window = (config.windowSeconds * 1e9).toLong()
        while (magnitudes.isNotEmpty() && timestampNanos - magnitudes.first().first > window) magnitudes.removeFirst()
    }

    /** Why the compass is rejected now, or null when it may be blended. */
    fun rejection(nowNanos: Long, accuracy: Int): String? {
        if (accuracy < config.minimumAccuracy) return "compass accuracy low"
        val window = (config.windowSeconds * 1e9).toLong()
        val recent = magnitudes.filter { nowNanos - it.first in 0..window }.map { it.second }
        if (recent.size < config.minimumSamples) return "no recent magnetometer readings"
        val mean = recent.average()
        val std = sqrt(recent.sumOf { (it - mean) * (it - mean) } / recent.size)
        if (abs(mean - config.expectedMicroTesla) > config.toleranceMicroTesla)
            return String.format(java.util.Locale.ROOT, "field %.0f µT is not Earth's", mean)
        if (std > config.maxStdMicroTesla) return "field unsteady"
        return null
    }

    fun open(nowNanos: Long, accuracy: Int): Boolean = rejection(nowNanos, accuracy) == null

    val gainPerStep: Double get() = config.gainPerStep
    val maxErrorRadians: Double get() = config.maxErrorRadians

    fun reset() = magnitudes.clear()
}

/** Low turn rate: the last [steps] step headings all lie within [toleranceRadians] of their mean. */
class StraightWalkDetector(private val steps: Int = 4, private val toleranceRadians: Double = 8.0 * PI / 180.0) {
    private val headings = ArrayDeque<Double>()

    fun onStep(headingRadians: Double) {
        headings.addLast(headingRadians)
        while (headings.size > steps) headings.removeFirst()
    }

    val straight: Boolean get() {
        if (headings.size < steps) return false
        val mean = atan2(headings.sumOf { sin(it) }, headings.sumOf { cos(it) })
        return headings.all { abs(normalizeRadians(it - mean)) <= toleranceRadians }
    }

    fun reset() = headings.clear()
}

/** The directions (radians, modulo π) of corridor walls and walkable-area edges near a point. */
object CorridorAxes {
    fun near(floor: MapFloor, point: MetricPoint, radiusMetres: Double = 4.0, minimumLengthMetres: Double = 2.0): List<Double> {
        val segments = floor.walkableRegions.flatMap { it.edges } + floor.walls.map { it.segment }
        val axes = mutableListOf<Double>()
        segments.filter { it.length >= minimumLengthMetres && MetricGeometry.project(point, it).distanceMetres <= radiusMetres }
            .sortedByDescending { it.length }
            .forEach { s ->
                val angle = atan2(s.end.y - s.start.y, s.end.x - s.start.x)
                if (axes.none { abs(normalizeRadians(2 * (it - angle))) < 2 * 5.0 * PI / 180.0 }) axes += angle
            }
        return axes
    }

    /**
     * The [near] axes that belong to a real corridor: the walkable width across the walking direction (wall or walkable
     * edge on both sides of [point], measured perpendicular to the axis) is under [maxWidthMetres]. In a wide hall or
     * open area the long edges are far away and walking straight says nothing about the building's axes, so none apply.
     */
    fun alignmentAxes(floor: MapFloor, point: MetricPoint, maxWidthMetres: Double = MAX_CORRIDOR_WIDTH_METRES): List<Double> =
        near(floor, point).filter { axis -> (widthAcross(floor, point, axis) ?: Double.POSITIVE_INFINITY) < maxWidthMetres }

    /** Distance to the nearest wall or walkable edge on each side of [point], perpendicular to [axisRadians], summed; null when a side is open. */
    fun widthAcross(floor: MapFloor, point: MetricPoint, axisRadians: Double, searchMetres: Double = 6.0): Double? {
        val segments = floor.walkableRegions.flatMap { it.edges } + floor.walls.map { it.segment }
        val left = nearestHit(segments, point, axisRadians + PI / 2, searchMetres) ?: return null
        val right = nearestHit(segments, point, axisRadians - PI / 2, searchMetres) ?: return null
        return left + right
    }

    /** Distance along a ray from [origin] to the first segment it crosses, within [maxMetres]. */
    private fun nearestHit(segments: List<MetricSegment>, origin: MetricPoint, angleRadians: Double, maxMetres: Double): Double? {
        val rx = cos(angleRadians); val ry = sin(angleRadians)
        var best: Double? = null
        for (s in segments) {
            val sx = s.end.x - s.start.x; val sy = s.end.y - s.start.y
            val denominator = rx * sy - ry * sx
            if (abs(denominator) < 1e-12) continue // parallel
            val qx = s.start.x - origin.x; val qy = s.start.y - origin.y
            val t = (qx * sy - qy * sx) / denominator
            val u = (qx * ry - qy * rx) / denominator
            if (t < 0.0 || t > maxMetres || u < 0.0 || u > 1.0) continue
            if (best == null || t < best) best = t
        }
        return best
    }

    /** Corridor alignment applies only where the walkable width is under this. */
    const val MAX_CORRIDOR_WIDTH_METRES = 3.0
}

/**
 * Wi-Fi track heading: over a stretch of at least [minimumWifiMetres], compares the direction the confident Wi-Fi fixes
 * moved with the direction the steps moved (PDR with the current bias). When both stretches are straight and they
 * consistently disagree by [minimumErrorRadians]..[maximumErrorRadians], [onWifiFix] returns a bias correction
 * ([gain] of the gap) and starts over.
 */
class WifiTrackHeading(
    private val minimumWifiMetres: Double = 15.0,
    private val minimumPdrMetres: Double = 6.0,
    private val minimumFixes: Int = 4,
    private val minimumStraightness: Double = 0.7,
    private val minimumErrorRadians: Double = 20.0 * PI / 180.0,
    private val maximumErrorRadians: Double = 90.0 * PI / 180.0,
    private val gain: Double = 0.25,
) {
    private data class Fix(val wifi: MetricPoint, val pdrX: Double, val pdrY: Double, val pdrPath: Double)
    private val fixes = ArrayDeque<Fix>()
    private var pdrX = 0.0
    private var pdrY = 0.0
    private var pdrPath = 0.0

    /** One accepted step of [strideMetres] along [headingRadians] (the measured heading plus the cloud's bias). */
    fun onStep(strideMetres: Double, headingRadians: Double) {
        pdrX += strideMetres * cos(headingRadians); pdrY += strideMetres * sin(headingRadians); pdrPath += strideMetres
    }

    /** A confident fresh Wi-Fi fix on the tracked floor; the bias correction (radians) or null. */
    fun onWifiFix(point: MetricPoint): Double? {
        fixes.addLast(Fix(point, pdrX, pdrY, pdrPath))
        while (fixes.size > 12) fixes.removeFirst()
        // Slide the window start forward while the stretch would still be long enough without it.
        while (fixes.size > minimumFixes && fixes[1].wifi.distanceTo(point) >= minimumWifiMetres) fixes.removeFirst()
        if (fixes.size < minimumFixes) return null
        val first = fixes.first()
        val wifiNet = point.distanceTo(first.wifi)
        val wifiPath = fixes.zipWithNext().sumOf { (a, b) -> a.wifi.distanceTo(b.wifi) }
        val dx = pdrX - first.pdrX; val dy = pdrY - first.pdrY
        val pdrNet = hypot(dx, dy)
        val pdrLength = pdrPath - first.pdrPath
        if (wifiNet < minimumWifiMetres || pdrNet < minimumPdrMetres) return null
        if (wifiNet / wifiPath.coerceAtLeast(1e-9) < minimumStraightness || pdrNet / pdrLength.coerceAtLeast(1e-9) < minimumStraightness) return null
        val error = normalizeRadians(atan2(point.y - first.wifi.y, point.x - first.wifi.x) - atan2(dy, dx))
        if (abs(error) < minimumErrorRadians || abs(error) > maximumErrorRadians) return null
        reset()
        return gain * error
    }

    /** After a floor change, relocalisation or a long pause in Wi-Fi: the old stretch no longer compares. */
    fun reset() { fixes.clear(); pdrX = 0.0; pdrY = 0.0; pdrPath = 0.0 }
}
