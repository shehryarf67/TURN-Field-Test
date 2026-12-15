package com.turn.fieldtest.platform.sensors

import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class RawSensorRecorderQueueTest {
    @Test fun rowsStayInOrderAndNothingIsLostOnStop() {
        val out = StringWriter()
        val recorder = RawSensorRecorder(out, flushEvery = 7)
        repeat(20_000) { recorder.marker("row $it", it.toLong()) }
        recorder.close()
        assertEquals(20_000L, recorder.rows, "rows are counted as they are written")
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

    @Test fun aWriteFailureIsRethrownOnCloseAndOnlyWrittenRowsAreCounted() {
        val broken = object : java.io.Writer() {
            var calls = 0
            override fun write(cbuf: CharArray, off: Int, len: Int) { if (calls++ >= 1) throw java.io.IOException("disk full") }
            override fun flush() {}
            override fun close() {}
        }
        val recorder = RawSensorRecorder(broken)
        // Once the writer has failed, marker() itself throws: ignore that here, the point is what close() reports.
        repeat(5) { runCatching { recorder.marker("row $it", it.toLong()) } }
        val error = runCatching { recorder.close() }.exceptionOrNull()
        assertEquals("disk full", error?.message)
        assertEquals(0L, recorder.rows, "rows that never reached the file are not counted")
    }

    @Test fun flushWaitsForEveryRowQueuedBeforeIt() = kotlinx.coroutines.runBlocking {
        val seen = StringBuilder()
        val flushed = java.util.concurrent.atomic.AtomicInteger()
        val out = object : java.io.Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) { seen.append(cbuf, off, len) }
            override fun flush() { flushed.incrementAndGet() }
            override fun close() {}
        }
        val recorder = RawSensorRecorder(out, flushEvery = 100_000)
        repeat(1_000) { recorder.marker("row $it", it.toLong()) }
        recorder.flush()
        assertEquals(1_001, seen.toString().trim().lines().size, "header plus every row is already written when flush returns")
        assertEquals(true, flushed.get() >= 1)
        recorder.close()
    }
}
