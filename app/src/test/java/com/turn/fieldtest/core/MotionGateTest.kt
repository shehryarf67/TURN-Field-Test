package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionGateTest {
    private fun walk(intervalSeconds: Double, steps: Int): Int {
        val gate = MotionGate()
        var accepted = 0
        var t = 0L
        repeat(steps) {
            gate.onAcceleration(t, 0.0, 0.0, MotionGate.GRAVITY + 3.0)
            accepted += gate.onStepDetected(t + 50_000_000L).size
            t += (intervalSeconds * 1e9).toLong()
        }
        return accepted
    }

    @Test fun slowWalkingEveryOnePointFiveSecondsIsAccepted() = assertTrue(walk(1.5, 6) >= 5)

    @Test fun slowWalkingEveryOnePointNineSecondsIsAccepted() = assertTrue(walk(1.9, 6) >= 5)

    @Test fun anIsolatedEventIsStillRejected() = assertEquals(0, walk(1.0, 1))

    @Test fun eventsFurtherApartThanTheCadenceWindowAreRejected() = assertEquals(0, walk(2.5, 5))
}
