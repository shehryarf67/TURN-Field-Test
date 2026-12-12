package com.turn.fieldtest.platform.sensors

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentHashMap

/**
 * Single runtime consumer; foreground stop clears pending callbacks before another session starts.
 *
 * Every event is kept in order (steps, accelerometer, gyroscope, pressure), except orientation snapshots
 * (rotation vectors, gravity): only the newest of each sensor waits in the queue. Each one fully replaces the last, and
 * at ~50 Hz they would otherwise pile up behind a busy consumer (large floor plans), until the heading handled is
 * seconds old and live tracking shows "Heading paused" (C block field test).
 */
internal class SensorEventQueue {
    private val channel = Channel<SensorSample>(Channel.UNLIMITED)
    private val latest = ConcurrentHashMap<TurnSensorType, SensorSample>()
    private val waiting = AtomicInteger()

    /** Samples queued but not yet handled (a growing number means the consumer cannot keep up). */
    val depth: Int get() = waiting.get()

    val samples = channel.receiveAsFlow().mapNotNull { sample ->
        waiting.decrementAndGet()
        if (sample.coalesced()) latest.remove(sample.type) else sample
    }

    fun offer(sample: SensorSample) {
        // A marker is already queued while the slot is full: it will deliver this newer sample instead.
        if (sample.coalesced() && latest.put(sample.type, sample) != null) return
        waiting.incrementAndGet()
        check(channel.trySend(sample).isSuccess)
    }

    fun clear() {
        while (channel.tryReceive().isSuccess) { /* Drain ended foreground session. */ }
        latest.clear()
        waiting.set(0)
    }

    private fun SensorSample.coalesced() = kind == SensorSampleKind.RELATIVE_ROTATION_VECTOR ||
        kind == SensorSampleKind.ROTATION_VECTOR || kind == SensorSampleKind.GRAVITY
}
