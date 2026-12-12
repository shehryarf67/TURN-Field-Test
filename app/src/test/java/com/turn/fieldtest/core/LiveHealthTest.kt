package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveHealthTest {
    @Test fun scansAreCountedPerMinuteAndSplitIntoFreshAndStale() {
        val h = LiveHealthTracker()
        listOf(0L to true, 6_000L to true, 12_000L to false, 18_000L to true).forEach { (t, fresh) -> h.onScan(t, fresh) }
        val s = h.snapshot(30_000L)
        assertEquals(3, s.freshScans); assertEquals(1, s.staleScans)
        assertEquals(8.0, s.scansPerMinute, 1e-9) // 4 scans over the 30 s since the first
    }

    @Test fun oldScansFallOutOfTheWindow() {
        val h = LiveHealthTracker(windowMillis = 60_000L)
        h.onScan(0L, true); h.onScan(100_000L, false)
        val s = h.snapshot(100_000L)
        assertEquals(0, s.freshScans); assertEquals(1, s.staleScans)
    }

    @Test fun matchAndStepAndDelayFiguresAreAveraged() {
        val h = LiveHealthTracker()
        assertNull(h.snapshot(0L).meanMatchDistanceDb); assertNull(h.snapshot(0L).stepAcceptance); assertNull(h.snapshot(0L).processingDelayMillis)
        h.onMatch(1_000L, 6, 4.0); h.onMatch(2_000L, 8, 8.0); h.onMatch(3_000L, 4, Double.NaN)
        listOf(true, true, false, true).forEach(h::onStep)
        h.onProcessingDelay(-5L); h.onProcessingDelay(120L)
        val s = h.snapshot(4_000L)
        assertEquals(6.0, s.meanMatchedAccessPoints!!, 1e-9)
        assertEquals(6.0, s.meanMatchDistanceDb!!, 1e-9, "a non-finite distance is left out")
        assertEquals(0.75, s.stepAcceptance!!, 1e-9); assertEquals(4, s.stepsSeen)
        assertEquals(120L, s.processingDelayMillis)
        h.reset()
        assertTrue(h.snapshot(5_000L).stepsSeen == 0 && h.snapshot(5_000L).freshScans == 0)
    }
}
