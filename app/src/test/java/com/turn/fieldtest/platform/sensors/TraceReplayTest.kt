package com.turn.fieldtest.platform.sensors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraceReplayTest {
    private val csv = RawSensorRecorder.HEADER +
        "sensor:BAROMETER,PRESSURE,1000000000,1000,3,1013.2\n" +
        "marker,NOTE,0,1100,0,ARRIVED F1\n" +
        "sensor:STEP_DETECTOR,STEP_DETECTED,1500000000,1500,3,\n" +
        "wifi,SCAN_RESULT,1400000000,1800,0,aa:bb;-60;2412;1\n" +
        "sensor:STEP_DETECTOR,STEP_DETECTED,60000000000,60000,3,\n"

    private val steps get() = TraceReplay.steps(RawSensorTrace.parse(csv))

    @Test fun rowsKeepTheirOrderMarkersAreLeftOutAndLongGapsAreShortened() {
        val s = steps
        assertEquals(4, s.size, "marker row is not replayed")
        assertTrue(s.map { it.offsetNanos }.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(0L, s[0].delayMillis)
        assertEquals(500L, s[1].delayMillis)
        assertEquals(TraceReplay.MAX_GAP_MILLIS, s.last().delayMillis, "a 58 s pause is cut to the cap")
    }

    @Test fun samplesAreMovedOntoTheNewClockAndAreNotMarkedSimulated() {
        val first = steps[0]
        val sample = TraceReplay.sample(first, baseElapsedNanos = 9_000_000_000L, nowEpochMillis = 777L)
        assertEquals(9_000_000_000L, sample.sensorTimestampNanos)
        assertEquals(777L, sample.receivedAtEpochMillis)
        assertFalse(sample.simulated)
        assertEquals(TurnSensorType.BAROMETER, sample.type)
    }

    @Test fun aWifiRowBecomesAFreshBatchWithItsAccessPointAges() {
        val step = steps.first { it.row is TraceRow.WifiScan }
        val batch = TraceReplay.batch(step, baseElapsedNanos = 10_000_000_000L, nowEpochMillis = 5_000L)
        assertTrue(batch.isIndependentFreshScan && !batch.simulated)
        assertEquals("aa:bb", batch.accessPoints.single().bssid)
        assertEquals(-60, batch.accessPoints.single().rssiDbm)
        assertTrue(batch.accessPoints.single().scanTimestampMicros <= batch.receivedAtElapsedMillis * 1_000L + 999L, "counts as a fresh scan in the live pipeline")
    }
}
