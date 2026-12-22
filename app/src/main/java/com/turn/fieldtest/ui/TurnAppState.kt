package com.turn.fieldtest.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.EditorTool
import com.turn.fieldtest.ui.model.EvaluationSampleUi
import com.turn.fieldtest.ui.model.FingerprintAggregateUi
import com.turn.fieldtest.ui.model.MapPointUi
import com.turn.fieldtest.ui.model.SensorReadingUi
import com.turn.fieldtest.ui.model.TurnDemoData
import com.turn.fieldtest.ui.model.TurnDestination
import com.turn.fieldtest.ui.model.WifiAccessPointUi
import kotlin.math.hypot
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.core.*

/** The Floor links editors' save (D5): they stay open while [Saving] and on [Failed], and close on [Saved]. */
sealed interface FloorLinksSave {
    data object Saving : FloorLinksSave
    data object Saved : FloorLinksSave
    data class Failed(val message: String) : FloorLinksSave
}

@Stable
class TurnAppState {
    var editedRegionId by mutableStateOf<String?>(null)
    var editedRegionOriginal: WalkableRegionEntity?=null
    var editedRegionName by mutableStateOf("Walkable area")
    val otherWalkableRegions = mutableStateListOf<WalkableRegionEntity>()
    fun allWalkablePolygons(): List<List<Offset>> = listOf(draftWalkablePolygon.toList()).filter { it.isNotEmpty() } +
        otherWalkableRegions.map { com.turn.fieldtest.data.repository.decodePolygon(it.polygonJson).vertices.map { p->Offset(p.x.toFloat(),p.y.toFloat()) } }
    fun polygonJson(points: List<Offset>): String = kotlinx.serialization.json.JsonArray(points.map {
        kotlinx.serialization.json.JsonObject(mapOf("x" to kotlinx.serialization.json.JsonPrimitive(it.x.toDouble()),"y" to kotlinx.serialization.json.JsonPrimitive(it.y.toDouble()))) }).toString()
    fun selectWalkableRegion(id: String) {
        if(!canEditMap || id==editedRegionId) return
        val next=otherWalkableRegions.firstOrNull { it.id==id } ?: return
        // Switching parks the current outline; an unfinished or invalid one would be dropped or crash later.
        val draftProblem = if (draftWalkablePolygon.size < 3) "it needs at least three corners" else runCatching {
            validateSimpleWalkablePolygon(MetricPolygon(draftWalkablePolygon.map { MetricPoint(it.x.toDouble(), it.y.toDouble()) }))
        }.exceptionOrNull()?.message
        if (draftProblem != null) {
            editorStatus = "Finish $editedRegionName before editing another room: $draftProblem · or Reload saved map"; return
        }
        val original=editedRegionOriginal
        val unchanged=original!=null && com.turn.fieldtest.data.repository.decodePolygon(original.polygonJson).vertices.map {Offset(it.x.toFloat(),it.y.toFloat())}==draftWalkablePolygon.toList()
        val previous=if(unchanged) original!! else WalkableRegionEntity(editedRegionId ?: "REGION-${java.util.UUID.randomUUID()}",next.floorId,editedRegionName,polygonJson(draftWalkablePolygon.toList()),updatedAtEpochMillis=0)
        otherWalkableRegions.remove(next)
        if(draftWalkablePolygon.size>=3) otherWalkableRegions.add(previous)
        editedRegionId=next.id; editedRegionName=next.name; editedRegionOriginal=next
        draftWalkablePolygon.clear(); draftWalkablePolygon.addAll(com.turn.fieldtest.data.repository.decodePolygon(next.polygonJson).vertices.map { Offset(it.x.toFloat(),it.y.toFloat()) })
        pendingWallStart=null; editorTool=EditorTool.SELECT
    }
    var headingChoiceConfirmed by mutableStateOf(false)
    var pickingHeading by mutableStateOf(false)
    var realHeadingAligned by mutableStateOf(false)
    var realHeadingSampleEpochMillis by mutableStateOf<Long?>(null)
    var realLiveDetectedSteps by mutableLongStateOf(0L)
    var realLiveStepStatus by mutableStateOf("No step event received yet")
    var realLiveRecordingStatus by mutableStateOf("No live movement recorded yet")
    var realHeadingAlignmentBusy by mutableStateOf(false)
    var realHeadingStatus by mutableStateOf("Choose your walking direction on the map before starting")
    var navigationFullscreen by mutableStateOf(false)
    var navigationTiltEnabled by mutableStateOf(false)
    var navigationViewOrientation by mutableStateOf(NavigationViewOrientation.AUTO)
    val isNavigationFullscreen get() = navigationFullscreen && mode == DataMode.REAL_DEVICE &&
        destination == TurnDestination.LIVE_LOCATE && realMapReady && !startupLoading
    val navigationNodes = mutableStateListOf<NavigationNodeEntity>()
    val navigationEdges = mutableStateListOf<NavigationEdgeEntity>()
    val destinations = mutableStateListOf<PointOfInterestEntity>()
    val destinationAreas = mutableStateListOf<com.turn.fieldtest.data.repository.DestinationArea>()
    var navigationPreviewGraph by mutableStateOf<NavigationGraph?>(null)
    var graphTool by mutableStateOf("Inspect")
    var selectedNodeId by mutableStateOf<String?>(null)
    var selectedDestinationId by mutableStateOf<String?>(null)
    var routePoints by mutableStateOf<List<Offset>>(emptyList())
    var remainingDistanceMetres by mutableStateOf<Double?>(null)
    var routeStatus by mutableStateOf("Choose a destination after initializing your position")
    /** The arrival card while navigation waits for Done or "Navigate somewhere else" (null on the way). */
    var arrival by mutableStateOf<ArrivalUi?>(null)
    internal val arrivalDetector = com.turn.fieldtest.core.ArrivalDetector()
    var debugOverlays by mutableStateOf(false)
    var manualStartPoint by mutableStateOf<Offset?>(null)
    /** A direction picked from a location must be chosen again if that location changes. */
    fun chooseKnownStart(point: Offset?) {
        if (sessionLocked || liveRunning || liveStarting) return
        if (manualStartPoint != point) {
            headingChoiceConfirmed = false
            realHeadingStatus = "Start changed · face along the corridor and choose your direction again"
        }
        manualStartPoint = point
        pickingStart = false
        pickingHeading = false
    }
    var pickingStart by mutableStateOf(false)
    /** Quarter turns clockwise the Explore map is drawn with; screen directions must be converted to map headings. */
    var mapQuarterTurns by mutableIntStateOf(0)
    var navigationCameraRotation by mutableFloatStateOf(0f)
    var initialHeadingDegrees by mutableStateOf(0.0)
    var liveEstimateEpochMillis by mutableStateOf<Long?>(null)
    var surveyPointProgress by mutableStateOf<Map<String, SurveyPointProgress>>(emptyMap())
    /** Wi-Fi spots recorded on every floor of the open building ("C-F3: 5/5 spots recorded"). */
    var buildingSurveyProgress by mutableStateOf<List<FloorSurveyProgress>>(emptyList())
    /** The spot just saved when the survey moved on to the next one ("RP-03 saved · Next spot: RP-04"); null otherwise. */
    var surveyAdvancedFrom by mutableStateOf<String?>(null)

    /** Use the same precision for imported outlines that Save map retains. */
    internal fun draftWalkableRegions(): List<MetricPolygon> {
        val primary = draftWalkablePolygon.takeIf { it.isNotEmpty() }?.let { points ->
            // Vertex by vertex: an untouched imported corner keeps its saved Double even when another corner moved.
            val original = editedRegionOriginal?.let { runCatching { com.turn.fieldtest.data.repository.decodePolygon(it.polygonJson) }.getOrNull() }
            val exact = original?.vertices.orEmpty().associateBy { Offset(it.x.toFloat(), it.y.toFloat()) }
            MetricPolygon(points.map { exact[it] ?: MetricPoint(it.x.toDouble(), it.y.toDouble()) })
        }
        return listOfNotNull(primary) + otherWalkableRegions.map { com.turn.fieldtest.data.repository.decodePolygon(it.polygonJson) }
    }

