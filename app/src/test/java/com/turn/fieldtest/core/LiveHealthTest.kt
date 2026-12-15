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
        assertEquals(8.0, s.scansPerMinute!!, 1e-9) // 4 scans over the 30 s since the first
    }

    @Test fun noRateIsReportedBeforeThirtySeconds() {
        val h = LiveHealthTracker()
        h.onScan(0L, true); h.onStep(true, 1_000L); h.onStep(false, 2_000L)
        val early = h.snapshot(10_000L)
        assertNull(early.scansPerMinute); assertNull(early.stepAcceptance)
        assertEquals(2, early.stepsSeen)
        val later = h.snapshot(30_000L)
        assertEquals(2.0, later.scansPerMinute!!, 1e-9); assertEquals(0.5, later.stepAcceptance!!, 1e-9)
    }

    @Test fun rejectedStepsLowerTheAcceptanceAndAllCountersShareTheWindow() {
        val h = LiveHealthTracker(windowMillis = 60_000L)
        // 10 rejected steps early, then 10 accepted ones much later: only the recent minute counts.
        repeat(10) { h.onStep(false, 1_000L + it) }
        repeat(10) { h.onStep(true, 100_000L + it) }
        h.onScan(100_000L, true)
        val s = h.snapshot(101_000L)
        assertEquals(10, s.stepsSeen)
        assertEquals(1.0, s.stepAcceptance!!, 1e-9)
        val mixed = LiveHealthTracker()
        repeat(6) { mixed.onStep(it % 3 == 0, 10_000L + it) }
        assertEquals(1.0 / 3.0, mixed.snapshot(45_000L).stepAcceptance!!, 1e-9)
        assertEquals(6, mixed.snapshot(45_000L).stepsSeen)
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
        listOf(true, true, false, true).forEachIndexed { i, a -> h.onStep(a, 1_000L + i) }
        h.onProcessingDelay(-5L); h.onProcessingDelay(120L)
        val s = h.snapshot(35_000L)
        assertEquals(6.0, s.meanMatchedAccessPoints!!, 1e-9)
        assertEquals(6.0, s.meanMatchDistanceDb!!, 1e-9, "a non-finite distance is left out")
        assertEquals(0.75, s.stepAcceptance!!, 1e-9); assertEquals(4, s.stepsSeen)
        assertEquals(120L, s.processingDelayMillis)
        h.reset()
        assertTrue(h.snapshot(5_000L).stepsSeen == 0 && h.snapshot(5_000L).freshScans == 0)
    }

    @Test fun cumulativeStepCountersKeepEveryStepWhileTheWindowForgets() {
        val h = LiveHealthTracker(windowMillis = 60_000L)
        repeat(4) { h.onStep(false, 1_000L + it) }
        repeat(6) { h.onStep(true, 200_000L + it) }
        val s = h.snapshot(201_000L)
        assertEquals(6, s.stepsSeen); assertEquals(10, s.totalStepsSeen); assertEquals(6, s.totalStepsAccepted)
        h.reset()
        assertEquals(0, h.snapshot(0L).totalStepsSeen)
    }
}
