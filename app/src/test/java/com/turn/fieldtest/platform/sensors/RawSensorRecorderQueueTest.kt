package com.turn.fieldtest.platform.sensors

import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class RawSensorRecorderQueueTest {
    @Test fun rowsStayInOrderAndNothingIsLostOnStop() {
        val out = StringWriter()
        val recorder = RawSensorRecorder(out, flushEvery = 7)
        repeat(20_000) { recorder.marker("row $it", it.toLong()) }
        assertEquals(20_000L, recorder.rows)
        recorder.close()
        val lines = out.toString().trim().lines()
        assertEquals(RawSensorRecorder.HEADER.trim(), lines[0])
        assertEquals(20_001, lines.size)
        lines.drop(1).forEachIndexed { i, line -> assertEquals("marker,NOTE,,$i,,row $i", line) }
    }

    @Test fun rowsAfterCloseAreIgnored() {
        val out = StringWriter()
        val recorder = RawSensorRecorder(out)
        recorder.marker("a", 1L)
        recorder.close()
        recorder.marker("b", 2L)
        assertEquals(2, out.toString().trim().lines().size)
        assertEquals(1L, recorder.rows)
    }
}
