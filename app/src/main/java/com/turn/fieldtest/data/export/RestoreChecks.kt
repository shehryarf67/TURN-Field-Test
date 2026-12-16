package com.turn.fieldtest.data.export

/** Never more ids than this in one IN (...) list; SQLite allows few variables per statement. */
internal const val RESTORE_CHUNK = 500

internal typealias KeyLookup = suspend (List<String>) -> List<KeyRow>
internal typealias IdLookup = suspend (List<String>) -> List<String>

/** The database reads the restore checks need, as plain functions so tests can swap in fakes and count the calls. */
internal class RestoreLookups(
    val floors: KeyLookup, val floorPlans: KeyLookup, val referencePoints: KeyLookup, val qrAnchors: KeyLookup,
    val snapshots: KeyLookup, val observations: KeyLookup, val aggregatedWifi: KeyLookup, val pdr: KeyLookup,
    val estimates: KeyLookup, val checkpoints: KeyLookup, val beacons: KeyLookup, val aggregatedBle: KeyLookup,
    val floorEvents: KeyLookup,
)

internal class IdLookups(
    val venues: IdLookup, val floors: IdLookup, val referencePoints: IdLookup,
    val surveySessions: IdLookup, val positioningSessions: IdLookup, val testRuns: IdLookup,
)

internal fun BackupDao.restoreLookups() = RestoreLookups(this::floorKeys, this::floorPlanKeys, this::referencePointKeys, this::qrAnchorKeys, this::snapshotKeys,
    this::observationKeys, this::aggregatedWifiKeys, this::pdrKeys, this::estimateKeys, this::checkpointKeys, this::beaconKeys, this::aggregatedBleKeys, this::floorEventKeys)

internal fun BackupDao.idLookups() = IdLookups(this::venueIdsIn, this::floorIdsIn, this::referencePointIdsIn, this::surveySessionIdsIn,
    this::positioningSessionIdsIn, this::testRunIdsIn)

/** Runs [query] over [ids] in chunks of at most [RESTORE_CHUNK], never once per row. */
internal suspend fun <R> lookupInChunks(ids: Collection<String>, query: suspend (List<String>) -> List<R>): List<R> =
    ids.distinct().chunked(RESTORE_CHUNK).flatMap { query(it) }

private suspend fun lookup(ids: Collection<String>, query: KeyLookup): List<KeyRow> = lookupInChunks(ids, query)

internal suspend fun BackupDao.findRestoreClashes(value: TurnDatabaseExport): List<RestoreClash> =
    findRestoreClashes(value, restoreLookups())

/**
 * Checks every secondary unique index of the database against the backup, before anything is written. For each table
 * it reads only the existing rows under the backup's parents (in chunks) and compares keys in memory.
 */
