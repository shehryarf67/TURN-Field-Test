package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The arrival check as the 1 Hz tick makes it: ONE call per update with the room and the route distance together. */
class ArrivalCheckTest {
    private val room = MetricPolygon(listOf(MetricPoint(0.0, 0.0), MetricPoint(10.0, 0.0), MetricPoint(10.0, 10.0), MetricPoint(0.0, 10.0)))

    private fun state(x: Float, y: Float, hold: Boolean = false) = TurnAppState().apply {
        liveRunning = true; realLiveInitialized = true; realLivePosition = Offset(x, y); realLiveFloorId = "f"
        liveEstimateEpochMillis = 10_000L; floorHoldActive = hold
    }

    private fun TurnAppState.tick(now: Long, route: Double?, canEndHold: Boolean = false) =
        checkArrival("d", "Room", "Floor", "f", route, now, room, canEndHold)

    @Test fun standingInsideTheRoomFarFromTheNodeConfirmsOnTheTick() {
        val s = state(5f, 5f)
        assertNull(s.tick(10_000, route = 8.0), "first hit")
        assertNotNull(s.tick(11_200, route = 8.0), "the tick confirms from the same, still fresh estimate")
    }

    @Test fun insideTheRoomDuringAFloorHoldConfirmsOnlyWhenTheRoomMayEndTheHold() {
        val blocked = state(5f, 5f, hold = true)
        assertNull(blocked.tick(10_000, 8.0, canEndHold = false)); assertNull(blocked.tick(11_200, 8.0, canEndHold = false))
        val allowed = state(5f, 5f, hold = true)
        assertNull(allowed.tick(10_000, 8.0, canEndHold = true))
        assertNotNull(allowed.tick(11_200, 8.0, canEndHold = true))
    }

    @Test fun justOutsideTheRoomWithinThreeMetresByRouteConfirms() {
        val s = state(12f, 5f)
        assertNull(s.tick(10_000, route = 2.0))
        assertNotNull(s.tick(11_200, route = 2.0))
    }

    @Test fun outsideTheRoomAndFarByRouteNeverConfirms() {
        val s = state(15f, 5f)
        assertNull(s.tick(10_000, route = 9.0)); assertNull(s.tick(11_200, route = 9.0))
        assertEquals(false, s.arrivalDetector.hasPendingHit)
    }
}
