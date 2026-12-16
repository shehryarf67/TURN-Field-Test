package com.turn.fieldtest.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.data.repository.RoomEvaluationRepository
import com.turn.fieldtest.ui.TestDeviceInfo
import com.turn.fieldtest.ui.checkpointRows
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Saves [checkpointRows] output in the order captureCheckpoint does (run, checkpoint, sample) on a real Room database. */
@RunWith(AndroidJUnit4::class)
class CheckpointRowsRoomTest {
    @Test fun aTruePositionTapSavesInForeignKeyOrderAndLinksUp() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, TurnDatabase::class.java).build()
        try {
            db.backupDao().upsertVenues(listOf(VenueEntity("v", "Library", null, 1, 1)))
            db.backupDao().upsertFloors(listOf(FloorEntity("f", "v", "Ground", 0, 20.0, 10.0, createdAtEpochMillis = 1, updatedAtEpochMillis = 1)))
            db.backupDao().upsertPositioningSessions(listOf(PositioningSessionEntity("p", "v", initialFloorId = "f", dataMode = "REAL_DEVICE", particleCount = 10, startedAtEpochMillis = 1)))
            val repo = RoomEvaluationRepository(db.evaluationDao())
            val sample = TestSampleEntity(id = "S1", testRunId = "?", checkpointId = "?", trueFloorId = "f", trueXMetres = 4.0, trueYMetres = 3.0,
                fusedHorizontalErrorMetres = 1.5, stepCount = 12, wifiAccessPointCount = 3, timestampEpochMillis = 6)
            val rows = checkpointRows("v", "TEST-p", "p", "f", "TRUE-1", 4.0, 3.0, auto = true, now = 5, runExists = false, existingCheckpoint = null,
                device = TestDeviceInfo("DEVICE-1", "M", "M", "14", "1.0"), sample = sample)
            rows.run?.let { repo.saveRun(it) }
            rows.checkpoint?.let { repo.saveCheckpoint(it) }
            repo.saveSample(rows.sample)

            val saved = repo.observeSamples("TEST-p").first().single()
            assertEquals("CP-f-TRUE-1", saved.checkpointId)
            assertEquals(1.5, saved.fusedHorizontalErrorMetres!!, 0.0)
            val checkpoint = db.backupDao().testCheckpoints().single()
            assertEquals(saved.checkpointId, checkpoint.id)
            assertFalse("auto checkpoints stay hidden", checkpoint.enabled)
            assertEquals("p", repo.observeRuns("v").first().single().positioningSessionId)

            // A second tap reuses the run and gets its own checkpoint.
            val second = checkpointRows("v", "TEST-p", "p", "f", "TRUE-2", 5.0, 3.0, auto = true, now = 7, runExists = true, existingCheckpoint = null,
                device = TestDeviceInfo("DEVICE-2", "M", "M", "14", "1.0"), sample = sample.copy(id = "S2"))
            assertNull(second.run)
            second.checkpoint?.let { repo.saveCheckpoint(it) }; repo.saveSample(second.sample)
            assertEquals(2, repo.observeSamples("TEST-p").first().size)
        } finally { db.close() }
    }
}
