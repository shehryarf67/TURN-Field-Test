package com.turn.fieldtest.core

/** What Diagnostics shows about how well live tracking is being fed (one-minute window). */
data class LiveHealthSnapshot(
    val scansPerMinute: Double,
    val freshScans: Int,
    val staleScans: Int,
    /** Mean number of access points shared with the best-matching saved spots; null before the first match. */
    val meanMatchedAccessPoints: Double?,
    /** Mean Wi-Fi match distance in dB (lower is a better match); null before the first match. */
    val meanMatchDistanceDb: Double?,
    /** Share of detected steps that moved the position (0..1); null before the first step. */
    val stepAcceptance: Double?,
    val stepsSeen: Int,
    /** How long the newest sensor reading waited before it was processed. */
    val processingDelayMillis: Long?,
)

/** Rolling counters behind [LiveHealthSnapshot]; the caller serialises access (the live event lock). */
class LiveHealthTracker(private val windowMillis: Long = 60_000L) {
    private class Scan(val atMillis: Long, val fresh: Boolean)
    private class Match(val atMillis: Long, val accessPoints: Int, val distanceDb: Double?)
    private val scans = ArrayDeque<Scan>()
    private val matches = ArrayDeque<Match>()
    private var stepsSeen = 0
    private var stepsAccepted = 0
    private var delayMillis: Long? = null

    fun reset() { scans.clear(); matches.clear(); stepsSeen = 0; stepsAccepted = 0; delayMillis = null }

    fun onScan(nowMillis: Long, fresh: Boolean) { scans.addLast(Scan(nowMillis, fresh)); trim(nowMillis) }

    fun onMatch(nowMillis: Long, sharedAccessPoints: Int, distanceDb: Double?) {
        matches.addLast(Match(nowMillis, sharedAccessPoints, distanceDb?.takeIf { it.isFinite() })); trim(nowMillis)
    }

    fun onStep(accepted: Boolean) { stepsSeen++; if (accepted) stepsAccepted++ }

    fun onProcessingDelay(millis: Long) { delayMillis = millis.coerceAtLeast(0L) }

    fun snapshot(nowMillis: Long): LiveHealthSnapshot {
        trim(nowMillis)
        val span = (nowMillis - (scans.firstOrNull()?.atMillis ?: nowMillis)).coerceIn(15_000L, windowMillis)
        val distances = matches.mapNotNull { it.distanceDb }
        return LiveHealthSnapshot(
            scansPerMinute = scans.size * 60_000.0 / span,
            freshScans = scans.count { it.fresh },
            staleScans = scans.count { !it.fresh },
            meanMatchedAccessPoints = matches.takeIf { it.isNotEmpty() }?.map { it.accessPoints }?.average(),
            meanMatchDistanceDb = distances.takeIf { it.isNotEmpty() }?.average(),
            stepAcceptance = if (stepsSeen == 0) null else stepsAccepted.toDouble() / stepsSeen,
            stepsSeen = stepsSeen,
            processingDelayMillis = delayMillis,
        )
    }

    private fun trim(nowMillis: Long) {
        while (scans.isNotEmpty() && nowMillis - scans.first().atMillis > windowMillis) scans.removeFirst()
        while (matches.isNotEmpty() && nowMillis - matches.first().atMillis > windowMillis) matches.removeFirst()
    }
}
