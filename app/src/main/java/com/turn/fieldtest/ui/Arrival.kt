package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.ArrivalInput
import com.turn.fieldtest.core.ArrivalState

/** The arrival card: where you arrived, and when (for the 30 s auto-end and the one-off haptic). */
data class ArrivalUi(val destinationId: String, val name: String, val floorName: String?, val atEpochMillis: Long)

fun arrivedText(name: String) = "You've arrived at $name"
fun alreadyThereText(name: String) = "You're already at $name"

/**
 * Runs the arrival policy on the live estimate of this state for the destination [destinationId] (its point on the
 * tracked floor, or null on another floor). Arrived: the route and guidance stop at once and the card shows; the
 * newly detected arrival is returned so the caller can log it. Already there: "You're already at …", no route.
 */
fun TurnAppState.checkArrival(
    destinationId: String, name: String, floorName: String?, destinationFloorId: String?, destinationPoint: Offset?,
    remainingRouteMetres: Double?, nowMillis: Long,
): ArrivalUi? {
    if (arrival != null) return null
    val distance = realLivePosition?.let { p -> destinationPoint?.let { (p - it).getDistance().toDouble() } }
    val state = arrivalDetector.update(ArrivalInput(nowMillis, realLiveFloorId, destinationFloorId, liveEstimateEpochMillis,
        distance, remainingRouteMetres, realLiveUncertaintyMetres, floorHoldActive))
    destinationReached = false
    return when (state) {
        ArrivalState.ARRIVED -> ArrivalUi(destinationId, name, floorName, nowMillis).also {
            clearRoute(); arrival = it; routeStatus = arrivedText(name)
        }
        ArrivalState.ALREADY_THERE -> { clearRoute(); destinationReached = true; routeStatus = alreadyThereText(name); null }
        ArrivalState.NONE -> null
    }
}

/** A new destination, or navigation started or ended: no card, and the next update starts arrival afresh. */
fun TurnAppState.resetArrival() {
    arrival = null; destinationReached = false; arrivalDetector.reset()
}
