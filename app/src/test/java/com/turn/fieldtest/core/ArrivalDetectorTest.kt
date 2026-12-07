package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ArrivalDetectorTest {
    private fun at(
        remaining: Double?, now: Long = 10_000, estimateAt: Long? = now,
        floor: String? = "f1", paused: Boolean = false, insideRoom: Boolean = false,
    ) = ArrivalInput(now, floor, "f1", estimateAt, remaining, paused, insideRoom)

    @Test fun firstFreshEstimateWithinThreeWalkingMetresArrives() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(3.01)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(3.0, now = 10_001)))
    }

    @Test fun startingAtTheDestinationAlsoConfirmsImmediately() {
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().update(at(0.0)))
    }

    @Test fun beingInsideTheRoomArrivesEvenWithoutAPathBackToTheEntrance() {
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().update(at(null, insideRoom = true)))
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().update(at(7.0, insideRoom = true)))
    }

    @Test fun roomMembershipStillRequiresAFreshEstimateOnTheConfirmedFloor() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(null, floor = "f2", insideRoom = true)))
        assertEquals(ArrivalState.NONE, detector.update(at(null, estimateAt = 4_999L, insideRoom = true)))
        assertEquals(ArrivalState.NONE, detector.update(at(null, paused = true, insideRoom = true)))
    }

    @Test fun missingOrInvalidRouteCannotConfirmArrival() {
        val detector = ArrivalDetector()
        listOf(null, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach {
            assertEquals(ArrivalState.NONE, detector.update(at(it)))
        }
    }

    @Test fun aNearbyDestinationAcrossAWallIsNotArrivalWhenTheRouteIsLonger() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(9.0)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(2.6, now = 12_000)))
    }

    @Test fun wrongOrUnknownFloorDoesNotArrive() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, floor = "f2")))
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, floor = null)))
    }

    @Test fun staleMissingAndFutureDatedEstimatesDoNotArrive() {
        val detector = ArrivalDetector()
        listOf(4_999L, null, 10_001L).forEach {
            assertEquals(ArrivalState.NONE, detector.update(at(1.0, estimateAt = it)))
        }
    }

    @Test fun pausedTrackingMustResumeBeforeArrival() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, paused = true)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0, now = 10_001)))
    }

    @Test fun arrivalStaysLatchedUntilResetForTheNextDestination() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(10.0, now = 11_000)))
        detector.reset()
        assertEquals(ArrivalState.NONE, detector.update(at(10.0, now = 11_001)))
    }
}