    fun draftNavigationGraph(): NavigationGraph {
        val context = requireNotNull(activeProject)
        val regions = draftWalkableRegions()
        require(regions.isNotEmpty()) { "Draw a walkable area first" }
        regions.forEach(::validateSimpleWalkablePolygon)
        val savedWalls = navigationPreviewGraph?.floor?.takeIf { it.id == context.floorId }?.walls.orEmpty()
            .associateBy { Offset(it.start.x.toFloat(), it.start.y.toFloat()) to Offset(it.end.x.toFloat(), it.end.y.toFloat()) }
        val walls = draftWalls.mapIndexed { index, (start, end) ->
            savedWalls[start to end] ?: WallSegment("draft-$index",
                MetricPoint(start.x.toDouble(), start.y.toDouble()), MetricPoint(end.x.toDouble(), end.y.toDouble()))
        }
        return NavigationGraph(MapFloor(context.floorId, regions, walls), navigationNodes.map { it.core() }, navigationEdges.map { it.core() })
    }

    fun graphTap(point: Offset, hitRadiusMetres: Float = 1f) {
        if (!canEditMap) return
        val context = activeProject ?: return
        val nearest = navigationNodes.minByOrNull { (Offset(it.xMetres.toFloat(), it.yMetres.toFloat()) - point).getDistance() }
            ?.takeIf { (Offset(it.xMetres.toFloat(), it.yMetres.toFloat()) - point).getDistance() <= hitRadiusMetres }
        when (graphTool) {
            "Node" -> {
                val metric = MetricPoint(point.x.toDouble(), point.y.toDouble())
                if (runCatching { draftNavigationGraph().floor.isWalkable(metric) }.getOrDefault(false)) {
                    val node = NavigationNodeEntity("NODE-${java.util.UUID.randomUUID()}", context.floorId, metric.x, metric.y)
                    navigationNodes.add(node); selectedNodeId = node.id; editorStatus = "Path point added. Choose Connect to join it to the others."
                } else editorStatus = "Path points must be inside the walkable area"
            }
            "Connect" -> {
                if (nearest == null) { editorStatus = "Tap an existing path point"; return }
                val from = navigationNodes.firstOrNull { it.id == selectedNodeId }
                if (from == null || from.id == nearest.id) { selectedNodeId = nearest.id; editorStatus = "Now tap the other path point"; return }
                val edge = NavigationEdgeEntity("EDGE-${java.util.UUID.randomUUID()}", context.floorId, from.id, nearest.id,
                    from.core().point.distanceTo(nearest.core().point))
                if (navigationEdges.any { (it.fromNodeId == from.id && it.toNodeId == nearest.id) || (it.bidirectional && it.toNodeId == from.id && it.fromNodeId == nearest.id) }) {
                    editorStatus = "These path points are already connected"; return
                }
                // Judge only the new connection; an older path broken by a later wall edit must not block every new one.
                val floor = runCatching { draftNavigationGraph().floor }.getOrElse {
                    editorStatus = "Fix the walkable outline first: ${it.message}"; return
                }
                val a = from.core().point; val b = nearest.core().point
                if (!floor.isPathInsideWalkableSpace(a, b) || floor.crossesWall(a, b)) {
                    editorStatus = "Connection crosses a wall or leaves walkable space"
                } else {
                    navigationEdges.add(edge)
                    selectedNodeId = nearest.id; editorStatus = "Path connected · %.1f m".format(edge.distanceMetres)
                }
            }
            else -> { selectedNodeId = nearest?.id; editorStatus = if (nearest == null) "Tap a node to select it" else "Node selected" }
        }
    }
    fun linkSelectedDestination(destinationId: String) {
        if (!canEditMap) return
        val node=navigationNodes.firstOrNull {it.id==selectedNodeId} ?: return
        val place=destinations.firstOrNull {it.id==destinationId && it.floorId==node.floorId} ?: return
        if(node.poiId!=null && node.poiId!=place.id || navigationNodes.any {it.id!=node.id && it.poiId==place.id}) {
            editorStatus="That place or path point is already linked to a doorway. Select a path point that isn't linked yet."; return
        }
        if(!runCatching {draftNavigationGraph().floor.isWalkable(node.core().point)}.getOrDefault(false)) {
            editorStatus="The doorway point must be inside the walkable area"; return
        }
        destinations[destinations.indexOf(place)]=place.copy(xMetres=node.xMetres,yMetres=node.yMetres)
        navigationNodes[navigationNodes.indexOf(node)]=node.copy(poiId=place.id)
        editorStatus="${place.name} linked to this doorway · tap Save map to keep it"
    }
    fun nameSelectedDestination(name: String) {
        if (!canEditMap || name.isBlank()) return
        val node = navigationNodes.firstOrNull { it.id == selectedNodeId } ?: run { editorStatus = "Select a path point first"; return }
        val existing = destinations.firstOrNull { it.id == node.poiId }
        val poi = PointOfInterestEntity(existing?.id ?: "POI-${java.util.UUID.randomUUID()}", node.floorId,
            name.trim().take(80), existing?.kind ?: "DESTINATION", node.xMetres, node.yMetres, existing?.notes)
        destinations.removeAll { it.id == poi.id }; destinations.add(poi)
        navigationNodes[navigationNodes.indexOf(node)] = node.copy(poiId = poi.id)
        editorStatus = "Place ${poi.name} added · tap Save map to keep it"
    }
    fun removeSelectedNode() {
        if (!canEditMap) return
        val node = navigationNodes.firstOrNull { it.id == selectedNodeId } ?: return
        navigationEdges.removeAll { it.fromNodeId == node.id || it.toNodeId == node.id }
        navigationNodes.remove(node)
        // A room with a mapped outline outlives its entrance node: it returns to "Link an existing room".
        val keepsRoom = node.poiId != null && destinationAreas.any { it.destinationId == node.poiId }
        if (node.poiId != null && !keepsRoom) destinations.removeAll { it.id == node.poiId }
        selectedNodeId = null
        editorStatus = if (keepsRoom) "Entrance node removed · the room is kept; link it to another node" else "Node and its connections removed from draft"
    }
    fun clearRoute() {
        routePoints = emptyList(); remainingDistanceMetres = null; liveFloorRoute = null
    }

    /**
     * After a multi-floor live session whose display followed another floor: selections made in the start floor's
     * frame (known start, selected node) no longer describe the open floor, and a destination id that is not on it
     * is dropped, as opening that floor would do. Otherwise the next session would start from the old floor's
     * coordinates on this one.
     */
    fun clearSelectionsFromOtherFloor() {
        manualStartPoint = null; pickingStart = false
        selectedNodeId = null
        if (destinations.none { it.id == selectedDestinationId }) selectedDestinationId = null
    }

