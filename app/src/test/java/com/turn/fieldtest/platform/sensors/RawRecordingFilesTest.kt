package com.turn.fieldtest.platform.sensors

import com.turn.fieldtest.core.ConnectorKind
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RawRecordingFilesTest {
    @TempDir lateinit var dir: File

    @Test fun aNewRecordingNeverOverwritesAnEarlierOne() {
        val first = RawRecordingFiles.newFile(dir, 1_000L).apply { writeText("a") }
        val second = RawRecordingFiles.newFile(dir, 1_000L).apply { writeText("b") }
        assertNotEquals(first, second)
        assertEquals("a", first.readText())
        assertTrue(first.name.startsWith("turn-raw-") && first.name.endsWith(".csv"))
    }

    @Test fun statusFollowsTheRecordingsLife() {
        val active = RawRecordingFiles.newFile(dir, 0L).apply { writeText("x") }
        RawRecordingFiles.markOpen(active)
        assertEquals(RawRecordingStatus.RECORDING, RawRecordingFiles.status(active, active))
        // Killed while recording: the open marker is left behind.
        assertEquals(RawRecordingStatus.INTERRUPTED, RawRecordingFiles.status(active, null))
        RawRecordingFiles.markFinished(active, interrupted = false)
        assertEquals(RawRecordingStatus.PENDING, RawRecordingFiles.status(active, null))
        RawRecordingFiles.markExported(active)
        assertEquals(RawRecordingStatus.EXPORTED, RawRecordingFiles.status(active, null))

        val cut = RawRecordingFiles.newFile(dir, 60_000L).apply { writeText("y") }
        RawRecordingFiles.markOpen(cut); RawRecordingFiles.markFinished(cut, interrupted = true)
        assertEquals(RawRecordingStatus.INTERRUPTED, RawRecordingFiles.status(cut, null))
    }

    @Test fun listIsNewestFirstAndOnlyRecordings() {
        val old = RawRecordingFiles.newFile(dir, 0L).apply { writeText("old"); setLastModified(1_000_000L) }
        val new = RawRecordingFiles.newFile(dir, 60_000L).apply { writeText("new"); setLastModified(2_000_000L) }
        RawRecordingFiles.markExported(old)
        val list = RawRecordingFiles.list(dir, null)
        assertEquals(listOf(new.name, old.name), list.map { it.name })
        assertEquals(RawRecordingStatus.EXPORTED, list[1].status)
        assertNull(RawRecordingFiles.find(dir, "../${old.name}"))
        assertEquals(old, RawRecordingFiles.find(dir, old.name))
    }

    @Test fun markerConfirmationNamesTheFloorNotItsId() {
        val names = mapOf("FLOOR-123" to "C-F3")
        assertEquals("Arrived on C-F3", TraceMarkers.describe(TraceMarkers.arrived("FLOOR-123"), names::get))
        assertEquals("Lift down", TraceMarkers.describe(TraceMarkers.verticalStart(ConnectorKind.LIFT, false), names::get))
        assertEquals("Stairs up", TraceMarkers.describe(TraceMarkers.verticalStart(ConnectorKind.STAIRS, true), names::get))
        assertEquals("Standing still", TraceMarkers.describe(TraceMarkers.STILL, names::get))
    }
}
