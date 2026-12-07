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

/** Confirm on the first fresh estimate inside the room or within walking distance, then latch until reset. */
class ArrivalDetector {
    private var arrived = false

    fun reset() { arrived = false }

    fun update(input: ArrivalInput): ArrivalState {
        if (arrived) return ArrivalState.ARRIVED
        if (input.trackingPaused || input.floorId != input.destinationFloorId) return ArrivalState.NONE
        val estimateAt = input.estimateEpochMillis ?: return ArrivalState.NONE
        if (input.nowMillis - estimateAt !in 0..FRESH_MILLIS) return ArrivalState.NONE
        // Room membership is direct evidence of arrival. Outside the room, use the walkable route.
        val nearOnRoute = input.remainingRouteMetres?.let { it in 0.0..ARRIVAL_ROUTE_METRES } == true
        if (!input.insideDestinationRoom && !nearOnRoute) return ArrivalState.NONE
        arrived = true
        return ArrivalState.ARRIVED
    }

    companion object {
        const val ARRIVAL_ROUTE_METRES = 3.0
        const val FRESH_MILLIS = 5_000L
        const val AUTO_END_MILLIS = 30_000L
    }
}