    var startupLoading by mutableStateOf(false)
    var projectBusy by mutableStateOf(false)
    var sessionLocked by mutableStateOf(false)
    var surveyCloseFailed by mutableStateOf(false)
    var liveCloseFailed by mutableStateOf(false)
    var liveStarting by mutableStateOf(false)
    var projectStatus by mutableStateOf("Open or create a project")
    var activeProject by mutableStateOf<com.turn.fieldtest.data.repository.ProjectContext?>(null)
    var projects by mutableStateOf<List<com.turn.fieldtest.data.repository.ProjectSummary>>(emptyList())
    var mapHasMeasurements by mutableStateOf(false)
    var mapEditorSupported by mutableStateOf(true)
    val canEditMap get() = mode == DataMode.DEMO ||
        (realMapReady && !startupLoading && !projectBusy && !sessionLocked && !surveyRunning && !liveRunning && mapEditorSupported)
    val canOpenArMapper get() = mode == DataMode.REAL_DEVICE && canChangeAlgorithmSettings &&
        !floorLinksBusy && !realEvaluationBusy && !hasUnsavedMapChanges
    val canChangeScale get() = canEditMap && (mode == DataMode.DEMO || (!mapHasMeasurements && navigationNodes.isEmpty()))
    val canChangeAlgorithmSettings get() = !startupLoading && !projectBusy && !sessionLocked &&
        !liveStarting && !liveRunning && !surveyStarting && !surveyRunning && !diagnosticWalkRunning
    val keepScreenAwake get() = mode == DataMode.REAL_DEVICE &&
        (liveStarting || liveRunning || surveyStarting || surveyRunning || diagnosticWalkRunning || magneticWalkRunning || rawRecording)
    private data class DraftSnapshot(val map: List<Any?>, val surveyPoints: List<MapPointUi>)
    private var savedDraft by mutableStateOf<DraftSnapshot?>(null)
    private fun draftSnapshot() = DraftSnapshot(listOf(venueName, floorName, floorLevel,
        floorWidthMetres, floorHeightMetres, floorPlanContentUri, floorPlanMimeType,
        floorPlanPixelWidth, floorPlanPixelHeight, floorPlanMetresPerPixel,
        calibrationPoints.toList(), (listOf((editedRegionId ?: "PRIMARY") to draftWalkablePolygon.toList())+otherWalkableRegions.map { it.id to com.turn.fieldtest.data.repository.decodePolygon(it.polygonJson).vertices.map { p->Offset(p.x.toFloat(),p.y.toFloat()) } }).sortedBy { it.first }, draftWalls.toList(),
        qrAnchors.toList(), navigationNodes.toList(), navigationEdges.toList(), destinations.toList()),
        referencePoints.toList())
    internal fun hasOnlySurveyPointChanges(): Boolean {
        val saved = savedDraft ?: return false
        val draft = draftSnapshot()
        return saved.map == draft.map && saved.surveyPoints != draft.surveyPoints
    }
    val hasUnsavedMapChanges get() = mode == DataMode.REAL_DEVICE && realMapReady &&
        savedDraft != null && savedDraft != draftSnapshot()
    fun markMapSaved() { savedDraft = draftSnapshot() }
    private fun requireMapEditing(): Boolean {
        if (canEditMap) return true
        editorStatus = "Open a floor and stop any recording before editing"
        return false
    }
    var destination by mutableStateOf(TurnDestination.VENUES)
    var mode by mutableStateOf(DataMode.DEMO)
    var compactMenuOpen by mutableStateOf(false)
    var toolsHome by mutableStateOf(false)
    var mapSetupSection by mutableStateOf("Scale")
    /** Live: the dot is the last known position on the confirmed floor (the estimate is elsewhere); no instructions. */
    var liveLastKnown by mutableStateOf(false)
    /** Floor links: the link or alignment editor's save, which keeps it open until saved (D5). */
    var floorLinksSave by mutableStateOf<FloorLinksSave?>(null)
    /** A denied permission or Location off, explained on the card that asked; null when nothing to explain. */
    var permissionNotice by mutableStateOf<com.turn.fieldtest.platform.permissions.PermissionNotice?>(null)
    /** Settings → Permissions with their real status; empty until first checked. */
    var permissionRows by mutableStateOf<List<com.turn.fieldtest.platform.permissions.PermissionStatusRow>>(emptyList())
    /** Settings → Advanced: show the AR floor mapper (labs). Off by default. */
    var showArMapper by mutableStateOf(false)
    /** Tester tools (true-position checks, floor detection details, building setup buttons); on by default. */
    var testerTools by mutableStateOf(true)
    /** Map setup: taps add outline corners or walls only while "Edit outline" is on (null = on only for an empty outline). */
    var outlineEditing by mutableStateOf<Boolean?>(null)
    /** Map setup: taps place Wi-Fi spots only while "Add spot" is on; tapping a suggestion always adds it. */
    var spotAdding by mutableStateOf(false)
    val outlineEditingOn: Boolean get() = outlineEditing ?: draftWalkablePolygon.isEmpty()

    /** Map setup tap in the walkable-area or Wi-Fi spot step, honouring the Edit outline and Add spot toggles. */
    fun mapSetupTap(section: String, point: Offset) {
        when (section) {
            "Layout" -> if (outlineEditingOn) addMapPoint(point)
                else editorStatus = "Tap Edit outline first to change the walkable area"
            "Points" -> {
                editorTool = EditorTool.REFERENCE_POINT
                val onSuggestion = suggestedSurveyPoints.any { (it - point).getDistance() <= 1.2f }
                if (spotAdding || onSuggestion) addMapPoint(point)
                else editorStatus = "Tap Add spot first to place a Wi-Fi spot (suggestions can be tapped any time)"
            }
        }
    }
    var selectedVenueId by mutableStateOf(TurnDemoData.venues.first().id)
    var selectedFloorId by mutableStateOf(TurnDemoData.venues.first().floors.first().id)

    var editorTool by mutableStateOf(EditorTool.SELECT)
    var mapLayerVisible by mutableStateOf(true)
    var geometryLayerVisible by mutableStateOf(true)
    var labelsLayerVisible by mutableStateOf(true)
    var editorStatus by mutableStateOf("Metric geometry ready")
    var realMapReady by mutableStateOf(false)
    var venueName by mutableStateOf("Computing Block Pilot")
    var floorName by mutableStateOf("Ground floor")
    var floorLevel by mutableIntStateOf(0)
    var floorWidthMetres by mutableStateOf(42f)
    var floorHeightMetres by mutableStateOf(28f)
    var floorPlanContentUri by mutableStateOf<String?>(null)
    var floorPlanMimeType by mutableStateOf<String?>(null)
    var floorPlanPixelWidth by mutableStateOf<Int?>(null)
    var floorPlanPixelHeight by mutableStateOf<Int?>(null)
    var floorPlanMetresPerPixel by mutableStateOf<Double?>(null)
    val calibrationPoints = mutableStateListOf<Offset>()
    val draftWalkablePolygon = mutableStateListOf(
        Offset(4f, 7f), Offset(37f, 7f), Offset(37f, 12f), Offset(17f, 12f),
        Offset(17f, 23f), Offset(9f, 23f), Offset(9f, 12f), Offset(4f, 12f)
    )
    val draftWalls = mutableStateListOf(
        Offset(4f, 7f) to Offset(37f, 7f),
        Offset(37f, 7f) to Offset(37f, 12f),
        Offset(17f, 12f) to Offset(17f, 23f)
    )
    val referencePoints = mutableStateListOf(
        MapPointUi("RP-G-01", "Ground", Offset(6f, 9.5f), "RP 01"),
        MapPointUi("RP-G-04", "Ground", Offset(13f, 9.5f), "RP 04"),
        MapPointUi("RP-G-07", "Ground", Offset(14f, 18f), "RP 07"),
        MapPointUi("RP-G-10", "Ground", Offset(25f, 9.5f), "RP 10")
    )
    val qrAnchors = mutableStateListOf(
        MapPointUi("QR-G-ENTRANCE", "Ground", Offset(5f, 9.5f), "Entrance"),
        MapPointUi("QR-G-STAIRS", "Ground", Offset(16f, 11f), "Stairs")
    )
    var pendingWallStart by mutableStateOf<Offset?>(null)

    var diagnosticScanSequence by mutableIntStateOf(7)
    var diagnosticWalkRunning by mutableStateOf(false)
    var diagnosticWalkSteps by mutableIntStateOf(18)

