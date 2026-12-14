package com.turn.fieldtest.platform.sensors

import com.turn.fieldtest.platform.wifi.WifiScanBatch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import java.io.IOException
import java.io.Writer
import java.util.concurrent.atomic.AtomicLong

/**
 * Writes every raw motion, pressure and magnetic sample and every Wi-Fi scan result to one CSV, so stair
 * and lift walks can be analysed offline (barometer floor-change thresholds, step and turn patterns).
 *
 * Columns: source, kind, sensor_time_ns, received_epoch_ms, accuracy, values (semicolon-separated).
 * Wi-Fi rows hold bssid;rssi_dbm;frequency_mhz;fresh. Network names are deliberately not recorded.
 *
 * Callers only queue a line; one writer coroutine on [dispatcher] drains the queue in order, so recording never
 * blocks the sensor or UI thread on disk. [close] writes everything still queued, then flushes and closes the file.
 */
class RawSensorRecorder(
    private val out: Writer,
    private val flushEvery: Int = 500,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Closeable {
    private val rowCount = AtomicLong()

    /** Rows actually written to the file so far (all queued rows once [close] returns). */
    val rows: Long get() = rowCount.get()

    @Volatile private var closed = false
    @Volatile private var failure: IOException? = null
    /** Rows (String) and flush requests, in order: a flush is answered only after every row queued before it was written. */
    private val queue = Channel<Any>(Channel.UNLIMITED)
    private class FlushRequest { val done = kotlinx.coroutines.CompletableDeferred<Unit>() }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    init { out.write(HEADER) }

    private val writer = scope.launch {
        var written = 0L
        try {
            for (item in queue) {
                if (item is FlushRequest) {
                    try { out.flush() } catch (error: IOException) { failure = failure ?: error }
                    item.done.complete(Unit)
                    continue
                }
                val line = item as String
                if (failure != null) continue
                try {
                    out.write(line)
                    rowCount.incrementAndGet()
                    if (++written % flushEvery == 0L) out.flush()
                } catch (error: IOException) {
                    failure = error
                }
            }
        } finally {
            try { out.flush() } catch (error: IOException) { failure = failure ?: error }
        }
    }

    fun sensor(sample: SensorSample) {
        if (sample.simulated) return
        row("sensor:${sample.type.name}", sample.kind.name, sample.sensorTimestampNanos.toString(), sample.receivedAtEpochMillis,
            sample.accuracy.toString(), sample.values.joinToString(";"))
    }

    fun wifi(batch: WifiScanBatch) {
        if (batch.simulated) return
        val fresh = if (batch.isIndependentFreshScan) "1" else "0"
        batch.accessPoints.forEach { ap ->
            row("wifi", "SCAN_RESULT", (ap.scanTimestampMicros * 1000).toString(), batch.receivedAtEpochMillis, "",
                "${ap.bssid};${ap.rssiDbm};${ap.frequencyMhz};$fresh")
        }
    }

    /** A note typed or triggered during the walk, e.g. "start stairs" — commas and newlines are stripped. */
    fun marker(text: String, epochMillis: Long) =
        row("marker", "NOTE", "", epochMillis, "", text.replace(Regex("[,;\\r\\n]+"), " ").trim())

    /** Queues one line. Throws the writer's [IOException] once a disk write has failed, so the caller can stop. */
    private fun row(source: String, kind: String, sensorTime: String, epochMillis: Long, accuracy: String, values: String) {
        if (closed) return
        failure?.let { throw it }
        queue.trySend("$source,$kind,$sensorTime,$epochMillis,$accuracy,$values\n")
    }

    /** Waits until every row queued so far is on disk (the file stays open), so a copy of the file is complete up to now. */
    suspend fun flush() {
        if (closed) return
        val request = FlushRequest()
        if (queue.trySend(request).isSuccess) request.done.await()
    }

    /** Blocking close for callers that cannot suspend; the VM uses [closeSuspending] so the main thread never waits on disk. */
    override fun close() = runBlocking { closeSuspending() }

    /**
     * Writes everything still queued, flushes and closes the file. Rethrows the first write failure (after the file is
     * closed), so the caller can report the recording as interrupted instead of silently saving a truncated file.
     */
    suspend fun closeSuspending() {
        if (closed) return
        closed = true
        queue.close()
        writer.join()
        scope.cancel()
        try { out.flush() } finally { out.close() }
        failure?.let { throw it }
    }

    companion object {
        const val HEADER = "source,kind,sensor_time_ns,received_epoch_ms,accuracy,values\n"
    }
}
