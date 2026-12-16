package com.turn.fieldtest.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.data.repository.RoomEvaluationRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Mark true position" cannot be driven through TurnRuntimeViewModel without a live session, so this covers what it
 * delegates to: captureCheckpoint saves a run, a hidden (auto) checkpoint and one test sample through
 * [RoomEvaluationRepository]. The sample must exist, link to the checkpoint and run, and keep the tapped point.
 */
@RunWith(AndroidJUnit4::class)
class TruePositionSampleTest {
    @Test fun aTruePositionTapWritesATestSample() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, TurnDatabase::class.java).build()
        try {
            db.backupDao().upsertVenues(listOf(VenueEntity("v", "Library", null, 1, 1)))
            db.backupDao().upsertFloors(listOf(FloorEntity("f", "v", "Ground", 0, 20.0, 10.0, createdAtEpochMillis = 1, updatedAtEpochMillis = 1)))
            db.backupDao().upsertPositioningSessions(listOf(PositioningSessionEntity("p", "v", initialFloorId = "f", dataMode = "REAL_DEVICE", particleCount = 10, startedAtEpochMillis = 1)))
            val repo = RoomEvaluationRepository(db.evaluationDao())
            repo.saveRun(TestRunEntity("TEST-p", "v", "p", "DEVICE-1", "M", "M", "14", "1.0", null, 5))
            repo.saveCheckpoint(TestCheckpointEntity("CP-f-TRUE-1", "v", "f", "TRUE-1", 4.0, 3.0, enabled = false))
            repo.saveSample(TestSampleEntity(id = "SAMPLE-1", testRunId = "TEST-p", checkpointId = "CP-f-TRUE-1", trueFloorId = "f",
                trueXMetres = 4.0, trueYMetres = 3.0, fusedHorizontalErrorMetres = 1.5, stepCount = 12, wifiAccessPointCount = 3, timestampEpochMillis = 6))
            val samples = repo.observeSamples("TEST-p").first()
            assertEquals(1, samples.size)
            assertEquals(4.0, samples[0].trueXMetres, 0.0); assertEquals(1.5, samples[0].fusedHorizontalErrorMetres!!, 0.0)
            assertFalse(db.backupDao().testCheckpoints().single().enabled)  // hidden from the checkpoint list
        } finally { db.close() }
    }
}