    // These values are populated only by Android hardware adapters. Keeping the real-device
    // surface separate from TurnDemoData makes an accidental simulated fallback visible.
    var wifiPermissionStatus by mutableStateOf("Not requested")
    var realWifiMonitoring by mutableStateOf(false)
    var realWifiRequestInFlight by mutableStateOf(false)
    var realWifiRequestAccepted by mutableStateOf<Boolean?>(null)
    var realWifiResultsUpdated by mutableStateOf<Boolean?>(null)
    var realWifiFresh by mutableStateOf<Boolean?>(null)
    var realWifiIssue by mutableStateOf<String?>(null)
    /** The same problem as a code, so the live screens can say it in plain words (and offer the fix). */
    var realWifiIssueCode by mutableStateOf<com.turn.fieldtest.platform.wifi.WifiScanIssue?>(null)
    var realWifiThrottlingEnabled by mutableStateOf<Boolean?>(null)
    var realWifiNewestAgeMillis by mutableStateOf<Long?>(null)
    var realWifiLastBatchEpochMillis by mutableStateOf<Long?>(null)
    var realWifiNextPermittedRequestEpochMillis by mutableStateOf<Long?>(null)
    var realWifiAccessPoints by mutableStateOf<List<WifiAccessPointUi>>(emptyList())
    var realSensorReadings by mutableStateOf<List<SensorReadingUi>>(emptyList())
    var realSensorRunning by mutableStateOf(false)
    var realDiagnosticDistanceMetres by mutableStateOf(0.0)
    var realDiagnosticStatus by mutableStateOf("Not started")
    /** Raw sensor CSV recording (Diagnostics); runs alongside navigation so stair and lift walks can be captured. */
    var rawRecording by mutableStateOf(false)
    var rawRecordingRows by mutableStateOf(0L)
    var rawRecordingSaveable by mutableStateOf(false)
    var rawRecordingSaving by mutableStateOf(false)
    var rawRecordingStatus by mutableStateOf("Records barometer, motion, magnetic and Wi-Fi data to a CSV file")
    /** Every raw recording kept on the phone, newest first (one file per recording). */
    var rawRecordings by mutableStateOf<List<com.turn.fieldtest.platform.sensors.RawRecordingInfo>>(emptyList())
    /** Short confirmation after a marker was added ("Marked: arrived on C-F3"); null when there is none. */
    var rawMarkerFeedback by mutableStateOf<String?>(null)
    /** Why navigation or a recording stopped while TURN was off screen, shown on return; null when nothing stopped. */
    var backgroundStop by mutableStateOf<BackgroundStop?>(null)

    var surveyRunning by mutableStateOf(false)
    var surveyStarting by mutableStateOf(false)
    var surveyAcceptedSnapshots by mutableIntStateOf(8)
    var surveyCachedIgnored by mutableIntStateOf(2)
    /** Scans per Wi-Fi spot (1-20, saved with the preferences): 4 averages out scan-to-scan noise. */
    var surveyTargetSnapshots by mutableIntStateOf(6)
    var surveyRawObservationCount by mutableIntStateOf(0)
    var surveyDistinctBssidCount by mutableIntStateOf(0)
    var surveySessionLabel by mutableStateOf("No real-device session")
    var selectedSurveyReferencePointId by mutableStateOf("RP-G-07")
    var surveyRuntimeStatus by mutableStateOf("Ready to create a bounded local Room session")
    var surveySaveStatus by mutableStateOf("Nothing from REAL DEVICE has been stored yet")
    var realSurveyAggregates by mutableStateOf<List<FingerprintAggregateUi>>(emptyList())

    var liveRunning by mutableStateOf(false)
    var replayIndex by mutableIntStateOf(TurnDemoData.fusedTrail.lastIndex)
    var showParticles by mutableStateOf(false)
    var showRawPdr by mutableStateOf(true)
    var showWifiFixes by mutableStateOf(true)
    var showConfidence by mutableStateOf(true)
    var relocalizationCount by mutableIntStateOf(1)
    var lastCorrectionType by mutableStateOf("fresh Wi-Fi correction")

    // Live real-device state is populated only by TurnRuntimeViewModel. Lists are replaced
    // atomically so the Canvas never observes a partially updated trajectory.
    var realLiveInitialized by mutableStateOf(false)
    var realLiveStatus by mutableStateOf("Collect fingerprints, then start a physical session")
    var realLivePosition by mutableStateOf<Offset?>(null)
    var realRawPdrPosition by mutableStateOf<Offset?>(null)
    var realWifiPosition by mutableStateOf<Offset?>(null)
    var realWifiFloorId by mutableStateOf<String?>(null)
    var realWifiUncertaintyMetres by mutableStateOf<Double?>(null)
    var realFusedTrail by mutableStateOf<List<Offset>>(emptyList())
    var realRawPdrTrail by mutableStateOf<List<Offset>>(emptyList())
    var realWifiFixes by mutableStateOf<List<Offset>>(emptyList())
    var realParticleCloud by mutableStateOf<List<Offset>>(emptyList())
    var realLiveFloorId by mutableStateOf<String?>(null)
    var realLiveConfidence by mutableStateOf(0.0)
    var realLiveFloorConfidence by mutableStateOf(0.0)
    var realLiveUncertaintyMetres by mutableStateOf<Double?>(null)
    var realLiveStepCount by mutableLongStateOf(0L)
    var realLiveDistanceMetres by mutableStateOf(0.0)
    var realLiveHeadingDegrees by mutableStateOf(0.0)
    var realLiveHeadingSource by mutableStateOf("unavailable")
    var realNearestFingerprintIds by mutableStateOf<List<String>>(emptyList())
    var realWifiEvidenceStatus by mutableStateOf("No live Wi-Fi match yet")
    var realWifiNeighbourDetails by mutableStateOf<List<String>>(emptyList())
    var realWifiFixEpochMillis by mutableStateOf<Long?>(null)
    var realWifiMatchDistance by mutableStateOf<Double?>(null)
    /** Silent-failure counters shown in Diagnostics. */
    var floorEventSaveFailures by mutableIntStateOf(0)
    var sensorRegistrationFailures by mutableIntStateOf(0)
    var wifiDroppedBatches by mutableLongStateOf(0L)
    /** Last live match distance with raw and with device-offset readings, and which one the matcher used (diagnostics). */
    var realWifiNormalizationNote by mutableStateOf<String?>(null)
    var realLiveMapRejectedCount by mutableIntStateOf(0)
    var realLastWifiCorrectionEpochMillis by mutableStateOf<Long?>(null)
    var realLiveSessionLabel by mutableStateOf("No physical positioning session")

    var selectedCheckpoint by mutableStateOf("CP-G-09")
    val evaluationSamples = mutableStateListOf<EvaluationSampleUi>().apply {
        addAll(TurnDemoData.evaluationSamples)
    }

    var lastDataAction by mutableStateOf("No import or export operation in progress")
    var realExportBusy by mutableStateOf(false)
    /** Restore from a backup: busy while a file is read or merged; [pendingRestore] drives the confirm dialog. */
    var restoreBusy by mutableStateOf(false)
    var pendingRestore by mutableStateOf<com.turn.fieldtest.data.export.PendingRestore?>(null)
    /** Why restoring a backup is not possible right now (null = fine). Drives the Restore button and is checked again by the view model. */
    val restoreBlockedReason: String? get() = when {
        mode != DataMode.REAL_DEVICE -> "Restore is only available with real data."
        realExportBusy -> "Wait for the export to finish before restoring."
        startupLoading || projectBusy || realEvaluationBusy || floorLinksBusy -> "Wait for TURN to finish what it is doing before restoring."
        hasUnsavedMapChanges -> "Save or undo your map changes before restoring."
        magneticWalkRunning -> "Finish the magnetic walk first."
        liveCloseFailed || surveyCloseFailed -> "Finish closing the last session first."
        rawRecording -> "Stop the sensor recording before restoring."
        surveyRunning || liveRunning || surveyStarting || liveStarting || diagnosticWalkRunning || sessionLocked ->
            com.turn.fieldtest.data.export.RestoreMessages.PHONE_BUSY
        else -> null
    }
    var realEvaluationBusy by mutableStateOf(false)
    var realEvaluationStatus by mutableStateOf("Start navigation (Explore) to record accuracy checks")
    val realTestSamples = mutableStateListOf<com.turn.fieldtest.data.local.TestSampleEntity>()

    var knnK by mutableIntStateOf(4)
    var missingRssi by mutableIntStateOf(-100)
    var strideMetres by mutableStateOf(0.73f)
    var particleCount by mutableIntStateOf(600)
    var deviceOffsetNormalization by mutableStateOf(false)
    var accelerometerFallback by mutableStateOf(false)
    var bleConfigured by mutableStateOf(false)
    var darkTheme by mutableStateOf(false)

