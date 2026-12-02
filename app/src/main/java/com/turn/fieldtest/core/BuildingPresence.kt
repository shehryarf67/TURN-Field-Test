package com.turn.fieldtest.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Tunables of the "Check I'm in the building" presence check (Diagnostics overrides: presence.*). */
@Serializable
data class PresenceConfig(
    /**
     * This many live scans in a row that heard networks, but none of the building's (at any strength), mean you have
     * left. One known network, however weak, means you are still in or near the building.
     */
    val emptyScansToLeave: Int = 3,
    /** Coming back needs a scan with this many known networks (the live matcher's minimum), or all of them if fewer. */
    val sharedBssidsToReturn: Int = 3,
    /** Fewer known networks than this (e.g. a building with almost no Wi-Fi recorded) keeps the check inactive. */
    val minimumKnownBssids: Int = 3,
    /** Default radius around the building's GPS location. */
    val defaultRadiusMetres: Double = 300.0,
) {
    init {
        require(emptyScansToLeave in 1..20)
        require(sharedBssidsToReturn in 1..20)
        require(minimumKnownBssids >= 1)
        require(defaultRadiusMetres > 0.0)
    }
}

enum class PresenceState { IN_BUILDING, OUT_OF_BUILDING }

/** Why the state changed, for the banner and the floor-change log. */
data class PresenceChange(val state: PresenceState, val reason: String)

/**
 * Notices when live tracking runs outside the building (at home the dot would otherwise wander over the C block map):
 * [PresenceConfig.emptyScansToLeave] scans in a row that heard networks but none of the building's known ones (at any
 * strength) switch to OUT_OF_BUILDING; a scan hearing [PresenceConfig.sharedBssidsToReturn] of them switches back. A
 * GPS fix far from the building's location also switches out. Inactive (never changes state) when the check is off or
 * fewer than [PresenceConfig.minimumKnownBssids] networks are known, so behaviour is then exactly as before.
 */
class BuildingPresenceTracker(knownBssids: Set<String>, private val config: PresenceConfig = PresenceConfig(), enabled: Boolean = true) {
    private val known = knownBssids.map { it.lowercase() }.toSet()
    val active: Boolean = enabled && known.size >= config.minimumKnownBssids
    val knownCount: Int get() = known.size
    var state: PresenceState = PresenceState.IN_BUILDING
        private set
    private var emptyScans = 0

    /** One fresh live scan (BSSID, RSSI dBm); returns the change it caused, if any. */
    fun onScan(accessPoints: List<Pair<String, Int>>): PresenceChange? {
        // A scan that heard nothing at all is a failed scan, not another place: it neither counts nor resets.
        if (!active || accessPoints.isEmpty()) return null
        val heard = accessPoints.map { it.first.lowercase() }.filter { it in known }.toSet()
        return when (state) {
            PresenceState.IN_BUILDING -> {
                emptyScans = if (heard.isEmpty()) emptyScans + 1 else 0
                if (emptyScans >= config.emptyScansToLeave) {
                    state = PresenceState.OUT_OF_BUILDING
                    PresenceChange(state, "no known Wi-Fi in $emptyScans scans")
                } else null
            }
            PresenceState.OUT_OF_BUILDING -> if (heard.size >= minOf(config.sharedBssidsToReturn, known.size)) {
                state = PresenceState.IN_BUILDING; emptyScans = 0
                PresenceChange(state, "${heard.size} known Wi-Fi networks seen again")
            } else null
        }
    }

    /** A GPS fix [distanceMetres] from the building with [accuracyMetres]: clearly outside [radiusMetres] switches out. */
    fun onLocation(distanceMetres: Double, accuracyMetres: Double, radiusMetres: Double): PresenceChange? {
        if (!active || state == PresenceState.OUT_OF_BUILDING || !gpsOutside(distanceMetres, accuracyMetres, radiusMetres)) return null
        state = PresenceState.OUT_OF_BUILDING; emptyScans = 0
        return PresenceChange(state, String.format(java.util.Locale.ROOT, "GPS %.0f m away (±%.0f m)", distanceMetres, accuracyMetres))
    }

    /** "I'm in the building": the user overrides the check until it is triggered again. */
    fun confirmInside(): PresenceChange? {
        if (state == PresenceState.IN_BUILDING) return null
        state = PresenceState.IN_BUILDING; emptyScans = 0
        return PresenceChange(state, "confirmed by you")
    }

    companion object {
        /** Clearly outside only when even the edge of the fix's accuracy circle lies beyond the radius. */
        fun gpsOutside(distanceMetres: Double, accuracyMetres: Double, radiusMetres: Double): Boolean =
            distanceMetres.isFinite() && distanceMetres > radiusMetres + accuracyMetres.coerceAtLeast(0.0)

        /** Great-circle distance in metres between two WGS84 points. */
        fun distanceMetres(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_008.8
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dp = p2 - p1; val dl = Math.toRadians(lng2 - lng1)
            val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * r * atan2(sqrt(a), sqrt(1 - a))
        }
    }
}
