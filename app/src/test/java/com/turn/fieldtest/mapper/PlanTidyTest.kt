package com.turn.fieldtest.mapper

import com.turn.fieldtest.mapper.core.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.math.*

class PlanTidyTest {
    private fun room(id: String, vararg p: Pair<Double, Double>, confirmed: Boolean = true) =
        ScanRoom(id, id, p.mapIndexed { i, (x, y) -> ScanPoint("$id:$i", P2(x, y), "AR_PLANE", "s") }, confirmed)
    private fun doc(vararg rooms: ScanRoom, doors: List<ScanDoor> = emptyList(), measurements: List<ScanMeasurement> = emptyList()) =
        ScanDocument(venueId = "v", floorId = "f", rooms = rooms.toList(), doors = doors, measurements = measurements,
            segments = listOf(ScanSegment("s", "TEST")))
    private fun turn(p: Pair<Double, Double>, deg: Double): Pair<Double, Double> {
        val r = Math.toRadians(deg); return (p.first * cos(r) - p.second * sin(r)) to (p.first * sin(r) + p.second * cos(r))
    }
    private fun ScanRoom.at(i: Int) = corners[i].p
    private fun ScanRoom.edge(i: Int) = at(i).distance(at((i + 1) % corners.size))

    @Test fun parallelogramBecomesARectangleAlongTheScreenAxes() {
        // A 4 × 3 m room captured 20° turned and skewed by about 8° (the "weird parallelogram").
        val skew = listOf(0.0 to 0.0, 4.0 to 0.0, 4.4 to 3.0, 0.4 to 3.0).map { turn(it, 20.0) }
        val r = PlanTidy.tidy(doc(room("bed", *skew.toTypedArray())))
        val bed = r.doc.rooms.single()
        assertEquals(1, r.squaredRooms)
        for (i in 0..3) {
            val a = bed.at(i); val b = bed.at((i + 1) % 4)
            assertTrue(abs(a.x - b.x) < 1e-9 || abs(a.y - b.y) < 1e-9, "edge $i is straight across or up")
        }
        assertEquals(4.0, bed.edge(0), 0.15); assertEquals(3.0, bed.edge(1), 0.15)
        assertNull(ScanGeometry.outlineError(bed.corners.map { it.p }))
        assertTrue(bed.corners.all { it.adjusted })
    }

    @Test fun lShapedRoomKeepsItsSixCornersAndNotch() {
        val l = room("lounge", 0.0 to 0.0, 6.0 to 0.1, 6.05 to 3.0, 3.0 to 2.95, 2.9 to 5.0, -0.05 to 5.05)
        val out = PlanTidy.tidy(doc(l)).doc.rooms.single()
        assertEquals(6, out.corners.size)
        assertNull(ScanGeometry.outlineError(out.corners.map { it.p }))
        // The notch corner stays inside the bounding box: x≈3, y≈3.
        assertEquals(3.0, out.at(3).x, 0.15); assertEquals(3.0, out.at(3).y, 0.15)
    }

    @Test fun neighbouringRoomsShareOneWallAndTheDoorwayLinksBoth() {
        // Bedroom and lounge separated by a 0.2 m thick wall at x≈4 (AR gives each room its own face of that wall).
        val bed = room("bed", 0.0 to 0.0, 3.9 to 0.0, 3.9 to 3.0, 0.0 to 3.0)
        val lounge = room("lounge", 4.1 to 0.0, 8.0 to 0.0, 8.0 to 3.0, 4.1 to 3.0)
        val door = PlanTidy.attachDoor(doc(bed, lounge), P2(3.95, 1.0), P2(3.92, 1.9), "bed")!!
        assertEquals("bed:1", door.wallId); assertEquals(listOf("bed"), door.roomIds)
        val d = doc(bed, lounge, doors = listOf(door))
        assertTrue(ScanGeometry.issues(d.copy(name = "x")).any { it.message.contains("disconnected") })
        val r = PlanTidy.tidy(d)
        assertEquals(1, r.joinedWalls)
        val (b, l) = r.doc.rooms
        assertEquals(b.at(1).x, l.at(0).x, 1e-9)
        assertEquals(4.0, b.at(1).x, 1e-9)
        val linked = r.doc.doors.single()
        assertEquals(setOf("bed", "lounge"), linked.roomIds.toSet())
        assertFalse(ScanGeometry.issues(r.doc.copy(name = "x")).any { it.blocking && (it.message.contains("disconnected") || it.message.contains("Doorway") || it.message.contains("overlap")) })
    }

