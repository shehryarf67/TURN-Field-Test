package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ArrivalDetectorTest {
    private fun at(
        remaining: Double?, now: Long = 10_000, estimateAt: Long? = now,
        floor: String? = "f1", paused: Boolean = false, insideRoom: Boolean = false,
    ) = ArrivalInput(now, floor, "f1", estimateAt, remaining, paused, insideRoom)

    /** Two consecutive qualifying updates one second apart; returns the result of the second. */
    private fun ArrivalDetector.twice(
        remaining: Double?, now: Long = 10_000, insideRoom: Boolean = false, paused: Boolean = false,
    ): ArrivalState {
        update(at(remaining, now = now, insideRoom = insideRoom, paused = paused))
        return update(at(remaining, now = now + 1_000, insideRoom = insideRoom, paused = paused))
    }

    @Test fun twoFreshEstimatesWithinThreeWalkingMetresArrive() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(3.01)))
        assertEquals(ArrivalState.NONE, detector.update(at(3.0, now = 10_001)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(3.0, now = 11_001)))
    }

    @Test fun oneNoisyHitDoesNotLatch() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0)))
        assertEquals(ArrivalState.NONE, detector.update(at(9.0, now = 11_000)))
        assertEquals(ArrivalState.NONE, detector.update(at(9.0, now = 20_000)))
    }

    @Test fun twoConsecutiveHitsLatch() {
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().twice(0.0))
    }

    @Test fun hitsLessThanOneSecondApartDoNotCount() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0)))
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 10_900)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0, now = 11_000)))
    }

    @Test fun aMissBetweenHitsResetsTheCount() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0)))
        assertEquals(ArrivalState.NONE, detector.update(at(9.0, now = 11_000)))
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 12_000)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0, now = 13_000)))
    }

    @Test fun beingInsideTheRoomArrivesEvenWithoutAPathBackToTheEntrance() {
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().twice(null, insideRoom = true))
        assertEquals(ArrivalState.ARRIVED, ArrivalDetector().twice(7.0, insideRoom = true))
    }

    @Test fun roomMembershipStillRequiresAFreshEstimateOnTheConfirmedFloor() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(null, floor = "f2", insideRoom = true)))
        assertEquals(ArrivalState.NONE, detector.update(at(null, now = 11_000, floor = "f2", insideRoom = true)))
        assertEquals(ArrivalState.NONE, detector.update(at(null, estimateAt = 4_999L, insideRoom = true)))
        assertEquals(ArrivalState.NONE, detector.twice(null, paused = true, insideRoom = true))
    }

    @Test fun missingOrInvalidRouteCannotConfirmArrival() {
        val detector = ArrivalDetector()
        listOf(null, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach {
            assertEquals(ArrivalState.NONE, detector.twice(it))
        }
    }

    @Test fun aNearbyDestinationAcrossAWallIsNotArrivalWhenTheRouteIsLonger() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(9.0)))
        assertEquals(ArrivalState.NONE, detector.update(at(2.6, now = 12_000)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(2.6, now = 13_000)))
    }

    @Test fun wrongOrUnknownFloorDoesNotArrive() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, floor = "f2")))
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, now = 11_000, floor = "f2")))
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, floor = null)))
        assertEquals(ArrivalState.NONE, detector.update(at(0.5, now = 11_000, floor = null)))
    }

    @Test fun staleMissingAndFutureDatedEstimatesDoNotArrive() {
        val detector = ArrivalDetector()
        listOf(4_999L, null, 10_001L).forEach {
            assertEquals(ArrivalState.NONE, detector.update(at(1.0, estimateAt = it)))
            assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 11_000, estimateAt = it)))
        }
    }

    @Test fun pausedTrackingMustResumeBeforeArrival() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, paused = true)))
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 10_001)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0, now = 11_001)))
    }

    @Test fun arrivalStaysLatchedUntilResetForTheNextDestination() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.ARRIVED, detector.twice(1.0))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(10.0, now = 13_000)))
        detector.reset()
        assertEquals(ArrivalState.NONE, detector.update(at(10.0, now = 13_001)))
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 14_000)))
    }

    @Test fun stoppingTwoStepsInsideTheZoneConfirmsFromTheTickWithinTwoSeconds() {
        val detector = ArrivalDetector()
        // The last fresh estimate lands at t=10 s (a first hit); the user then stops, so no newer estimate arrives.
        assertEquals(ArrivalState.NONE, detector.update(at(2.0, now = 10_000, estimateAt = 10_000)))
        assertEquals(true, detector.hasPendingHit)
        // The 1 Hz tick reuses that estimate (under 5 s old): confirm once a second has passed.
        assertEquals(ArrivalState.NONE, detector.update(at(2.0, now = 10_500, estimateAt = 10_000)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(2.0, now = 11_500, estimateAt = 10_000)))
        assertEquals(false, detector.hasPendingHit)
    }

    @Test fun anEstimateOlderThanFiveSecondsDoesNotConfirmTheTickHit() {
        val detector = ArrivalDetector()
        detector.update(at(2.0, now = 10_000, estimateAt = 10_000))
        assertEquals(ArrivalState.NONE, detector.update(at(2.0, now = 15_500, estimateAt = 10_000)))
        assertEquals(false, detector.hasPendingHit)
    }

    @Test fun aFirstHitOlderThanFiveSecondsRestartsTheCount() {
        val detector = ArrivalDetector()
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 10_000)))
        // Nothing checked arrival for 20 s (e.g. the filter was lost); the next hit starts a new count.
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, now = 30_000)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(1.0, now = 31_000)))
    }
}