    fun selectDestination(value: TurnDestination) {
        toolsHome = false
        if (value != TurnDestination.LIVE_LOCATE) navigationFullscreen = false
        destination = value
        compactMenuOpen = false
    }

    fun openTools() {
        toolsHome = true
        navigationFullscreen = false
        compactMenuOpen = false
    }

    fun addMapPoint(metricPoint: Offset) {
        if (!requireMapEditing()) return
        when (editorTool) {
            EditorTool.CALIBRATION -> {
                if (!canChangeScale) { editorStatus = "The size is locked because this floor already has Wi-Fi recordings"; return }
                if (calibrationPoints.size == 2) calibrationPoints.clear()
                calibrationPoints.add(metricPoint)
                editorStatus = if (calibrationPoints.size == 1) {
                    "Calibration point A set · tap point B"
                } else {
                    "Points A–B selected · enter their measured distance and apply"
                }
            }
            EditorTool.WALKABLE -> {
                draftWalkablePolygon.add(metricPoint); suggestedSurveyPoints.clear()
                editorStatus = "Outline corner ${draftWalkablePolygon.size} added · ${formatPoint(metricPoint)}"
            }
            EditorTool.WALL -> {
                val start = pendingWallStart
                if (start == null) {
                    pendingWallStart = metricPoint
                    editorStatus = "Wall start set · tap where the wall ends"
                } else {
                    draftWalls.add(start to metricPoint); suggestedSurveyPoints.clear()
                    pendingWallStart = null
                    editorStatus = "Wall added"
                }
            }
            EditorTool.REFERENCE_POINT -> {
                // Tapping on or near a suggestion accepts it instead of adding a slightly different point.
                val suggestion = suggestedSurveyPoints.minByOrNull { (it - metricPoint).getDistance() }
                    ?.takeIf { (it - metricPoint).getDistance() <= 1.2f }
                if (suggestion != null) { acceptSuggestedSurveyPoint(suggestion); return }
                // Saving rejects points outside walkable space, so refuse them here rather than block the save later.
                val walkable = runCatching { draftWalkableRegions() }.getOrDefault(emptyList())
                    .any { it.contains(MetricPoint(metricPoint.x.toDouble(), metricPoint.y.toDouble())) }
                if (!walkable) { editorStatus = "Wi-Fi spots must be inside walkable space · tap a hallway or room"; return }
                val label = addReferencePointAt(metricPoint)
                editorStatus = "$label placed at ${formatPoint(metricPoint)}"
            }
            EditorTool.QR_ANCHOR -> {
                val id = if (mode == DataMode.REAL_DEVICE) "QR-${java.util.UUID.randomUUID()}" else "QR-G-${qrAnchors.size + 1}"
                qrAnchors.add(MapPointUi(id, "Ground", metricPoint, "QR ${qrAnchors.size + 1}"))
                editorStatus = "$id placed at ${formatPoint(metricPoint)}"
            }
            EditorTool.SELECT -> editorStatus = "Choose Walkable area or Wall to edit the layout"
            else -> editorStatus = "${editorTool.label} placed at ${formatPoint(metricPoint)}"
        }
    }

    fun clearMapDraft(force: Boolean = false) {
        if (!force && !requireMapEditing()) return
        editedRegionOriginal=null; outlineEditing = null; spotAdding = false
        navigationNodes.clear(); navigationEdges.clear(); destinations.clear(); selectedNodeId = null
        otherWalkableRegions.clear(); editedRegionId=null; editedRegionName="Walkable area"
        draftWalkablePolygon.clear()
        draftWalls.clear()
        referencePoints.clear(); suggestedSurveyPoints.clear()
        qrAnchors.clear()
        calibrationPoints.clear()
        pendingWallStart = null
        editorTool = EditorTool.SELECT
        selectedSurveyReferencePointId = ""
        editorStatus = "Blank map ready · import a floor plan picture or draw the walkable area"
    }

    fun loadDemoMap() {
        editedRegionOriginal=null
        otherWalkableRegions.clear(); editedRegionId=null; editedRegionName="Walkable area"
        venueName = "Computing Block Pilot"
        floorName = "Ground floor"; floorMirrorDefault = false
        floorLevel = 0
        floorWidthMetres = 42f
        floorHeightMetres = 28f
        floorPlanContentUri = null
        floorPlanMimeType = null
        floorPlanPixelWidth = null
        floorPlanPixelHeight = null
        floorPlanMetresPerPixel = null
        draftWalkablePolygon.clear()
        draftWalkablePolygon.addAll(listOf(
            Offset(4f, 7f), Offset(37f, 7f), Offset(37f, 12f), Offset(17f, 12f),
            Offset(17f, 23f), Offset(9f, 23f), Offset(9f, 12f), Offset(4f, 12f),
        ))
        draftWalls.clear()
        draftWalls.addAll(listOf(
            Offset(4f, 7f) to Offset(37f, 7f),
            Offset(37f, 7f) to Offset(37f, 12f),
            Offset(17f, 12f) to Offset(17f, 23f),
        ))
        referencePoints.clear()
        referencePoints.addAll(listOf(
            MapPointUi("RP-G-01", "Ground", Offset(6f, 9.5f), "RP 01"),
            MapPointUi("RP-G-04", "Ground", Offset(13f, 9.5f), "RP 04"),
            MapPointUi("RP-G-07", "Ground", Offset(14f, 18f), "RP 07"),
            MapPointUi("RP-G-10", "Ground", Offset(25f, 9.5f), "RP 10"),
        ))
        qrAnchors.clear()
        qrAnchors.addAll(listOf(
            MapPointUi("QR-G-ENTRANCE", "Ground", Offset(5f, 9.5f), "Entrance"),
            MapPointUi("QR-G-STAIRS", "Ground", Offset(16f, 11f), "Stairs"),
        ))
        selectedSurveyReferencePointId = "RP-G-07"
        editorTool = EditorTool.SELECT
        editorStatus = "Metric demo geometry ready"
    }

    fun undoCurrentTool() {
        if (!requireMapEditing()) return
        when (editorTool) {
            EditorTool.CALIBRATION -> if (calibrationPoints.isNotEmpty()) calibrationPoints.removeAt(calibrationPoints.lastIndex)
            EditorTool.WALKABLE -> if (draftWalkablePolygon.isNotEmpty()) draftWalkablePolygon.removeAt(draftWalkablePolygon.lastIndex)
            EditorTool.WALL -> if (pendingWallStart != null) pendingWallStart = null else if (draftWalls.isNotEmpty()) draftWalls.removeAt(draftWalls.lastIndex)
            EditorTool.REFERENCE_POINT -> if (referencePoints.isNotEmpty()) referencePoints.removeAt(referencePoints.lastIndex)
            EditorTool.QR_ANCHOR -> if (qrAnchors.isNotEmpty()) qrAnchors.removeAt(qrAnchors.lastIndex)
            else -> Unit
        }
        editorStatus = "Last ${editorTool.label.lowercase()} action undone"
    }

    fun finishWalkablePolygon() {
        if (!requireMapEditing()) return
        if (draftWalkablePolygon.size < 3) { editorStatus = "Tap at least three corners first"; return }
        // Close only shapes that paths, survey suggestions and saving will accept, and say why otherwise.
        val problem = runCatching {
            validateSimpleWalkablePolygon(MetricPolygon(draftWalkablePolygon.map { MetricPoint(it.x.toDouble(), it.y.toDouble()) }))
        }.exceptionOrNull()
        if (problem != null) { editorStatus = "Outline not closed: ${problem.message} · use Undo or Redraw outline"; return }
        editorTool = EditorTool.SELECT
        suggestedSurveyPoints.clear()
        editorStatus = "Outline closed (${draftWalkablePolygon.size} corners) · tap Save map to keep it"
    }

