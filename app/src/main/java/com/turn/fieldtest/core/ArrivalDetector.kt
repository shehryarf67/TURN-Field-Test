package com.turn.fieldtest.core

/** What [ArrivalDetector] says after a position update. */
enum class ArrivalState {
    /** Still on the way (or arrival cannot be judged now). */
    NONE,
    /** Navigation started within the arrival radius: "You're already at …", no arrival card yet. */
    ALREADY_THERE,
    /** Arrived; stays until [ArrivalDetector.reset] (walking away does not undo it). */
    ARRIVED,
}

/** One position update as the arrival policy sees it. Distances in metres, times in epoch millis. */
data class ArrivalInput(
    val nowMillis: Long,
    /** The tracked (confirmed) floor and the destination's floor. */
    val floorId: String?,
    val destinationFloorId: String?,
    /** When the shown estimate was last refreshed by a real position update (null: none yet). */
    val estimateEpochMillis: Long?,
    /** Straight-line distance from the estimate to the destination point (null: unknown). */
    val distanceToDestinationMetres: Double?,
    /** Walking distance left on the route (null: no route). */
    val remainingRouteMetres: Double?,
    /** The estimate's uncertainty radius (null: unknown). */
    val uncertaintyMetres: Double?,
    /** A floor-change hold is active: never arrived while it lasts. */
    val holdActive: Boolean,
)

/**
 * Destination-arrival policy (field test: navigation kept running at the destination). Pure: no clock, no Android.
 * Arrived when, on the destination floor with a fresh estimate, the estimate is within [radiusFor] of the destination
 * or the route has at most [ARRIVAL_ROUTE_METRES] left, for [CONSECUTIVE_UPDATES] distinct position updates or
 * [DWELL_MILLIS]. Never during a floor-change hold; a start already inside gives [ArrivalState.ALREADY_THERE] for
 * the first [ALREADY_THERE_MILLIS] instead. [ArrivalState.ARRIVED] latches until [reset].
 */
class ArrivalDetector {
    private var startMillis: Long? = null
    private var alreadyThere = false
    private var arrived = false
    private var insideSince: Long? = null
    private var insideUpdates = 0
    private var lastCountedEstimate: Long? = null

    /** Forgets everything: a new destination, or navigation started or ended. The next update is the start. */
    fun reset() {
        startMillis = null; alreadyThere = false; arrived = false
        insideSince = null; insideUpdates = 0; lastCountedEstimate = null
    }

    fun update(input: ArrivalInput): ArrivalState {
        if (arrived) return ArrivalState.ARRIVED
        val first = startMillis == null
        val start = startMillis ?: input.nowMillis.also { startMillis = it }
        val inside = inside(input)
        if (first && inside) alreadyThere = true
        if (alreadyThere && input.nowMillis - start < ALREADY_THERE_MILLIS) { clearDwell(); return ArrivalState.ALREADY_THERE }
        if (!inside) { clearDwell(); return ArrivalState.NONE }
        val since = insideSince ?: input.nowMillis.also { insideSince = it }
        // Housekeeping ticks repeat the same estimate: only a new estimate counts as another update.
        if (input.estimateEpochMillis != lastCountedEstimate) { insideUpdates++; lastCountedEstimate = input.estimateEpochMillis }
        arrived = insideUpdates >= CONSECUTIVE_UPDATES || input.nowMillis - since >= DWELL_MILLIS
        return if (arrived) ArrivalState.ARRIVED else ArrivalState.NONE
    }

    private fun clearDwell() { insideSince = null; insideUpdates = 0; lastCountedEstimate = null }

    private fun inside(input: ArrivalInput): Boolean {
        if (input.holdActive || input.floorId == null || input.floorId != input.destinationFloorId) return false
        val estimateAt = input.estimateEpochMillis ?: return false
        if (input.nowMillis - estimateAt > FRESH_MILLIS) return false
        val near = input.distanceToDestinationMetres?.let { it <= radiusFor(input.uncertaintyMetres) } == true
        val routeDone = input.remainingRouteMetres?.let { it <= ARRIVAL_ROUTE_METRES } == true
        return near || routeDone
    }

    companion object {
        const val ARRIVAL_RADIUS = 3.0
        const val MAX_ARRIVAL_RADIUS = 5.0
        const val ARRIVAL_ROUTE_METRES = 3.0
        const val CONSECUTIVE_UPDATES = 2
        const val DWELL_MILLIS = 2_000L
        const val ALREADY_THERE_MILLIS = 5_000L
        /** An estimate older than this is not fresh enough to say you arrived. */
        const val FRESH_MILLIS = 5_000L
        /** Auto-end after the arrival card stays untouched this long. */
        const val AUTO_END_MILLIS = 30_000L

        /** [ARRIVAL_RADIUS], widened to min(5 m, 1.5 × uncertainty) when the cloud is wide. */
        fun radiusFor(uncertaintyMetres: Double?): Double =
            (1.5 * (uncertaintyMetres ?: 0.0)).coerceIn(ARRIVAL_RADIUS, MAX_ARRIVAL_RADIUS)
    }
}
