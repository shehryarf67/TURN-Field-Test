package com.turn.fieldtest.data.export

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.turn.fieldtest.data.local.*

/** Lossless Room export/import boundary. Imports merge by stable ID and never silently wipe data. */
@Dao
interface BackupDao {
    @Query("SELECT * FROM walk_scan_drafts ORDER BY id") suspend fun scanDrafts(): List<com.turn.fieldtest.mapper.data.ScanDraftEntity>
    @Upsert suspend fun upsertScanDrafts(values: List<com.turn.fieldtest.mapper.data.ScanDraftEntity>)
    @Query("SELECT * FROM navigation_nodes ORDER BY id") suspend fun navigationNodes(): List<NavigationNodeEntity>
    @Query("SELECT * FROM navigation_edges ORDER BY id") suspend fun navigationEdges(): List<NavigationEdgeEntity>
    @Upsert suspend fun upsertNavigationNodes(values: List<NavigationNodeEntity>)
    @Upsert suspend fun upsertNavigationEdges(values: List<NavigationEdgeEntity>)
    @Query("SELECT * FROM venues ORDER BY id") suspend fun venues(): List<VenueEntity>
    @Query("SELECT * FROM floors ORDER BY id") suspend fun floors(): List<FloorEntity>
    @Query("SELECT * FROM floor_plan_assets ORDER BY id") suspend fun floorPlanAssets(): List<FloorPlanAssetEntity>
    @Query("SELECT * FROM walkable_regions ORDER BY id") suspend fun walkableRegions(): List<WalkableRegionEntity>
    @Query("SELECT * FROM wall_segments ORDER BY id") suspend fun wallSegments(): List<WallSegmentEntity>
    @Query("SELECT * FROM vertical_transitions ORDER BY id") suspend fun verticalTransitions(): List<VerticalTransitionEntity>
    @Query("SELECT * FROM points_of_interest ORDER BY id") suspend fun pointsOfInterest(): List<PointOfInterestEntity>
    @Query("SELECT * FROM reference_points ORDER BY id") suspend fun referencePoints(): List<ReferencePointEntity>
    @Query("SELECT * FROM qr_anchors ORDER BY id") suspend fun qrAnchors(): List<QrAnchorEntity>
    @Query("SELECT * FROM survey_sessions ORDER BY id") suspend fun surveySessions(): List<SurveySessionEntity>
    @Query("SELECT * FROM wifi_scan_snapshots ORDER BY id") suspend fun wifiScanSnapshots(): List<WifiScanSnapshotEntity>
    @Query("SELECT * FROM wifi_observations ORDER BY id") suspend fun wifiObservations(): List<WifiObservationEntity>
    @Query("SELECT * FROM aggregated_wifi_fingerprints ORDER BY id") suspend fun aggregatedWifiFingerprints(): List<AggregatedWifiFingerprintEntity>
    @Query("SELECT * FROM sensor_sessions ORDER BY id") suspend fun sensorSessions(): List<SensorSessionEntity>
    @Query("SELECT * FROM pdr_events ORDER BY id") suspend fun pdrEvents(): List<PdrEventEntity>
    @Query("SELECT * FROM positioning_sessions ORDER BY id") suspend fun positioningSessions(): List<PositioningSessionEntity>
    @Query("SELECT * FROM position_estimates ORDER BY id") suspend fun positionEstimates(): List<PositionEstimateEntity>
    @Query("SELECT * FROM correction_events ORDER BY id") suspend fun correctionEvents(): List<CorrectionEventEntity>
    @Query("SELECT * FROM test_runs ORDER BY id") suspend fun testRuns(): List<TestRunEntity>
    @Query("SELECT * FROM test_checkpoints ORDER BY id") suspend fun testCheckpoints(): List<TestCheckpointEntity>
    @Query("SELECT * FROM test_samples ORDER BY id") suspend fun testSamples(): List<TestSampleEntity>
    @Query("SELECT * FROM beacon_definitions ORDER BY id") suspend fun beaconDefinitions(): List<BeaconDefinitionEntity>
    @Query("SELECT * FROM ble_observations ORDER BY id") suspend fun bleObservations(): List<BleObservationEntity>
    @Query("SELECT * FROM aggregated_ble_fingerprints ORDER BY id") suspend fun aggregatedBleFingerprints(): List<AggregatedBleFingerprintEntity>
    @Query("SELECT * FROM floor_transition_events ORDER BY positioningSessionId, sequence") suspend fun floorTransitionEvents(): List<FloorTransitionEventEntity>
    @Query("SELECT * FROM magnetic_cells ORDER BY floorId, cellX, cellY") suspend fun magneticCells(): List<MagneticCellEntity>
    @Query("SELECT * FROM magnetic_walks ORDER BY id") suspend fun magneticWalks(): List<MagneticWalkEntity>
    @Upsert suspend fun upsertMagneticCells(values: List<MagneticCellEntity>)
    @Upsert suspend fun upsertMagneticWalks(values: List<MagneticWalkEntity>)

