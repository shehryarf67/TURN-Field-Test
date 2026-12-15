package com.turn.fieldtest.core

/** What Diagnostics shows about how well live tracking is being fed (one-minute window). */
data class LiveHealthSnapshot(
    /** Scans in the last minute, scaled to a minute; null until [LiveHealthTracker.MIN_REPORT_MILLIS] of walking has passed. */
    val scansPerMinute: Double?,
    val freshScans: Int,
    val staleScans: Int,
    /** Mean number of access points shared with the best-matching saved spots; null before the first match. */
    val meanMatchedAccessPoints: Double?,
    /** Mean Wi-Fi match distance in dB (lower is a better match); null before the first match. */
    val meanMatchDistanceDb: Double?,
    /** Share of detected steps (last minute) that moved the position (0..1); null before the first step or the first 30 s. */
    val stepAcceptance: Double?,
    /** Every step since the walk started (not windowed): used by the replay summary and the session zip. */
    val totalStepsSeen: Int,
    val totalStepsAccepted: Int,
    /** Steps detected in the last minute. */
    val stepsSeen: Int,
    /** How long the newest sensor reading waited before it was processed. */
    val processingDelayMillis: Long?,
)

/** Rolling counters behind [LiveHealthSnapshot]; the caller serialises access (the live event lock). */
class LiveHealthTracker(private val windowMillis: Long = 60_000L) {
    private class Scan(val atMillis: Long, val fresh: Boolean)
    private class Match(val atMillis: Long, val accessPoints: Int, val distanceDb: Double?)
    private class Step(val atMillis: Long, val accepted: Boolean)
    private val scans = ArrayDeque<Scan>()
    private val matches = ArrayDeque<Match>()
    private val steps = ArrayDeque<Step>()
    private var delayMillis: Long? = null
    private var totalSeen = 0
    private var totalAccepted = 0
    private var startedAtMillis: Long? = null

    fun reset() { scans.clear(); matches.clear(); steps.clear(); delayMillis = null; startedAtMillis = null; totalSeen = 0; totalAccepted = 0 }

    private fun touch(nowMillis: Long) { if (startedAtMillis == null) startedAtMillis = nowMillis }

    fun onScan(nowMillis: Long, fresh: Boolean) { touch(nowMillis); scans.addLast(Scan(nowMillis, fresh)); trim(nowMillis) }

    fun onMatch(nowMillis: Long, sharedAccessPoints: Int, distanceDb: Double?) {
        touch(nowMillis)
        matches.addLast(Match(nowMillis, sharedAccessPoints, distanceDb?.takeIf { it.isFinite() })); trim(nowMillis)
    }

    /** A detected step; [accepted] is true only when it moved the position. Rejected steps must be reported too. */
    fun onStep(accepted: Boolean, nowMillis: Long) { touch(nowMillis); totalSeen++; if (accepted) totalAccepted++; steps.addLast(Step(nowMillis, accepted)); trim(nowMillis) }

    fun onProcessingDelay(millis: Long) { delayMillis = millis.coerceAtLeast(0L) }

    fun snapshot(nowMillis: Long): LiveHealthSnapshot {
        trim(nowMillis)
        // Every counter uses the same one-minute window; rates stay unreported until enough of it has passed.
        val elapsed = nowMillis - (startedAtMillis ?: nowMillis)
        val enough = elapsed >= MIN_REPORT_MILLIS
        val span = elapsed.coerceIn(MIN_REPORT_MILLIS, windowMillis)
        val distances = matches.mapNotNull { it.distanceDb }
        return LiveHealthSnapshot(
            scansPerMinute = if (enough) scans.size * 60_000.0 / span else null,
            freshScans = scans.count { it.fresh },
            staleScans = scans.count { !it.fresh },
            meanMatchedAccessPoints = matches.takeIf { it.isNotEmpty() }?.map { it.accessPoints }?.average(),
            meanMatchDistanceDb = distances.takeIf { it.isNotEmpty() }?.average(),
            stepAcceptance = if (steps.isEmpty() || !enough) null else steps.count { it.accepted }.toDouble() / steps.size,
            totalStepsSeen = totalSeen, totalStepsAccepted = totalAccepted,
            stepsSeen = steps.size,
            processingDelayMillis = delayMillis,
        )
    }

    private fun trim(nowMillis: Long) {
        while (scans.isNotEmpty() && nowMillis - scans.first().atMillis > windowMillis) scans.removeFirst()
        while (matches.isNotEmpty() && nowMillis - matches.first().atMillis > windowMillis) matches.removeFirst()
        while (steps.isNotEmpty() && nowMillis - steps.first().atMillis > windowMillis) steps.removeFirst()
    }

    companion object { const val MIN_REPORT_MILLIS = 30_000L }
}
