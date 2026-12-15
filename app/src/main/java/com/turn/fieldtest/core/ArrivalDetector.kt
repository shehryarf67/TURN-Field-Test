package com.turn.fieldtest.core

enum class ArrivalState { NONE, ARRIVED }

/** One estimate and the distance still to walk to the point connected to the destination. */
data class ArrivalInput(
    val nowMillis: Long,
    val floorId: String?,
    val destinationFloorId: String,
    val estimateEpochMillis: Long?,
    val remainingRouteMetres: Double?,
    val trackingPaused: Boolean,
    val insideDestinationRoom: Boolean = false,
)

/**
 * Confirm after two consecutive fresh estimates, at least [CONFIRM_GAP_MILLIS] apart, inside the room or within
 * walking distance, then latch until reset. Any non-qualifying update restarts the count.
 */
class ArrivalDetector {
    private var arrived = false
    private var firstQualifyingMillis: Long? = null

    /** True once a first qualifying estimate was seen and arrival is not yet confirmed: the 1 Hz tick may then confirm it. */
    val hasPendingHit: Boolean get() = !arrived && firstQualifyingMillis != null

    fun reset() { arrived = false; firstQualifyingMillis = null }

    fun update(input: ArrivalInput): ArrivalState {
        if (arrived) return ArrivalState.ARRIVED
        if (!qualifies(input)) { firstQualifyingMillis = null; return ArrivalState.NONE }
        val first = firstQualifyingMillis
        // A first hit older than the freshness window (e.g. kept through a lost-filter gap) does not count: start again.
        if (first == null || input.nowMillis - first > FRESH_MILLIS) { firstQualifyingMillis = input.nowMillis; return ArrivalState.NONE }
        if (input.nowMillis - first < CONFIRM_GAP_MILLIS) return ArrivalState.NONE
        arrived = true
        return ArrivalState.ARRIVED
    }

    private fun qualifies(input: ArrivalInput): Boolean {
        if (input.trackingPaused || input.floorId != input.destinationFloorId) return false
        val estimateAt = input.estimateEpochMillis ?: return false
        if (input.nowMillis - estimateAt !in 0..FRESH_MILLIS) return false
        // Room membership is direct evidence of arrival. Outside the room, use the walkable route.
        val nearOnRoute = input.remainingRouteMetres?.let { it in 0.0..ARRIVAL_ROUTE_METRES } == true
        return input.insideDestinationRoom || nearOnRoute
    }

    companion object {
        const val ARRIVAL_ROUTE_METRES = 3.0
        const val FRESH_MILLIS = 5_000L
        const val CONFIRM_GAP_MILLIS = 1_000L
        const val AUTO_END_MILLIS = 30_000L
    }
}