    fun addReferencePointAt(idInput: String, x: Float, y: Float) {
        if (!requireMapEditing()) return
        val clean = idInput.trim().uppercase().replace(Regex("[^A-Z0-9_-]"), "-")
        if (clean.isBlank()) {
            editorStatus = "Enter a reference-point ID"
            return
        }
        if (x !in 0f..floorWidthMetres || y !in 0f..floorHeightMetres) {
            editorStatus = "Reference point must be inside the floor dimensions"
            return
        }
        if (referencePoints.any { it.id == clean || it.label == clean }) {
            editorStatus = "$clean already exists"
            return
        }
        val id = if (mode == DataMode.REAL_DEVICE) "RP-${java.util.UUID.randomUUID()}" else clean
        referencePoints.add(MapPointUi(id, floorName, Offset(x, y), clean))
        selectedSurveyReferencePointId = id
        editorStatus = "$clean added at ${formatPoint(Offset(x, y))}"
    }

    // Floor links (stairs, lifts, escalators, ramps) for the open building.
    var floorConnectors by mutableStateOf<List<com.turn.fieldtest.data.repository.FloorConnector>>(emptyList())
    var connectorSuggestions by mutableStateOf<List<ConnectorDraft>>(emptyList())
    /** Saved maps of every floor in the building, for picking link points on floors other than the open one. */
    var buildingFloorMaps by mutableStateOf<Map<String, com.turn.fieldtest.data.repository.SavedFloorMap>>(emptyMap())
    var floorLinksStatus by mutableStateOf(FLOOR_LINKS_IDLE_STATUS)
    var floorLinksBusy by mutableStateOf(false)
    /** Progress of "Import all 7 C block floors" ("Importing C-F2 · 3 of 5"); null when it is not running. */
    var cBlockImportProgress by mutableStateOf<String?>(null)

    // Magnetic fingerprinting: path survey walks, the floor's coverage and live correction status.
    var magneticWalkRunning by mutableStateOf(false)
    var magneticWalkFromId by mutableStateOf<String?>(null)
    var magneticWalkToId by mutableStateOf<String?>(null)
    var magneticWalkSteps by mutableIntStateOf(0)
    var magneticWalkStatus by mutableStateOf("Choose two survey points along one corridor, stand at the first, then start")
    /** Centres of mapped magnetic cells, in metres, for the coverage overlay. */
    var magneticCoverage by mutableStateOf<List<Offset>>(emptyList())
    var magneticCellSizeMetres by mutableStateOf(com.turn.fieldtest.core.MagneticFingerprintMap.CELL_SIZE_METRES.toFloat())
    var magneticWalkCount by mutableIntStateOf(0)
    var magneticCorrectionsEnabled by mutableStateOf(true)
    /** Per-floor "Mirror left/right" choices (saved); floors without one use [floorMirrorDefault]. */
    var mirrorOverrides by mutableStateOf<Map<String, Boolean>>(emptyMap())
    /** Default for the open floor: on for the bundled C block floors (MirroredFrame.defaultFor). */
    var floorMirrorDefault by mutableStateOf(false)
    /** "Mirror left/right" for the open floor: turns are reflected about the declared direction. */
    var floorMirrored: Boolean
        get() = activeProject?.floorId?.let { mirrorOverrides[it] } ?: floorMirrorDefault
        set(value) { activeProject?.floorId?.let { mirrorOverrides = mirrorOverrides + (it to value) } }
    /** "Set map direction": per building (venue id), the compass azimuth of map-up in radians (saved). */
    var mapNorthOffsets by mutableStateOf<Map<String, Double>>(emptyMap())
    /** The open building's map direction, or null before "Set map direction". */
    val mapNorthOffset: Double? get() = activeProject?.venueId?.let { mapNorthOffsets[it] }
    /** Latest absolute compass azimuth (degrees, clockwise from north) and its accuracy (SensorManager status 0–3). */
    var compassAzimuthDegrees by mutableStateOf<Double?>(null)
    var compassAccuracy by mutableIntStateOf(0)
    var mapDirectionBusy by mutableStateOf(false)
    var mapDirectionStatus by mutableStateOf<String?>(null)
    /** The next Start uses the compass and the map direction (false: the declared direction, as an override). */
    var startWithCompass by mutableStateOf(true)
    /** When the live session started (for the 10 s "turn on the spot" hint). */
    var liveStartedEpochMillis by mutableStateOf<Long?>(null)
    /** Live card diagnostics (no barometer): "Wi-Fi floor vote: …" and "stairs cue: …". */
    var wifiFloorVoteText by mutableStateOf<String?>(null)
    var floorCueText by mutableStateOf<String?>(null)
    /** A stairs/lift cue or the floor-change hold is active: "Climbing stairs… confirming floor by Wi-Fi". */
    var floorChangePending by mutableStateOf(false)
    var floorHoldActive by mutableStateOf(false)
    /** "Did you change floors?": the floors the link connects (Up/Down order), or null. */
    var floorPrompt by mutableStateOf<FloorPromptUi?>(null)
    /** The estimate is within the hold radius of a stairs or lift link: the card shows Stairs/Lift ↑↓ chips. */
    var nearStairsOrLift by mutableStateOf(false)
    /** The latest fresh Wi-Fi match (the "Wi-Fi" ghost marker) and the floor Wi-Fi votes for. */
    var wifiGhost by mutableStateOf<WifiGhost?>(null)
    /** "Show Wi-Fi estimate" (map options): the hollow Wi-Fi marker while navigating. On for the field test. */
    var showWifiEstimate by mutableStateOf(true)
    /** While live: the floor the user is deliberately viewing when it differs from the tracked floor, else null. */
    var viewingFloorId by mutableStateOf<String?>(null)
    /** Wi-Fi self-test result (Record Wi-Fi ⋮ and Diagnostics), or null before a run. */
    var wifiSelfTestText by mutableStateOf<String?>(null)
    var wifiSelfTestBusy by mutableStateOf(false)
    var magneticSensorStatus by mutableStateOf("Magnetometer not checked yet")
    var realMagneticStatus by mutableStateOf("Magnetic corrections not used yet")
    var realMagneticAppliedSteps by mutableIntStateOf(0)

