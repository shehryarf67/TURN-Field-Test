package com.turn.fieldtest.platform.sensors

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SensorEventQueueTest {
    private fun sample(time: Long, step: Boolean = false) = SensorSample(
        if (step) TurnSensorType.STEP_DETECTOR else TurnSensorType.GAME_ROTATION_VECTOR,
        if (step) SensorSampleKind.STEP_DETECTED else SensorSampleKind.RELATIVE_ROTATION_VECTOR,
        listOf(0f, 0f, 0f), time, time / 1_000_000, 3, simulated = true)

    @Test fun busyConsumerKeepsEveryStepButOnlyTheNewestHeading() = runBlocking {
        val queue = SensorEventQueue()
        val sent = (1L..600L).map { sample(it, it % 100 == 0L) }
        sent.forEach(queue::offer)
        // One heading marker (queued first) delivers the newest heading; all six steps survive in order.
        val received = queue.samples.take(7).toList()
        assertEquals(6, received.count { it.kind == SensorSampleKind.STEP_DETECTED })
        assertEquals(listOf(100L, 200L, 300L, 400L, 500L, 600L), received.filter { it.kind == SensorSampleKind.STEP_DETECTED }.map { it.sensorTimestampNanos })
        assertEquals(599L, received.single { it.kind == SensorSampleKind.RELATIVE_ROTATION_VECTOR }.sensorTimestampNanos)
    }

    @Test fun headingsAreAllDeliveredWhenTheConsumerKeepsUp() = runBlocking {
        val queue = SensorEventQueue()
        val got = (1L..5L).map { t -> queue.offer(sample(t)); queue.samples.take(1).toList().single().sensorTimestampNanos }
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), got)
    }

    @Test fun endedForegroundSessionCannotReplayCallbacksIntoNextSession() = runBlocking {
        val queue = SensorEventQueue()
        queue.offer(sample(1, true)); queue.offer(sample(2)); queue.clear(); queue.offer(sample(3, true)); queue.offer(sample(4))
        assertEquals(listOf(3L, 4L), queue.samples.take(2).toList().map { it.sensorTimestampNanos })
    }
}
