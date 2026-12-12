package com.turn.fieldtest.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Tunables of the building presence check (Diagnostics overrides: presence.*). */
@Serializable
data class PresenceConfig(
    /** While tracking: this many fresh scans in a row that do not look like the building pause guidance. */
    val emptyScansToLeave: Int = 3,
    /** A scan looks like the building only with at least this many strong live networks known from its fingerprints. */
    val sharedBssidsToReturn: Int = 3,
    /** Fewer known networks than this: the building has no usable Wi-Fi recording, so presence cannot be decided. */
    val minimumKnownBssids: Int = 3,
    /** Default radius around the building's GPS location. */
    val defaultRadiusMetres: Double = 300.0,
    /** Fresh scans in a row that look like the building before tracking starts (or resumes). */
    val presentScansToEnter: Int = 2,
    /** Live networks at least this strong count as "strong". */
    val strongRssiDbm: Int = -80,
    /** At least this share of the strong live networks must be known from the building's fingerprints. */
    val minimumKnownShare: Double = 0.3,
    /** The best fingerprint match must be within the matcher's normal threshold (its "unlike the database" limit). */
    val maximumMatchDistanceDb: Double = 35.0,
) {
    init {
        require(emptyScansToLeave in 1..20)
        require(sharedBssidsToReturn in 1..20)
        require(minimumKnownBssids >= 1)
        require(defaultRadiusMetres > 0.0)
        require(presentScansToEnter in 1..10)
        require(minimumKnownShare in 0.0..1.0)
        require(maximumMatchDistanceDb > 0.0)
    }
}

/** CHECKING until fresh scans decide; tracking runs only IN_BUILDING. */
enum class PresenceState { CHECKING, IN_BUILDING, OUT_OF_BUILDING }

/** Why the state changed, for the banner and the floor-change log. */
data class PresenceChange(val state: PresenceState, val reason: String)

/** What one fresh scan says about being in the building. */
data class PresenceScan(val strong: Int, val knownStrong: Int, val bestMatchDistanceDb: Double?, val present: Boolean) {
    val knownShare: Double get() = if (strong == 0) 0.0 else knownStrong.toDouble() / strong
    fun describe(): String = String.format(java.util.Locale.ROOT, "%d of %d strong networks known, best match %s",
        knownStrong, strong, bestMatchDistanceDb?.takeIf { it.isFinite() }?.let { String.format(java.util.Locale.ROOT, "%.0f dB", it) } ?: "none")
}

/**
 * A firm decision on whether you are in the building, from Wi-Fi alone. One scan looks like the building when at least
 * [PresenceConfig.sharedBssidsToReturn] of its strong networks (≥ [PresenceConfig.strongRssiDbm]) are known from the
 * building's fingerprints, they are at least [PresenceConfig.minimumKnownShare] of the strong ones, and the best
 * fingerprint match is within [PresenceConfig.maximumMatchDistanceDb]. The session starts CHECKING: tracking waits for
 * [PresenceConfig.presentScansToEnter] such scans in a row; the same number of scans that do not look like it decides
 * OUT_OF_BUILDING ("TURN can't track you here"). While IN_BUILDING, [PresenceConfig.emptyScansToLeave] in a row pause
 * guidance; [PresenceConfig.presentScansToEnter] in a row resume it. A GPS fix far from the building also decides out.
 * [active] is false when the check is off (Demo) or the building has fewer than [PresenceConfig.minimumKnownBssids]
 * known networks (the caller then asks for a Wi-Fi recording first); an inactive tracker stays IN_BUILDING.
 */
class BuildingPresenceTracker(knownBssids: Set<String>, private val config: PresenceConfig = PresenceConfig(), enabled: Boolean = true) {
    private val known = knownBssids.map { it.trim().lowercase() }.toSet()
    val active: Boolean = enabled && known.size >= config.minimumKnownBssids
    val knownCount: Int get() = known.size
    var state: PresenceState = if (active) PresenceState.CHECKING else PresenceState.IN_BUILDING
        private set
    var lastScan: PresenceScan? = null
        private set
    private var presentRun = 0
    private var absentRun = 0

    /** Judges one fresh scan (BSSID, RSSI dBm) with its best fingerprint match distance (null: no match). */
    fun judge(accessPoints: List<Pair<String, Int>>, bestMatchDistanceDb: Double?): PresenceScan {
        val strong = accessPoints.filter { it.second >= config.strongRssiDbm }.map { it.first.trim().lowercase() }.toSet()
        val knownStrong = strong.count { it in known }
        val share = if (strong.isEmpty()) 0.0 else knownStrong.toDouble() / strong.size
        val present = knownStrong >= config.sharedBssidsToReturn && share >= config.minimumKnownShare &&
            bestMatchDistanceDb != null && bestMatchDistanceDb.isFinite() && bestMatchDistanceDb <= config.maximumMatchDistanceDb
        return PresenceScan(strong.size, knownStrong, bestMatchDistanceDb, present)
    }

    /** One fresh live scan; returns the change it caused, if any. */
    fun onScan(accessPoints: List<Pair<String, Int>>, bestMatchDistanceDb: Double?): PresenceChange? {
        // A scan that heard nothing at all is a failed scan, not another place: it neither counts nor resets.
        if (!active || accessPoints.isEmpty()) return null
        val scan = judge(accessPoints, bestMatchDistanceDb).also { lastScan = it }
        if (scan.present) { presentRun++; absentRun = 0 } else { absentRun++; presentRun = 0 }
        val leave = if (state == PresenceState.CHECKING) config.presentScansToEnter else config.emptyScansToLeave
        return when {
            state != PresenceState.IN_BUILDING && presentRun >= config.presentScansToEnter ->
                change(PresenceState.IN_BUILDING, "building Wi-Fi on $presentRun scans (${scan.describe()})")
            state != PresenceState.OUT_OF_BUILDING && absentRun >= leave ->
                change(PresenceState.OUT_OF_BUILDING, "not the building's Wi-Fi on $absentRun scans (${scan.describe()})")
            else -> null
        }
    }

    /** A GPS fix [distanceMetres] from the building with [accuracyMetres]: clearly outside [radiusMetres] switches out. */
    fun onLocation(distanceMetres: Double, accuracyMetres: Double, radiusMetres: Double): PresenceChange? {
        if (!active || state == PresenceState.OUT_OF_BUILDING || !gpsOutside(distanceMetres, accuracyMetres, radiusMetres)) return null
        return change(PresenceState.OUT_OF_BUILDING, String.format(java.util.Locale.ROOT, "GPS %.0f m away (±%.0f m)", distanceMetres, accuracyMetres))
    }

    /** "Retry": check again from scratch with the next fresh scans. */
    fun retry(): PresenceChange? {
        if (!active || state == PresenceState.IN_BUILDING) return null
        return change(PresenceState.CHECKING, "checking again")
    }

    private fun change(next: PresenceState, reason: String): PresenceChange {
        state = next; presentRun = 0; absentRun = 0
        return PresenceChange(next, reason)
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