    // Multi-floor tracking (phase 2). Every field stays null in single-floor sessions, so screens render as before.
    /** The confirmed floor of a multi-floor live session; null otherwise. */
    var liveFloorTracking by mutableStateOf<LiveFloorUi?>(null)
    /** The destination picked during a multi-floor live session, kept across floor swaps. */
    var liveDestination by mutableStateOf<LiveDestination?>(null)
    /** The start floor of a multi-floor live session: keeps screen state while the display follows other floors. */
    var liveSessionKey by mutableStateOf<com.turn.fieldtest.data.repository.ProjectContext?>(null)
    /** Key for per-screen remembered state: the open floor, or the live multi-floor session while one runs. */
    val screenStateKey: Any? get() = liveSessionKey ?: activeProject
    /** Option "Multi-floor tracking"; saved with the other preferences. */
    var floorTrackingEnabled by mutableStateOf(true)
    /** Option "Use unchecked floor links"; saved with the other preferences. */
    var useUncheckedFloorLinks by mutableStateOf(false)
    /**
     * Diagnostics "Floor detection thresholds": overrides of FloorDetectionConfig (key -> value), saved with the other
     * preferences. Read once when a tracking session starts, so edits apply to the next session.
     */
    var floorDetectionOverrides by mutableStateOf<Map<String, Double>>(emptyMap())
    /**
     * Diagnostics "Floor detection sources": which sources may change the floor (testing each on its own). Saved with
     * the other preferences and snapshotted when a session starts; the switches are locked while one runs.
     */
    var floorSources by mutableStateOf(com.turn.fieldtest.core.FloorSources())
    /**
     * Settings → Advanced, testing only (saved; snapshotted at session start; default off): track even when the building
     * presence check says you are not there. Each session that used it logs so.
     */
    var allowTrackingOutsideBuilding by mutableStateOf(false)
    /** True while live tracking is paused: presence not yet confirmed, or you don't seem to be in the building. */
    var outOfBuilding by mutableStateOf(false)
    /** Banner while out of the building, or just back and waiting for a fresh fix; null otherwise. */
    var presenceBanner by mutableStateOf<String?>(null)
    /** One-line hint when the check cannot run, e.g. no Wi-Fi recorded yet; null otherwise. */
    var presenceHint by mutableStateOf<String?>(null)
    /** The presence banner offers Retry (not while checking, nor when the building has no Wi-Fi recording). */
    var presenceRetry by mutableStateOf(false)
    /** The latest scan's presence evidence ("4 of 6 strong networks known, best match 12 dB"), for diagnostics. */
    var presenceDetail by mutableStateOf<String?>(null)
    /** The latest heading self-correction (corridor, compass, Wi-Fi track), for diagnostics. */
    var lastHeadingCorrection by mutableStateOf<String?>(null)
    /** Live notice naming a floor link that is off: at session start, or after a floor change was not followed. */
    var floorLinkNotice by mutableStateOf<String?>(null)
    /** True while every step since the last good one would leave the walkable map: the dot is held where it was. */
    var liveOffMap by mutableStateOf(false)
    /** True while the next map tap on Explore says where you are standing during a live session ("I'm here"). */
    var pickingHere by mutableStateOf(false)
    /** Why the last "Set my position" tap was refused; shown in place of the prompt while [pickingHere] asks again. */
    var pickingHereNotice by mutableStateOf<String?>(null)
    /** True while the next map tap says where you truly are, to measure the error ("Mark true position"). */
    var pickingTruth by mutableStateOf(false)
    /** Scan, match, step and delay figures of the running walk (Diagnostics health strip); null before a walk. */
    var liveHealth by mutableStateOf<com.turn.fieldtest.core.LiveHealthSnapshot?>(null)
    var sensorQueueDepth by mutableIntStateOf(0)
    /** Replay of a saved recording through the live pipeline (Diagnostics). */
    var replayRunning by mutableStateOf(false)
    var replayStatus by mutableStateOf("Pick a saved recording below to replay it through navigation")
    /** "Share this session" in Diagnostics. */
    var sessionShareStatus by mutableStateOf("One zip with build and phone details, your settings, the latest recording and the floor-change log")
    var sessionSharing by mutableStateOf(false)
    /** The sources the running multi-floor session snapshotted at start; null when none runs. */
    var sessionFloorSources by mutableStateOf<com.turn.fieldtest.core.FloorSources?>(null)
    // Directions between floors (phase 3). Null or empty unless a destination lies on another floor.
    /** Option "Step-free routes": routes between floors use only lifts and ramps; saved with the other preferences. */
    var stepFreeRouting by mutableStateOf(false)
    /** Every saved place of the open building, read when a floor is opened, for the destination search. */
    var buildingPlaces by mutableStateOf<List<BuildingPlace>>(emptyList())
    /** The live route to a destination on another floor; cleared with the route. */
    var liveFloorRoute by mutableStateOf<FloorRouteUi?>(null)
    /** The route preview to a destination on another floor, computed for the chosen start. */
    var crossFloorPreview by mutableStateOf<CrossFloorPreview?>(null)

    /** The selected destination when it lies on another floor than the open one (destination search across floors). */
    fun selectedPlaceOnOtherFloor(): BuildingPlace? = selectedDestinationId?.takeIf { id -> destinations.none { it.id == id } }
        ?.let { id -> buildingPlaces.firstOrNull { it.id == id && it.floorId != activeProject?.floorId } }

    /** The route to another floor being shown: the live one while tracking, otherwise the preview for the current start. */
    fun shownFloorRoute(): FloorRouteUi? = if (liveRunning) liveFloorRoute
        else crossFloorPreview?.takeIf { p -> p.destinationId == selectedDestinationId && p.floorId == activeProject?.floorId &&
            p.start == manualStartPoint?.let { com.turn.fieldtest.core.MetricPoint(it.x.toDouble(), it.y.toDouble()) } }?.route

    /** The floor link to highlight on the open floor: the one the shown route takes from here. */
    fun routeConnectorLinkId(): String? {
        val floorId = activeProject?.floorId ?: return null
        return shownFloorRoute()?.route?.connectorFrom(floorId)?.portals?.firstOrNull()?.linkId
    }
    /** Start status of floor tracking for the running or last session (plan §5); null when there is nothing to say. */
    var floorTrackingStatus by mutableStateOf<String?>(null)

    /** Proposed survey locations shown on the map until accepted or cleared; never saved by themselves. */
    val suggestedSurveyPoints = mutableStateListOf<Offset>()
    var surveySpacingMetres by mutableStateOf(3.0)

    private fun addReferencePointAt(metricPoint: Offset): String {
        val label = nextReferencePointId()
        val id = if (mode == DataMode.REAL_DEVICE) "RP-${java.util.UUID.randomUUID()}" else label
        referencePoints.add(MapPointUi(id, floorName, metricPoint, label))
        selectedSurveyReferencePointId = id
        return label
    }

    fun suggestSurveyPoints(spacingMetres: Double) {
        if (!requireMapEditing()) return
        val graph = runCatching { draftNavigationGraph() }.getOrElse {
            editorStatus = "Draw the walkable area before suggesting Wi-Fi spots"; return
        }
        val proposals = SurveyPointPlanner.suggest(graph.floor, graph.nodes, graph.edges,
            referencePoints.map { MetricPoint(it.metres.x.toDouble(), it.metres.y.toDouble()) }, spacingMetres)
        suggestedSurveyPoints.clear()
        suggestedSurveyPoints.addAll(proposals.map { Offset(it.position.x.toFloat(), it.position.y.toFloat()) }
            .filter { graph.floor.isWalkable(MetricPoint(it.x.toDouble(), it.y.toDouble())) })
        editorStatus = if (suggestedSurveyPoints.isEmpty()) "No gaps left at %.0f m spacing · existing points already cover the paths".format(spacingMetres)
            else "${suggestedSurveyPoints.size} suggested points · tap one to add it, or add all"
    }

    /**
     * Suggests up to the target number of spots, with spacing and clearance from obstacles.
     */
    fun suggestQuickSurvey() {
        if (!requireMapEditing()) return
        val context = activeProject ?: return
        val graph = runCatching { draftNavigationGraph() }.getOrElse {
            editorStatus = "Draw the walkable area before suggesting Wi-Fi spots"; return
        }
        val spots = referencePoints.map { it to MetricPoint(it.metres.x.toDouble(), it.metres.y.toDouble()) }
        val landings = quickSurveyLandings(context.floorId, floorConnectors, spots.filter { isLandingName(it.first.label) }.map { it.second })
        // Landings and mapper anchors keep their distance from new spots but do not count towards the 15. Existing spots are never moved.
        val existing = spots.filterNot { isLandingName(it.first.label) }.map { it.second }
        val required = spots.count { !isOptionalSpot(it.first.label) }
        val count = (QUICK_SURVEY_SPOTS - required).coerceAtLeast(0)
        val proposals = if (count == 0) emptyList() else QuickSurveyPlanner.plan(
            graph.floor, graph.nodes, graph.edges, landings, existing, count, QUICK_SURVEY_SPACING_METRES,
            representPosition = { MetricPoint(it.x.toFloat().toDouble(), it.y.toFloat().toDouble()) },
        )
        suggestedSurveyPoints.clear()
        suggestedSurveyPoints.addAll(proposals.map { Offset(it.position.x.toFloat(), it.position.y.toFloat()) })
        editorStatus = when {
            count == 0 -> "This floor already has $QUICK_SURVEY_SPOTS or more Wi-Fi spots"
            proposals.size < count -> "${proposals.size} new spots found at ${QUICK_SURVEY_SPACING_METRES.toInt()} m spacing · " +
                "${required + proposals.size} of $QUICK_SURVEY_SPOTS including existing spots"
            else -> "${proposals.size} quick-survey spots · review, then Add all"
        }
    }

    fun acceptSuggestedSurveyPoint(point: Offset) {
        if (!requireMapEditing() || !suggestedSurveyPoints.remove(point)) return
        val label = addReferencePointAt(point)
        editorStatus = "$label added from suggestion · ${suggestedSurveyPoints.size} suggestions left"
    }