    @Upsert suspend fun upsertVenues(values: List<VenueEntity>)
    @Upsert suspend fun upsertFloors(values: List<FloorEntity>)
    @Upsert suspend fun upsertFloorPlanAssets(values: List<FloorPlanAssetEntity>)
    @Upsert suspend fun upsertWalkableRegions(values: List<WalkableRegionEntity>)
    @Upsert suspend fun upsertWallSegments(values: List<WallSegmentEntity>)
    @Upsert suspend fun upsertVerticalTransitions(values: List<VerticalTransitionEntity>)
    @Upsert suspend fun upsertPointsOfInterest(values: List<PointOfInterestEntity>)
    @Upsert suspend fun upsertReferencePoints(values: List<ReferencePointEntity>)
    @Upsert suspend fun upsertQrAnchors(values: List<QrAnchorEntity>)
    @Upsert suspend fun upsertSurveySessions(values: List<SurveySessionEntity>)
    @Upsert suspend fun upsertWifiScanSnapshots(values: List<WifiScanSnapshotEntity>)
    @Upsert suspend fun upsertWifiObservations(values: List<WifiObservationEntity>)
    @Upsert suspend fun upsertAggregatedWifiFingerprints(values: List<AggregatedWifiFingerprintEntity>)
    @Upsert suspend fun upsertSensorSessions(values: List<SensorSessionEntity>)
    @Upsert suspend fun upsertPdrEvents(values: List<PdrEventEntity>)
    @Upsert suspend fun upsertPositioningSessions(values: List<PositioningSessionEntity>)
    @Upsert suspend fun upsertPositionEstimates(values: List<PositionEstimateEntity>)
    @Upsert suspend fun upsertCorrectionEvents(values: List<CorrectionEventEntity>)
    @Upsert suspend fun upsertTestRuns(values: List<TestRunEntity>)
    @Upsert suspend fun upsertTestCheckpoints(values: List<TestCheckpointEntity>)
    @Upsert suspend fun upsertTestSamples(values: List<TestSampleEntity>)
    @Upsert suspend fun upsertBeaconDefinitions(values: List<BeaconDefinitionEntity>)
    @Upsert suspend fun upsertBleObservations(values: List<BleObservationEntity>)
    @Upsert suspend fun upsertAggregatedBleFingerprints(values: List<AggregatedBleFingerprintEntity>)
    @Upsert suspend fun upsertFloorTransitionEvents(values: List<FloorTransitionEventEntity>)


