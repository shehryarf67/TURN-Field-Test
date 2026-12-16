package com.turn.fieldtest.data.export

/** Never more ids than this in one IN (...) list; SQLite allows few variables per statement. */
internal const val RESTORE_CHUNK = 500

private suspend fun lookup(ids: Collection<String>, query: suspend (List<String>) -> List<KeyRow>): List<KeyRow> =
    ids.distinct().chunked(RESTORE_CHUNK).flatMap { query(it) }

/**
 * Checks every secondary unique index of the database against the backup, before anything is written. For each table
 * it reads only the existing rows under the backup's parents (in chunks) and compares keys in memory.
 */
internal suspend fun BackupDao.findRestoreClashes(value: TurnDatabaseExport): List<RestoreClash> {
    val venueName = value.venues.associate { it.id to it.name }
    val floorName = value.floors.associate { it.id to it.name }
    val floorVenue = value.floors.associate { it.id to (venueName[it.venueId] ?: "a building") }
    val floorLabel = { floorId: String -> "\"${floorName[floorId] ?: "a floor"}\" of ${floorVenue[floorId] ?: "a building"}" }
    val result = mutableListOf<RestoreClash>()

    // Floors: one level per building.
    val floorById = value.floors.associateBy { it.id }
    result += findKeyClashes("floors",
        value.floors.map { KeyRow(it.id, it.venueId, it.levelNumber.toString()) },
        lookup(value.floors.map { it.venueId }, this::floorKeys),
    ) { r -> val f = floorById.getValue(r.id); "floor ${f.levelNumber} (\"${f.name}\") of ${venueName[f.venueId] ?: "a building"} already exists as a different floor" }

    result += findKeyClashes("floor plans",
        value.floorPlanAssets.map { KeyRow(it.id, it.floorId) },
        lookup(value.floorPlanAssets.map { it.floorId }, this::floorPlanKeys),
    ) { r -> "floor ${floorLabel(r.k1)} already has a different floor plan picture saved" }

    result += findKeyClashes("Wi-Fi spots",
        value.referencePoints.map { KeyRow(it.id, it.floorId, it.name) },
        lookup(value.referencePoints.map { it.floorId }, this::referencePointKeys),
    ) { r -> "a Wi-Fi spot called \"${r.k2}\" on floor ${floorLabel(r.k1)} already exists as a different spot" }

    result += findKeyClashes("QR codes",
        value.qrAnchors.map { KeyRow(it.id, it.anchorId) },
        lookup(value.qrAnchors.map { it.anchorId }, this::qrAnchorKeys),
    ) { r -> "the QR code \"${r.k1}\" already exists as a different code" }

    result += findKeyClashes("Wi-Fi scans",
        value.wifiScanSnapshots.map { KeyRow(it.id, it.surveySessionId, it.scanSequence.toString()) },
        lookup(value.wifiScanSnapshots.map { it.surveySessionId }, this::snapshotKeys),
    ) { r -> "scan number ${r.k2} of a Wi-Fi recording already exists as a different scan" }

    result += findKeyClashes("Wi-Fi readings",
        value.wifiObservations.map { KeyRow(it.id, it.snapshotId, it.bssid) },
        lookup(value.wifiObservations.map { it.snapshotId }, this::observationKeys),
    ) { _ -> "a Wi-Fi reading in a scan already exists as a different reading" }

    result += findKeyClashes("Wi-Fi averages",
        value.aggregatedWifiFingerprints.map { KeyRow(it.id, it.surveySessionId, it.referencePointId, it.bssid) },
        lookup(value.aggregatedWifiFingerprints.map { it.surveySessionId }, this::aggregatedWifiKeys),
    ) { _ -> "an averaged Wi-Fi reading already exists as a different one" }

    result += findKeyClashes("step records",
        value.pdrEvents.map { KeyRow(it.id, it.sensorSessionId, it.sequence.toString()) },
        lookup(value.pdrEvents.map { it.sensorSessionId }, this::pdrKeys),
    ) { _ -> "a step record already exists as a different record" }

    result += findKeyClashes("position estimates",
        value.positionEstimates.map { KeyRow(it.id, it.positioningSessionId, it.sequence.toString(), it.method) },
        lookup(value.positionEstimates.map { it.positioningSessionId }, this::estimateKeys),
    ) { _ -> "a position estimate in a walk already exists as a different estimate" }

    result += findKeyClashes("test points",
        value.testCheckpoints.map { KeyRow(it.id, it.venueId, it.checkpointCode) },
        lookup(value.testCheckpoints.map { it.venueId }, this::checkpointKeys),
    ) { r -> "the test point \"${r.k2}\" in ${venueName[r.k1] ?: "a building"} already exists as a different point" }

    result += findKeyClashes("beacons",
        value.beaconDefinitions.map { KeyRow(it.id, it.stableIdentifier) },
        lookup(value.beaconDefinitions.map { it.stableIdentifier }, this::beaconKeys),
    ) { r -> "the Bluetooth beacon \"${r.k1}\" already exists as a different beacon" }

    result += findKeyClashes("Bluetooth averages",
        value.aggregatedBleFingerprints.map { KeyRow(it.id, it.surveySessionId, it.referencePointId, it.stableIdentifier) },
        lookup(value.aggregatedBleFingerprints.map { it.surveySessionId }, this::aggregatedBleKeys),
    ) { _ -> "an averaged Bluetooth reading already exists as a different one" }

    result += findKeyClashes("floor changes",
        value.floorTransitionEvents.map { KeyRow(it.id, it.positioningSessionId, it.sequence.toString()) },
        lookup(value.floorTransitionEvents.map { it.positioningSessionId }, this::floorEventKeys),
    ) { _ -> "a floor change in a walk already exists as a different one" }

    return result
}

/** Ids already on the phone for the kinds the confirm dialog counts. */
internal suspend fun BackupDao.existingIdsFor(value: TurnDatabaseExport): ExistingIds {
    suspend fun ids(rows: List<String>, query: suspend (List<String>) -> List<String>) =
        rows.distinct().chunked(RESTORE_CHUNK).flatMapTo(hashSetOf()) { query(it) }
    return ExistingIds(
        venues = ids(value.venues.map { it.id }, this::venueIdsIn),
        floors = ids(value.floors.map { it.id }, this::floorIdsIn),
        referencePoints = ids(value.referencePoints.map { it.id }, this::referencePointIdsIn),
        surveySessions = ids(value.surveySessions.map { it.id }, this::surveySessionIdsIn),
        positioningSessions = ids(value.positioningSessions.map { it.id }, this::positioningSessionIdsIn),
        testRuns = ids(value.testRuns.map { it.id }, this::testRunIdsIn),
    )
}