    fun acceptAllSuggestedSurveyPoints() {
        if (!requireMapEditing()) return
        val count = suggestedSurveyPoints.size
        val firstNew = referencePoints.size
        suggestedSurveyPoints.toList().forEach { addReferencePointAt(it) }
        suggestedSurveyPoints.clear()
        // Surveying starts from the first new point, not the last one added.
        referencePoints.getOrNull(firstNew)?.let { selectedSurveyReferencePointId = it.id }
        editorStatus = "$count Wi-Fi spots added · tap Save map to keep them"
    }

    /** Saving refuses to drop a point with a finished recording, so the draft must refuse it too; partial ones may go. */
    fun canRemoveReferencePoint(id: String) = surveyPointProgress[id]?.status !in setOf("COMPLETED", "LEGACY")

    fun removeReferencePoint(id: String) {
        if (!requireMapEditing()) return
        val label = referencePoints.firstOrNull { it.id == id }?.label ?: id
        if (!canRemoveReferencePoint(id)) {
            editorStatus = "$label has saved survey data and cannot be removed · export it first, then use Delete saved map"
            return
        }
        referencePoints.removeAll { it.id == id }
        if (selectedSurveyReferencePointId == id) {
            selectedSurveyReferencePointId = referencePoints.firstOrNull()?.id.orEmpty()
        }
        editorStatus = "$label removed from the draft · Save to persist"
    }

    fun applyCalibration(measuredDistanceMetres: Double): Boolean {
        if (!canChangeScale) { editorStatus = "The size is locked while recording or once Wi-Fi has been recorded"; return false }
        if (calibrationPoints.size != 2 || measuredDistanceMetres <= 0.0 || !measuredDistanceMetres.isFinite()) {
            editorStatus = "Tap points A and B, then type the real distance between them"
            return false
        }
        val a = calibrationPoints[0]
        val b = calibrationPoints[1]
        val draftDistance = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
        if (draftDistance <= 0.0) {
            editorStatus = "Calibration points must be different"
            return false
        }
        val scale = (measuredDistanceMetres / draftDistance).toFloat()
        if (!resizeFloor(floorWidthMetres * scale, floorHeightMetres * scale)) return false
        floorPlanMetresPerPixel = floorPlanPixelWidth?.takeIf { it > 0 }?.let { floorWidthMetres.toDouble() / it }
        editorTool = EditorTool.SELECT
        editorStatus = "Scale set · the plan is %.2f m × %.2f m".format(floorWidthMetres, floorHeightMetres)
        return true
    }

    fun resizeFloor(width: Float, height: Float): Boolean {
        if (!canChangeScale) { editorStatus = "The size is locked while recording or once Wi-Fi has been recorded"; return false }
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f || width > 1000f || height > 1000f) {
            editorStatus = "Floor dimensions must be between 0 and 1000 metres"
            return false
        }
        // An imported plan fills the floor rectangle, so a different aspect ratio would stretch the drawing.
        val imageAspect = floorPlanPixelHeight?.let { h -> floorPlanPixelWidth?.takeIf { it > 0 }?.let { h.toFloat() / it } }
            ?.takeIf { floorPlanContentUri != null }
        val height = if (imageAspect != null && kotlin.math.abs(height - width * imageAspect) > 0.01f * height) width * imageAspect else height
        val xScale = width / floorWidthMetres
        val yScale = height / floorHeightMetres
        fun scaled(point: Offset) = Offset(point.x * xScale, point.y * yScale)
        val polygon = draftWalkablePolygon.map(::scaled)
        val walls = draftWalls.map { scaled(it.first) to scaled(it.second) }
        val points = referencePoints.map { it.copy(metres = scaled(it.metres), floor = floorName) }
        val anchors = qrAnchors.map { it.copy(metres = scaled(it.metres), floor = floorName) }
        val calibration = calibrationPoints.map(::scaled)
        val scaledRegions=otherWalkableRegions.map { r->r.copy(polygonJson=polygonJson(com.turn.fieldtest.data.repository.decodePolygon(r.polygonJson).vertices.map { scaled(Offset(it.x.toFloat(),it.y.toFloat())) })) }
        otherWalkableRegions.clear(); otherWalkableRegions.addAll(scaledRegions)
        draftWalkablePolygon.clear(); draftWalkablePolygon.addAll(polygon)
        draftWalls.clear(); draftWalls.addAll(walls)
        referencePoints.clear(); referencePoints.addAll(points)
        qrAnchors.clear(); qrAnchors.addAll(anchors)
        calibrationPoints.clear(); calibrationPoints.addAll(calibration)
        val suggestions = suggestedSurveyPoints.map(::scaled)
        suggestedSurveyPoints.clear(); suggestedSurveyPoints.addAll(suggestions)
        pendingWallStart = pendingWallStart?.let(::scaled)
        floorWidthMetres = width
        floorHeightMetres = height
        chooseKnownStart(null)
        floorPlanMetresPerPixel = floorPlanPixelWidth?.takeIf { it > 0 }?.let { width.toDouble() / it }
        return true
    }

    fun removeFloorPlanImage(force: Boolean = false) {
        if (!force && !requireMapEditing()) return
        floorPlanContentUri = null
        floorPlanMimeType = null
        floorPlanPixelWidth = null
        floorPlanPixelHeight = null
        floorPlanMetresPerPixel = null
        calibrationPoints.clear()
        editorStatus = "Background image removed from the draft"
    }

    private fun nextReferencePointId(): String {
        var number = referencePoints.size + 1
        var candidate: String
        do {
            candidate = "RP-${number.toString().padStart(2, '0')}"
            number += 1
        } while (referencePoints.any { it.id == candidate || it.label == candidate })
        return candidate
    }

    fun toggleSurvey() {
        if (surveyAcceptedSnapshots >= surveyTargetSnapshots) {
            surveyAcceptedSnapshots = 0
            surveyCachedIgnored = 0
        }
        surveyRunning = !surveyRunning
    }

    fun acceptDemoSurveySnapshot(fresh: Boolean) {
        if (!surveyRunning) return
        if (fresh) surveyAcceptedSnapshots = (surveyAcceptedSnapshots + 1).coerceAtMost(surveyTargetSnapshots)
        else surveyCachedIgnored += 1
        if (surveyAcceptedSnapshots >= surveyTargetSnapshots) surveyRunning = false
    }

    fun stepReplay() {
        replayIndex = if (replayIndex >= TurnDemoData.fusedTrail.lastIndex) 0 else replayIndex + 1
        lastCorrectionType = if (replayIndex in setOf(0, 5, 10)) "fresh Wi-Fi correction" else "PDR prediction"
    }

    fun captureEvaluationSample() {
        val sequence = evaluationSamples.size + 1
        val adjustment = (sequence % 4) * 0.2
        evaluationSamples.add(
            EvaluationSampleUi(
                checkpointId = selectedCheckpoint,
                wifiErrorMetres = 3.5 + adjustment,
                pdrErrorMetres = 5.2 + adjustment,
                fusedErrorMetres = 2.0 + adjustment,
                constrainedErrorMetres = 1.8 + adjustment,
                floorCorrect = true,
                confidenceContainedTruth = sequence % 3 != 0,
                timestamp = "14:${(36 + sequence).coerceAtMost(59)}:00"
            )
        )
    }

    private fun formatPoint(point: Offset): String = "%.1f m, %.1f m".format(point.x, point.y)
}

@Composable
fun rememberTurnAppState(): TurnAppState = remember { TurnAppState() }

data class SurveyPointProgress(val status: String, val freshCount: Int, val target: Int?, val accessPointCount: Int,
    /** Access points whose median is at least [STRONG_AP_DBM] (the ones that tell spots apart). */
    val strongAccessPointCount: Int = 0)

enum class NavigationViewOrientation { AUTO, PORTRAIT, LANDSCAPE }

/** What stopped when TURN left the screen: [navigation] and/or a raw [recording], explained by [message]. */
data class BackgroundStop(val message: String, val navigation: Boolean, val recording: Boolean)

/** Floor links screen status when nothing is running. */
const val FLOOR_LINKS_IDLE_STATUS = "Link floors where people can move between them"
