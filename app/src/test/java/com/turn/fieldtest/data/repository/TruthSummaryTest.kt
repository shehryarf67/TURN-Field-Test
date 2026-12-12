package com.turn.fieldtest.data.repository

import com.turn.fieldtest.data.local.TestSampleEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TruthSummaryTest {
    private fun sample(error: Double?, floorOk: Boolean?) = TestSampleEntity("s", "r", "c", "f", 1.0, 1.0,
        fusedHorizontalErrorMetres = error, fusedFloorCorrect = floorOk, stepCount = 0, wifiAccessPointCount = 0, timestampEpochMillis = 1)

    @Test fun meanErrorAndFloorMatchAreAveragedOverTheMarks() {
        val s = TruthSummary.of(listOf(sample(2.0, true), sample(4.0, false), sample(null, null)))
        assertEquals(3, s.count); assertEquals(3.0, s.meanErrorMetres!!, 1e-9); assertEquals(0.5, s.floorMatchShare!!, 1e-9)
    }

    @Test fun noMarksMeansNoFigures() {
        val s = TruthSummary.of(emptyList())
        assertEquals(0, s.count); assertNull(s.meanErrorMetres); assertNull(s.floorMatchShare)
    }
}
