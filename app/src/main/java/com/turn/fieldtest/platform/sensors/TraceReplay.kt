package com.turn.fieldtest.platform.sensors

import com.turn.fieldtest.platform.wifi.WifiAccessPoint
import com.turn.fieldtest.platform.wifi.WifiFreshness
import com.turn.fieldtest.platform.wifi.WifiScanBatch

/** One row of a recording to feed again, [delayMillis] after the previous one, at [offsetNanos] into the replay. */
data class ReplayStep(val delayMillis: Long, val offsetNanos: Long, val row: TraceRow)

/**
 * Turns a parsed raw recording ([RawSensorTrace]) into timed steps the live pipeline can be fed with again.
 * Sensor and Wi-Fi rows keep their order and spacing (gaps over [MAX_GAP_MILLIS] are shortened so a pause in the
 * recording does not stall the replay); ground-truth markers are not fed back. Pure, so it is testable without a phone.
 */
object TraceReplay {
    const val MAX_GAP_MILLIS = 3_000L
    private const val MAX_SCAN_AGE_NANOS = 120_000_000_000L

    fun steps(trace: RawSensorTrace): List<ReplayStep> {
        val rows = trace.rows.filter { it !is TraceRow.Marker }.sortedBy { it.timeNanos }
        var previous: Long? = null
        var offset = 0L
        return rows.map { row ->
            val gapNanos = previous?.let { (row.timeNanos - it).coerceAtLeast(0L) } ?: 0L
            val capped = gapNanos.coerceAtMost(MAX_GAP_MILLIS * 1_000_000L)
            previous = row.timeNanos
            offset += capped
            ReplayStep(capped / 1_000_000L, offset, row)
        }
    }

    /** A recorded sensor reading as the live pipeline would receive it now ([baseElapsedNanos] = replay start on the sensor clock). */
    fun sample(step: ReplayStep, baseElapsedNanos: Long, nowEpochMillis: Long): SensorSample =
        (step.row as TraceRow.Sensor).toSample().copy(sensorTimestampNanos = baseElapsedNanos + step.offsetNanos, receivedAtEpochMillis = nowEpochMillis)

    /** A recorded Wi-Fi batch as the scanner would deliver it now; every access point keeps its own scan age. */
    fun batch(step: ReplayStep, baseElapsedNanos: Long, nowEpochMillis: Long): WifiScanBatch {
        val row = step.row as TraceRow.WifiScan
        val nowNanos = baseElapsedNanos + step.offsetNanos
        val points = row.accessPoints.map { ap ->
            val ageNanos = (row.timeNanos - ap.scanNanos).coerceIn(0L, MAX_SCAN_AGE_NANOS)
            WifiAccessPoint(ap.bssid, null, ap.rssiDbm, ap.frequencyMhz, null, (nowNanos - ageNanos) / 1_000L, ageNanos / 1_000_000L)
        }
        return WifiScanBatch(
            receivedAtEpochMillis = nowEpochMillis, receivedAtElapsedMillis = nowNanos / 1_000_000L, requestAccepted = true,
            resultsUpdated = row.fresh, freshness = if (row.fresh) WifiFreshness.FRESH else WifiFreshness.CACHED_OR_STALE,
            accessPoints = points, newestResultAgeMillis = points.minOfOrNull { it.ageMillisAtReceipt }, scanThrottlingEnabled = null,
        )
    }
}
