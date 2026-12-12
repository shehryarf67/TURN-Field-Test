package com.turn.fieldtest.data.repository

import androidx.room.withTransaction
import com.turn.fieldtest.core.FloorAlignment
import com.turn.fieldtest.core.FloorAlignmentSolver
import com.turn.fieldtest.core.FloorElevations
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricMap
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MetricPolygon
import com.turn.fieldtest.core.WallSegment
import com.turn.fieldtest.core.validateSimpleWalkablePolygon
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.mapper.core.ScanDocument
import com.turn.fieldtest.mapper.data.ScanRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import java.util.UUID

/** Physical project identity is independent of display names and demo selection. */
data class ProjectContext(val venueId: String, val floorId: String) {
    init {
        require(venueId.isNotBlank() && floorId.isNotBlank())
    }
}

data class ProjectSummary(
    val venueId: String,
    val floorId: String,
    val venueName: String,
    val floorName: String,
    val referencePointCount: Int,
    val fingerprintPointCount: Int,
    val surveySessionCount: Int,
    val positioningSessionCount: Int,
    val floorLevel: Int = 0,
    val standaloneArFloor: Boolean = false,
    val hasArDrafts: Boolean = false,
    val hasPublishedArDraft: Boolean = false,
) {
    val context: ProjectContext get() = ProjectContext(venueId, floorId)
}

/** Pure selection policy: missing saved IDs never silently open an unrelated project. */
fun resolveSavedProject(projects: List<ProjectSummary>, venueId: String?, floorId: String?): ProjectContext? {
    if (venueId != null || floorId != null) {
        return projects.firstOrNull { it.venueId == venueId && it.floorId == floorId }?.context
    }
    return projects.singleOrNull()?.context
}

data class ProjectInput(val venueName: String, val floorName: String) {
    fun validated(): ProjectInput {
        val result = copy(venueName = venueName.trim(), floorName = floorName.trim())
        require(result.venueName.isNotEmpty() && result.floorName.isNotEmpty()) { "Enter a venue and floor name" }
        require(result.venueName.length <= 120 && result.floorName.length <= 120) { "Names must be at most 120 characters" }
        return result
    }
}

/** All rows are read in one transaction, then retained unchanged for the active session. */
data class SavedFloorMap(
    val venue: VenueEntity,
    val floor: FloorEntity,
    val asset: FloorPlanAssetEntity?,
    val regions: List<WalkableRegionEntity>,
    val walls: List<WallSegmentEntity>,
    val points: List<ReferencePointEntity>,
    val anchors: List<QrAnchorEntity>,
    val hasMeasurements: Boolean,
    val nodes: List<NavigationNodeEntity> = emptyList(),
    val edges: List<NavigationEdgeEntity> = emptyList(),
    val destinations: List<PointOfInterestEntity> = emptyList(),
) {
    val context get() = ProjectContext(venue.id, floor.id)

    fun metricMap(): MetricMap {
        val polygons = regions.filter { it.enabled }.map { decodePolygon(it.polygonJson) }
        require(polygons.isNotEmpty()) { "Draw and save a walkable polygon before starting a session" }
        polygons.forEach(::validateSimpleWalkablePolygon)
        return MetricMap(mapOf(floor.id to MapFloor(floor.id, polygons, walls.filter { it.enabled }.map {
            WallSegment(it.id, MetricPoint(it.startXMetres, it.startYMetres), MetricPoint(it.endXMetres, it.endYMetres))
        })))
    }
}

fun decodePolygon(value: String): MetricPolygon = MetricPolygon(Json.parseToJsonElement(value).jsonArray.map {
    MetricPoint(it.jsonObject.getValue("x").jsonPrimitive.double, it.jsonObject.getValue("y").jsonPrimitive.double)
})

data class DestinationArea(val destinationId: String, val polygon: MetricPolygon)