internal suspend fun findRestoreClashes(value: TurnDatabaseExport, db: RestoreLookups): List<RestoreClash> {
    val venueName = value.venues.associate { it.id to it.name }
    val floorName = value.floors.associate { it.id to it.name }
    val floorVenue = value.floors.associate { it.id to (venueName[it.venueId] ?: "a building") }
    val floorLabel = { floorId: String -> "\"${floorName[floorId] ?: "a floor"}\" of ${floorVenue[floorId] ?: "a building"}" }
    val result = mutableListOf<RestoreClash>()

    // Floors: one level per building.
    val floorById = value.floors.associateBy { it.id }
    result += findKeyClashes("floors",
        value.floors.map { KeyRow(it.id, it.venueId, it.levelNumber.toString()) },
        lookup(value.floors.map { it.venueId }, db.floors),
    ) { r -> val f = floorById.getValue(r.id); "floor ${f.levelNumber} (\"${f.name}\") of ${venueName[f.venueId] ?: "a building"} already exists as a different floor" }

    result += findKeyClashes("floor plans",
        value.floorPlanAssets.map { KeyRow(it.id, it.floorId) },
        lookup(value.floorPlanAssets.map { it.floorId }, db.floorPlans),
    ) { r -> "floor ${floorLabel(r.k1)} already has a different floor plan picture saved" }

    result += findKeyClashes("Wi-Fi spots",
        value.referencePoints.map { KeyRow(it.id, it.floorId, it.name) },
        lookup(value.referencePoints.map { it.floorId }, db.referencePoints),
    ) { r -> "a Wi-Fi spot called \"${r.k2}\" on floor ${floorLabel(r.k1)} already exists as a different spot" }

    result += findKeyClashes("QR codes",
        value.qrAnchors.map { KeyRow(it.id, it.anchorId) },
        lookup(value.qrAnchors.map { it.anchorId }, db.qrAnchors),
    ) { r -> "the QR code \"${r.k1}\" already exists as a different code" }

    result += findKeyClashes("Wi-Fi scans",
        value.wifiScanSnapshots.map { KeyRow(it.id, it.surveySessionId, it.scanSequence.toString()) },
        lookup(value.wifiScanSnapshots.map { it.surveySessionId }, db.snapshots),
    ) { r -> "scan number ${r.k2} of a Wi-Fi recording already exists as a different scan" }

    result += findKeyClashes("Wi-Fi readings",
        value.wifiObservations.map { KeyRow(it.id, it.snapshotId, it.bssid) },
        lookup(value.wifiObservations.map { it.snapshotId }, db.observations),
    ) { _ -> "a Wi-Fi reading in a scan already exists as a different reading" }

    result += findKeyClashes("Wi-Fi averages",
        value.aggregatedWifiFingerprints.map { KeyRow(it.id, it.surveySessionId, it.referencePointId, it.bssid) },
        lookup(value.aggregatedWifiFingerprints.map { it.surveySessionId }, db.aggregatedWifi),
    ) { _ -> "an averaged Wi-Fi reading already exists as a different one" }

    result += findKeyClashes("step records",
        value.pdrEvents.map { KeyRow(it.id, it.sensorSessionId, it.sequence.toString()) },
        lookup(value.pdrEvents.map { it.sensorSessionId }, db.pdr),
    ) { _ -> "a step record already exists as a different record" }

    result += findKeyClashes("position estimates",
        value.positionEstimates.map { KeyRow(it.id, it.positioningSessionId, it.sequence.toString(), it.method) },
        lookup(value.positionEstimates.map { it.positioningSessionId }, db.estimates),
    ) { _ -> "a position estimate in a walk already exists as a different estimate" }

    result += findKeyClashes("test points",
        value.testCheckpoints.map { KeyRow(it.id, it.venueId, it.checkpointCode) },
        lookup(value.testCheckpoints.map { it.venueId }, db.checkpoints),
    ) { r -> "the test point \"${r.k2}\" in ${venueName[r.k1] ?: "a building"} already exists as a different point" }

    result += findKeyClashes("beacons",
        value.beaconDefinitions.map { KeyRow(it.id, it.stableIdentifier) },
        lookup(value.beaconDefinitions.map { it.stableIdentifier }, db.beacons),
    ) { r -> "the Bluetooth beacon \"${r.k1}\" already exists as a different beacon" }

    result += findKeyClashes("Bluetooth averages",
        value.aggregatedBleFingerprints.map { KeyRow(it.id, it.surveySessionId, it.referencePointId, it.stableIdentifier) },
        lookup(value.aggregatedBleFingerprints.map { it.surveySessionId }, db.aggregatedBle),
    ) { _ -> "an averaged Bluetooth reading already exists as a different one" }

    result += findKeyClashes("floor changes",
        value.floorTransitionEvents.map { KeyRow(it.id, it.positioningSessionId, it.sequence.toString()) },
        lookup(value.floorTransitionEvents.map { it.positioningSessionId }, db.floorEvents),
    ) { _ -> "a floor change in a walk already exists as a different one" }

    return result
}

/** Ids already on the phone for the kinds the confirm dialog counts. */
internal suspend fun BackupDao.existingIdsFor(value: TurnDatabaseExport): ExistingIds = existingIdsFor(value, idLookups())

internal suspend fun existingIdsFor(value: TurnDatabaseExport, db: IdLookups): ExistingIds {
    suspend fun ids(rows: List<String>, query: IdLookup) = lookupInChunks(rows, query).toHashSet()
    return ExistingIds(
        venues = ids(value.venues.map { it.id }, db.venues),
        floors = ids(value.floors.map { it.id }, db.floors),
        referencePoints = ids(value.referencePoints.map { it.id }, db.referencePoints),
        surveySessions = ids(value.surveySessions.map { it.id }, db.surveySessions),
        positioningSessions = ids(value.positioningSessions.map { it.id }, db.positioningSessions),
        testRuns = ids(value.testRuns.map { it.id }, db.testRuns),
    )
}

/** Decides per floor whether the backup's magnetic cells or the phone's survive; see [chooseMagneticCells]. */
internal suspend fun BackupDao.magneticPlanFor(value: TurnDatabaseExport): MagneticPlan {
    val floors = value.magneticCells.map { it.floorId }.distinct()
    if (floors.isEmpty()) return MagneticPlan(emptySet(), emptyList())
    val phoneWalks = lookupInChunks(floors, this::acceptedMagneticWalkKeys).groupBy({ it.k1 }, { it.id }).mapValues { it.value.toSet() }
    val phoneCells = lookupInChunks(floors, this::floorsWithMagneticCells).toSet()
    val phoneWalkIds = lookupInChunks(value.magneticWalks.map { it.id }, this::magneticWalkIdsIn).toSet()
    return buildMagneticPlan(value, phoneWalks, phoneCells, phoneWalkIds)
}
