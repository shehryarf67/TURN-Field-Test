package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ArrivalDetectorTest {
    /** One fresh position update at [t] seconds after navigation started. */
    private fun at(t: Double, distance: Double?, remaining: Double? = 20.0, floor: String = "f1", hold: Boolean = false,
                   uncertainty: Double? = 1.0, estimateAt: Double = t) = ArrivalInput(
        nowMillis = (t * 1000).toLong(), floorId = floor, destinationFloorId = "f1", estimateEpochMillis = (estimateAt * 1000).toLong(),
        distanceToDestinationMetres = distance, remainingRouteMetres = remaining, uncertaintyMetres = uncertainty, holdActive = hold)

    private fun ArrivalDetector.walk(vararg inputs: ArrivalInput) = inputs.map { update(it) }

    @Test fun arrivesThroughTheRadiusAfterTwoUpdates() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(1.0, 2.5), at(2.0, 2.0), at(3.0, 9.0))
        assertEquals(listOf(ArrivalState.NONE, ArrivalState.NONE, ArrivalState.ARRIVED, ArrivalState.ARRIVED), states)
    }

    @Test fun arrivesThroughTheRemainingRoute() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(1.0, 4.0, remaining = 2.5), at(2.0, 4.0, remaining = 2.0))
        assertEquals(ArrivalState.ARRIVED, states.last())
    }

    @Test fun aSingleNoisyUpdateDoesNotArrive() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(1.0, 1.0), at(2.0, 12.0), at(3.0, 2.0), at(4.0, 11.0))
        assertEquals(List(5) { ArrivalState.NONE }, states)
    }

    @Test fun housekeepingTicksOfTheSameEstimateNeedTwoSeconds() {
        val detector = ArrivalDetector()
        detector.update(at(0.0, 20.0))
        assertEquals(ArrivalState.NONE, detector.update(at(1.0, 2.0)))
        assertEquals(ArrivalState.NONE, detector.update(at(2.0, 2.0, estimateAt = 1.0)))
        assertEquals(ArrivalState.ARRIVED, detector.update(at(3.0, 2.0, estimateAt = 1.0)))
    }

    @Test fun theWrongFloorDoesNotArrive() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(1.0, 0.5, remaining = 0.5, floor = "f2"), at(2.0, 0.5, remaining = 0.5, floor = "f2"))
        assertEquals(ArrivalState.NONE, states.last())
    }

    @Test fun aStaleEstimateDoesNotArrive() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(10.0, 1.0, estimateAt = 1.0), at(11.0, 1.0, estimateAt = 1.0))
        assertEquals(ArrivalState.NONE, states.last())
    }

    @Test fun theFloorChangeHoldBlocksArrival() {
        val states = ArrivalDetector().walk(at(0.0, 20.0), at(1.0, 1.0, hold = true), at(2.0, 1.0, hold = true), at(3.0, 1.0, hold = true))
        assertEquals(List(4) { ArrivalState.NONE }, states)
    }

    @Test fun startingInsideTheRadiusSaysAlreadyThere() {
        val states = ArrivalDetector().walk(at(0.0, 1.0), at(1.0, 1.0), at(4.0, 1.0))
        assertEquals(List(3) { ArrivalState.ALREADY_THERE }, states)
    }

    @Test fun aWideCloudWidensTheRadiusUpToFiveMetres() {
        assertEquals(3.0, ArrivalDetector.radiusFor(1.0))
        assertEquals(4.5, ArrivalDetector.radiusFor(3.0))
        assertEquals(5.0, ArrivalDetector.radiusFor(8.0))
        val states = ArrivalDetector().walk(at(0.0, 20.0, uncertainty = 3.0), at(1.0, 4.2, uncertainty = 3.0), at(2.0, 4.2, uncertainty = 3.0))
        assertEquals(ArrivalState.ARRIVED, states.last())
    }

    @Test fun resetStartsOver() {
        val detector = ArrivalDetector()
        detector.walk(at(0.0, 20.0), at(1.0, 1.0), at(2.0, 1.0))
        detector.reset()
        assertEquals(ArrivalState.NONE, detector.update(at(10.0, 20.0)))
    }
}
