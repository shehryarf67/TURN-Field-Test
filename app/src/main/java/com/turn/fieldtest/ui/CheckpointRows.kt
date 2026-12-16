package com.turn.fieldtest.ui

import com.turn.fieldtest.data.local.TestCheckpointEntity
import com.turn.fieldtest.data.local.TestRunEntity
import com.turn.fieldtest.data.local.TestSampleEntity

/** Who made the test run; read from the phone by the caller so the rows below stay pure. */
data class TestDeviceInfo(val anonymousDeviceId: String, val manufacturer: String, val model: String, val androidVersion: String, val appVersion: String)

/** What one accuracy capture (a checkpoint capture or "Mark true position") writes. A null run or checkpoint means it already exists. */
data class CheckpointRows(val run: TestRunEntity?, val checkpoint: TestCheckpointEntity?, val sample: TestSampleEntity)

/**
 * Builds the rows for one capture. A new run is made only when [runExists] is false; a new checkpoint only when
 * [existingCheckpoint] is null, and it is hidden from the checkpoint list ([auto] taps) by `enabled = !auto`. The sample
 * is linked to the run and to the checkpoint that really holds the spot.
 */
fun checkpointRows(
    venueId: String, runId: String, positioningSessionId: String, trueFloorId: String, code: String, x: Double, y: Double,
    auto: Boolean, now: Long, runExists: Boolean, existingCheckpoint: TestCheckpointEntity?, device: TestDeviceInfo, sample: TestSampleEntity,
): CheckpointRows {
    val checkpointId = "CP-$trueFloorId-$code"
    return CheckpointRows(
        run = if (runExists) null else TestRunEntity(
            id = runId, venueId = venueId, positioningSessionId = positioningSessionId, anonymousDeviceId = device.anonymousDeviceId,
            deviceManufacturer = device.manufacturer, deviceModel = device.model, androidVersion = device.androidVersion,
            appVersion = device.appVersion, startedAtEpochMillis = now,
        ),
        checkpoint = if (existingCheckpoint == null) TestCheckpointEntity(checkpointId, venueId, trueFloorId, code, x, y, enabled = !auto) else null,
        sample = sample.copy(testRunId = runId, checkpointId = existingCheckpoint?.id ?: checkpointId),
    )
}
