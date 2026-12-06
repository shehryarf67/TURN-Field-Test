package com.turn.fieldtest.mapper

import com.turn.fieldtest.mapper.core.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ScanKeepTransformTest {
    private fun room(id: String, x: Double) = ScanRoom(id, id, listOf(P2(x, 0.0), P2(x + 4, 0.0), P2(x + 4, 4.0), P2(x, 4.0))
        .mapIndexed { i, p -> ScanPoint("$id:$i", p, "MEASURED", "s") }, true)
    private fun doc(x: Double) = ScanDocument(venueId = "v", floorId = "f", rooms = listOf(room("a", x)), segments = listOf(ScanSegment("s", "TEST")),
        measurements = listOf(ScanMeasurement(pointA = "a:0", pointB = "a:1", measured = 4.0, estimatedAtCapture = 4.0, purpose = "VALIDATION")))

    @Test fun withoutKeepTheMapStartsQuarterMetreFromTheEdge() {
        val g = ScanGeometry.generate(doc(0.0), "f")
        assertEquals(0.25, g.transform.tx, 1e-9); assertEquals(4.5, g.width, 1e-9)
    }
    @Test fun keepIsUsedWhenEverythingStillFits() {
        val keep = Alignment(tx = 1.0, ty = 0.5)
        val g = ScanGeometry.generate(doc(0.0), "f", keep)
        assertEquals(keep, g.transform)
        assertEquals(5.25, g.width, 1e-9); assertEquals(4.75, g.height, 1e-9)
    }
    @Test fun keepIsDroppedWhenTheMapGrewPastTheOldEdge() {
        val keep = Alignment(tx = 0.25, ty = 0.25)
        val g = ScanGeometry.generate(doc(-3.0), "f", keep)
        assertNotEquals(keep, g.transform)
        assertEquals(3.25, g.transform.tx, 1e-9); assertEquals(0.25, g.transform.ty, 1e-9)
    }
}