    // --- Restore safety: slim key lookups under the backup's parents (callers pass at most RESTORE_CHUNK ids). ---
    @Query("SELECT id, venueId AS k1, CAST(levelNumber AS TEXT) AS k2, '' AS k3 FROM floors WHERE venueId IN (:ids)") suspend fun floorKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, floorId AS k1, '' AS k2, '' AS k3 FROM floor_plan_assets WHERE floorId IN (:ids)") suspend fun floorPlanKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, floorId AS k1, name AS k2, '' AS k3 FROM reference_points WHERE floorId IN (:ids)") suspend fun referencePointKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, anchorId AS k1, '' AS k2, '' AS k3 FROM qr_anchors WHERE anchorId IN (:ids)") suspend fun qrAnchorKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, surveySessionId AS k1, CAST(scanSequence AS TEXT) AS k2, '' AS k3 FROM wifi_scan_snapshots WHERE surveySessionId IN (:ids)") suspend fun snapshotKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, snapshotId AS k1, bssid AS k2, '' AS k3 FROM wifi_observations WHERE snapshotId IN (:ids)") suspend fun observationKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, surveySessionId AS k1, referencePointId AS k2, bssid AS k3 FROM aggregated_wifi_fingerprints WHERE surveySessionId IN (:ids)") suspend fun aggregatedWifiKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, sensorSessionId AS k1, CAST(sequence AS TEXT) AS k2, '' AS k3 FROM pdr_events WHERE sensorSessionId IN (:ids)") suspend fun pdrKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, positioningSessionId AS k1, CAST(sequence AS TEXT) AS k2, method AS k3 FROM position_estimates WHERE positioningSessionId IN (:ids)") suspend fun estimateKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, venueId AS k1, checkpointCode AS k2, '' AS k3 FROM test_checkpoints WHERE venueId IN (:ids)") suspend fun checkpointKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, stableIdentifier AS k1, '' AS k2, '' AS k3 FROM beacon_definitions WHERE stableIdentifier IN (:ids)") suspend fun beaconKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, surveySessionId AS k1, referencePointId AS k2, stableIdentifier AS k3 FROM aggregated_ble_fingerprints WHERE surveySessionId IN (:ids)") suspend fun aggregatedBleKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id, positioningSessionId AS k1, CAST(sequence AS TEXT) AS k2, '' AS k3 FROM floor_transition_events WHERE positioningSessionId IN (:ids)") suspend fun floorEventKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT id FROM venues WHERE id IN (:ids)") suspend fun venueIdsIn(ids: List<String>): List<String>
    @Query("SELECT id FROM floors WHERE id IN (:ids)") suspend fun floorIdsIn(ids: List<String>): List<String>
    @Query("SELECT id FROM reference_points WHERE id IN (:ids)") suspend fun referencePointIdsIn(ids: List<String>): List<String>
    @Query("SELECT id FROM survey_sessions WHERE id IN (:ids)") suspend fun surveySessionIdsIn(ids: List<String>): List<String>
    @Query("SELECT id FROM positioning_sessions WHERE id IN (:ids)") suspend fun positioningSessionIdsIn(ids: List<String>): List<String>
    @Query("SELECT id FROM test_runs WHERE id IN (:ids)") suspend fun testRunIdsIn(ids: List<String>): List<String>
    @Query("SELECT id, floorId AS k1, '' AS k2, '' AS k3 FROM magnetic_walks WHERE status = 'ACCEPTED' AND floorId IN (:ids)") suspend fun acceptedMagneticWalkKeys(ids: List<String>): List<KeyRow>
    @Query("SELECT DISTINCT floorId FROM magnetic_cells WHERE floorId IN (:ids)") suspend fun floorsWithMagneticCells(ids: List<String>): List<String>
    @Query("SELECT id FROM magnetic_walks WHERE id IN (:ids)") suspend fun magneticWalkIdsIn(ids: List<String>): List<String>

    /** Read-only look at what a restore would do. Throws [RestoreClashException] if it cannot be merged safely. */
    @Transaction
    suspend fun previewRestore(value: TurnDatabaseExport): RestoreSummary {
        val errors = value.validationErrors()
        require(errors.isEmpty()) { errors.joinToString(prefix = "Invalid TURN import: ", separator = "; ") }
        val clashes = findRestoreClashes(value)
        if (clashes.isNotEmpty()) throw RestoreClashException(clashes)
        val magnetic = magneticPlanFor(value)
        return buildRestoreSummary(value, existingIdsFor(value)).let { it.copy(notes = it.notes + magnetic.notes) }
    }

    @Transaction
    suspend fun createExport(exportedAtEpochMillis: Long): TurnDatabaseExport = TurnDatabaseExport(
        scanDrafts = scanDrafts(),
        exportedAtEpochMillis = exportedAtEpochMillis,
        venues = venues(),
        floors = floors(),
        floorPlanAssets = floorPlanAssets(),
        walkableRegions = walkableRegions(),
        wallSegments = wallSegments(),
        verticalTransitions = verticalTransitions(),
        pointsOfInterest = pointsOfInterest(),
        navigationNodes = navigationNodes(),
        navigationEdges = navigationEdges(),
        referencePoints = referencePoints(),
        qrAnchors = qrAnchors(),
        surveySessions = surveySessions(),
        wifiScanSnapshots = wifiScanSnapshots(),
        wifiObservations = wifiObservations(),
        aggregatedWifiFingerprints = aggregatedWifiFingerprints(),
        sensorSessions = sensorSessions(),
        pdrEvents = pdrEvents(),
        positioningSessions = positioningSessions(),
        positionEstimates = positionEstimates(),
        correctionEvents = correctionEvents(),
        testRuns = testRuns(),
        testCheckpoints = testCheckpoints(),
        testSamples = testSamples(),
        beaconDefinitions = beaconDefinitions(),
        bleObservations = bleObservations(),
        aggregatedBleFingerprints = aggregatedBleFingerprints(),
        floorTransitionEvents = floorTransitionEvents(),
        magneticCells = magneticCells(),
        magneticWalks = magneticWalks(),
    )

    @Transaction
    suspend fun mergeValidated(value: TurnDatabaseExport) {
        val errors = value.validationErrors()
        require(errors.isEmpty()) { errors.joinToString(prefix = "Invalid TURN import: ", separator = "; ") }
        // Same transaction as the writes: an incoming row that clashes on a secondary unique index would otherwise be dropped silently.
        val clashes = findRestoreClashes(value)
        if (clashes.isNotEmpty()) throw RestoreClashException(clashes)
        upsertVenues(value.venues)
        upsertFloors(value.floors)
        upsertScanDrafts(value.scanDrafts)
        upsertFloorPlanAssets(value.floorPlanAssets)
        upsertWalkableRegions(value.walkableRegions)
        upsertWallSegments(value.wallSegments)
        upsertVerticalTransitions(value.verticalTransitions)
        upsertPointsOfInterest(value.pointsOfInterest)
        upsertNavigationNodes(value.navigationNodes)
        upsertNavigationEdges(value.navigationEdges)
        upsertReferencePoints(value.referencePoints)
        upsertQrAnchors(value.qrAnchors)
        upsertSurveySessions(value.surveySessions)
        upsertWifiScanSnapshots(value.wifiScanSnapshots)
        upsertWifiObservations(value.wifiObservations)
        upsertAggregatedWifiFingerprints(value.aggregatedWifiFingerprints)
        upsertSensorSessions(value.sensorSessions)
        upsertPdrEvents(value.pdrEvents)
        upsertPositioningSessions(value.positioningSessions)
        upsertPositionEstimates(value.positionEstimates)
        upsertCorrectionEvents(value.correctionEvents)
        upsertFloorTransitionEvents(value.floorTransitionEvents)
        upsertTestRuns(value.testRuns)
        upsertTestCheckpoints(value.testCheckpoints)
        upsertTestSamples(value.testSamples)
        upsertBeaconDefinitions(value.beaconDefinitions)
        upsertBleObservations(value.bleObservations)
        upsertAggregatedBleFingerprints(value.aggregatedBleFingerprints)
        // Magnetic cells are running averages: the side with more accepted walks keeps its map whole (see chooseMagneticCells).
        val magnetic = magneticPlanFor(value)
        upsertMagneticCells(value.magneticCells.filter { it.floorId !in magnetic.keepPhoneFloors })
        upsertMagneticWalks(value.magneticWalks.filter { it.id !in magnetic.skipWalkIds })
    }
}

class RoomBackupRepository(private val dao: BackupDao) {
    suspend fun createExport(exportedAtEpochMillis: Long): TurnDatabaseExport =
        dao.createExport(exportedAtEpochMillis)

    suspend fun mergeValidated(value: TurnDatabaseExport) = dao.mergeValidated(value)

    suspend fun previewRestore(value: TurnDatabaseExport): RestoreSummary = dao.previewRestore(value)
}
