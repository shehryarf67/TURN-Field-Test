package com.turn.fieldtest.data.export

import com.turn.fieldtest.data.local.FloorEntity
import com.turn.fieldtest.data.local.MagneticCellEntity
import com.turn.fieldtest.data.local.MagneticWalkEntity
import com.turn.fieldtest.data.local.VenueEntity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Export schema 7 carries the magnetic map and its survey walks; older exports still import. */
class MagneticExportTest {
    private val venue = VenueEntity("v", "Home", createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    private val floor = FloorEntity("f1", "v", "f1", 1, 20.0, 20.0, createdAtEpochMillis = 1, updatedAtEpochMillis = 1)
    private val cell = MagneticCellEntity("f1", 2, 3, 0.5, 4, 45.0, 1.5, 10.0, 0.5, 99L)
    private val walk = MagneticWalkEntity("w1", "f1", "a", "b", 1L, 2L, 10, 7.0, 100, "ACCEPTED", null, "Pixel")

    private fun export() = TurnDatabaseExport(exportedAtEpochMillis = 0, venues = listOf(venue), floors = listOf(floor),
        magneticCells = listOf(cell), magneticWalks = listOf(walk))

    @Test fun magneticDataSurvivesTheJsonRoundTripAndValidates() {
        val json = Json.encodeToString(export())
        val back = Json.decodeFromString<TurnDatabaseExport>(json)
        assertEquals(listOf(cell), back.magneticCells)
        assertEquals(listOf(walk), back.magneticWalks)
        assertEquals(emptyList(), back.validationErrors())
    }

    @Test fun anOlderExportWithoutMagneticDataStillImports() {
        val old = Json.decodeFromString<TurnDatabaseExport>("""{"schemaVersion":6,"exportedAtEpochMillis":1}""")
        assertTrue(old.magneticCells.isEmpty() && old.magneticWalks.isEmpty())
        assertEquals(emptyList(), old.validationErrors())
    }

    @Test fun badMagneticRowsAreRejectedBeforeAnyWrite() {
        val orphan = export().copy(magneticCells = listOf(cell.copy(floorId = "nope")))
        assertTrue(orphan.validationErrors().any { "Magnetic cell" in it })
        val nan = export().copy(magneticCells = listOf(cell.copy(meanMagnitude = Double.NaN)))
        assertTrue(nan.validationErrors().any { "Magnetic cell" in it })
        val dupes = export().copy(magneticWalks = listOf(walk, walk))
        assertTrue(dupes.validationErrors().any { "Duplicate magnetic walk" in it })
        val badWalk = export().copy(magneticWalks = listOf(walk.copy(floorId = "nope")))
        assertTrue(badWalk.validationErrors().any { "Magnetic walk" in it })
    }
}