/** Recover persisted mapper room outlines without treating rooms as walkable corridors. */
fun SavedFloorMap.destinationAreas(): List<DestinationArea> = mapperDestinationAreas()

class ProjectRepository(private val database: TurnDatabase, private val filesDir: java.io.File? = null) {
    private val repositories = RoomRepositories.from(database)
    fun observeProjects() = database.floorPlanDao().observeProjects()

    suspend fun create(input: ProjectInput, now: Long): ProjectContext = database.withTransaction {
        val names = input.validated()
        val context = ProjectContext("VEN-${UUID.randomUUID()}", "FL-${UUID.randomUUID()}")
        repositories.venues.save(VenueEntity(context.venueId, names.venueName,
            createdAtEpochMillis = now, updatedAtEpochMillis = now))
        repositories.floorPlans.save(FloorEntity(context.floorId, context.venueId, names.floorName,
            levelNumber = 0, widthMetres = 42.0, heightMetres = 28.0,
            createdAtEpochMillis = now, updatedAtEpochMillis = now))
        context
    }

    /** Renames a building only; its floors, maps and measurements are untouched. */
    suspend fun renameBuilding(venueId: String, name: String, now: Long) {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 120) { "Enter a building name of at most 120 characters" }
        val venue = requireNotNull(repositories.venues.venue(venueId)) { "Saved building is unavailable" }
        repositories.venues.save(venue.copy(name = clean, updatedAtEpochMillis = now))
    }

    /** Adds an empty floor to an existing building; floor identity stays independent of its name. */
    suspend fun addFloor(venueId: String, floorName: String, levelNumber: Int, now: Long): ProjectContext = database.withTransaction {
        val name = floorName.trim()
        require(name.isNotEmpty() && name.length <= 120) { "Enter a floor name of at most 120 characters" }
        requireNotNull(repositories.venues.venue(venueId)) { "Saved building is unavailable" }
        val siblings = database.floorPlanDao().observeFloors(venueId).first()
        require(siblings.none { it.name.equals(name, ignoreCase = true) }) { "This building already has a floor named $name" }
        // floors has a unique (venueId, levelNumber) index; @Upsert would otherwise skip the row silently.
        require(siblings.none { it.levelNumber == levelNumber }) { "This building already has a floor at level $levelNumber" }
        val context = ProjectContext(venueId, "FL-${UUID.randomUUID()}")
        repositories.floorPlans.save(FloorEntity(context.floorId, venueId, name, levelNumber = levelNumber,
            widthMetres = 42.0, heightMetres = 28.0, createdAtEpochMillis = now, updatedAtEpochMillis = now))
        context
    }

    /** Edits metadata on the existing floor so every reference to its ID stays valid. */
    suspend fun editFloor(context: ProjectContext, name: String, level: Int, now: Long) = database.withTransaction {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 120) { "Enter a floor name of up to 120 characters" }
        val dao = database.floorPlanDao()
        val floor = requireNotNull(dao.getFloor(context.floorId)?.takeIf { it.venueId == context.venueId }) {
            "This floor is no longer in the building"
        }
        val siblings = dao.observeFloors(context.venueId).first().filterNot { it.id == floor.id }
        require(siblings.none { it.levelNumber == level }) { "Another floor already uses level $level" }
        require(siblings.none { it.name.equals(cleanName, ignoreCase = true) }) { "Another floor already has that name" }
        if (floor.name != cleanName || floor.levelNumber != level) {
            dao.upsertFloor(floor.copy(name = cleanName, levelNumber = level, updatedAtEpochMillis = now))
        }
    }

    /** Remove the selected building and preserve any drafts backing floors in other buildings. */
    suspend fun deleteBuilding(venueId: String) {
        val images = mutableListOf<String>()
        database.withTransaction {
            val venue = requireNotNull(repositories.venues.venue(venueId)) { "Saved building is unavailable" }
            val floorIds = database.floorPlanDao().observeFloors(venueId).first().map { it.id }.toSet()
            floorIds.forEach { id -> database.floorPlanDao().observeAsset(id).first()?.contentUri?.let(images::add) }
            keepDraftOwnershipValid(floorIds)
            database.evaluationDao().deleteSamplesForVenue(venueId)
            repositories.venues.delete(venue)
        }
        removeImages(images)
    }

    /** Deletes the app-owned image files of removed floors, once the database change has committed. */
    private suspend fun removeImages(uris: List<String>) {
        val dir = filesDir ?: return
        uris.distinct().forEach { uri ->
            // An image another floor still points at stays.
            val stillUsed = database.floorPlanDao().observeProjects().first().any { p ->
                database.floorPlanDao().observeAsset(p.floorId).first()?.contentUri == uri
            }
            if (!stillUsed) deleteOwnedImage(dir, uri)
        }
    }

    suspend fun deleteFloor(context: ProjectContext) {
        var image: String? = null
        database.withTransaction {
            val plans = database.floorPlanDao()
            val siblings = plans.observeFloors(context.venueId).first()
            val floor = requireNotNull(siblings.firstOrNull { it.id == context.floorId }) { "Saved floor is unavailable" }
            require(siblings.size > 1) { "Delete the building to remove its last floor" }
            image = plans.observeAsset(floor.id).first()?.contentUri
            keepDraftOwnershipValid(setOf(floor.id))
            siblings.filter { FloorAlignment.fromJsonOrNull(it.frameAlignmentJson)?.toFloorId == floor.id }
                .forEach { plans.clearFrameAlignment(it.id) }
            database.evaluationDao().deleteSamplesForFloor(floor.id)
            plans.deleteFloor(floor)
        }
        image?.let { removeImages(listOf(it)) }
    }

    private suspend fun keepDraftOwnershipValid(deletedFloors: Set<String>) {
        val drafts = database.scanDraftDao()
        val plans = database.floorPlanDao()
        val affected = deletedFloors.flatMap { drafts.referencingFloor(it) }.distinctBy { it.id }
        for (row in affected) {
            val doc = runCatching { ScanRepository.json.decodeFromString<ScanDocument>(row.documentJson) }.getOrNull() ?: continue
            val updated = if (row.floorId in deletedFloors) {
                val targetId = doc.publishedFloorId?.takeUnless { it in deletedFloors } ?: continue
                val target = plans.getFloor(targetId) ?: continue
                doc.copy(floorId = target.id, venueId = target.venueId)
            } else if (doc.publishedFloorId?.let(deletedFloors::contains) == true) {
                doc.copy(publishedFloorId = null, publishedVenueId = null, publicationTransform = null,
                    publicationIssues = emptyList(), status = "DRAFT")
            } else continue
            drafts.save(row.copy(floorId = updated.floorId, status = updated.status,
                documentJson = ScanRepository.json.encodeToString(ScanDocument.serializer(), updated)))
        }
    }

    /** Moves a published scan into another building without replacing either floor or changing its map frame. */
    suspend fun moveArFloor(source: ProjectContext, targetVenue: String, floorName: String, level: Int, now: Long): ProjectContext =
        database.withTransaction {
            val name = floorName.trim()
            require(name.isNotEmpty() && name.length <= 120) { "Enter a floor name of at most 120 characters" }
            require(source.venueId != targetVenue) { "Choose a different building" }
            val sourceVenue = requireNotNull(repositories.venues.venue(source.venueId)) { "The scan's building is unavailable" }
            val floors = database.floorPlanDao()
            val floor = requireNotNull(floors.observeFloors(sourceVenue.id).first().singleOrNull()) {
                "Only a standalone scan can be moved"
            }
            require(sourceVenue.notes?.startsWith("Walk Mapper revision of ") == true && floor.id == source.floorId) {
                "This action is available for standalone Walk Mapper scans"
            }
            requireNotNull(repositories.venues.venue(targetVenue)) { "The destination building is unavailable" }
            val siblings = floors.observeFloors(targetVenue).first()
            val slot = siblings.firstOrNull { it.levelNumber == level }
            require(siblings.none { it.id != slot?.id && it.name.equals(name, ignoreCase = true) }) {
                "The destination already has a floor named $name"
            }
            require(floors.observeTransitions(source.floorId).first().isEmpty()) { "This floor already has a stair or lift link" }

            val records = database.floorMoveDao()
            val drafts = database.scanDraftDao()
            val json = ScanRepository.json
            val slotDrafts = if (slot == null) emptyList() else {
                require(slot.mapperSourceJson == null && slot.frameAlignmentJson == null &&
                    siblings.none { FloorAlignment.fromJsonOrNull(it.frameAlignmentJson)?.toFloorId == slot.id } &&
                    !records.hasSavedFloorData(slot.id)) {
                    "Level $level already has a saved map, alignment, or recordings"
                }
                drafts.referencingFloor(slot.id).mapNotNull { row ->
                    val doc = json.decodeFromString<ScanDocument>(row.documentJson)
                    require(doc.publishedFloorId != slot.id) { "Level $level is already a published scan" }
                    (row to doc).takeIf { row.floorId == slot.id }
                }
            }
            records.duplicateCheckpoint(source.venueId, targetVenue)?.let {
                throw IllegalArgumentException("Both buildings have a checkpoint named $it. Use a different destination building.")
            }
            if (slot != null) {
                slotDrafts.forEach { (row, doc) ->
                    val updated = doc.copy(floorId = source.floorId, venueId = targetVenue)
                    drafts.save(row.copy(floorId = source.floorId, documentJson = json.encodeToString(ScanDocument.serializer(), updated)))
                }
                floors.deleteFloor(slot)
            }
            val heightFrom = if (slot?.elevationMetres != null) slot else floor
            floors.moveFloor(source.floorId, targetVenue, name, level, heightFrom.elevationMetres, heightFrom.elevationSigmaMetres, now)
            records.surveys(source.venueId, targetVenue)
            records.positioning(source.venueId, targetVenue)
            records.testRuns(source.venueId, targetVenue)
            records.checkpoints(source.venueId, targetVenue)
            records.beacons(source.venueId, targetVenue)

            drafts.referencingFloor(source.floorId).forEach { row ->
                val doc = json.decodeFromString<ScanDocument>(row.documentJson)
                val updated = doc.copy(
                    venueId = if (doc.floorId == source.floorId) targetVenue else doc.venueId,
                    publishedVenueId = if (doc.publishedFloorId == source.floorId) targetVenue else doc.publishedVenueId,
                )
                if (updated != doc) drafts.save(row.copy(documentJson = json.encodeToString(ScanDocument.serializer(), updated)))
            }
            ProjectContext(targetVenue, source.floorId)
        }

    /**
     * Saves every floor's elevation in one building (schema 8). Either all are null (cleared: nominal storey height)
     * or every floor of the building gets a valid elevation ([FloorElevations.validationError]).
     */
    suspend fun setFloorElevations(venueId: String, elevations: Map<String, Double?>, now: Long, sigmas: Map<String, Double?> = emptyMap()) = database.withTransaction {
        val floors = database.floorPlanDao().observeFloors(venueId).first()
        require(elevations.keys.all { id -> floors.any { it.id == id } }) { "A floor is not part of this building" }
        val values = floors.associate { it.id to elevations[it.id] }
        if (values.values.any { it != null }) {
            FloorElevations.validationError(floors.associate { it.id to it.levelNumber }, values, floors.associate { it.id to it.name })
                ?.let { throw IllegalArgumentException(it) }
        }
        // Schema 9: an uncertainty belongs to a height; cleared heights clear it too.
        val sigma = floors.associate { f -> f.id to sigmas[f.id]?.takeIf { values[f.id] != null } }
        sigma.values.filterNotNull().forEach { s -> FloorElevations.sigmaError(s)?.let { throw IllegalArgumentException(it) } }
        floors.filter { it.elevationMetres != values[it.id] || it.elevationSigmaMetres != sigma[it.id] }
            .forEach { repositories.floorPlans.save(it.copy(elevationMetres = values[it.id], elevationSigmaMetres = sigma[it.id], updatedAtEpochMillis = now)) }
    }

    /**
     * Saves (or with null removes) [floorId]'s alignment onto another floor of the same building (schema 8). An
     * alignment the other way round between the same two floors is removed, so each pair has one.
     */
    suspend fun setFloorAlignment(floorId: String, alignment: FloorAlignment?, now: Long) = database.withTransaction {
        val floor = requireNotNull(repositories.floorPlans.floor(floorId)) { "Saved floor is unavailable" }
        if (alignment == null) {
            repositories.floorPlans.save(floor.copy(frameAlignmentJson = null, updatedAtEpochMillis = now))
            return@withTransaction
        }
        require(alignment.toFloorId != floorId) { "Align a floor to another floor" }
        val target = requireNotNull(repositories.floorPlans.floor(alignment.toFloorId)) { "The other floor no longer exists" }
        require(target.venueId == floor.venueId) { "Floors can only be aligned within one building" }
        // One slot per floor: never silently replace this floor's alignment to a third floor (see FloorAlignmentSolver.placement).
        val placement = FloorAlignmentSolver.placement(floorId, alignment, FloorAlignment.fromJsonOrNull(floor.frameAlignmentJson),
            FloorAlignment.fromJsonOrNull(target.frameAlignmentJson), mapOf(floor.id to floor.name, target.id to target.name))
        val byId = mapOf(floor.id to floor, target.id to target)
        placement.clearFloorId?.let { repositories.floorPlans.save(byId.getValue(it).copy(frameAlignmentJson = null, updatedAtEpochMillis = now)) }
        repositories.floorPlans.save(byId.getValue(placement.storeOnFloorId).copy(frameAlignmentJson = placement.stored.toJson(), updatedAtEpochMillis = now))
    }

    /**
     * Reads one saved floor. Missing mapper rooms and descriptive mapper reference names are repaired in the
     * returned copy; with [persistRepairs] (the default) those repairs are also written back. Tracking sessions load
     * the other floors of a building with `false`, so starting a session never writes to floors it only reads.
     */
    suspend fun load(context: ProjectContext, persistRepairs: Boolean = true): SavedFloorMap = database.withTransaction {
        val venue = requireNotNull(repositories.venues.venue(context.venueId)) { "Saved venue is unavailable" }
        val floor = requireNotNull(repositories.floorPlans.floor(context.floorId)) { "Saved floor is unavailable" }
        require(floor.venueId == venue.id) { "This floor belongs to another venue" }
        val saved=SavedFloorMap(venue, floor,
            repositories.floorPlans.observeAsset(floor.id).first(),
            repositories.floorPlans.observeWalkableRegions(floor.id).first(),
            repositories.floorPlans.observeWalls(floor.id).first(),
            repositories.floorPlans.observeReferencePoints(floor.id).first(),
            repositories.floorPlans.observeQrAnchors(floor.id).first(),
            database.floorPlanDao().hasMeasurements(floor.id, venue.id),
            database.navigationDao().nodes(floor.id), database.navigationDao().edges(floor.id),
            database.navigationDao().destinations(floor.id))
        val missing=saved.missingMapperRooms()
        if(persistRepairs && missing.isNotEmpty()) database.navigationDao().saveDestinations(missing)
        val renamed=saved.descriptiveMapperReferences()
        if(persistRepairs) renamed.forEach {database.floorPlanDao().upsertReferencePoint(it)}
        saved.copy(destinations=(saved.destinations+missing).sortedBy {it.name.lowercase(java.util.Locale.ROOT)},
            points=saved.points.map {p->renamed.firstOrNull {it.id==p.id} ?: p})
    }
}