    @Test fun doorwayFindsTheWallOfAnUnfinishedRoomAndRefusesFarTaps() {
        val bed = room("bed", 0.0 to 0.0, 4.0 to 0.0, 4.0 to 3.0, 0.0 to 3.0, confirmed = false)
        val door = PlanTidy.attachDoor(doc(bed), P2(1.0, 0.1), P2(1.9, -0.05), "bed")!!
        assertEquals("bed:0", door.wallId)
        assertEquals(0.0, door.a.y, 1e-9); assertEquals(0.0, door.b.y, 1e-9)
        assertNull(PlanTidy.attachDoor(doc(bed), P2(1.0, 1.5), P2(2.0, 1.5), "bed"))
    }

    @Test fun doorwayFollowsItsWallWhenCornersAreAddedBeforeIt() {
        val bed = room("bed", 0.0 to 0.0, 4.0 to 0.0, 4.0 to 3.0, 0.0 to 3.0)
        val door = ScanDoor("d", "bed:2", P2(2.5, 3.0), P2(1.5, 3.0), listOf("bed"))
        // A corner inserted before the doorway's wall shifts the numbering; the doorway must stay on the top wall.
        val withExtra = bed.copy(corners = bed.corners.take(1) + ScanPoint("extra", P2(2.0, 0.0), "AR_PLANE", "s") + bed.corners.drop(1))
        val out = PlanTidy.reattachDoors(doc(withExtra, doors = listOf(door))).doors.single()
        assertEquals("bed:3", out.wallId)
    }

    @Test fun tapeLengthsResizeSquaredWallsAndMoveTheSharedWallToo() {
        val bed = room("bed", 0.0 to 0.0, 4.0 to 0.0, 4.0 to 3.0, 0.0 to 3.0)
        val lounge = room("lounge", 4.0 to 0.0, 8.0 to 0.0, 8.0 to 3.0, 4.0 to 3.0)
        val tape = listOf(
            ScanMeasurement(pointA = "bed:0", pointB = "bed:1", measured = 4.2, estimatedAtCapture = 4.0, purpose = "VALIDATION"),
            ScanMeasurement(pointA = "bed:1", pointB = "bed:2", measured = 3.1, estimatedAtCapture = 3.0, purpose = "VALIDATION"),
            ScanMeasurement(pointA = "bed:0", pointB = "bed:2", measured = 5.0, estimatedAtCapture = 5.0, purpose = "VALIDATION"))
        val r = PlanTidy.applyTapeLengths(doc(bed, lounge, measurements = tape))
        assertEquals(2, r.applied); assertEquals(1, r.skipped) // the diagonal is not one wall
        val (b, l) = r.doc.rooms
        assertEquals(4.2, b.edge(0), 1e-9); assertEquals(3.1, b.edge(1), 1e-9)
        assertEquals(4.2, l.at(0).x, 1e-9); assertEquals(4.2, l.at(3).x, 1e-9) // the joined wall moved with it
        assertEquals(8.0, l.at(1).x, 1e-9)
        assertFalse(ScanGeometry.issues(r.doc.copy(name = "x")).any { it.message.contains("tape measurement disagrees") })
    }

    @Test fun tapeLengthsSkipAnUnsquaredWall() {
        val bed = room("bed", 0.0 to 0.0, 4.0 to 0.5, 4.0 to 3.0, 0.0 to 3.0)
        val tape = listOf(ScanMeasurement(pointA = "bed:0", pointB = "bed:1", measured = 4.2, estimatedAtCapture = 4.0, purpose = "VALIDATION"))
        val r = PlanTidy.applyTapeLengths(doc(bed, measurements = tape))
        assertEquals(0, r.applied); assertEquals(1, r.skipped)
    }

    @Test fun alreadySquarePlanIsUnchanged() {
        val d = doc(room("bed", 0.0 to 0.0, 4.0 to 0.0, 4.0 to 3.0, 0.0 to 3.0))
        val r = PlanTidy.tidy(d)
        assertEquals(0, r.squaredRooms); assertEquals(0, r.joinedWalls)
        assertEquals(d.rooms, r.doc.rooms)
    }

    @Test fun tidyRefusesAPlanWithoutARoomShape() {
        assertThrows(IllegalArgumentException::class.java) { PlanTidy.tidy(doc(room("bed", 0.0 to 0.0, 1.0 to 0.0))) }
    }
}
