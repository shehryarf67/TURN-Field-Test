package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.ArrivalInput
import com.turn.fieldtest.core.ArrivalState
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon

/** Confirmation holds the position and floor of the estimate that completed this route. */
data class ArrivalUi(
    val destinationId: String,
    val name: String,
    val floorName: String?,
    val atEpochMillis: Long,
    val position: Offset,
    val floorId: String,
)

fun arrivedText(name: String) = "You've arrived at $name"

/** Returns a new confirmation once and removes route guidance in the same update. */
fun TurnAppState.checkArrival(
    destinationId: String, name: String, floorName: String?, destinationFloorId: String,
    remainingRouteMetres: Double?, nowMillis: Long, destinationRoom: MetricPolygon? = null,
    roomArrivalCanEndHold: Boolean = false,
): ArrivalUi? {
    if (arrival != null || !liveRunning || !realLiveInitialized) return null
    val position = realLivePosition ?: return null
    val insideRoom = destinationRoom?.contains(
        MetricPoint(position.x.toDouble(), position.y.toDouble()), includeBoundary = false,
    ) == true
    val blockedByHold = floorHoldActive && !(insideRoom && roomArrivalCanEndHold)
    val result = arrivalDetector.update(ArrivalInput(
        nowMillis, realLiveFloorId, destinationFloorId, liveEstimateEpochMillis, remainingRouteMetres,
        trackingPaused = blockedByHold || outOfBuilding || liveLastKnown || liveOffMap,
        insideDestinationRoom = insideRoom,
    ))
    if (result != ArrivalState.ARRIVED) return null
    return ArrivalUi(destinationId, name, floorName, nowMillis, position, destinationFloorId).also {
        clearRoute()
        arrival = it
        routeStatus = arrivedText(name)
    }
}

fun TurnAppState.resetArrival() {
    arrival = null
    arrivalDetector.reset()
}
