package com.turn.fieldtest.ui

import android.app.Application
import android.graphics.BitmapFactory
import com.turn.fieldtest.platform.sensors.DisplayHeading
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.snapshotFlow
import android.net.Uri
import com.turn.fieldtest.data.export.ResearchDataset
import com.turn.fieldtest.data.export.ResearchDataExport
import com.turn.fieldtest.data.export.TurnDatabaseExport
import com.turn.fieldtest.data.export.PendingRestore
import com.turn.fieldtest.data.export.BackupHeader
import com.turn.fieldtest.data.export.RestoreSummary
import com.turn.fieldtest.data.export.RestoreClashException
import com.turn.fieldtest.data.export.RestoreMessages
import com.turn.fieldtest.platform.storage.KotlinxJsonTransferCodec
import com.turn.fieldtest.platform.storage.CsvTableCodec
import com.turn.fieldtest.platform.storage.TransferResult
import com.turn.fieldtest.data.repository.*
import com.turn.fieldtest.data.settings.TurnDataMode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.turn.fieldtest.data.settings.TurnSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.catch
import androidx.room.withTransaction
import com.turn.fieldtest.data.local.WalkableRegionEntity
import com.turn.fieldtest.data.local.WallSegmentEntity
import com.turn.fieldtest.ui.model.MapPointUi
import androidx.compose.ui.geometry.Offset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.double
import com.turn.fieldtest.core.EvaluationEstimate
import com.turn.fieldtest.core.evaluateAtCheckpoint
import com.turn.fieldtest.data.local.TestRunEntity
import com.turn.fieldtest.data.local.TestSampleEntity
import com.turn.fieldtest.data.local.TestCheckpointEntity
import com.turn.fieldtest.ui.screens.CheckpointInput
import com.turn.fieldtest.BuildConfig
import com.turn.fieldtest.TurnApplication
import com.turn.fieldtest.data.local.FloorEntity
import com.turn.fieldtest.data.local.FloorPlanAssetEntity
import com.turn.fieldtest.data.local.CorrectionEventEntity
import com.turn.fieldtest.data.local.PdrEventEntity
import com.turn.fieldtest.data.local.PositionEstimateEntity
import com.turn.fieldtest.data.local.PositioningSessionEntity
import com.turn.fieldtest.data.local.ReferencePointEntity
import com.turn.fieldtest.data.local.SensorSessionEntity
import com.turn.fieldtest.data.local.SurveySessionEntity
import com.turn.fieldtest.data.local.VenueEntity
import com.turn.fieldtest.data.survey.WifiSurveyCaptureService
import com.turn.fieldtest.core.NavigationGraph
import com.turn.fieldtest.core.AbsoluteFix
import com.turn.fieldtest.core.AbsoluteFixSource
import com.turn.fieldtest.core.MapFloor
import com.turn.fieldtest.core.MetricMap
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.MultiFloorRouteResult
import com.turn.fieldtest.core.RouteFailure
import com.turn.fieldtest.core.ParticleFilter
import com.turn.fieldtest.core.ParticleFilterConfig
import com.turn.fieldtest.core.PdrTracker
import com.turn.fieldtest.core.StepProcessor
import com.turn.fieldtest.core.StepSignal
import com.turn.fieldtest.core.StepSource
import com.turn.fieldtest.core.StrideModel
import com.turn.fieldtest.core.WallSegment
import com.turn.fieldtest.core.WeightedKnnWifiMatcher
import com.turn.fieldtest.core.WifiCorrectionKind
import com.turn.fieldtest.core.WifiCorrectionResult
import com.turn.fieldtest.core.WifiFingerprint
import com.turn.fieldtest.core.WifiMatcherConfig
import com.turn.fieldtest.core.WifiMatchResult
import com.turn.fieldtest.core.WifiNormalization
import com.turn.fieldtest.core.WifiScanFreshness as CoreWifiFreshness
import com.turn.fieldtest.core.normalizeRadians
import com.turn.fieldtest.platform.permissions.TurnCapability
import com.turn.fieldtest.platform.permissions.PermissionNotice
import com.turn.fieldtest.platform.permissions.PermissionSource
import com.turn.fieldtest.platform.permissions.PermissionText
import com.turn.fieldtest.platform.sensors.SensorAvailability
import com.turn.fieldtest.platform.sensors.SensorSample
import com.turn.fieldtest.platform.sensors.SensorSampleKind
import com.turn.fieldtest.platform.sensors.TurnSensorType
import com.turn.fieldtest.platform.wifi.WifiFreshness
import com.turn.fieldtest.platform.wifi.WifiScanBatch
import com.turn.fieldtest.platform.wifi.WifiScanIssue
import com.turn.fieldtest.platform.wifi.WifiScanRequestResult
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.FingerprintAggregateUi
import com.turn.fieldtest.ui.model.SensorReadingUi
import com.turn.fieldtest.ui.model.WifiAccessPointUi
import java.util.UUID
import kotlin.math.PI
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class SurveyCaptureMetadata(
    val referencePointId: String,
    val orientationLabel: String?,
    val crowdConditionLabel: String?,
    val researcherNotes: String?,
)

/**
 * Bridges Compose to process-level hardware and Room services. Real-device values can enter the UI
 * only through this class; demo replay remains entirely inside the explicit DEMO branch.
 */
class TurnRuntimeViewModel(application: Application) : AndroidViewModel(application) {
    val appState = TurnAppState().apply { mode = DataMode.REAL_DEVICE; startupLoading = true }

    private val app = application as TurnApplication
    private val wifiScanner = app.wifiScanner
    private val sensorSource = app.sensorSource
    private val repositories = app.repositories
    private val projects = ProjectRepository(app.database, app.filesDir)
    private val eventMutex = Mutex()
    private val liveHealth = com.turn.fieldtest.core.LiveHealthTracker()
    /** True while a saved recording is replayed through the live pipeline: real sensor and Wi-Fi input is then ignored. */
    @Volatile private var replaying = false
    private var replayJob: Job? = null
    private var replayLaunching = false
    private var lastLiveSessionId: String? = null
    private var lastHealthPublishNanos = Long.MIN_VALUE / 2
    private var sessionMap: MetricMap? = null
    private var sessionGraph: NavigationGraph? = null
    private var sessionInitialHeadingRadians = 0.0
    private var savedNavigationGraph: NavigationGraph? = null
        set(value) { field=value; appState.navigationPreviewGraph=value }
    private val liveWifiEvidence = com.turn.fieldtest.platform.wifi.LiveWifiEvidenceGate()
    private val activeContext get() = requireNotNull(appState.activeProject) { "Open a saved project first" }
    private val captureService = WifiSurveyCaptureService(repositories.surveys)

    private var foreground = false
    private var activeSurvey: SurveySessionEntity? = null
    private var surveyScanSequence = 0L
    /** Set when Begin collection resumes a partly recorded spot: its fresh scans so far and the next scan sequence. */
    private var surveyResume: SurveyResume? = null
    private data class SurveyResume(val freshCount: Int, val nextSequence: Long)
    private var surveyScanJob: Job? = null
    private var liveScanJob: Job? = null
    /** Wakes the live scan loop when a floor change allowed an early scan. */
    private val liveScanWake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    /** A live scan's results arrived: the loop requests the next one at once (back to back, within the pacing). */
    private val liveScanResults = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var urgentScanning = false
    // Heading self-correction and the stationary hold (field test: wrong-way dot, drift while standing).
    private val motionGate = com.turn.fieldtest.core.MotionGate()
    private val compassGate = com.turn.fieldtest.core.CompassFusionGate()
    private val straightWalk = com.turn.fieldtest.core.StraightWalkDetector()
    private val wifiTrackHeading = com.turn.fieldtest.core.WifiTrackHeading()
    /** The cloud's heading bias after the latest update: the arrow shows the corrected heading. */
    private var liveHeadingBiasRadians = 0.0
    /** The position last drawn, for the stationary deadband. */
    private var lastDrawnPosition: MetricPoint? = null
    private fun stationaryNow() = motionGate.stationary(android.os.SystemClock.elapsedRealtimeNanos())
    private var lastStandingRefreshNanos = Long.MIN_VALUE

    /**
     * Standing still (steady accelerometer, no step) the position cannot have moved, so the estimate stays current:
     * without this a tester who stops for 20 s to mark a true position or answer a prompt saw "Signal lost" and lost the
     * turn guidance, because only a step or a Wi-Fi scan (about one per 30 s) refreshed it. At most once a second.
     */
    private fun keepStandingEstimateFresh(sensorNanos: Long) {
        if (!appState.liveRunning || !appState.realLiveInitialized || appState.liveLastKnown || appState.outOfBuilding) return
        if (appState.liveEstimateEpochMillis == null || particleFilter?.isLost != false) return
        if (lastStandingRefreshNanos != Long.MIN_VALUE && sensorNanos - lastStandingRefreshNanos in 0 until 1_000_000_000L) return
        if (!motionGate.stationary(sensorNanos)) return
        lastStandingRefreshNanos = sensorNanos
        appState.liveEstimateEpochMillis = System.currentTimeMillis()
    }
    private val surveyBssids = linkedSetOf<String>()
    private val latestSensorValues = linkedMapOf<TurnSensorType, String>()
    private val lastDiagnosticValueNanos = mutableMapOf<TurnSensorType, Long>()
    private var activePositioningSession: PositioningSessionEntity? = null
    private var liveEndedAtEpochMillis: Long? = null
    // Magnetic fingerprinting: per-step feature window, the floor map, and an in-progress survey walk.
    private val magneticRepository = com.turn.fieldtest.data.repository.MagneticRepository(app.database)
    // Declared before init: loadProject (run from init) reads the building's floor links.
    private val connectorRepository = com.turn.fieldtest.data.repository.ConnectorRepository(app.database, projects)
    private val magneticWindow = com.turn.fieldtest.core.MagneticStepWindow()
    private var latestGravity: DoubleArray? = null
    private var latestGravityNanos: Long? = null
    private var lastMagneticBias: DoubleArray? = null
    private var lastLiveMagneticObservation: com.turn.fieldtest.core.MagneticObservation? = null
    /** Magnetic maps frozen for the running live session, keyed by floor, like [sessionMap]. */
    private var sessionMagneticMaps: Map<String, com.turn.fieldtest.core.MagneticFingerprintMap> = emptyMap()
    private class MagneticWalk(val fromPointId: String, val toPointId: String, val startedAtEpochMillis: Long) {
        val observations = mutableListOf<com.turn.fieldtest.core.MagneticObservation?>()
    }
    private var activeMagneticWalk: MagneticWalk? = null
    private var activeSensorSession: SensorSessionEntity? = null
    private var particleFilter: ParticleFilter? = null
    private var rawPdrTracker: PdrTracker? = null
    private var liveEstimateSequence = 0L
    private var livePdrSequence = 0L
    private var latestDeviceYawRadians: Double? = null
    private var liveYawBaselineRadians: Double? = null
    private var lastLiveHeadingSensorNanos: Long? = null
    private var headingAlignmentNotBeforeNanos = 0L
    private var lastHeadingDisplayRotation: Int? = null
    private var latestRotationVector: FloatArray? = null
    private var latestMapHeadingRadians = 0.0
    /** Session snapshot of each floor's "Mirror left/right" (the switch locks while live). */
    private var sessionMirrorByFloor: Map<String, Boolean> = emptyMap()
    private var headingMirrored = false
    /** The heading the dot uses: [latestMapHeadingRadians] is the sensor heading; a mirrored floor reflects it about the declared direction. */
    private fun mapHeadingRadians(): Double = com.turn.fieldtest.core.MirroredFrame.mapHeading(sessionInitialHeadingRadians, latestMapHeadingRadians, headingMirrored)
    /** Keeps the heading continuous when the tracked floor's "Mirror left/right" differs from the previous floor's. */
    private fun syncHeadingMirror(floorId: String?) {
        val mirrored = floorId?.let { sessionMirrorByFloor[it] } ?: return
        if (mirrored == headingMirrored) return
        val current = mapHeadingRadians()
        sessionInitialHeadingRadians = current; latestMapHeadingRadians = current
        liveYawBaselineRadians = latestDeviceYawRadians
        headingMirrored = mirrored
    }
    private var previousGyroscopeTimestampNanos: Long? = null
    private var gyroNeedsRealignment = false
    private val stepHeadingHistory = com.turn.fieldtest.core.StepHeadingHistory()
    private var lastSensorUiPublishNanos = 0L
    private var lastHeadingUiPublishNanos = 0L
    private var lastHeadingReceiptEpochMillis: Long? = null
    private var rawPdrFloorId: String? = null
    // Multi-floor tracking (plan Steps 7-8). In single-floor sessions floorCoordinator stays null and every branch
    // below takes the legacy path (invariant I1); sessionBuilding then holds only the start floor.
    private val sessionLoader = SessionBuildingLoader(projects, connectorRepository)
    private var sessionBuilding: SessionBuilding? = null
    /** The floor the live session started on, frozen; the displayed floor may follow other floors. */
    private var sessionContext: ProjectContext? = null
    private var sessionGraphs: Map<String, NavigationGraph> = emptyMap()
    private var floorCoordinator: com.turn.fieldtest.core.FloorTrackingCoordinator? = null
    /** Router between floors for the live multi-floor session (phase 3); null in single-floor sessions. */
    private var sessionRouter: com.turn.fieldtest.core.MultiFloorRouter? = null
    /** The building and router the route preview between floors last loaded, with what they were loaded for. */
    private var previewBuilding: Pair<Any, PreviewBuilding>? = null
    private val liveTrailsByFloor = mutableMapOf<String, FloorTrails>()
    /** Raw PDR trail of a multi-floor session; shown only while its start floor is displayed. */
    private var multiFloorRawPdrTrail: List<Offset> = emptyList()
    private var userRelocalizePending = false
    /** Two agreeing Wi-Fi scans before a distant relocalisation of a healthy cloud (item 7). */
    private val wifiRelocalizationGate = com.turn.fieldtest.core.WifiRelocalizationGate()
    private var lastFloorTickNanos = Long.MIN_VALUE
    private var lastSingleFloorTickNanos = Long.MIN_VALUE
    /** Latest coordinator event, kept for diagnostics; every event is also persisted (floor_transition_events). */
    private var lastFloorEvent: com.turn.fieldtest.core.FloorTrackingEvent? = null
    /** Numbers and holds coordinator events until the session row exists (CONFIG is emitted before it is saved). */
    private val floorEventLog = com.turn.fieldtest.data.repository.FloorEventLog()

    fun captureCheckpoint(input: CheckpointInput, onSaved: (() -> Unit)? = null) {
        val context = appState.activeProject ?: return
        val session = activePositioningSession ?: return
        if (appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning) return
        // Every refusal below starts "Capture rejected", the prefix the navigation card shows: a mark is never lost silently.
        if (appState.realEvaluationBusy) {
            appState.realEvaluationStatus = "Capture rejected: the previous mark is still saving · mark again in a moment"
            return
        }
        // Single-floor sessions: the truth floor is the open floor, bounded by its size, exactly as before.
        // Multi-floor sessions: the researcher names the truth floor (default: the start floor), never the displayed one.
        val building = sessionBuilding?.takeIf { floorCoordinator != null }
        val trueFloorId = if (building == null) context.floorId else input.floorId?.takeIf { it in building.floorIds }
            ?: sessionContext?.floorId ?: context.floorId
        val trueFloor = building?.floorMaps?.get(trueFloorId)?.floor
        val widthLimit = trueFloor?.widthMetres ?: appState.floorWidthMetres.toDouble()
        val heightLimit = trueFloor?.heightMetres ?: appState.floorHeightMetres.toDouble()
        if (building != null && appState.liveFloorTracking?.state == com.turn.fieldtest.core.FloorState.CHANGING) {
            appState.realEvaluationStatus = "Capture rejected: floor change in progress · mark again once the floor has settled"
            return
        }
        if (input.code.isBlank() || !input.x.isFinite() || !input.y.isFinite() ||
            input.x !in 0.0..widthLimit ||
            input.y !in 0.0..heightLimit) {
            appState.realEvaluationStatus = "Capture rejected: checkpoint code and coordinates inside the active floor are required"
            return
        }
        // Freeze estimates at the button press, before any suspend/database work. Truth is never
        // passed to the matcher, raw PDR tracker, or particle filter.
        val now = System.currentTimeMillis()
        fun snapshot(point: Offset?, floor: String?, radius: Double? = null): EvaluationEstimate? =
            if (point == null || floor == null) null else EvaluationEstimate(point.x.toDouble(), point.y.toDouble(), floor, radius)
        val wifi = snapshot(appState.realWifiPosition, appState.realWifiFloorId, appState.realWifiUncertaintyMetres)
        val raw = snapshot(appState.realRawPdrPosition, rawPdrFloorId)
        val fused = if (appState.realLiveInitialized) snapshot(appState.realLivePosition,
            appState.realLiveFloorId, appState.realLiveUncertaintyMetres) else null
        val truth = MetricPoint(input.x, input.y)
        val wifiError = evaluateAtCheckpoint(truth, trueFloorId, wifi)
        val rawError = evaluateAtCheckpoint(truth, trueFloorId, raw)
        val fusedError = evaluateAtCheckpoint(truth, trueFloorId, fused)
        fun encoded(value: EvaluationEstimate?) = value?.let { Json.encodeToString(EvaluationEstimate.serializer(), it) }
        val checkpointId = "CP-${trueFloorId}-${input.code}"
        val runId = "TEST-${session.id}"
        val sample = TestSampleEntity(
            id = "SAMPLE-${UUID.randomUUID()}", testRunId = runId, checkpointId = checkpointId,
            trueFloorId = trueFloorId, trueXMetres = input.x, trueYMetres = input.y,
            wifiOnlyEstimateJson = encoded(wifi), rawPdrEstimateJson = encoded(raw), fusedEstimateJson = encoded(fused),
            wifiOnlyHorizontalErrorMetres = wifiError.horizontalMetres,
            rawPdrHorizontalErrorMetres = rawError.horizontalMetres, fusedHorizontalErrorMetres = fusedError.horizontalMetres,
            wifiOnlyFloorCorrect = wifiError.floorCorrect, rawPdrFloorCorrect = rawError.floorCorrect,
            fusedFloorCorrect = fusedError.floorCorrect, confidenceRadiusMetres = fused?.confidenceRadius,
            actualErrorInsideConfidence = fusedError.insideConfidence,
            timeSinceLastWifiCorrectionMillis = appState.realLastWifiCorrectionEpochMillis?.let { (now - it).coerceAtLeast(0) },
            stepCount = appState.realLiveStepCount, wifiAccessPointCount = appState.realWifiAccessPoints.size,
            nearestFingerprintDetailsJson = JsonObject(mapOf(
                "ids" to JsonArray(appState.realNearestFingerprintIds.map(::JsonPrimitive)),
                "matchDistance" to (appState.realWifiMatchDistance?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
                "candidateDetails" to JsonArray(appState.realWifiNeighbourDetails.map(::JsonPrimitive)),
                "evidenceStatus" to JsonPrimitive(appState.realWifiEvidenceStatus),
                "headingDegrees" to (appState.realLiveHeadingDegrees.takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
                "sensorHeadingDegrees" to (Math.toDegrees(mapHeadingRadians()).takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
                "usableFixEpochMillis" to (appState.realWifiFixEpochMillis?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull),
            )).toString(),
            mapConstraintEventsJson = JsonObject(mapOf("rejectedParticleMoves" to JsonPrimitive(appState.realLiveMapRejectedCount))).toString(),
            timestampEpochMillis = now,
        )
        appState.realEvaluationBusy = true
        viewModelScope.launch {
            try {
                val saved = app.database.withTransaction {
                    val existing = repositories.evaluation.observeCheckpoints(context.venueId).first().firstOrNull { it.checkpointCode == input.code }
                    require(existing == null || (existing.floorId == trueFloorId && existing.xMetres == input.x && existing.yMetres == input.y)) {
                        "Checkpoint code already belongs to a different coordinate"
                    }
                    require(repositories.floorPlans.observeReferencePoints(trueFloorId).first().none {
                        MetricPoint(it.xMetres, it.yMetres).distanceTo(truth) < 0.05
                    }) { "Choose an independent checkpoint, separate from a training reference point" }
                    val runExists = repositories.evaluation.observeRuns(context.venueId).first().any { it.id == runId }
                    val rows = checkpointRows(context.venueId, runId, session.id, trueFloorId, input.code, input.x, input.y, input.auto, now,
                        runExists, existing, TestDeviceInfo("DEVICE-${UUID.randomUUID()}", Build.MANUFACTURER, Build.MODEL,
                            Build.VERSION.RELEASE, com.turn.fieldtest.BuildInfo.appVersion), sample)
                    rows.run?.let { repositories.evaluation.saveRun(it) }
                    rows.checkpoint?.let { repositories.evaluation.saveCheckpoint(it) }
                    rows.sample.also { repositories.evaluation.saveSample(it) }
                }
                appState.realTestSamples.add(saved)
                onSaved?.invoke()
                appState.realEvaluationStatus = "Saved ${input.code}: ${appState.realTestSamples.size} independent capture(s) this session"
            } catch (error: Exception) {
                appState.realEvaluationStatus = "Capture rejected: ${error.message}"
            } finally {
                appState.realEvaluationBusy = false
            }
        }
    }

    /**
     * "Mark true position" during live navigation: the tester taps where they really stand. It reuses the independent
     * checkpoint capture, so the row lands in `test_samples` (true point, the estimated points, error in metres, floor
     * match) and shows in Diagnostics as the session's mean error; a TRUTH marker also goes into a running recording.
     */
    fun markTruePosition(point: Offset) {
        appState.pickingTruth = false
        if (!appState.liveRunning || activePositioningSession == null) return
        val floorId = appState.activeProject?.floorId ?: return
        val estimate = appState.realLivePosition
        val estimateFloor = appState.realLiveFloorId
        val tappedAt = System.currentTimeMillis()
        // Frozen at the tap; the recorder marker is written only once the database save has succeeded.
        val error = estimate?.takeIf { estimateFloor == floorId }?.let { kotlin.math.hypot((it.x - point.x).toDouble(), (it.y - point.y).toDouble()) }
        val text = "TRUTH floor=$floorId x=%.2f y=%.2f".format(java.util.Locale.ROOT, point.x, point.y) +
            (estimate?.let { " est_floor=$estimateFloor est_x=%.2f est_y=%.2f".format(java.util.Locale.ROOT, it.x, it.y) } ?: "") +
            (error?.let { " error_m=%.2f".format(java.util.Locale.ROOT, it) } ?: "")
        // A fresh code each time: a checkpoint code may only ever name one spot.
        val code = "TRUE-${java.text.SimpleDateFormat("yyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())}-${appState.realTestSamples.size + 1}"
        captureCheckpoint(CheckpointInput(code, point.x.toDouble(), point.y.toDouble(), floorId, auto = true)) {
            rawRecorder?.let { recorder -> recordRaw { recorder.marker(text, tappedAt) } }
        }
    }

    /**
     * Replays a saved raw recording through the live pipeline (Diagnostics only): navigation starts as usual, real sensor
     * and Wi-Fi input is ignored, and the recorded rows are fed in with their original spacing. Refused while a live
     * session, a survey or a recording runs; live navigation refuses to start while a replay runs.
     */
    fun replayRecording(name: String) {
        if (replaying) return
        val blocked = when {
            appState.mode != DataMode.REAL_DEVICE -> "Replay needs the real-device mode"
            appState.liveRunning || appState.liveStarting || activePositioningSession != null || appState.sessionLocked ->
                "Stop navigation before replaying a recording"
            rawRecorder != null || appState.rawRecordingSaving || rawClosing -> "Stop the recording before replaying one"
            appState.surveyRunning || activeSurvey != null -> "Finish recording Wi-Fi before replaying a recording"
            appState.activeProject == null || !appState.realMapReady -> "Open the building and floor the recording was made on first"
            else -> null
        }
        if (blocked != null) { appState.replayStatus = blocked; return }
        val file = rawRecordingFileFor(name) ?: run { appState.replayStatus = "That recording is no longer on this phone"; return }
        replaying = true
        appState.replayRunning = true
        appState.replayStatus = "Reading ${file.name}…"
        replayJob = viewModelScope.launch {
            var cancelled = false
            var summary: String? = null
            try {
                val steps = runCatching {
                    withContext(Dispatchers.IO) { com.turn.fieldtest.platform.sensors.TraceReplay.steps(file.reader().use(com.turn.fieldtest.platform.sensors.RawSensorTrace::parse)) }
                }.getOrElse { appState.replayStatus = "Could not read ${file.name}: ${it.message}"; return@launch }
                if (steps.none { it.row is com.turn.fieldtest.platform.sensors.TraceRow.Sensor }) {
                    appState.replayStatus = "${file.name} has no sensor readings to replay"; return@launch
                }
                appState.replayStatus = "Starting navigation for the replay (same building, floor and start point as a normal walk)…"
                replayLaunching = true
                replayFileName = file.name
                try { beginRealLive() } finally { replayLaunching = false }
                val started = withTimeoutOrNull(20_000L) {
                    while (!(appState.liveRunning && !appState.liveStarting && activePositioningSession != null)) {
                        if (!appState.liveRunning && !appState.liveStarting) return@withTimeoutOrNull false
                        delay(100)
                    }
                    true
                } == true
                if (!started) { appState.replayStatus = "Navigation could not start: ${appState.realLiveStatus}"; return@launch }
                val base = android.os.SystemClock.elapsedRealtimeNanos()
                var scans = 0
                // Replayed scans carry replay-clock timestamps: start the evidence gate at the first one, not at the real clock.
                steps.firstOrNull { it.row is com.turn.fieldtest.platform.sensors.TraceRow.WifiScan }?.let { first ->
                    val firstBatch = com.turn.fieldtest.platform.sensors.TraceReplay.batch(first, base, System.currentTimeMillis())
                    liveWifiEvidence.reset(firstBatch.accessPoints.minOfOrNull { it.scanTimestampMicros } ?: (base / 1_000L))
                }
                for ((index, step) in steps.withIndex()) {
                    // Wait for an absolute deadline so the time spent handling rows does not push the replay behind the recording.
                    val waitMillis = (base + step.offsetNanos - android.os.SystemClock.elapsedRealtimeNanos()) / 1_000_000L
                    if (waitMillis > 0) delay(waitMillis)
                    if (!appState.liveRunning || activePositioningSession == null) { summary = "Replay stopped early: navigation ended"; break }
                    eventMutex.withLock {
                        val now = System.currentTimeMillis()
                        try {
                            when (step.row) {
                                is com.turn.fieldtest.platform.sensors.TraceRow.Sensor ->
                                    handleSensorSample(com.turn.fieldtest.platform.sensors.TraceReplay.sample(step, base, now))
                                is com.turn.fieldtest.platform.sensors.TraceRow.WifiScan -> {
                                    scans++
                                    handleWifiBatch(com.turn.fieldtest.platform.sensors.TraceReplay.batch(step, base, now))
                                }
                                else -> Unit
                            }
                        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
                        catch (error: Exception) { stopAfterLiveFailure(error) }
                    }
                    if (index % 25 == 0) appState.replayStatus = "Replaying ${file.name}… ${index * 100 / steps.size}%"
                }
                if (summary == null) {
                    val health = liveHealth.snapshot(System.currentTimeMillis())
                    summary = "Replay finished: ${steps.size} rows, $scans Wi-Fi scans, ${appState.realLiveStepCount} steps counted" +
                        (health.totalStepsSeen.takeIf { it > 0 }?.let { " (${health.totalStepsAccepted * 100 / it}% of ${it} steps moved the position)" } ?: "") +
                        " · the trail is on the Navigate screen until you start a new walk"
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                cancelled = true; throw error
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) {
                    eventMutex.withLock { finishActiveLive(if (cancelled) "Replay stopped" else "Replay finished") }
                    replaying = false; replayFileName = null
                    appState.replayRunning = false
                    if (cancelled) appState.replayStatus = "Replay stopped"
                    else summary?.let { appState.replayStatus = it }
                }
            }
        }
    }

    fun stopReplay() { replayJob?.cancel() }

    /** The settings that shape a walk, as name to value, for the session record and the session zip. */
    private fun sessionSettings(): List<Pair<String, String>> = listOf(
        "floorSources" to appState.floorSources.describe(),
        "floorTrackingEnabled" to appState.floorTrackingEnabled.toString(),
        "useUncheckedFloorLinks" to appState.useUncheckedFloorLinks.toString(),
        "stepFreeRouting" to appState.stepFreeRouting.toString(),
        "magneticCorrectionsEnabled" to appState.magneticCorrectionsEnabled.toString(),
        "allowTrackingOutsideBuilding" to appState.allowTrackingOutsideBuilding.toString(),
        "deviceOffsetNormalization" to appState.deviceOffsetNormalization.toString(),
        "particleCount" to appState.particleCount.toString(),
        "strideMetres" to appState.strideMetres.toString(),
        "knnK" to appState.knnK.toString(),
        "missingRssi" to appState.missingRssi.toString(),
    )

    private fun sessionSettingsJson(): String =
        JsonObject((sessionSettings() + listOfNotNull(replayFileName?.let { "replayOf" to it })).associate { (k, v) -> k to JsonPrimitive(v) }).toString()

    /** The recording being replayed (null on a real walk): written to the session record so analysis can filter replays out. */
    @Volatile private var replayFileName: String? = null

    /**
     * "Share this session": one zip with the build and phone, the settings, the latest raw recording, the floor-change
     * log, the position track of the last walk and its true-position checks, written through the document picker's Uri.
     */
    fun saveSessionBundle(uri: android.net.Uri) {
        if (appState.sessionSharing) return
        appState.sessionSharing = true
        appState.sessionShareStatus = "Saving the session zip…"
        val sessionId = lastLiveSessionId
        val samples = appState.realTestSamples.toList()
        val now = System.currentTimeMillis()
        val truth = com.turn.fieldtest.data.repository.TruthSummary.of(samples)
        viewModelScope.launch {
            appState.sessionShareStatus = runCatching {
                // The recording must be complete on disk before it is copied: finish a close that is still running, or
                // flush a recording that is still going (its file then holds every row up to this moment).
                val running = rawRecorder; val runningFile = activeRawFile // captured before the suspending flush
                val recording = if (running != null) { running.flush(); runningFile } else { rawCloseJob?.join(); rawRecordingFileFor(null) }
                val info = buildString {
                    appendLine("TURN session bundle")
                    appendLine("Created: ${java.util.Date(now)}")
                    appendLine("Build: ${com.turn.fieldtest.BuildInfo.label}")
                    appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine("Last walk session: ${sessionId ?: "none since TURN started"}")
                    appendLine("Building: ${appState.venueName} · floor ${appState.floorName}")
                    appendLine("Raw recording: ${recording?.name ?: "none saved yet (start a recording before the walk next time)"}${if (running != null) " (still recording: rows up to now)" else ""}")
                    appendLine("True-position checks: ${truth.count} · mean error ${truth.meanErrorMetres?.let { "%.2f m".format(java.util.Locale.ROOT, it) } ?: "-"} · floor matched ${truth.floorMatchShare?.let { "${(it * 100).toInt()}%" } ?: "-"}")
                    appState.liveHealth?.let { appendLine("Health: ${it.scansPerMinute?.let { r -> "%.1f".format(java.util.Locale.ROOT, r) } ?: "-"} scans/min, ${it.freshScans} fresh, ${it.staleScans} stale, step acceptance (whole walk) ${it.totalStepsSeen.takeIf { n -> n > 0 }?.let { n -> "${it.totalStepsAccepted * 100 / n}% of $n" } ?: "-"}") }
                }
                val settings = sessionSettings().joinToString("") { (k, v) -> "$k=$v\n" }
                val events = sessionId?.let { app.database.floorTransitionEventDao().forSession(it) }.orEmpty()
                val estimates = sessionId?.let { app.database.positioningDao().estimatesForSession(it) }.orEmpty()
                val csv = com.turn.fieldtest.platform.storage.SessionCsv
                val eventsCsv = buildString {
                    appendLine("sequence,time_epoch_ms,type,from_floor,to_floor,link,moved_share,height_delta_m,barometer,detail")
                    events.forEach { e -> appendLine(listOf(e.sequence, e.timestampEpochMillis, e.type, e.fromFloorId ?: "", e.toFloorId ?: "", e.linkId ?: "",
                        e.movedShare ?: "", e.heightDeltaMetres ?: "", e.barometerHealth, csv.field(e.detail)).joinToString(",")) }
                }
                val bundle = com.turn.fieldtest.platform.storage.SessionBundle(
                    listOf("info.txt" to info, "settings.txt" to settings, "floor-events.csv" to eventsCsv,
                        "true-positions.csv" to csv.truePositions(samples), "track.csv" to csv.track(estimates)),
                    listOfNotNull(recording?.let { "recording.csv" to it }))
                when (val result = app.safTransferService.export(uri, bundle, com.turn.fieldtest.platform.storage.SessionBundleCodec)) {
                    is com.turn.fieldtest.platform.storage.TransferResult.Success ->
                        "Saved the session zip (${events.size} floor events, ${estimates.size} track points, ${samples.size} true-position checks${if (recording == null) ", no recording" else ""})"
                    is com.turn.fieldtest.platform.storage.TransferResult.Failure -> "Could not save the session zip: ${result.message}"
                }
            }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; "Could not save the session zip: ${it.message}" }
            appState.sessionSharing = false
        }
    }

    init {
        viewModelScope.launch { upgradeCBlockLinksOnce() }
        viewModelScope.launch {
            projects.observeProjects().catch { error ->
                appState.projectStatus = "Couldn't read your saved buildings: ${error.message}"
            }.collect { appState.projects = it }
        }
        viewModelScope.launch {
            // Route preview to a place on another floor (phase 3). Same-floor previews stay in the screen as before.
            snapshotFlow {
                val context = appState.activeProject
                val place = appState.selectedPlaceOnOtherFloor()
                if (appState.mode != DataMode.REAL_DEVICE || appState.liveRunning || appState.liveStarting || context == null ||
                    place == null || appState.hasUnsavedMapChanges) null
                else CrossFloorPreviewRequest(context, place, appState.manualStartPoint?.let { MetricPoint(it.x.toDouble(), it.y.toDouble()) },
                    appState.floorTrackingEnabled, appState.useUncheckedFloorLinks, appState.stepFreeRouting, appState.floorConnectors,
                    appState.navigationPreviewGraph)
            }.distinctUntilChanged().collectLatest { request ->
                appState.crossFloorPreview = request?.let {
                    try { planCrossFloorPreview(it) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (error: Exception) { CrossFloorPreview(it.place.id, it.context.floorId, it.start, null, "Could not plan a route between floors: ${error.message}") }
                }
            }
        }
        viewModelScope.launch {
            val saved = app.settings.settings.first()
            appState.knnK = saved.wifiK
            appState.missingRssi = saved.missingRssiDbm
            appState.deviceOffsetNormalization = saved.normalizeDeviceOffset
            appState.strideMetres = saved.defaultStrideMetres.toFloat()
            appState.particleCount = saved.particleCount
            appState.darkTheme = saved.darkTheme
            appState.floorTrackingEnabled = saved.floorTrackingEnabled
            appState.useUncheckedFloorLinks = saved.useUncheckedFloorLinks
            appState.stepFreeRouting = saved.stepFreeRouting
            appState.floorDetectionOverrides = saved.floorDetectionOverrides
            appState.floorSources = saved.floorSources
            appState.magneticCorrectionsEnabled = saved.magneticCorrectionsEnabled
            appState.surveyTargetSnapshots = saved.surveyScanTarget
            appState.allowTrackingOutsideBuilding = saved.allowTrackingOutsideBuilding
            appState.showArMapper = saved.showArMapper
            appState.testerTools = saved.testerTools
            appState.mirrorOverrides = saved.mirrorOverrides
            appState.mapNorthOffsets = saved.mapNorthOffsets
            appState.mode = DataMode.valueOf(saved.dataMode.name)
            try {
                if (appState.mode == DataMode.REAL_DEVICE) {
                    restoreSelectedProject()
                    if (appState.realMapReady) appState.selectDestination(
                        if (appState.allWalkablePolygons().any { it.size >= 3 }) com.turn.fieldtest.ui.model.TurnDestination.LIVE_LOCATE
                        else com.turn.fieldtest.ui.model.TurnDestination.FLOOR_EDITOR)
                } else appState.loadDemoMap()
            } catch (error: Exception) { appState.projectStatus = "Couldn't reopen the last floor: ${error.message}" }
            finally { appState.startupLoading = false }
            refreshWifiPermissionStatus()
            if (foreground && appState.mode == DataMode.REAL_DEVICE) startRealSources()
            snapshotFlow {
                saved.copy(
                    dataMode = TurnDataMode.valueOf(appState.mode.name),
                    activeVenueId = appState.activeProject?.venueId ?: saved.activeVenueId,
                    activeFloorId = appState.activeProject?.floorId ?: saved.activeFloorId,
                    wifiK = appState.knnK,
                    missingRssiDbm = appState.missingRssi,
                    normalizeDeviceOffset = appState.deviceOffsetNormalization,
                    defaultStrideMetres = appState.strideMetres.toDouble(),
                    particleCount = appState.particleCount,
                    darkTheme = appState.darkTheme,
                    floorTrackingEnabled = appState.floorTrackingEnabled,
                    useUncheckedFloorLinks = appState.useUncheckedFloorLinks,
                    stepFreeRouting = appState.stepFreeRouting,
                    floorDetectionOverrides = appState.floorDetectionOverrides,
                    floorSources = appState.floorSources,
                    magneticCorrectionsEnabled = appState.magneticCorrectionsEnabled,
                    surveyScanTarget = appState.surveyTargetSnapshots,
                    allowTrackingOutsideBuilding = appState.allowTrackingOutsideBuilding,
                    showArMapper = appState.showArMapper,
                    testerTools = appState.testerTools,
                    mirrorOverrides = appState.mirrorOverrides,
                    mapNorthOffsets = appState.mapNorthOffsets,
                )
            }.distinctUntilChanged().collect { settings ->
                try {
                    app.settings.update { previous -> previous.copy(
                        dataMode = settings.dataMode, activeVenueId = settings.activeVenueId, activeFloorId = settings.activeFloorId,
                        wifiK = settings.wifiK, missingRssiDbm = settings.missingRssiDbm,
                        normalizeDeviceOffset = settings.normalizeDeviceOffset, defaultStrideMetres = settings.defaultStrideMetres,
                        particleCount = settings.particleCount, darkTheme = settings.darkTheme,
                        floorTrackingEnabled = settings.floorTrackingEnabled, useUncheckedFloorLinks = settings.useUncheckedFloorLinks,
                        stepFreeRouting = settings.stepFreeRouting, floorDetectionOverrides = settings.floorDetectionOverrides,
                        floorSources = settings.floorSources, magneticCorrectionsEnabled = settings.magneticCorrectionsEnabled,
                        surveyScanTarget = settings.surveyScanTarget, allowTrackingOutsideBuilding = settings.allowTrackingOutsideBuilding,
                        showArMapper = settings.showArMapper, testerTools = settings.testerTools, mirrorOverrides = settings.mirrorOverrides,
                        mapNorthOffsets = settings.mapNorthOffsets,
                    ) }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (error: Exception) { appState.projectStatus = "Could not save preferences: ${error.message}" }
            }
        }
        viewModelScope.launch {
            wifiScanner.state.collectLatest { scannerState ->
                appState.realWifiMonitoring = scannerState.monitoring
                appState.realWifiRequestInFlight = scannerState.requestInFlight
                appState.realWifiRequestAccepted = scannerState.lastRequestAccepted
                appState.realWifiResultsUpdated = scannerState.lastResultsUpdated
                appState.realWifiFresh = scannerState.lastFreshness?.let { it == WifiFreshness.FRESH }
                appState.realWifiIssue = scannerState.lastIssue?.displayName()
                appState.realWifiIssueCode = scannerState.lastIssue
                appState.realWifiThrottlingEnabled = scannerState.scanThrottlingEnabled
                appState.realWifiLastBatchEpochMillis = scannerState.lastBatchAtEpochMillis
                appState.realWifiNextPermittedRequestEpochMillis = scannerState.nextPermittedRequestAtEpochMillis
                appState.wifiDroppedBatches = scannerState.droppedBatches
            }
        }
        viewModelScope.launch {
            wifiScanner.batches.collect { batch -> eventMutex.withLock {
                if (replaying) return@withLock
                rawRecorder?.let { recorder -> recordRaw { recorder.wifi(batch) } }
                try { handleWifiBatch(batch) }
                catch (error: Exception) { stopAfterLiveFailure(error) }
            } }
        }
        viewModelScope.launch {
            sensorSource.state.collectLatest { sourceState ->
                appState.realSensorRunning = sourceState.running
                appState.sensorRegistrationFailures = sourceState.registrationFailures
                appState.magneticSensorStatus = when {
                    sourceState.availability.none { it.type == TurnSensorType.MAGNETOMETER && it.available } ->
                        "No magnetometer on this phone · Wi-Fi and step tracking continue without magnetic evidence"
                    sourceState.magnetometerMode == null -> "Magnetometer present but not running"
                    else -> "Magnetometer ready (${sourceState.magnetometerMode})"
                }
                appState.realSensorReadings = sourceState.availability.map { availability ->
                    availability.toUi(
                        latestValue = latestSensorValues[availability.type],
                        selectedStep = sourceState.selectedStepSource,
                        selectedHeading = sourceState.selectedHeadingSource,
                    )
                }
            }
        }
        viewModelScope.launch {
            sensorSource.samples.collect { sample -> eventMutex.withLock {
                if (replaying) return@withLock
                rawRecorder?.let { recorder -> recordRaw { recorder.sensor(sample) } }
                try { handleSensorSample(sample) }
                catch (error: Exception) { stopAfterLiveFailure(error) }
            } }
        }
    }

    /** The stop that waits while a picker, share sheet or settings page TURN opened is in front. */
    private var ownScreenStop: Job? = null

    /**
     * TURN opened one of its own short trips (save/share picker, share sheet, settings page). Unlike going home, the walk,
     * recording and survey keep running so "Share this session…" mid-walk does not end it; if TURN is not back within
     * [OWN_SCREEN_GRACE_MILLIS] it stops exactly as [onBackground] does.
     */
    fun onLeftForOwnScreen() {
        ownScreenStop?.cancel()
        ownScreenStop = viewModelScope.launch {
            delay(OWN_SCREEN_GRACE_MILLIS)
            ownScreenStop = null
            onBackground()
        }
    }

    fun onForeground() {
        ownScreenStop?.cancel(); ownScreenStop = null
        foreground = true
        refreshWifiPermissionStatus()
        // Finished recordings survive a process restart, so they can still be saved afterwards.
        refreshRawRecordings()
        if (!appState.startupLoading && appState.mode == DataMode.REAL_DEVICE) startRealSources()
    }

    /** Fail a physical session visibly rather than crash or continue with unrecorded movement. */
    private suspend fun stopAfterLiveFailure(error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        val reason = "Tracking stopped after a processing/storage error: ${error.message ?: error::class.java.simpleName}"
        if (activePositioningSession != null) finishActiveLive(reason)
        else appState.realLiveStatus = reason
    }

    fun onBackground() {
        // From the grace timer itself the job is already cleared, so this never cancels the stop that is running.
        ownScreenStop?.cancel(); ownScreenStop = null
        foreground = false
        replayJob?.cancel()
        // Said on return, with Start again: sensors stop while TURN is not on screen.
        val navigationStopped = appState.liveRunning || activePositioningSession != null
        val recordingFile = if (rawRecorder != null)
            stopRawRecording("Recording stopped because TURN left the screen · it is kept for saving", interrupted = true) else null
        if (navigationStopped || recordingFile != null) appState.backgroundStop = BackgroundStop(
            listOfNotNull(if (navigationStopped) "Navigation stopped because TURN left the screen." else null,
                recordingFile?.let { "Recording stopped and saved: ${it.name}." }).joinToString(" "),
            navigation = navigationStopped, recording = recordingFile != null)
        appState.liveRunning = false
        appState.surveyRunning = false
        appState.surveyStarting = false
        appState.diagnosticWalkRunning = false
        if (activeMagneticWalk != null) {
            cancelMagneticWalk()
            appState.magneticWalkStatus = "Walk cancelled because TURN left the foreground · sensors stop in the background"
        }
        surveyScanJob?.cancel()
        liveScanJob?.cancel()
        if (activeSurvey != null) {
            viewModelScope.launch { eventMutex.withLock { finishActiveSurvey("Paused when TURN left the foreground") } }
        }
        if (activePositioningSession != null) {
            viewModelScope.launch { eventMutex.withLock { finishActiveLive("Paused when TURN left the foreground") } }
        }
        wifiScanner.stop()
        sensorSource.stop()
    }

    private fun projectChangeAllowed(): Boolean {
        if (appState.startupLoading || appState.projectBusy || appState.sessionLocked ||
            activeSurvey != null || activePositioningSession != null || appState.realEvaluationBusy) {
            appState.projectStatus = "Stop recording or navigation before switching floors or data source"
            appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.VENUES)
            return false
        }
        if (appState.hasUnsavedMapChanges) {
            appState.projectStatus = "Save your map changes or reload the saved map before switching"
            appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.VENUES)
            return false
        }
        return true
    }

    fun setMode(mode: DataMode) {
        if (appState.mode == mode || !projectChangeAllowed()) return
        if (appState.restoreBusy) return
        clearPendingRestore()
        appState.mode = mode
        appState.liveRunning = false
        appState.surveyRunning = false
        appState.diagnosticWalkRunning = false
        appState.realMapReady = false
        if (rawRecorder != null) stopRawRecording("Recording stopped when switching data mode")
        if (mode == DataMode.DEMO) {
            wifiScanner.stop()
            sensorSource.stop()
            appState.loadDemoMap()
        } else {
            appState.clearMapDraft(force = true)
            appState.removeFloorPlanImage(force = true)
            appState.projectBusy = true
            viewModelScope.launch {
                try { restoreSelectedProject() }
                catch (error: Exception) { appState.projectStatus = "Couldn't load this floor: ${error.message}" }
                finally { appState.projectBusy = false }
            }
            if (foreground) startRealSources()
        }
        refreshWifiPermissionStatus()
    }

    fun createProject(input: ProjectInput) {
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed()) return
        appState.projectBusy = true
        viewModelScope.launch {
            try {
                val context = projects.create(input, System.currentTimeMillis())
                loadProject(context)
                appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.FLOOR_EDITOR)
            } catch (error: Exception) { appState.projectStatus = "Couldn't add the building: ${error.message}" }
            finally { appState.projectBusy = false }
        }
    }

    /** Adds an empty floor to [venueId] and opens it in Map setup. */
    fun addFloor(venueId: String, floorName: String, levelNumber: Int) {
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed() || appState.hasUnsavedMapChanges) return
        appState.projectBusy = true
        viewModelScope.launch {
            try {
                val context = projects.addFloor(venueId, floorName, levelNumber, System.currentTimeMillis())
                loadProject(context)
                appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.FLOOR_EDITOR)
            } catch (error: Exception) { appState.projectStatus = "Could not add floor: ${error.message}" }
            finally { appState.projectBusy = false }
        }
    }

    fun renameBuilding(venueId: String, name: String) {
        if (appState.mode != DataMode.REAL_DEVICE || appState.projectBusy) return
        viewModelScope.launch {
            try {
                projects.renameBuilding(venueId, name, System.currentTimeMillis())
                appState.projectStatus = "Building renamed to ${name.trim()}"
            } catch (error: Exception) { appState.projectStatus = "Could not rename the building: ${error.message}" }
        }
    }

    fun editFloor(context: ProjectContext, name: String, level: Int) {
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed() || appState.floorLinksBusy) return
        appState.projectBusy = true
        viewModelScope.launch {
            try {
                projects.editFloor(context, name, level, System.currentTimeMillis())
                if (appState.activeProject == context) {
                    appState.floorName = name.trim()
                    appState.floorLevel = level
                    appState.markMapSaved()
                }
                appState.projects = projects.observeProjects().first()
                if (appState.activeProject?.venueId == context.venueId) {
                    appState.connectorSuggestions = emptyList()
                    appState.buildingPlaces = appState.buildingPlaces.map { place ->
                        if (place.floorId == context.floorId) place.copy(floorName = name.trim(), level = level) else place
                    }
                    appState.buildingFloorMaps = emptyMap()
                    refreshFloorLinks(withFloorMaps = false)
                }
                appState.projectStatus = "Saved ${name.trim()} at level $level"
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                appState.projectStatus = "Could not update floor details: ${error.message}"
            } finally {
                appState.projectBusy = false
            }
        }
    }

    fun deleteFloor(context: ProjectContext) = removeProject(context.venueId, context.floorId)

    fun deleteBuilding(venueId: String) = removeProject(venueId, null)

    private fun removeProject(venueId: String, floorId: String?) {
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed() || appState.floorLinksBusy) return
        appState.projectBusy = true
        viewModelScope.launch {
            var deleted = false
            try {
                if (floorId == null) projects.deleteBuilding(venueId)
                else projects.deleteFloor(ProjectContext(venueId, floorId))
                deleted = true
                val active = appState.activeProject
                if (active?.venueId == venueId) appState.buildingFloorMaps = emptyMap()
                if (active?.venueId == venueId && (floorId == null || active.floorId == floorId)) {
                    appState.activeProject = null
                    appState.realMapReady = false
                    appState.clearMapDraft(force = true)
                    appState.removeFloorPlanImage(force = true)
                    appState.markMapSaved()
                    appState.clearRoute()
                    appState.buildingPlaces = emptyList()
                    appState.destinationAreas.clear()
                    appState.floorConnectors = emptyList()
                    appState.connectorSuggestions = emptyList()
                    savedNavigationGraph = null
                    appState.selectedDestinationId = null
                    appState.manualStartPoint = null
                    appState.realLivePosition = null
                    appState.realLiveInitialized = false
                    app.settings.update { it.copy(activeVenueId = null, activeFloorId = null) }
                }
                appState.projects = projects.observeProjects().first()
                if (active != null && appState.activeProject == active && active.venueId == venueId) loadProject(active)
                appState.projectStatus = if (floorId == null) "Building deleted from this phone" else "Floor deleted from this phone"
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                appState.projectStatus = if (deleted) "Deleted. Reopen Buildings to refresh the list."
                    else "Could not delete: ${error.message}"
            } finally {
                appState.projectBusy = false
            }
        }
    }

    fun moveArFloor(source: ProjectContext, targetVenue: String, floorName: String, level: Int) {
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed() || appState.floorLinksBusy) return
        appState.projectBusy = true
        viewModelScope.launch {
            var moved = false
            try {
                val context = projects.moveArFloor(source, targetVenue, floorName, level, System.currentTimeMillis())
                moved = true
                appState.projects = projects.observeProjects().first()
                loadProject(context)
                appState.projectStatus = "Moved $floorName. Mark the staircase on both floors to link them."
                appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.FLOOR_LINKS)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                appState.projectStatus = if (moved) "Floor moved. Open it from Buildings to link the stairs."
                    else "Could not move floor: ${error.message}"
            } finally {
                appState.projectBusy = false
            }
        }
    }

    /** Loads the open building's floor links, and with [withFloorMaps] every floor's saved map for picking points. */
    fun refreshFloorLinks() = refreshFloorLinks(withFloorMaps = true)

    private fun refreshFloorLinks(withFloorMaps: Boolean) {
        val venueId = appState.activeProject?.venueId ?: return
        viewModelScope.launch {
            runCatching {
                // Another building may have been opened while this loaded; its results must not land in that building.
                val maps = if (withFloorMaps) app.database.floorPlanDao().observeFloors(venueId).first()
                    .mapNotNull { f -> runCatching { projects.load(ProjectContext(venueId, f.id)) }.getOrNull()?.let { f.id to it } }.toMap() else null
                val links = connectorRepository.connectors(venueId)
                if (appState.activeProject?.venueId == venueId) {
                    maps?.let { appState.buildingFloorMaps = it }
                    appState.floorConnectors = links
                }
            }.onFailure { if (appState.activeProject?.venueId == venueId) appState.floorLinksStatus = "Could not load floor links: ${it.message}" }
        }
    }

    /** Runs a Floor links change; [editor] saves report to the open editor, which stays open until [FloorLinksSave.Saved]. */
    private fun connectorAction(working: String, editor: Boolean = false, block: suspend () -> String) {
        if (appState.floorLinksBusy || appState.sessionLocked) {
            appState.floorLinksStatus = "Finish the running session first"
            if (editor) appState.floorLinksSave = FloorLinksSave.Failed("Finish the running session first")
            return
        }
        appState.floorLinksBusy = true; appState.floorLinksStatus = working
        if (editor) appState.floorLinksSave = FloorLinksSave.Saving
        viewModelScope.launch {
            try {
                appState.floorLinksStatus = block()
                if (editor) appState.floorLinksSave = FloorLinksSave.Saved
                appState.activeProject?.venueId?.let { appState.floorConnectors = connectorRepository.connectors(it) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = error.message ?: error.javaClass.simpleName
                appState.floorLinksStatus = "Not saved: $message"
                if (editor && appState.floorLinksSave == FloorLinksSave.Saving) appState.floorLinksSave = FloorLinksSave.Failed(message)
            }
            finally { appState.floorLinksBusy = false }
        }
    }

    fun saveConnector(save: ConnectorSave) = connectorAction("Saving link…", editor = true) {
        connectorRepository.save(save.draft, save.bidirectional, save.accessible, save.verifiedOnSite, save.replacingId)
        // Matched by position, not name: a suggestion renamed during review is still the same staircase.
        appState.connectorSuggestions = appState.connectorSuggestions.filterNot { it.sameEndsAs(save.draft) }
        "${save.draft.label} saved" + if (save.verifiedOnSite) "" else " · confirm on site, then mark it verified"
    }

    fun deleteConnector(id: String) = connectorAction("Removing link…") {
        connectorRepository.delete(id); "Link removed"
    }

    fun setConnectorVerified(id: String, verified: Boolean) = connectorAction("Updating link…") {
        connectorRepository.setVerified(id, verified); if (verified) "Marked as checked on site" else "Marked as not yet checked"
    }

    /** Saves the open building's floor elevations (all null clears them); the next session start uses them. */
    fun saveFloorElevations(elevations: Map<String, Double?>, sigmas: Map<String, Double?> = emptyMap()) {
        val venueId = appState.activeProject?.venueId ?: return
        connectorAction("Saving floor heights…") {
            projects.setFloorElevations(venueId, elevations, System.currentTimeMillis(), sigmas)
            refreshFloorLinks(withFloorMaps = true)
            if (elevations.values.all { it == null }) "Floor heights cleared · standard 3.5 m storeys"
            else "Floor heights saved · used from the next tracking session"
        }
    }

    /** Saves (or with null removes) [floorId]'s alignment onto another floor of the open building. */
    fun saveFloorAlignment(floorId: String, alignment: com.turn.fieldtest.core.FloorAlignment?) =
        connectorAction(if (alignment == null) "Removing alignment…" else "Saving alignment…", editor = alignment != null) {
            projects.setFloorAlignment(floorId, alignment, System.currentTimeMillis())
            refreshFloorLinks(withFloorMaps = true)
            if (alignment == null) "Alignment removed" else "Floors aligned · use it to place and check link ends"
        }

    private suspend fun cBlockTable(): com.turn.fieldtest.core.CBlockLinkTable = withContext(Dispatchers.IO) {
        com.turn.fieldtest.core.CBlockLinkTable.parse(app.assets.open(com.turn.fieldtest.core.CBlockLinks.ASSET).bufferedReader().use { it.readText() })
    }

    /**
     * Once per install: C block links an earlier version saved as unchecked become checked (estimated ones with the
     * wider area), so tracking uses them without a trip to Floor links. Later unticks by hand are left alone.
     */
    private suspend fun upgradeCBlockLinksOnce() {
        val prefs = app.getSharedPreferences("turn_one_time", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean(C_LINK_UPGRADE_KEY, false)) return
        runCatching {
            val table = cBlockTable()
            val venues = app.database.venueDao().observeAll().first().map { it.id }
            venues.sumOf { connectorRepository.upgradeCBlockLinks(it, table) }
        }.onSuccess { changed ->
            prefs.edit().putBoolean(C_LINK_UPGRADE_KEY, true).apply()
            if (changed > 0) android.util.Log.i("TURN", "Upgraded $changed C block links to checked")
        }.onFailure { android.util.Log.w("TURN", "Could not upgrade C block links", it) }
    }

    /** Links the open building's C block floors (both staircases and the lift) from the bundled landing table. */
    fun linkCBlock() {
        val venueId = appState.activeProject?.venueId ?: return
        connectorAction("Linking C block…") {
            val result = connectorRepository.linkCBlock(venueId, cBlockTable(), System.currentTimeMillis())
            refreshFloorLinks(withFloorMaps = true)
            result.message()
        }
    }

    fun suggestConnectors() {
        val venueId = appState.activeProject?.venueId ?: return
        appState.floorLinksStatus = "Looking for numbered stair landings on each floor…"
        viewModelScope.launch {
            runCatching { connectorRepository.suggestions(venueId) }
                .also { if (appState.activeProject?.venueId != venueId) return@launch }
                .onSuccess {
                    appState.connectorSuggestions = it
                    appState.floorLinksStatus = if (it.isEmpty()) "No stair landings to pair on adjacent floors · draw links by hand"
                        else "${it.size} suggested stair links · landing numbers are automatic, so check each on site"
                }
                .onFailure { appState.floorLinksStatus = "Could not suggest links: ${it.message}" }
        }
    }

    private fun importBlocked() = appState.mode != DataMode.REAL_DEVICE || appState.projectBusy || appState.sessionLocked || appState.liveRunning ||
        appState.surveyRunning || appState.liveStarting || appState.surveyStarting || appState.liveCloseFailed || appState.surveyCloseFailed ||
        appState.diagnosticWalkRunning || appState.startupLoading || appState.realEvaluationBusy || appState.hasUnsavedMapChanges

    /** Parses and installs a bundled mapper floor; never replaces anything. */
    private suspend fun installBundledFloor(floor: String, intoVenueId: String?): ProjectContext = withContext(Dispatchers.IO) {
        val text = app.assets.open("mapper/$floor.json").bufferedReader().use { it.readText() }
        MapperImporter(app.database, app).install(MapperPackage.parse(text), text, replaceExisting = false, intoVenueId = intoVenueId)
    }

    /**
     * "Import all 7 C block floors": adds every C floor the building with the most C floors lacks (or a new building), one
     * by one with progress, never replacing anything, then links the block (stairs, lift and floor heights).
     */
    fun importAllCBlockFloors() {
        if (importBlocked() || appState.cBlockImportProgress != null) return
        val plan = com.turn.fieldtest.core.CBlockLinks.importPlan(appState.projects.map {
            com.turn.fieldtest.core.ImportFloor(it.venueId, it.venueName, it.floorName, it.floorLevel)
        })
        if (plan.missing.isEmpty()) { appState.projectStatus = "Every C block floor is already added"; return }
        appState.projectBusy = true
        viewModelScope.launch {
            var venueId = plan.venueId
            var opened: ProjectContext? = null
            var done = 0
            try {
                plan.missing.forEachIndexed { i, floor ->
                    appState.cBlockImportProgress = "Importing $floor · ${i + 1} of ${plan.missing.size}"
                    val context = installBundledFloor(floor, venueId)
                    venueId = context.venueId; done++
                    if (opened == null || floor == "C-GF") opened = context
                }
                appState.cBlockImportProgress = "Linking stairs and lift…"
                val linked = runCatching {
                    connectorRepository.linkCBlock(requireNotNull(venueId), cBlockTable(), System.currentTimeMillis()).message()
                }.getOrElse { "C block links not added: ${it.message}" }
                appState.projects = projects.observeProjects().first()
                opened?.let { loadProject(it) }
                appState.projectStatus = "Added ${plan.missing.size} C block floor${if (plan.missing.size == 1) "" else "s"} · $linked"
                appState.floorLinksStatus = linked
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                appState.projectStatus = "Added $done of ${plan.missing.size} C block floors, then stopped: ${e.message}. Nothing was replaced; tap Import all again to continue."
                runCatching { appState.projects = projects.observeProjects().first() }
            } finally { appState.projectBusy = false; appState.cBlockImportProgress = null }
        }
    }

    fun downloadCBlockFloors(email: String, password: String) {
        if (importBlocked() || appState.floorLinksBusy || appState.cBlockImportProgress != null) return
        appState.projectBusy = true
        appState.cBlockImportProgress = "Signing in and checking C Block maps…"
        viewModelScope.launch {
            try {
                val plan = com.turn.fieldtest.core.CBlockLinks.importPlan(projects.observeProjects().first().map {
                    com.turn.fieldtest.core.ImportFloor(it.venueId, it.venueName, it.floorName, it.floorLevel)
                })
                if (plan.missing.isEmpty()) {
                    com.turn.fieldtest.data.repository.SupabaseMaps().downloadCBlock(email, password, listOf("C-F3", "C-F4"))
                    appState.projectStatus = "Supabase access verified for C-F3 and C-F4."
                    return@launch
                }
                val floors = com.turn.fieldtest.data.repository.SupabaseMaps().downloadCBlock(email, password, plan.missing)
                appState.cBlockImportProgress = "Saving verified maps for offline use…"
                val added = withContext(Dispatchers.IO) {
                    com.turn.fieldtest.data.repository.CBlockDownloadInstaller(app.database, app).install(floors, plan.venueId)
                }
                val building = added.firstOrNull()?.venueId
                val linkStatus = if (building == null) null else try {
                    linkDownloadedCBlock(building)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Check floor links in Buildings before navigating between floors."
                }
                appState.projects = projects.observeProjects().first()
                if (appState.activeProject == null) added.firstOrNull()?.let { loadProject(it) }
                if (building != null && appState.activeProject?.venueId == building) refreshFloorLinks()
                appState.projectStatus = if (added.isEmpty()) "No missing floors were added."
                    else "${added.size} C Block floors saved for offline use. ${linkStatus.orEmpty()}".trim()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                appState.projects = projects.observeProjects().first()
                appState.projectStatus = "C Block download stopped: ${e.message ?: "Check your connection and try again"}. Existing floors were kept."
            } finally {
                appState.cBlockImportProgress = null
                appState.projectBusy = false
            }
        }
    }

    private suspend fun linkDownloadedCBlock(venueId: String): String = withContext(Dispatchers.IO) {
        // The legacy survey table is in the bundled maps' frames. Use it only for those exports.
        val table = cBlockTable()
        val installed = app.database.floorPlanDao().observeFloors(venueId).first()
        val compatible = installed.mapNotNull { floor ->
            val source = floor.mapperSourceJson ?: return@mapNotNull null
            val name = com.turn.fieldtest.core.CBlockLinks.tableName(
                com.turn.fieldtest.core.CBlockFloor(floor.id, floor.name, floor.levelNumber,
                    com.turn.fieldtest.core.CBlockLinks.mapperVenueId(source)), table,
            ) ?: return@mapNotNull null
            val original = app.assets.open("mapper/$name.json").bufferedReader().use { it.readText() }
            name.takeIf { kotlinx.serialization.json.Json.parseToJsonElement(source) ==
                kotlinx.serialization.json.Json.parseToJsonElement(original) }
        }.toSet()
        val matched = table.copy(levels = table.levels.filterKeys { it in compatible },
            landings = table.landings.filterKeys { it in compatible })
        val result = connectorRepository.linkCBlock(venueId, matched, System.currentTimeMillis())
        if (compatible.size == table.levels.size) result.message()
        else "Review stairs and lifts for the downloaded map versions before navigating between floors."
    }

    fun importMapperPackage(asset: String? = null, uri: Uri? = null, replace: Boolean = false, intoVenueId: String? = null) {
        if (importBlocked()) return
        appState.projectBusy=true
        viewModelScope.launch {
            var committed=false
            var cBlockSource=""
            try {
                val context=withContext(Dispatchers.IO) {
                    val stream=if(asset!=null) app.assets.open(asset) else app.contentResolver.openInputStream(requireNotNull(uri))!!
                    val bytes=stream.use { input ->
                        val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                        while(true) {val count=input.read(buffer);if(count<0)break;require(output.size()+count<=10_000_000) {"Map package is too large"};output.write(buffer,0,count)}
                        output.toByteArray()
                    }
                    val text=bytes.toString(Charsets.UTF_8)
                    val parsed=MapperPackage.parse(text)
                    cBlockSource=parsed.source
                    MapperImporter(app.database,app).install(parsed,text,replace,intoVenueId).also {committed=true}
                }
                // The last C block floor added to a building links the whole block (stairs at both ends, the lift).
                val cBlockLinked = if (intoVenueId != null && cBlockSource.startsWith("fast-isb-C-")) runCatching {
                    val table = cBlockTable()
                    val building = app.database.floorPlanDao().observeFloors(intoVenueId).first().map {
                        com.turn.fieldtest.core.CBlockFloor(it.id, it.name, it.levelNumber, com.turn.fieldtest.core.CBlockLinks.mapperVenueId(it.mapperSourceJson))
                    }
                    if (com.turn.fieldtest.core.CBlockLinks.complete(building, table))
                        connectorRepository.linkCBlock(intoVenueId, table, System.currentTimeMillis()).message() else null
                }.getOrElse { "C block links not added: ${it.message}" } else null
                loadProject(context)
                appState.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.LIVE_LOCATE)
                appState.projectStatus=if(intoVenueId!=null) "Floor added to the building · collect Wi-Fi fingerprints on it" else "Mapper floor imported · supplied metric scale · collect new Wi-Fi fingerprints"
                cBlockLinked?.let { appState.projectStatus = "Floor added · $it"; appState.floorLinksStatus = it }
            } catch(e: Exception) {
                if(e is kotlinx.coroutines.CancellationException) throw e
                appState.projectStatus=if(committed) "Mapper floor saved, but opening failed: ${e.message}. Reopen it from Buildings."
                    else "Mapper import rejected: ${e.message}. Existing data was not replaced."
            } finally {appState.projectBusy=false}
        }
    }

    fun openProject(context: ProjectContext, discardDraft: Boolean = false) {
        if (appState.mode != DataMode.REAL_DEVICE) return
        if (discardDraft) {
            if (appState.projectBusy || appState.sessionLocked || appState.startupLoading || appState.realEvaluationBusy) return
        } else if (!projectChangeAllowed()) return
        appState.projectBusy = true
        viewModelScope.launch {
            try { loadProject(context) }
            catch (error: Exception) { appState.projectStatus = "Couldn't open this floor: ${error.message}" }
            finally { appState.projectBusy = false }
        }
    }

    private suspend fun restoreSelectedProject() {
        val saved = app.settings.settings.first()
        val available = projects.observeProjects().first()
        appState.projects = available
        val context = appState.activeProject ?: resolveSavedProject(available, saved.activeVenueId, saved.activeFloorId)
        if (context != null) loadProject(context)
        else {
            appState.clearMapDraft(force = true)
            appState.removeFloorPlanImage(force = true)
            appState.realMapReady = false
            appState.projectStatus = if (saved.activeFloorId != null) "Saved project is unavailable. Choose a project below." else "Open or create a project to begin"
        }
    }

    private suspend fun loadProject(context: ProjectContext) {
        val savedMap = projects.load(context)
        val switchingFloor = appState.activeProject != context
        if (switchingFloor) {
            appState.mapSetupSection = "Scale"
            // Edit outline / Add spot belong to the floor they were switched on for.
            appState.outlineEditing = null; appState.spotAdding = false
        }
        val venue = savedMap.venue
        val floor = savedMap.floor
        app.settings.update { it.copy(activeVenueId = context.venueId, activeFloorId = context.floorId) }
        applyFloorDisplay(savedMap, context)
        appState.selectedNodeId = null; appState.selectedDestinationId = null
        appState.manualStartPoint = null; appState.pickingStart = false
        appState.clearRoute(); appState.liveEstimateEpochMillis = null
        appState.surveyAcceptedSnapshots = 0
        appState.surveyCachedIgnored = 0
        appState.surveyRawObservationCount = 0
        appState.surveyDistinctBssidCount = 0
        appState.surveyAdvancedFrom = null
        appState.realSurveyAggregates = emptyList()
        appState.surveySessionLabel = "No active survey"
        appState.surveySaveStatus = "Your saved Wi-Fi recordings are kept for navigation and export"
        appState.surveyRuntimeStatus = "Pick a Wi-Fi spot, stand on it and tap Begin collection"
        appState.realLivePosition = null
        appState.realRawPdrPosition = null
        appState.realWifiPosition = null
        appState.realFusedTrail = emptyList()
        appState.realRawPdrTrail = emptyList()
        appState.realWifiFixes = emptyList()
        appState.realParticleCloud = emptyList()
        appState.realLiveInitialized = false
        appState.headingChoiceConfirmed = false
        appState.pickingHeading = false
        appState.realHeadingAligned = false
        appState.realHeadingStatus = "Choose your walking direction on the map before starting"
        appState.realLiveFloorId = null
        appState.realWifiFloorId = null
        appState.realLiveConfidence = 0.0
        appState.realLiveFloorConfidence = 0.0
        appState.realLiveUncertaintyMetres = null
        appState.realLiveStepCount = 0L
        appState.realLiveDistanceMetres = 0.0
        appState.realNearestFingerprintIds = emptyList()
        appState.realTestSamples.clear()
        appState.realLiveStatus = "Ready to start a physical session on ${floor.name}"
        refreshSurveyProgress(context)
        runCatching { refreshMagneticCoverage(context) }
        // Links are drawn on every floor map; suggestions and picker maps belong to one building only.
        appState.connectorSuggestions = emptyList(); appState.floorLinksStatus = FLOOR_LINKS_IDLE_STATUS
        // The last session's floor-tracking start status describes that session's floor, not this one.
        if (switchingFloor) appState.floorTrackingStatus = null
        if (appState.buildingFloorMaps.values.firstOrNull()?.venue?.id != context.venueId) appState.buildingFloorMaps = emptyMap()
        appState.floorConnectors = runCatching { connectorRepository.connectors(context.venueId) }.getOrDefault(emptyList())
        // Every floor's places for the destination search across floors; a failure only hides other floors.
        appState.buildingPlaces = runCatching { loadBuildingPlaces(context.venueId) }.getOrDefault(emptyList())
        appState.projectStatus = "Opened ${venue.name} · ${floor.name}"
        if (!appState.mapEditorSupported) appState.editorStatus = "Map preserved. Editing multiple walkable regions or a custom origin is not supported yet."
    }

    /**
     * Shows [savedMap] as the open floor: geometry, reference points, anchors, calibration, floor metadata, navigation
     * data and the saved-map baseline. No database access and no live or survey reset, so a live multi-floor session
     * can follow the confirmed floor with it (plan Step 8); [loadProject] adds the resets and refreshes.
     */
    private fun applyFloorDisplay(savedMap: SavedFloorMap, context: ProjectContext) {
        val venue = savedMap.venue
        val floor = savedMap.floor
        val asset = savedMap.asset
        val points = savedMap.points
        val regions = savedMap.regions
        appState.editedRegionId=regions.firstOrNull { it.enabled }?.id
        appState.editedRegionOriginal=regions.firstOrNull {it.enabled}
        appState.editedRegionName=regions.firstOrNull { it.enabled }?.name ?: "Walkable area"
        appState.otherWalkableRegions.clear(); appState.otherWalkableRegions.addAll(regions.filter { it.enabled }.drop(1))
        val walls = savedMap.walls
        val anchors = savedMap.anchors
        val restoredPolygon = regions.firstOrNull { it.enabled }?.let { region ->
            Json.parseToJsonElement(region.polygonJson).jsonArray.map { vertex ->
                Offset(vertex.jsonObject.getValue("x").jsonPrimitive.double.toFloat(),
                    vertex.jsonObject.getValue("y").jsonPrimitive.double.toFloat())
            }
        }
        appState.draftWalkablePolygon.clear()
        appState.draftWalls.clear()
        appState.referencePoints.clear(); appState.suggestedSurveyPoints.clear()
        // Magnetic walk picks name this floor's points; another floor's ids would break the picker.
        appState.magneticWalkFromId = null; appState.magneticWalkToId = null
        appState.magneticWalkStatus = "Choose two survey points along one corridor, stand at the first, then start"
        appState.selectedSurveyReferencePointId = ""
        appState.qrAnchors.clear()
        appState.calibrationPoints.clear()
        appState.pendingWallStart = null
        appState.venueName = venue.name
        appState.floorName = floor.name
        appState.floorMirrorDefault = com.turn.fieldtest.core.MirroredFrame.defaultFor(floor.name, com.turn.fieldtest.core.CBlockLinks.mapperVenueId(floor.mapperSourceJson))
        appState.floorLevel = floor.levelNumber
        appState.floorWidthMetres = floor.widthMetres.toFloat()
        appState.floorHeightMetres = floor.heightMetres.toFloat()
        appState.floorPlanContentUri = asset?.contentUri
        appState.floorPlanMimeType = asset?.mimeType
        appState.floorPlanPixelWidth = asset?.pixelWidth
        appState.floorPlanPixelHeight = asset?.pixelHeight
        appState.floorPlanMetresPerPixel = asset?.metresPerPixel
        if (asset != null && asset.pixelWidth != null && asset.pixelHeight != null) {
            fun restoredCalibrationPoint(imageX: Double?, imageY: Double?): Offset? {
                if (imageX == null || imageY == null) return null
                return Offset(
                    (imageX / asset.pixelWidth * floor.widthMetres).toFloat(),
                    ((1.0 - imageY / asset.pixelHeight) * floor.heightMetres).toFloat(),
                )
            }
            listOfNotNull(
                restoredCalibrationPoint(asset.calibrationImageX1, asset.calibrationImageY1),
                restoredCalibrationPoint(asset.calibrationImageX2, asset.calibrationImageY2),
            ).let(appState.calibrationPoints::addAll)
        }
        if (points.isNotEmpty()) {
            appState.referencePoints.addAll(points.map {
                MapPointUi(it.id, appState.floorName, Offset(it.xMetres.toFloat(), it.yMetres.toFloat()), it.name)
            })
            if (points.none { it.id == appState.selectedSurveyReferencePointId }) {
                appState.selectedSurveyReferencePointId = points.first().id
            }
        }
        restoredPolygon?.let(appState.draftWalkablePolygon::addAll)
        appState.draftWalls.addAll(walls.filter { it.enabled }.map {
                Offset(it.startXMetres.toFloat(), it.startYMetres.toFloat()) to
                    Offset(it.endXMetres.toFloat(), it.endYMetres.toFloat())
            })
        appState.qrAnchors.addAll(anchors.filter { it.enabled }.map {
            MapPointUi(it.anchorId, appState.floorName, Offset(it.xMetres.toFloat(), it.yMetres.toFloat()), it.anchorId)
        })
        appState.realMapReady = true
        appState.editorStatus = if (restoredPolygon == null) {
            "Blank physical map ready · import a floor-plan image to begin"
        } else {
            "Saved physical map loaded"
        }

        appState.activeProject = context
        appState.navigationNodes.clear(); appState.navigationNodes.addAll(savedMap.nodes)
        appState.navigationEdges.clear(); appState.navigationEdges.addAll(savedMap.edges)
        appState.destinations.clear(); appState.destinations.addAll(savedMap.destinations)
        appState.destinationAreas.clear(); appState.destinationAreas.addAll(savedMap.destinationAreas())
        savedNavigationGraph = runCatching { NavigationGraph(savedMap.metricMap().floors.getValue(context.floorId), savedMap.nodes.map { it.core() }, savedMap.edges.map { it.core() }) }.getOrNull()
        appState.mapHasMeasurements = savedMap.hasMeasurements
        appState.mapEditorSupported = floor.originXMetres == 0.0 && floor.originYMetres == 0.0
        appState.markMapSaved()
    }

    fun missingWifiPermissions(): Array<String> = app.permissionChecker
        .missingPermissions(TurnCapability.WIFI_SCAN)
        .toTypedArray()

    fun missingMotionPermissions(): Array<String> = app.permissionChecker
        .missingPermissions(TurnCapability.PDR_MOTION).toTypedArray()

    fun refreshMotionSources() {
        if (appState.mode == DataMode.REAL_DEVICE && foreground) {
            sensorSource.stop()
            sensorSource.start()
        }
    }

    /** The card that asked for the permission being requested now (set by the activity before asking). */
    var permissionSource: PermissionSource = PermissionSource.NAVIGATION

    fun onMotionPermissionDenied(blocked: Boolean = false) {
        appState.realDiagnosticStatus = "Physical activity permission denied; step tracking unavailable"
        appState.realLiveStatus = "Allow Physical activity for TURN so it can count your steps"
        appState.permissionNotice = PermissionNotice(permissionSource, PermissionText.motionDenied(blocked), openSettings = blocked)
        refreshPermissionRows()
    }

    /** Settings → Permissions with what Android reports now. */
    fun refreshPermissionRows() {
        val context = getApplication<Application>()
        appState.permissionRows = PermissionText.rows({ androidx.core.content.ContextCompat.checkSelfPermission(context, it) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED }, Build.VERSION.SDK_INT, locationServicesOn())
    }

    private fun locationServicesOn(): Boolean = runCatching {
        val manager = getApplication<Application>().getSystemService(android.location.LocationManager::class.java)
        androidx.core.location.LocationManagerCompat.isLocationEnabled(manager)
    }.getOrDefault(true)

    fun exportRealData(uri: Uri, dataset: ResearchDataset) {
        if (appState.realExportBusy) return
        if (appState.mode != DataMode.REAL_DEVICE || activeSurvey != null || activePositioningSession != null) {
            appState.lastDataAction = "Export blocked: stop physical collection and positioning first"
            return
        }
        appState.realExportBusy = true
        appState.lastDataAction = "Preparing ${dataset.label} from stored physical records…"
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val value = app.backupRepository.createExport(System.currentTimeMillis())
                    ResearchDataExport.requirePhysicalData(value)
                    if (dataset == ResearchDataset.BACKUP) {
                        app.safTransferService.export(uri, value, KotlinxJsonTransferCodec(TurnDatabaseExport.serializer()))
                    } else {
                        app.safTransferService.export(uri, ResearchDataExport.csv(value, dataset), CsvTableCodec)
                    }
                }
                appState.lastDataAction = when (result) {
                    is TransferResult.Success -> "Exported ${dataset.label}; stored data unchanged"
                    is TransferResult.Failure -> "Export failed: ${result.message}"
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                appState.lastDataAction = "Export failed: ${error.message ?: error.javaClass.simpleName}"
            } catch (error: OutOfMemoryError) {
                // A large database can exceed the phone's memory while a table is built: say so rather than crash.
                appState.lastDataAction = "Export failed: not enough memory for this table on this phone · use the full JSON backup instead"
            } finally {
                appState.realExportBusy = false
            }
        }
    }

    /** The decoded backup waiting for the person to confirm. Kept out of Compose state: it can be very large. */
    private var pendingRestoreData: TurnDatabaseExport? = null

    private fun restoreBlockedReason(): String? = appState.restoreBlockedReason
        ?: if (activeSurvey != null || activePositioningSession != null || activeMagneticWalk != null) RestoreMessages.PHONE_BUSY else null

    private fun clearPendingRestore() {
        pendingRestoreData = null
        appState.pendingRestore = null
    }

    /** Ignored while a restore is reading or merging: by then it can no longer be cancelled. */
    fun cancelRestore() {
        if (appState.restoreBusy) return
        clearPendingRestore()
        appState.lastDataAction = "Restore cancelled. ${RestoreMessages.NOTHING_CHANGED}"
    }

    private class PreviewOutcome(val data: TurnDatabaseExport?, val summary: RestoreSummary?, val message: String)

    /** Reads the chosen backup and checks it. Changes nothing; [confirmRestore] does the merge. */
    fun previewRestore(uri: Uri) {
        if (appState.restoreBusy || appState.realExportBusy) return
        restoreBlockedReason()?.let { appState.lastDataAction = "Restore blocked: $it"; return }
        appState.restoreBusy = true; appState.projectBusy = true
        clearPendingRestore()
        appState.lastDataAction = "Reading the backup…"
        viewModelScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val codec = KotlinxJsonTransferCodec(TurnDatabaseExport.serializer())
                    when (val read = app.safTransferService.import(uri, codec)) {
                        is TransferResult.Failure -> {
                            // Look at the file's first keys to tell a newer backup from some other JSON file.
                            val error = read.cause ?: Exception(read.message)
                            // Only a decode failure is worth a second look; a too-large or unreadable file is not read again.
                            val header = if (!RestoreMessages.isDecodeFailure(error)) null else (app.safTransferService.import(uri,
                                KotlinxJsonTransferCodec(BackupHeader.serializer(), kotlinx.serialization.json.Json { ignoreUnknownKeys = true })) as? TransferResult.Success)?.value
                            PreviewOutcome(null, null, RestoreMessages.forReadFailure(error, header))
                        }
                        is TransferResult.Success -> {
                            val value = read.value
                            val errors = value.validationErrors()
                            when {
                                value.schemaVersion > TurnDatabaseExport.CURRENT_EXPORT_SCHEMA -> PreviewOutcome(null, null, RestoreMessages.NEWER_VERSION)
                                errors.isNotEmpty() -> {
                                    errors.take(5).forEach { android.util.Log.w("TURN", "Restore check: $it") }
                                    PreviewOutcome(null, null, RestoreMessages.DAMAGED)
                                }
                                else -> try {
                                    PreviewOutcome(value, app.backupRepository.previewRestore(value), "")
                                } catch (clash: RestoreClashException) {
                                    PreviewOutcome(null, null, RestoreMessages.forClash(clash))
                                }
                            }
                        }
                    }
                }
                // Back on Main: the dialog and the kept backup are set together, here and nowhere else.
                if (outcome.data != null && outcome.summary != null) {
                    pendingRestoreData = outcome.data
                    appState.pendingRestore = PendingRestore(uri.lastPathSegment ?: "backup", outcome.summary)
                    appState.lastDataAction = "Backup checked. Confirm to restore it."
                } else {
                    appState.lastDataAction = RestoreMessages.withNothingChanged(outcome.message)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("TURN", "Restore preview failed", error)
                appState.lastDataAction = RestoreMessages.withNothingChanged(RestoreMessages.UNREADABLE)
            } finally {
                appState.projectBusy = false; appState.restoreBusy = false
            }
        }
    }

    /** Merges the checked backup into the database in one transaction; either all of it lands or none of it. */
    fun confirmRestore() {
        val value = pendingRestoreData
        val pending = appState.pendingRestore
        if (value == null || pending == null || appState.restoreBusy) return
        val blocked = restoreBlockedReason()
        if (blocked != null) {
            clearPendingRestore()
            appState.lastDataAction = RestoreMessages.withNothingChanged("Restore blocked: $blocked")
            return
        }
        // projectBusy keeps navigation, recording, floor changes and mode switches out until the reload below is done.
        appState.restoreBusy = true; appState.projectBusy = true
        appState.lastDataAction = "Restoring…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { app.backupRepository.mergeValidated(value) }
                runCatching { restoreSelectedProject() }
                appState.lastDataAction = pending.summary.describeDone()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (clash: RestoreClashException) {
                appState.lastDataAction = RestoreMessages.withNothingChanged(RestoreMessages.forClash(clash))
            } catch (error: android.database.sqlite.SQLiteConstraintException) {
                android.util.Log.w("TURN", "Restore rejected by the database", error)
                appState.lastDataAction = RestoreMessages.withNothingChanged("This backup doesn't fit with what's already on this phone")
            } catch (error: Exception) {
                android.util.Log.w("TURN", "Restore failed", error)
                appState.lastDataAction = RestoreMessages.withNothingChanged("Restore failed")
            } finally {
                clearPendingRestore()
                appState.projectBusy = false; appState.restoreBusy = false
            }
        }
    }

    fun refreshWifiPermissionStatus() {
        refreshPermissionRows()
        // Back from Android settings with everything fixed: the card's notice has done its job.
        if (missingWifiPermissions().isEmpty() && locationServicesOn() && appState.permissionNotice?.text?.startsWith("Allow Physical") != true)
            appState.permissionNotice = null
        appState.wifiPermissionStatus = when {
            appState.mode == DataMode.DEMO -> "Not needed in DEMO mode"
            missingWifiPermissions().isEmpty() -> "Granted for Wi-Fi-derived location"
            else -> "Required before physical Wi-Fi scanning"
        }
    }

    fun onWifiPermissionDenied(blocked: Boolean = false) {
        val missing = missingWifiPermissions()
        appState.wifiPermissionStatus = "Denied or incomplete (${missing.size} permission${if (missing.size == 1) "" else "s"})"
        appState.realWifiIssue = WifiScanIssue.PERMISSION_DENIED.displayName(); appState.realWifiIssueCode = WifiScanIssue.PERMISSION_DENIED
        appState.surveyRuntimeStatus = "Collection not started: Wi-Fi permissions were not granted"
        appState.permissionNotice = PermissionNotice(permissionSource, PermissionText.wifiDenied(missing.toSet(), blocked), openSettings = blocked)
        refreshPermissionRows()
    }

    fun requestDiagnosticScan() {
        if (!realWifiReady("Diagnostic scan")) return
        viewModelScope.launch { requestRealScan("Diagnostic scan") }
    }

    private var rawRecorder: com.turn.fieldtest.platform.sensors.RawSensorRecorder? = null
    private val rawRecordingDir get() = java.io.File(app.filesDir, "raw-recordings")
    /** The file being written now; null when no recording runs. */
    private var activeRawFile: java.io.File? = null

    private fun refreshRawRecordings() {
        appState.rawRecordings = runCatching { com.turn.fieldtest.platform.sensors.RawRecordingFiles.list(rawRecordingDir, activeRawFile) }
            .getOrDefault(emptyList())
        appState.rawRecordingSaveable = appState.rawRecordings.any { it.status != com.turn.fieldtest.platform.sensors.RawRecordingStatus.RECORDING }
    }

    /**
     * Starts or stops writing every raw sensor sample and Wi-Fi scan to app storage. Each recording gets its own
     * timestamped file, so starting a new one never overwrites one that has not been saved yet.
     */
    fun toggleRawRecording() {
        rawRecorder?.let { r -> stopRawRecording("Saved {rows} rows as ${activeRawFile?.name} · use Save recording to copy the file"); return }
        if (replaying) { appState.rawRecordingStatus = "A recording is being replayed; stop the replay before recording"; return }
        if (appState.mode != DataMode.REAL_DEVICE || appState.rawRecordingSaving || rawClosing) return
        // Physical activity only adds step events; barometer, motion, magnetic and Wi-Fi rows are recorded without it.
        val now = System.currentTimeMillis()
        val file = runCatching { com.turn.fieldtest.platform.sensors.RawRecordingFiles.newFile(rawRecordingDir, now) }.getOrElse {
            appState.rawRecordingStatus = "Could not start recording: ${it.message}"; return
        }
        rawRecorder = runCatching {
            com.turn.fieldtest.platform.sensors.RawRecordingFiles.markOpen(file)
            com.turn.fieldtest.platform.sensors.RawSensorRecorder(file.bufferedWriter())
        }.getOrElse {
            appState.rawRecordingStatus = "Could not start recording: ${it.message}"
            return
        }
        activeRawFile = file
        appState.rawRecording = true
        appState.rawRecordingSaveable = false
        appState.rawRecordingRows = 0
        appState.rawMarkerFeedback = null
        appState.backgroundStop = appState.backgroundStop?.takeIf { it.navigation && !it.recording }
        appState.rawRecordingStatus = "Recording to ${file.name} · navigation can run at the same time"
        recordRaw { rawRecorder?.marker("Build: ${com.turn.fieldtest.BuildInfo.label}", now) }
        recordRaw { rawRecorder?.marker("Floor sources: ${appState.floorSources.describe()}", now) }
        startBatteryNotes()
        if (missingMotionPermissions().isNotEmpty()) {
            recordRaw { rawRecorder?.marker("No Physical activity permission: no step events", now) }
            // Say so where the tester looks, not only in the CSV.
            appState.rawRecordingStatus += " · $NO_STEP_EVENTS_TEXT"
            appState.permissionNotice = PermissionNotice(PermissionSource.DIAGNOSTICS,
                "$NO_STEP_EVENTS_TEXT in this recording. Allow Physical activity to record steps.", openSettings = true)
        }
        refreshRawRecordings()
        if (foreground) startRealSources()
    }

    /** Writes a ground-truth marker (TraceMarkers grammar) into the running recording; ignored when none runs. */
    fun addRawMarker(text: String) {
        val recorder = rawRecorder ?: return
        recordRaw { recorder.marker(text, System.currentTimeMillis()) }
        if (rawRecorder === recorder) {
            appState.rawRecordingRows = recorder.rows
            // Floor ids are internal; the confirmation names the floor as the user knows it.
            val meaning = com.turn.fieldtest.platform.sensors.TraceMarkers.describe(text) { id ->
                appState.projects.firstOrNull { it.floorId == id }?.floorName
            }
            appState.rawMarkerFeedback = "Marked: $meaning"
            appState.rawRecordingStatus = "Recording · marker added: $meaning"
        }
    }

    private inline fun recordRaw(block: () -> Unit) {
        try {
            block()
            val rows = rawRecorder?.rows ?: return
            if (rows - appState.rawRecordingRows >= 50) appState.rawRecordingRows = rows
        } catch (error: java.io.IOException) {
            stopRawRecording("Recording stopped: ${error.message ?: "storage error"}")
        }
    }

    private var rawBatteryJob: kotlinx.coroutines.Job? = null

    /** While a recording runs: one BATTERY row now and then one every minute (level, temperature, charging). */
    private fun startBatteryNotes() {
        rawBatteryJob?.cancel()
        rawBatteryJob = viewModelScope.launch {
            while (isActive && rawRecorder != null) {
                val intent = runCatching {
                    app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                }.getOrNull()
                if (intent != null) {
                    val text = com.turn.fieldtest.platform.sensors.BatteryMarker.text(
                        intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1), intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1),
                        intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE), intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0))
                    rawRecorder?.let { r -> recordRaw { r.marker(text, System.currentTimeMillis()) } }
                }
                delay(com.turn.fieldtest.platform.sensors.BatteryMarker.INTERVAL_MILLIS)
            }
        }
    }

    /** True while a stopped recording is still being flushed and closed off the main thread. */
    @Volatile private var rawClosing = false
    private var rawCloseJob: kotlinx.coroutines.Job? = null

    /**
     * Finishes the running recording; [interrupted] marks one cut short because TURN left the screen. Returns its file.
     * The file is flushed and closed on the IO dispatcher (never blocking the main thread); "{rows}" in [status] becomes
     * the number of rows actually written. A write failure while closing marks the recording as interrupted.
     */
    private fun stopRawRecording(status: String, interrupted: Boolean = false): java.io.File? {
        val recorder = rawRecorder ?: return null
        val file = activeRawFile
        rawRecorder = null
        activeRawFile = null
        appState.rawRecording = false
        appState.rawMarkerFeedback = null
        appState.rawRecordingStatus = "Saving the recording…"
        rawClosing = true
        rawBatteryJob?.cancel()
        rawCloseJob = viewModelScope.launch {
            val failure = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                runCatching { recorder.closeSuspending() }.exceptionOrNull()
            }
            file?.let { runCatching { com.turn.fieldtest.platform.sensors.RawRecordingFiles.markFinished(it, interrupted || failure != null) } }
            appState.rawRecordingRows = recorder.rows
            appState.rawRecordingStatus = if (failure == null) status.replace("{rows}", recorder.rows.toString())
                else "Recording interrupted — file may be incomplete"
            rawClosing = false
            refreshRawRecordings()
        }
        return file
    }

    /** The recording file called [name], or the newest finished one when [name] is null. */
    fun rawRecordingFileFor(name: String?): java.io.File? = if (name != null)
        com.turn.fieldtest.platform.sensors.RawRecordingFiles.find(rawRecordingDir, name)?.takeIf { it != activeRawFile }
    else com.turn.fieldtest.platform.sensors.RawRecordingFiles.list(rawRecordingDir, activeRawFile)
        .firstOrNull { it.status != com.turn.fieldtest.platform.sensors.RawRecordingStatus.RECORDING }
        ?.let { java.io.File(rawRecordingDir, it.name) }

    /** Copies recording [name] (the newest finished one when null) to a document the user picked. */
    fun saveRawRecording(uri: android.net.Uri, name: String? = null) {
        if (appState.rawRecordingSaving) return
        appState.rawRecordingSaving = true
        appState.rawRecordingStatus = "Saving recording…"
        viewModelScope.launch {
            try {
                rawCloseJob?.join() // a recording that was just stopped must be fully on disk before it is resolved and copied
                val source = rawRecordingFileFor(name) ?: run { appState.rawRecordingStatus = "That recording is no longer on this phone"; return@launch }
                appState.rawRecordingStatus = runCatching {
                    // Rows are counted from the file itself: after a process restart the in-memory count is gone.
                    val rows = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val output = requireNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "Could not open the chosen file" }
                        var lines = 0L
                        output.use { out -> source.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer); if (n < 0) break
                                for (i in 0 until n) if (buffer[i] == '\n'.code.toByte()) lines++
                                out.write(buffer, 0, n)
                            }
                        } }
                        (lines - 1).coerceAtLeast(0) // minus the header
                    }
                    if (rawRecorder == null) appState.rawRecordingRows = rows
                    runCatching { com.turn.fieldtest.platform.sensors.RawRecordingFiles.markExported(source) }
                    "${source.name} saved ($rows rows)"
                }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; "Could not save recording: ${it.message}" }
            } finally { appState.rawRecordingSaving = false; refreshRawRecordings() }
        }
    }

    fun toggleDiagnosticWalk() {
        if (appState.restoreBusy) return
        if (appState.mode != DataMode.REAL_DEVICE) return
        if (missingMotionPermissions().isNotEmpty()) {
            onMotionPermissionDenied()
            return
        }
        if (!appState.diagnosticWalkRunning) {
            appState.diagnosticWalkSteps = 0
            appState.realDiagnosticDistanceMetres = 0.0
            appState.realDiagnosticStatus = "Recording physical sensor events"
            appState.diagnosticWalkRunning = true
        } else {
            appState.diagnosticWalkRunning = false
            appState.realDiagnosticStatus = "Stopped; physical samples retained in this screen"
        }
    }

    fun beginRealSurvey(metadata: SurveyCaptureMetadata) {
        if (replaying) { appState.surveyRuntimeStatus = "A recording is being replayed in Diagnostics; stop it before recording Wi-Fi"; return }
        if (appState.activeProject == null || appState.projectBusy || appState.restoreBusy || appState.startupLoading) return
        val context = activeContext
        if (appState.sessionLocked || activeSurvey != null || appState.surveyRunning || appState.surveyStarting) {
            appState.surveyRuntimeStatus = "A survey session is already active; pause it before starting another"
            return
        }
        if (appState.liveRunning || activePositioningSession != null) {
            appState.surveyRuntimeStatus = "End navigation before recording Wi-Fi"
            return
        }
        // Only new or moved Wi-Fi spots are saved on the way in; outline, wall or path edits wait for Save map.
        if (appState.hasUnsavedMapChanges && !appState.hasOnlySurveyPointChanges()) {
            appState.surveyRuntimeStatus = SURVEY_NEEDS_MAP_SAVE
            return
        }
        if (!realWifiReady("Survey")) {
            appState.surveyRuntimeStatus = "Collection not started: ${appState.realWifiIssue ?: "Wi-Fi is not ready"}"
            return
        }
        appState.sessionLocked = true
        appState.surveyStarting = true
        appState.surveyRunning = true
        appState.surveyRuntimeStatus = "Saving the displayed map and creating the physical survey session…"
        viewModelScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                // A newly placed point may be visible in Compose before it has been saved in
                // Room. Bind collection to the exact validated map shown to the researcher.
                // Save only a changed draft: re-saving an unchanged map would also reject floors the editor
                // cannot modify (e.g. a non-zero origin from a backup), so surveys could never start there.
                if (appState.hasUnsavedMapChanges) {
                    val surveyPointsOnly = appState.hasOnlySurveyPointChanges()
                    persistActiveMap(now, surveyPointsOnly)
                    appState.markMapSaved()
                    if (!surveyPointsOnly) savedNavigationGraph = runCatching { appState.draftNavigationGraph() }.getOrNull()
                }
                requireSavedMapContext(metadata.referencePointId)
                val selectedPoint = repositories.floorPlans.referencePoint(metadata.referencePointId)
                    ?: error("Unknown survey reference point ${metadata.referencePointId}")
                // A partly recorded spot resumes its own session: its scans count, nothing is thrown away.
                val partial = surveySessionToResume(repositories.surveys.observeSessions(context.venueId).first(), selectedPoint,
                    Build.MANUFACTURER, Build.MODEL)
                if (partial != null) {
                    val snapshots = repositories.surveys.snapshotsForAggregation(partial.id)
                    surveyResume = SurveyResume(snapshots.count { it.isFresh && it.resultsUpdated },
                        (snapshots.maxOfOrNull { it.scanSequence } ?: -1L) + 1L)
                    // The notes and labels typed for this run replace the old ones (empty notes keep them).
                    return@runCatching partial.copy(completionStatus = "COLLECTING", endedAtEpochMillis = null,
                        targetSnapshotCount = appState.surveyTargetSnapshots.coerceIn(1, 50),
                        researcherNotes = metadata.researcherNotes?.trim()?.takeIf(String::isNotEmpty) ?: partial.researcherNotes,
                        orientationLabel = metadata.orientationLabel ?: partial.orientationLabel,
                        crowdConditionLabel = metadata.crowdConditionLabel ?: partial.crowdConditionLabel).also { repositories.surveys.save(it) }
                }
                surveyResume = null
                SurveySessionEntity(
                    id = "SUR-${UUID.randomUUID()}",
                    venueId = context.venueId,
                    floorId = context.floorId,
                    referencePointId = selectedPoint.id,
                    targetSnapshotCount = appState.surveyTargetSnapshots.coerceIn(1, 50),
                    completionStatus = "COLLECTING",
                    knownXMetres = selectedPoint.xMetres,
                    knownYMetres = selectedPoint.yMetres,
                    deviceManufacturer = Build.MANUFACTURER,
                    deviceModel = Build.MODEL,
                    androidVersion = Build.VERSION.RELEASE,
                    appVersion = com.turn.fieldtest.BuildInfo.appVersion,
                    researcherNotes = metadata.researcherNotes?.trim()?.takeIf(String::isNotEmpty),
                    orientationLabel = metadata.orientationLabel,
                    crowdConditionLabel = metadata.crowdConditionLabel,
                    dataMode = DataMode.REAL_DEVICE.name,
                    startedAtEpochMillis = now,
                ).also { repositories.surveys.save(it) }
            }.onSuccess { session ->
                activeSurvey = session
                appState.mapHasMeasurements = true
                if (!foreground || appState.mode != DataMode.REAL_DEVICE || !appState.surveyRunning) {
                    eventMutex.withLock { finishActiveSurvey("Collection stopped because TURN left the foreground while starting") }
                    return@onSuccess
                }
                val resume = surveyResume
                appState.surveyAdvancedFrom = null
                surveyScanSequence = resume?.nextSequence ?: 0L
                surveyBssids.clear()
                appState.surveyAcceptedSnapshots = resume?.freshCount ?: 0
                appState.surveyCachedIgnored = 0
                appState.surveyRawObservationCount = 0
                appState.surveyDistinctBssidCount = 0
                appState.realSurveyAggregates = emptyList()
                appState.surveySessionLabel = session.id
                appState.surveyStarting = false
                appState.surveyRuntimeStatus = "Collecting physical WifiManager broadcasts"
                appState.surveySaveStatus = "Room session created; waiting for the first scan result"
                appState.surveyRunning = true
                startSurveyScanLoop()
            }.onFailure { failure ->
                appState.surveyStarting = false
                appState.surveyRunning = false
                appState.sessionLocked = false
                appState.surveyRuntimeStatus = "Collection not started: ${failure.message ?: failure::class.java.simpleName}"
                appState.surveySaveStatus = failure.message ?: failure::class.java.simpleName
            }
        }
    }

    fun finishRealSurvey() {
        appState.surveyStarting = false
        if (activeSurvey == null) {
            appState.surveyRunning = false
            return
        }
        viewModelScope.launch { eventMutex.withLock { finishActiveSurvey("Researcher finished the bounded collection") } }
    }

    /** Begins a magnetic path walk from saved survey point [fromPointId] to [toPointId] in a straight line. */
    fun startMagneticWalk(fromPointId: String, toPointId: String) {
        val sensors = sensorSource.state.value
        val problem = when {
            appState.mode != DataMode.REAL_DEVICE -> "Switch to Real device mode to survey magnetic paths"
            !appState.realMapReady || appState.activeProject == null -> "Open a saved floor first"
            !foreground -> "Keep TURN in the foreground"
            appState.restoreBusy -> "Wait for the restore to finish"
            appState.sessionLocked || appState.liveRunning || appState.surveyRunning || activeMagneticWalk != null ->
                "Finish the running session first"
            appState.hasUnsavedMapChanges -> "Save the map before surveying magnetic paths"
            fromPointId == toPointId -> "Choose two different survey points"
            sensors.magnetometerMode == null -> "This phone has no usable magnetometer; magnetic fingerprinting is unavailable"
            sensors.selectedStepSource == null -> "A step detector is required to place magnetic readings along the path"
            else -> null
        }
        if (problem != null) { appState.magneticWalkStatus = problem; return }
        startRealSources()
        magneticWindow.reset()
        activeMagneticWalk = MagneticWalk(fromPointId, toPointId, System.currentTimeMillis())
        appState.magneticWalkFromId = fromPointId; appState.magneticWalkToId = toPointId
        appState.magneticWalkSteps = 0
        appState.sessionLocked = true
        appState.magneticWalkRunning = true
        appState.magneticWalkStatus = "Walk straight to the second point at a steady pace, holding the phone the same way"
    }

    fun cancelMagneticWalk() {
        if (activeMagneticWalk == null) return
        activeMagneticWalk = null
        appState.magneticWalkRunning = false
        appState.sessionLocked = false
        appState.magneticWalkStatus = "Walk cancelled · nothing was saved"
    }

    /** Places the walk's readings along the line and merges them into the floor's magnetic map, or explains why not. */
    fun finishMagneticWalk() {
        val walk = activeMagneticWalk ?: return
        activeMagneticWalk = null
        appState.magneticWalkRunning = false
        val context = activeContext
        viewModelScope.launch {
            try {
                val floor = projects.load(context).metricMap().floors.getValue(context.floorId)
                val from = repositories.floorPlans.referencePoint(walk.fromPointId) ?: error("Start point no longer exists")
                val to = repositories.floorPlans.referencePoint(walk.toPointId) ?: error("End point no longer exists")
                val observations = walk.observations.toList()
                val result = com.turn.fieldtest.core.MagneticPathSurvey.build(floor, MetricPoint(from.xMetres, from.yMetres),
                    MetricPoint(to.xMetres, to.yMetres), observations)
                val now = System.currentTimeMillis()
                val accepted = result as? com.turn.fieldtest.core.MagneticWalkResult.Accepted
                magneticRepository.recordWalk(com.turn.fieldtest.data.local.MagneticWalkEntity(
                    id = "MAG-${UUID.randomUUID()}", floorId = context.floorId,
                    fromReferencePointId = walk.fromPointId, toReferencePointId = walk.toPointId,
                    startedAtEpochMillis = walk.startedAtEpochMillis, endedAtEpochMillis = now,
                    stepCount = observations.size, lengthMetres = MetricPoint(from.xMetres, from.yMetres).distanceTo(MetricPoint(to.xMetres, to.yMetres)),
                    readingCount = observations.sumOf { it?.sampleCount ?: 0 },
                    status = if (accepted != null) "ACCEPTED" else "REJECTED",
                    rejectionReason = (result as? com.turn.fieldtest.core.MagneticWalkResult.Rejected)?.reason,
                    deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                ), accepted?.samples, now)
                refreshMagneticCoverage(context)
                appState.magneticWalkStatus = if (accepted != null)
                    "Saved: %.1f m in %d steps (%.2f m per step) · walk it the other way too for a sturdier map".format(accepted.lengthMetres, observations.size, accepted.strideMetres)
                else "Not saved: ${(result as com.turn.fieldtest.core.MagneticWalkResult.Rejected).reason}"
            } catch (error: Exception) {
                appState.magneticWalkStatus = "Could not save the walk: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                appState.sessionLocked = false
            }
        }
    }

    private suspend fun refreshMagneticCoverage(context: ProjectContext) {
        val map = magneticRepository.map(context.floorId)
        if (appState.activeProject != context) return
        appState.magneticCellSizeMetres = map.cellSizeMetres.toFloat()
        appState.magneticCoverage = map.cells.keys.map { key -> map.centreOf(key).toUiOffset() }
        appState.magneticWalkCount = magneticRepository.walks(context.floorId).count { it.status == "ACCEPTED" }
    }

    fun toggleRealLive() {
        if (appState.mode != DataMode.REAL_DEVICE || appState.liveStarting) return
        if (appState.liveRunning || activePositioningSession != null) {
            viewModelScope.launch { eventMutex.withLock { finishActiveLive("Researcher stopped the physical session") } }
        } else {
            appState.backgroundStop = appState.backgroundStop?.takeIf { it.recording && !it.navigation }
            beginRealLive()
        }
    }

    /** Researcher-declared heading calibration; never changes position or invents sensor motion. */
    fun alignLiveHeading(degrees: Double) {
        if (!degrees.isFinite() || appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning ||
            appState.realHeadingAlignmentBusy) return
        appState.realHeadingAlignmentBusy = true
        val requestedAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
        viewModelScope.launch {
            try {
                eventMutex.withLock {
                    val session = activePositioningSession ?: return@withLock
                    if (!appState.liveRunning) return@withLock
                    val aligned = normalizeRadians(Math.toRadians(degrees))
                    val priorDegrees = Math.toDegrees(mapHeadingRadians())
                    app.database.positioningDao().upsertCorrection(CorrectionEventEntity(
                        id = "COR-${UUID.randomUUID()}", positioningSessionId = session.id,
                        floorId = (if (floorCoordinator != null) appState.realLiveFloorId ?: sessionContext?.floorId ?: activeContext.floorId
                            else activeContext.floorId), type = "MANUAL_HEADING_ALIGNMENT",
                        sourceId = "USER_MAP_DIRECTION", accepted = true,
                        reason = JsonObject(mapOf("priorHeadingDegrees" to JsonPrimitive(priorDegrees),
                            "declaredHeadingDegrees" to JsonPrimitive(degrees),
                            "positionChanged" to JsonPrimitive(false))).toString(),
                        timestampEpochMillis = System.currentTimeMillis()))
                    sessionInitialHeadingRadians = aligned
                    latestMapHeadingRadians = aligned
                    liveYawBaselineRadians = null
                    latestRotationVector = null
                    lastHeadingDisplayRotation = null
                    previousGyroscopeTimestampNanos = null
                    gyroNeedsRealignment = false
                    lastLiveHeadingSensorNanos = null
                    appState.realHeadingSampleEpochMillis = null
                    headingAlignmentNotBeforeNanos = requestedAtNanos
                    stepHeadingHistory.reset(requestedAtNanos)
                    rawPdrTracker?.setHeading(aligned)
                    // The declared direction is the truth now: the cloud's learned bias starts again from zero.
                    particleFilter?.let { f -> f.shiftHeadingBias(-f.headingBias()) }
                    liveHeadingBiasRadians = 0.0; wifiTrackHeading.reset(); straightWalk.reset()
                    appState.initialHeadingDegrees = degrees
                    appState.realLiveHeadingDegrees = Math.toDegrees(aligned)
                    appState.realHeadingAligned = false
                    appState.pickingHeading = false
                    appState.realHeadingStatus = "Stay still · realigning to your declared direction on the next sensor sample"
                    appState.realLiveStatus = "Manual heading alignment recorded; position and existing trails retained"
                }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                appState.realHeadingStatus = "Heading was not changed: ${failure.message}"
            } finally {
                appState.realHeadingAlignmentBusy = false
            }
        }
    }

    fun requestLiveScan() {
        if (!realWifiReady("Live locate")) return
        liveWifiEvidence.requireMeasurementsAfter(android.os.SystemClock.elapsedRealtimeNanos() / 1_000L)
        appState.realWifiPosition = null
        appState.realWifiFixEpochMillis = null
        appState.realWifiEvidenceStatus = "Refresh requested · waiting for measurements taken after this request"
        viewModelScope.launch { requestRealScan("Live locate") }
    }

    /** The running session's building presence check (section 6); null when no session runs. */
    private var presence: com.turn.fieldtest.core.BuildingPresenceTracker? = null

    private fun venueDisplayName() = appState.venueName.ifBlank { "this building" }

    /**
     * Applies a presence change: out of the building pauses the position (steps and Wi-Fi no longer move the filter,
     * the dot greys, routing waits); back in drops the frozen estimate so the next confident Wi-Fi match re-fixes it like
     * a Relocalise. Logged in the floor-change log of multi-floor sessions.
     */
    private fun applyPresence(change: com.turn.fieldtest.core.PresenceChange) {
        floorCoordinator?.onPresence(change, android.os.SystemClock.elapsedRealtimeNanos())
        drainFloorEvents()
        // Coming back after guidance was paused re-fixes from Wi-Fi; confirming presence at the start keeps the start.
        val relocalize = presenceConfirmedOnce
        if (change.state == com.turn.fieldtest.core.PresenceState.OUT_OF_BUILDING && appState.allowTrackingOutsideBuilding) {
            // Settings → Advanced (testing): keep tracking, but say so and log it.
            appState.outOfBuilding = false; appState.presenceRetry = false
            appState.presenceBanner = "Testing: Wi-Fi says you're not in ${venueDisplayName()} · tracking anyway (Settings → Advanced)"
            logPresenceOverride(change.reason)
            return
        }
        if (change.state == com.turn.fieldtest.core.PresenceState.CHECKING) {
            appState.outOfBuilding = true; appState.presenceRetry = false
            appState.presenceBanner = checkingPresenceText()
            appState.realLiveStatus = appState.presenceBanner!!
        } else if (change.state == com.turn.fieldtest.core.PresenceState.OUT_OF_BUILDING) {
            appState.outOfBuilding = true; appState.presenceRetry = true
            appState.presenceBanner = notInBuildingText()
            appState.clearRoute()
            appState.routeStatus = "Directions paused · not in ${venueDisplayName()}"
            appState.realLiveStatus = "Not in ${venueDisplayName()} (${change.reason}) · tracking paused"
        } else {
            appState.outOfBuilding = false; appState.presenceRetry = false
            presenceConfirmedOnce = true
            if (relocalize) {
                particleFilter = null; lastLiveMagneticObservation = null
                // Rebuild using the normal Wi-Fi floor checks after automatic return.
                userRelocalizePending = false
                appState.realLiveInitialized = false
                appState.realParticleCloud = emptyList()
                appState.presenceBanner = "Back in ${venueDisplayName()} · finding your position from Wi-Fi"
            } else appState.presenceBanner = null
            appState.routeStatus = "Waiting for a fresh position before routing"
            appState.realLiveStatus = (if (relocalize) "Back in ${venueDisplayName()}" else "In ${venueDisplayName()} · tracking started") +
                " (${change.reason})"
        }
    }

    /** True once this session's presence was confirmed: a later return re-fixes the position from Wi-Fi. */
    private var presenceConfirmedOnce = false

    private fun notInBuildingText() = "You don't seem to be in ${venueDisplayName()}. TURN can't track you here."
    private fun checkingPresenceText() = "Checking you're in ${venueDisplayName()} · waiting for its Wi-Fi…"

    /** Settings → Advanced "Allow tracking outside the building (testing)" was used: the session log and recording say so. */
    private fun logPresenceOverride(reason: String) {
        val text = "Presence override (testing): tracking although not in ${venueDisplayName()} ($reason)"
        appState.realLiveStatus = text
        floorCoordinator?.onPresence(com.turn.fieldtest.core.PresenceChange(com.turn.fieldtest.core.PresenceState.IN_BUILDING, "override (testing): $reason"),
            android.os.SystemClock.elapsedRealtimeNanos())
        drainFloorEvents()
        rawRecorder?.let { r -> recordRaw { r.marker(text, System.currentTimeMillis()) } }
        android.util.Log.i("TURN", text)
    }

    /** Banner action "Retry" while TURN says you are not in the building: check again with fresh scans. */
    fun retryPresence() {
        viewModelScope.launch {
            eventMutex.withLock { presence?.retry()?.let { applyPresence(it) } }
            requestLiveScan()
        }
    }

    /** At session start: one coarse fix, if the building has a location and permission is already granted. Never blocks. */
    private fun checkBuildingLocation(venueId: String) {
        val tracker = presence ?: return
        viewModelScope.launch {
            val venue = runCatching { repositories.venues.venue(venueId) }.getOrNull() ?: return@launch
            val lat = venue.latitude ?: return@launch; val lng = venue.longitude ?: return@launch
            if (!com.turn.fieldtest.platform.location.CoarseLocation.permitted(app)) return@launch
            val fix = runCatching { com.turn.fieldtest.platform.location.CoarseLocation.current(app) }.getOrNull() ?: return@launch
            val distance = com.turn.fieldtest.core.BuildingPresenceTracker.distanceMetres(lat, lng, fix.latitude, fix.longitude)
            eventMutex.withLock {
                // Only the session that asked: a later session has its own tracker.
                if (!appState.liveRunning || presence !== tracker) return@withLock
                tracker.onLocation(distance, fix.accuracy.toDouble(), venue.locationRadiusMetres ?: com.turn.fieldtest.core.PresenceConfig().defaultRadiusMetres)
                    ?.let { applyPresence(it) }
            }
        }
    }

    /** Link floors → "Use my current location as the building location" (coarse fix; permission asked by the button). */
    fun useCurrentLocationAsBuildingLocation() {
        val venueId = appState.activeProject?.venueId ?: return
        appState.floorLinksStatus = "Finding your location…"
        viewModelScope.launch {
            val fix = runCatching { com.turn.fieldtest.platform.location.CoarseLocation.current(app, timeoutMillis = 15_000L) }.getOrNull()
            if (fix == null) { appState.floorLinksStatus = "Could not get a location · try near a window, with location on"; return@launch }
            runCatching {
                val venue = requireNotNull(repositories.venues.venue(venueId))
                repositories.venues.save(venue.copy(latitude = fix.latitude, longitude = fix.longitude,
                    locationRadiusMetres = venue.locationRadiusMetres ?: com.turn.fieldtest.core.PresenceConfig().defaultRadiusMetres,
                    updatedAtEpochMillis = System.currentTimeMillis()))
            }.onSuccess {
                refreshFloorLinks(withFloorMaps = true)
                appState.floorLinksStatus = String.format(java.util.Locale.ROOT, "Building location saved (±%.0f m) · used by the building presence check", fix.accuracy)
            }.onFailure { appState.floorLinksStatus = "Location not saved: ${it.message}" }
        }
    }

    /**
     * "I'm here" during a live session: re-seeds the cloud where the user tapped on the displayed (confirmed) floor, for
     * when the dot is off the map or clearly wrong. Floor changes keep working; the trail continues.
     */
    fun placeLiveHere(point: Offset) {
        appState.pickingHere = false
        viewModelScope.launch {
            eventMutex.withLock {
                val session = activePositioningSession ?: return@withLock
                if (appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning) return@withLock
                val floorId = appState.activeProject?.floorId ?: return@withLock
                val metric = MetricPoint(point.x.toDouble(), point.y.toDouble())
                if (currentPilotMap().floors[floorId]?.isWalkable(metric) != true) {
                    // Ask again, saying why: the live card only shows this status before the first fix.
                    appState.realLiveStatus = "That spot is outside the walkable map · tap where you are standing"
                    appState.pickingHereNotice = "That spot isn't on the walkable map · tap a corridor or room where you are standing"
                    appState.pickingHere = true
                    return@withLock
                }
                appState.pickingHereNotice = null
                val filter = ParticleFilter(currentPilotMap(), ParticleFilterConfig.live(appState.particleCount),
                    session.startedAtEpochMillis + liveEstimateSequence, sessionTopology())
                withContext(Dispatchers.Default) { filter.initialize(AbsoluteFix(metric, floorId, AbsoluteFixSource.MANUAL), positionStdMetres = 1.0) }
                particleFilter = filter; lastLiveMagneticObservation = null; userRelocalizePending = false
                wifiRelocalizationGate.reset()
                // Set before any Wi-Fi fix: without the step tracker every step would be rejected and the dot never move.
                if (rawPdrTracker == null) startRawPdr(metric, floorId)
                // A tap on another floor than the tracked one (viewing it) sets floor and position: "Manual floor + position".
                val otherFloor = floorCoordinator?.let { floorId != it.confirmedFloorId } == true
                floorCoordinator?.takeIf { floorId in it.topology.levels }?.let {
                    val now = android.os.SystemClock.elapsedRealtimeNanos()
                    it.onAbsoluteFix(floorId, com.turn.fieldtest.core.FloorFixSource.MANUAL, now,
                        if (otherFloor) com.turn.fieldtest.core.FloorChangeSource.MANUAL_FLOOR_POSITION else null)
                    if (otherFloor) it.onManualFloorSwitch(now)
                    drainFloorEvents()
                }
                appState.viewingFloorId = null; appState.floorPrompt = null
                appState.liveOffMap = false
                appState.relocalizationCount += 1
                appState.lastCorrectionType = if (otherFloor) "Manual floor + position" else "I'm here"
                updateRealParticleUi()
                appState.realLiveStatus = "Position set where you tapped · keep walking"
            }
        }
    }

    /**
     * "I'm on <floor>" while navigating (testing fallback): re-seeds the cloud on [floorId] at the landing of the nearest
     * link from the current estimate when one is within [MANUAL_FLOOR_LINK_METRES]; otherwise shows that floor and asks
     * for "I'm here". Logged as Manual.
     */
    fun pickLiveFloor(floorId: String) = pickLiveFloor(floorId, com.turn.fieldtest.core.FloorChangeSource.MANUAL)

    private fun pickLiveFloor(floorId: String, source: com.turn.fieldtest.core.FloorChangeSource) {
        viewModelScope.launch {
            eventMutex.withLock {
                val session = activePositioningSession ?: return@withLock
                val coordinator = floorCoordinator ?: return@withLock
                if (appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning || floorId !in coordinator.topology.levels) return@withLock
                val now = android.os.SystemClock.elapsedRealtimeNanos()
                val estimate = particleFilter?.summary()
                val landing = estimate?.let { e -> coordinator.topology.portalsFrom(e.floorId)
                    .filter { it.toFloorId == floorId && it.fromCentre.distanceTo(e.position) <= MANUAL_FLOOR_LINK_METRES }
                    .minByOrNull { it.fromCentre.distanceTo(e.position) } }
                coordinator.onAbsoluteFix(floorId, com.turn.fieldtest.core.FloorFixSource.MANUAL, now, source)
                coordinator.onManualFloorSwitch(now)
                drainFloorEvents()
                appState.floorPrompt = null; appState.viewingFloorId = null
                val name = sessionFloorName(floorId)
                if (landing != null) {
                    val filter = ParticleFilter(currentPilotMap(), ParticleFilterConfig.live(appState.particleCount),
                        session.startedAtEpochMillis + liveEstimateSequence, sessionTopology())
                    withContext(Dispatchers.Default) {
                        filter.initialize(AbsoluteFix(landing.toCentre, floorId, AbsoluteFixSource.MANUAL), positionStdMetres = landing.radiusMetres / 2.0)
                    }
                    particleFilter = filter; lastLiveMagneticObservation = null; userRelocalizePending = false
                    wifiRelocalizationGate.reset()
                    if (rawPdrTracker == null) startRawPdr(landing.toCentre, floorId)
                    appState.relocalizationCount += 1
                    appState.lastCorrectionType = "Manual floor"
                    updateRealParticleUi()
                    // The map now shows that floor: a tap sets the exact position (optional).
                    appState.pickingHere = true
                    appState.realLiveStatus = "You're on $name · placed at the ${landing.label} · tap the map for your exact position, or keep walking"
                } else {
                    followLiveFloor(floorId)
                    appState.pickingHere = true
                    appState.lastCorrectionType = "Manual floor"
                    appState.realLiveStatus = "You're on $name · tap where you are standing"
                }
            }
        }
    }

    /**
     * While live: view another floor of the session without changing tracking. On a floor other than the tracked one a
     * tap sets the position there ("Manual floor + position"); viewing the tracked floor again follows tracking.
     */
    fun viewLiveFloor(floorId: String) {
        viewModelScope.launch {
            eventMutex.withLock {
                val coordinator = floorCoordinator ?: return@withLock
                if (!appState.liveRunning || appState.arrival != null || floorId !in coordinator.topology.levels) return@withLock
                val tracked = coordinator.confirmedFloorId
                appState.viewingFloorId = floorId.takeIf { it != tracked }
                appState.pickingHere = appState.viewingFloorId != null
                followLiveFloor(floorId)
                // Redraw the route for the floor now shown at once (no tracked-floor route over another floor's map).
                if (particleFilter?.isLost == false) updateRoute(checkFreshArrival = false)
            }
        }
    }

    /** "Did you change floors?" → Up/Down: the same as "I'm on", logged "Manual (prompt)". */
    fun answerFloorPrompt(floorId: String) = pickLiveFloor(floorId, com.turn.fieldtest.core.FloorChangeSource.MANUAL_PROMPT)

    /** "Same floor": resume from the landing; no prompt again until the user leaves the stairs area and comes back. */
    fun answerSameFloor() {
        viewModelScope.launch {
            eventMutex.withLock {
                floorCoordinator?.stayOnCurrentFloor()
                appState.floorPrompt = null
                publishFloorDiagnostics()
            }
        }
    }

    /**
     * Stairs ↑/↓ or Lift ↑/↓ chip: starts the floor-change hold at the nearest matching link (within 15 m) with the
     * prompt ordered in that direction. A trace marker is written only while raw recording runs.
     */
    fun startHoldFromMarker(kind: com.turn.fieldtest.core.ConnectorKind, up: Boolean) {
        viewModelScope.launch {
            eventMutex.withLock {
                val coordinator = floorCoordinator ?: return@withLock
                val started = coordinator.startManualHold(android.os.SystemClock.elapsedRealtimeNanos(), particleFilter, kind, up)
                drainFloorEvents()
                publishFloorDiagnostics()
                if (!started) appState.realLiveStatus = "No ${if (kind == com.turn.fieldtest.core.ConnectorKind.LIFT) "lift" else "stairs"} within 15 m of the dot"
            }
        }
    }

    /**
     * Wi-Fi self-test: leave-one-scan-out over the building's real recorded scans with the live matcher, off the main
     * thread. Reports floor-ID accuracy, own-spot hits and position error per floor, and the spots that look alike.
     */
    fun runWifiSelfTest() {
        val venueId = appState.activeProject?.venueId ?: run { appState.wifiSelfTestText = "Open a building first"; return }
        if (appState.wifiSelfTestBusy) return
        appState.wifiSelfTestBusy = true
        appState.wifiSelfTestText = "Testing Wi-Fi on the recorded scans…"
        viewModelScope.launch {
            try {
                val spots = withContext(Dispatchers.IO) {
                    com.turn.fieldtest.data.repository.loadWifiSelfTestSpots(repositories.surveys, repositories.floorPlans, venueId)
                }
                val names = appState.projects.filter { it.venueId == venueId }.associate { it.floorId to it.floorName }
                val config = com.turn.fieldtest.core.WifiSelfTest.liveConfig(appState.knnK, appState.missingRssi.toDouble(), appState.deviceOffsetNormalization)
                val report = withContext(Dispatchers.Default) { com.turn.fieldtest.core.WifiSelfTest.run(spots, names, config) }
                appState.wifiSelfTestText = report.text()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { appState.wifiSelfTestText = "Wi-Fi self-test failed: ${error.message}" }
            finally { appState.wifiSelfTestBusy = false }
        }
    }

    /** The floor the route's next link leads to when the estimate is within [ROUTE_LINK_HINT_METRES] of it. */
    private fun routeLinkTarget(filter: ParticleFilter?): String? {
        val s = filter?.summary() ?: return null
        val leg = appState.liveFloorRoute?.route?.connectorFrom(s.floorId) ?: return null
        if (leg.entry.distanceTo(s.position) > ROUTE_LINK_HINT_METRES) return null
        return leg.portals.firstOrNull()?.toFloorId ?: leg.toFloorId
    }

    /** Live card diagnostics, the pending-floor state, the stairs chips and the "Did you change floors?" prompt. */
    private fun publishFloorDiagnostics() {
        val coordinator = floorCoordinator ?: run {
            appState.wifiFloorVoteText = null; appState.floorCueText = null; appState.floorChangePending = false
            appState.floorHoldActive = false
            appState.floorPrompt = null; appState.nearStairsOrLift = false; wifiScanner.setUrgentPacing(false); return
        }
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        appState.wifiFloorVoteText = coordinator.wifiVoteText({ sessionFloorName(it) }, now)
        appState.floorCueText = coordinator.cueText(now)
        appState.floorChangePending = coordinator.floorChangePending(now)
        appState.floorHoldActive = coordinator.holding
        appState.nearStairsOrLift = coordinator.nearLink(particleFilter) != null
        // A floor-change hold, a stairs/lift cue, or within the hold radius of a link: scan as fast as Android allows.
        val urgent = appState.liveRunning && (coordinator.holding || appState.floorChangePending || appState.nearStairsOrLift)
        wifiScanner.setUrgentPacing(urgent)
        if (urgent && !urgentScanning) liveScanWake.trySend(Unit)
        urgentScanning = urgent
        val prompt = coordinator.hold.prompt
        val levels = coordinator.topology.levels
        appState.floorPrompt = prompt?.let { p ->
            floorPromptOptions(p.targets, levels[coordinator.confirmedFloorId] ?: 0, levels, { sessionFloorName(it) }, p.preferUp)
                .takeIf { it.options.isNotEmpty() }
        }
    }

    fun relocalizeWithNextWifi() {
        viewModelScope.launch {
            eventMutex.withLock {
                if (appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning) return@withLock
                particleFilter = null; lastLiveMagneticObservation = null
                userRelocalizePending = true
                appState.realLiveInitialized = false
                appState.realLivePosition = null
                appState.realParticleCloud = emptyList()
                appState.realLiveConfidence = 0.0
                appState.realLiveFloorConfidence = 0.0
                appState.clearRoute()
                appState.routeStatus = "Waiting for a fresh position before routing"
                appState.realLiveStatus = "Finding your position again — waiting for the next Wi-Fi scan"
                requestLiveScan()
            }
        }
    }

    private fun beginRealLive() {
        if (replaying && !replayLaunching) { appState.realLiveStatus = "A recording is being replayed in Diagnostics; stop it before starting navigation"; return }
        if (appState.activeProject == null || appState.projectBusy || appState.restoreBusy || appState.startupLoading) return
        arrivalAutoEnd?.cancel(); appState.resetArrival()
        val context = activeContext
        if (appState.sessionLocked || activePositioningSession != null) {
            appState.realLiveStatus = "Previous session is still closing; try again after it stops"
            return
        }
        if (missingMotionPermissions().isNotEmpty()) {
            onMotionPermissionDenied()
            return
        }
        if (activeSurvey != null || appState.surveyRunning) {
            appState.realLiveStatus = "Finish recording Wi-Fi before starting navigation"
            return
        }
        if (!realWifiReady("Live locate")) return
        if (sensorSource.state.value.selectedStepSource == null || sensorSource.state.value.selectedHeadingSource == null) {
            appState.realLiveStatus = "Step or heading sensor unavailable. Check Diagnostics and permissions before walking."
            return
        }
        // With a map direction set, the compass (averaged over about 1 s) gives the start direction; the declared
        // direction stays available as an override.
        val northOffset = appState.mapNorthOffset?.takeIf { appState.startWithCompass }
        if (northOffset != null) {
            // Field bug: indoors the compass can be tens of degrees off next to steel; the start direction then sends the
            // dot the wrong way. Start from the compass only while its field looks like Earth's and is steady.
            compassGate.rejection(android.os.SystemClock.elapsedRealtimeNanos(), appState.compassAccuracy)?.let { why ->
                appState.realLiveStatus = "Compass unreliable here ($why) · step away from metal and try again, or pick your direction"; return
            }
            val azimuth = compassMean(1.0) ?: run {
                appState.realLiveStatus = "Compass not ready · hold the phone flat for a second and try again, or pick your direction"; return
            }
            sessionInitialHeadingRadians = com.turn.fieldtest.core.MapNorth.anchor(azimuth, northOffset)
            appState.initialHeadingDegrees = (Math.toDegrees(sessionInitialHeadingRadians) + 360.0) % 360.0
        } else {
            if (!appState.headingChoiceConfirmed) { appState.realLiveStatus = "Choose or confirm your walking direction on the drawing before starting"; return }
            if (!appState.initialHeadingDegrees.isFinite()) { appState.realLiveStatus = "Enter a valid map heading"; return }
            sessionInitialHeadingRadians = normalizeRadians(Math.toRadians(appState.initialHeadingDegrees))
        }
        val chosenStart = appState.manualStartPoint?.let { MetricPoint(it.x.toDouble(), it.y.toDouble()) }
        appState.sessionLocked = true
        appState.liveStarting = true
        appState.liveRunning = true
        appState.liveStartedEpochMillis = System.currentTimeMillis()
        appState.viewingFloorId = null; appState.floorPrompt = null; appState.wifiGhost = null
        appState.wifiFloorVoteText = null; appState.floorCueText = null; appState.floorChangePending = false; appState.nearStairsOrLift = false
        appState.realLiveStatus = "Creating physical positioning session…"
        viewModelScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                require(!appState.hasUnsavedMapChanges) { "Save or reload map changes before starting Live locate" }
                // Tracking off, or no usable link from this floor: only the start floor is loaded, exactly as before (I1).
                val loaded = sessionLoader.load(context, appState.floorTrackingEnabled, appState.useUncheckedFloorLinks)
                val barometerPresent = sensorSource.state.value.availability.any { it.type == TurnSensorType.BAROMETER && it.available }
                // Threshold overrides are snapshotted here: edits in Diagnostics apply from the next session start.
                val detection = com.turn.fieldtest.core.FloorDetectionOverrides.apply(appState.floorDetectionOverrides)
                // Floor detection sources are snapshotted too: the switches lock while the session runs.
                val sources = appState.floorSources
                // Building presence (always on for real sessions): the known Wi-Fi networks of every fingerprint in the building.
                val realSession = appState.mode == DataMode.REAL_DEVICE
                val knownBssids = if (realSession)
                    repositories.surveys.matchingFingerprints(context.venueId).map { it.bssid.lowercase() }.toSet() else emptySet()
                val presenceTracker = com.turn.fieldtest.core.BuildingPresenceTracker(knownBssids, detection.config.presence, enabled = realSession)
                val override = if (appState.allowTrackingOutsideBuilding) " · override (testing) on" else ""
                val presenceText = when {
                    !realSession -> "off"
                    !presenceTracker.active -> "on, ${knownBssids.size} known networks (no Wi-Fi recording: tracking blocked)$override"
                    else -> "on, ${knownBssids.size} known networks$override"
                }
                val coordinator = if (loaded.multiFloor) com.turn.fieldtest.core.FloorTrackingCoordinator.createOrNull(
                    loaded.topology, detection.config, barometerPresent, context.floorId,
                    elevations = loaded.elevations, configOverrides = detection.used, sources = sources, presence = presenceText,
                    build = com.turn.fieldtest.BuildInfo.label) else null
                appState.sessionFloorSources = if (coordinator != null) sources else null
                // The accelerometer runs only while it is needed: a multi-floor session with lift motion on.
                sensorSource.setLiftMotionSampling(coordinator != null && sources.liftMotion)
                // Every recording says which floor sources each session used.
                rawRecorder?.let { r -> recordRaw { r.marker("Session floor sources: ${sources.describe()}", System.currentTimeMillis()) } }
                // No coordinator means the legacy session: never let other floors reach the filter or fingerprints.
                val building = if (coordinator == null) loaded.singleFloor() else loaded
                // "Mirror left/right" is snapshotted per floor (the switch locks while live); stored geometry never moves.
                sessionMirrorByFloor = building.floorMaps.mapValues { (id, m) -> com.turn.fieldtest.core.MirroredFrame.isMirrored(
                    id, m.floor.name, com.turn.fieldtest.core.CBlockLinks.mapperVenueId(m.floor.mapperSourceJson), appState.mirrorOverrides) }
                headingMirrored = sessionMirrorByFloor[context.floorId] ?: false
                val saved = building.floorMaps.getValue(context.floorId)
                sessionMap = building.metricMap
                if (chosenStart != null) require(sessionMap!!.floors.getValue(context.floorId).isWalkable(chosenStart)) { "Known start must be inside saved walkable space" }
                sessionGraph = NavigationGraph(sessionMap!!.floors.getValue(context.floorId), saved.nodes.map { it.core() }, saved.edges.map { it.core() })
                sessionMagneticMaps = magneticRepository.map(context.floorId).takeUnless { it.isEmpty }
                    ?.let { mapOf(context.floorId to it) } ?: emptyMap()
                sessionGraphs = mapOf(context.floorId to requireNotNull(sessionGraph))
                if (coordinator != null) {
                    // Other floors' paths and magnetic maps are optional: a broken one must not stop the session.
                    (building.floorIds - context.floorId).forEach { id ->
                        val floorMap = building.floorMaps[id] ?: return@forEach
                        runCatching { NavigationGraph(sessionMap!!.floors.getValue(id), floorMap.nodes.map { it.core() }, floorMap.edges.map { it.core() }) }
                            .onSuccess { sessionGraphs = sessionGraphs + (id to it) }
                        runCatching { magneticRepository.map(id) }.getOrNull()?.takeUnless { it.isEmpty }
                            ?.let { sessionMagneticMaps = sessionMagneticMaps + (id to it) }
                    }
                }
                sessionBuilding = building
                fingerprintCache = null // read once per session (and again after a survey), not on every scan
                presence = presenceTracker
                presenceConfirmedOnce = false
                appState.presenceRetry = false; appState.presenceDetail = null; appState.presenceHint = null
                val noRecording = realSession && !presenceTracker.active
                when {
                    // Tracking starts only once Wi-Fi confirms the building (or, testing only, with the override).
                    appState.allowTrackingOutsideBuilding && (noRecording || presenceTracker.state != com.turn.fieldtest.core.PresenceState.IN_BUILDING) -> {
                        appState.outOfBuilding = false
                        appState.presenceBanner = "Testing: tracking without checking you're in ${venueDisplayName()} (Settings → Advanced)"
                    }
                    noRecording -> {
                        appState.outOfBuilding = true
                        appState.presenceBanner = "Record Wi-Fi in this building first · TURN can't tell whether you're in ${venueDisplayName()} without it"
                        appState.presenceHint = "Tools → Record Wi-Fi"
                    }
                    presenceTracker.state == com.turn.fieldtest.core.PresenceState.CHECKING -> {
                        appState.outOfBuilding = true; appState.presenceBanner = checkingPresenceText()
                    }
                    else -> { appState.outOfBuilding = false; appState.presenceBanner = null }
                }
                checkBuildingLocation(context.venueId)
                // Directions between floors use the same frozen building, graphs and links as tracking.
                sessionRouter = if (coordinator != null) com.turn.fieldtest.core.MultiFloorRouter(sessionGraphs, building.topology,
                    floors = building.metricMap.floors) else null
                sessionContext = context
                floorCoordinator = coordinator
                lastFloorEvent = null
                floorEventLog.reset()
                coordinator?.let { drainFloorEvents() }
                appState.floorLinkNotice = if (coordinator != null) listOfNotNull(
                    NO_BAROMETER_NOTICE.takeIf { !barometerPresent || !sources.barometer },
                    com.turn.fieldtest.core.linksOffSummary(building.excluded, building.links,
                    building.names, max = 2)?.let { "$it · fix them in Floor links" }).joinToString(" · ").ifEmpty { null } else null
                appState.liveOffMap = false; appState.pickingHere = false; appState.liveLastKnown = false; wifiRelocalizationGate.reset()
                wifiTrackHeading.reset(); straightWalk.reset(); lastDrawnPosition = null; liveHeadingBiasRadians = 0.0; appState.lastHeadingCorrection = null
                appState.floorTrackingStatus = floorTrackingStartStatus(building, appState.floorTrackingEnabled, barometerPresent)
                    ?.let { if (coordinator != null && detection.used.isNotEmpty()) "$it · custom thresholds" else it }
                    ?.let { if (coordinator != null && sources != com.turn.fieldtest.core.FloorSources.DEFAULT)
                        "$it · ${com.turn.fieldtest.ui.screens.floorSourcesSummary(sources)}" else it }
                liveWifiEvidence.reset(android.os.SystemClock.elapsedRealtimeNanos() / 1_000L)
                appState.realWifiPosition = null
                appState.realWifiFixEpochMillis = null
                appState.realWifiNeighbourDetails = emptyList()
                appState.realNearestFingerprintIds = emptyList(); appState.realWifiMatchDistance = null
                appState.realWifiEvidenceStatus = "Waiting for fresh live evidence"
                val sourceState = sensorSource.state.value
                val sensorSession = SensorSessionEntity(
                    id = "SNS-${UUID.randomUUID()}",
                    dataMode = DataMode.REAL_DEVICE.name,
                    selectedStepSource = sourceState.selectedStepSource?.name ?: "UNAVAILABLE",
                    selectedHeadingSource = sourceState.selectedHeadingSource?.name ?: "UNAVAILABLE",
                    initialStrideMetres = appState.strideMetres.toDouble(),
                    headingOffsetDegrees = appState.initialHeadingDegrees,
                    startedAtEpochMillis = now,
                )
                val positioningSession = PositioningSessionEntity(
                    id = "POS-${UUID.randomUUID()}",
                    venueId = context.venueId,
                    sensorSessionId = sensorSession.id,
                    initialFloorId = context.floorId,
                    initializationType = if (chosenStart == null) "WAITING_FOR_FRESH_WIFI" else "MANUAL",
                    dataMode = DataMode.REAL_DEVICE.name,
                    particleCount = appState.particleCount,
                    startedAtEpochMillis = now,
                    appVersion = com.turn.fieldtest.BuildInfo.appVersion,
                    gitSha = com.turn.fieldtest.BuildConfig.GIT_SHA,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                    settingsJson = sessionSettingsJson(),
                )
                app.database.withTransaction {
                    repositories.positioning.saveSensorSession(sensorSession)
                    repositories.positioning.saveSession(positioningSession)
                }
                sensorSession to positioningSession
            }.onSuccess { (sensorSession, positioningSession) -> eventMutex.withLock {
                // Held across the whole block so a queued Wi-Fi batch cannot build a filter that is then discarded below.
                appState.liveStarting = false
                activeSensorSession = sensorSession
                activePositioningSession = positioningSession
                lastLiveSessionId = positioningSession.id
                liveHealth.reset(); appState.liveHealth = null; appState.sensorQueueDepth = 0
                // The session row now exists: write the held CONFIG event (multi-floor sessions only).
                drainFloorEvents()
                appState.mapHasMeasurements = true
                if (!foreground || appState.mode != DataMode.REAL_DEVICE || !appState.liveRunning) {
                    finishActiveLive("Stopped because TURN left the foreground while starting")
                    return@onSuccess
                }
                particleFilter = null; lastLiveMagneticObservation = null
                rawPdrTracker = null
                liveEstimateSequence = 0L
                magneticWindow.reset(); appState.realMagneticAppliedSteps = 0
                appState.realMagneticStatus = if (sessionMagneticMaps.isEmpty()) "No magnetic map for this floor · survey magnetic paths to enable" else "Magnetic map loaded · waiting for steps"
                livePdrSequence = 0L
                liveYawBaselineRadians = null
                lastLiveHeadingSensorNanos = null
                headingAlignmentNotBeforeNanos = android.os.SystemClock.elapsedRealtimeNanos()
                stepHeadingHistory.reset(headingAlignmentNotBeforeNanos)
                appState.realLiveDetectedSteps = 0
                appState.realLiveStepStatus = "Waiting for a physical step event"
                appState.realLiveRecordingStatus = "Session saved · waiting for movement"
                appState.realHeadingAligned = false
                appState.realHeadingStatus = "Stay still · waiting for a fresh heading sensor sample"
                lastHeadingDisplayRotation = null
                latestRotationVector = null
                latestMapHeadingRadians = sessionInitialHeadingRadians
                appState.realLiveHeadingDegrees = Math.toDegrees(sessionInitialHeadingRadians)
                previousGyroscopeTimestampNanos = null
                gyroNeedsRealignment = false
                appState.realHeadingSampleEpochMillis = null
                appState.liveRunning = true
                appState.realLiveInitialized = false
                appState.realLivePosition = null
                appState.realRawPdrPosition = null
                appState.realWifiPosition = null
                appState.realWifiFloorId = null
                appState.realWifiUncertaintyMetres = null
                appState.realTestSamples.clear()
                appState.realEvaluationStatus = "Live session ready for independent checkpoint capture"
                rawPdrFloorId = null
                appState.realLastWifiCorrectionEpochMillis = null
                appState.relocalizationCount = 0
                appState.realFusedTrail = emptyList()
                appState.realRawPdrTrail = emptyList()
                appState.realWifiFixes = emptyList()
                appState.realParticleCloud = emptyList()
                appState.realLiveStepCount = 0L
                appState.realLiveDistanceMetres = 0.0
                appState.realLiveMapRejectedCount = 0
                appState.realLiveSessionLabel = positioningSession.id
                appState.realLiveHeadingSource = sensorSource.state.value.selectedHeadingSource?.name ?: "unavailable"
                appState.realLiveStatus = "Waiting for a fresh Wi-Fi fix. Heading aligned to %.0f° on the map.".format(appState.initialHeadingDegrees)
                liveTrailsByFloor.clear(); multiFloorRawPdrTrail = emptyList()
                userRelocalizePending = false; lastFloorTickNanos = Long.MIN_VALUE; lastSingleFloorTickNanos = Long.MIN_VALUE
                appState.liveFloorTracking = null
                if (floorCoordinator != null) {
                    // Keyed on the start floor, so screen state survives the display following other floors.
                    appState.liveSessionKey = context
                    appState.liveDestination = appState.destinations.firstOrNull { it.id == appState.selectedDestinationId }
                        ?.let { LiveDestination(it.id, context.floorId, it.name) }
                        ?: appState.selectedPlaceOnOtherFloor()?.let { LiveDestination(it.id, it.floorId, it.name) }
                } else { appState.liveSessionKey = null; appState.liveDestination = null }
                if (chosenStart != null) {
                    try { initializeManual(chosenStart, context.floorId) }
                    catch (error: Exception) { appState.realLiveStatus = "Known start could not initialize tracking: ${error.message}. Stop and choose another point." }
                }
                startLiveScanLoop()
            }
            }.onFailure { failure ->
                appState.liveRunning = false
                appState.liveStarting = false
                appState.sessionLocked = false
                if (activePositioningSession == null) { clearMultiFloorSession(); appState.floorTrackingStatus = null }
                appState.realLiveStatus = "Could not create physical session: ${failure.message ?: failure::class.java.simpleName}"
            }
        }
    }

    private fun startLiveScanLoop() {
        liveScanJob?.cancel()
        liveScanJob = viewModelScope.launch {
            while (isActive && foreground && appState.liveRunning && activePositioningSession != null) {
                // Wait until the scanner may scan again (a floor change can move that earlier and wake the loop).
                val before = wifiScanner.state.value.nextPermittedRequestAtElapsedMillis
                if (before != null && before > android.os.SystemClock.elapsedRealtime()) {
                    withTimeoutOrNull(before - android.os.SystemClock.elapsedRealtime() + 100L) { liveScanWake.receive() }
                    continue
                }
                liveScanResults.tryReceive()
                requestRealScan("Live locate")
                if (appState.realWifiRequestAccepted == true) {
                    // Back to back: the next request goes as soon as these results arrive (and the pacing allows).
                    withTimeoutOrNull(LIVE_SCAN_RESULT_TIMEOUT_MILLIS) { liveScanResults.receive() }
                } else {
                    val next = wifiScanner.state.value.nextPermittedRequestAtElapsedMillis
                    val waitMillis = if (next == null) 30_000L else (next - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1_000L)
                    withTimeoutOrNull(waitMillis + 250L) { liveScanWake.receive() }
                }
            }
        }
    }

    private fun startRealSources() {
        wifiScanner.start()
        sensorSource.start()
    }

    private fun realWifiReady(action: String): Boolean {
        if (appState.mode != DataMode.REAL_DEVICE) return false
        if (!appState.realMapReady) {
            appState.realWifiIssue = "Physical map is still loading or failed to load; see Floor-plan editor"; appState.realWifiIssueCode = null
            return false
        }
        if (!foreground) {
            appState.realWifiIssue = "$action unavailable while TURN is not foreground"; appState.realWifiIssueCode = null
            return false
        }
        refreshWifiPermissionStatus()
        if (missingWifiPermissions().isNotEmpty()) {
            appState.realWifiIssue = WifiScanIssue.PERMISSION_DENIED.displayName(); appState.realWifiIssueCode = WifiScanIssue.PERMISSION_DENIED
            return false
        }
        if (!locationServicesOn()) {
            appState.realWifiIssue = WifiScanIssue.LOCATION_SERVICES_DISABLED.displayName(); appState.realWifiIssueCode = WifiScanIssue.LOCATION_SERVICES_DISABLED
            appState.permissionNotice = PermissionNotice(permissionSource, PermissionText.LOCATION_OFF, turnOnLocation = true)
            return false
        }
        startRealSources()
        return true
    }

    private fun startSurveyScanLoop() {
        surveyScanJob?.cancel()
        // Recording uses Android's whole foreground budget (a scan every few seconds), not today's even 30 s pacing.
        wifiScanner.setFastPacing(true)
        surveyScanJob = viewModelScope.launch {
            try {
                while (isActive && foreground && appState.surveyRunning && activeSurvey != null) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val next = wifiScanner.state.value.nextPermittedRequestAtElapsedMillis
                    if (next != null && next > now) {
                        // A countdown, one second at a time, with what to do meanwhile.
                        val seconds = ((next - now + 999L) / 1_000L).coerceAtLeast(1L)
                        appState.surveyRuntimeStatus = surveyWaitText(seconds, appState.surveyAcceptedSnapshots, appState.surveyTargetSnapshots)
                        delay(minOf(1_000L, next - now + 250L))
                        continue
                    }
                    requestRealScan("Survey")
                    val requestedAt = android.os.SystemClock.elapsedRealtime()
                    val nextAfterRequest = wifiScanner.state.value.nextPermittedRequestAtElapsedMillis
                    val waitMillis = if (nextAfterRequest == null) 30_000L else (nextAfterRequest - requestedAt).coerceAtLeast(1_000L)
                    delay(minOf(waitMillis + 250L, 1_000L))
                }
            } finally { wifiScanner.setFastPacing(false) }
        }
    }

    private suspend fun requestRealScan(source: String) {
        if (replaying) return // a replay feeds its own recorded scans; never ask Android for real ones meanwhile
        val result = wifiScanner.requestScan()
        // Every request is noted in a running recording, so a missing scan can be traced to Android's throttle or to TURN.
        rawRecorder?.let { recorder ->
            val issue = (result as? WifiScanRequestResult.Rejected)?.issue
            val next = wifiScanner.state.value.nextPermittedRequestAtEpochMillis
            recordRaw { recorder.marker("SCAN_REQ source=${source.replace(' ', '_')} accepted=${result is WifiScanRequestResult.Accepted} issue=${issue?.name ?: "none"} throttled=${issue == WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED} paced=${issue == WifiScanIssue.CLIENT_RATE_LIMITED} nextPermitted=${next ?: "none"}", System.currentTimeMillis()) }
        }
        when (result) {
            is WifiScanRequestResult.Accepted -> {
                appState.realWifiRequestAccepted = true
                if (activeSurvey != null) appState.surveyRuntimeStatus = "$source request accepted; waiting for Android's result broadcast"
            }
            is WifiScanRequestResult.Rejected -> {
                appState.realWifiRequestAccepted = false
                appState.realWifiIssue = result.issue.displayName(); appState.realWifiIssueCode = result.issue
                if (source == "Live locate") {
                    appState.realWifiEvidenceStatus = "Scan not accepted: ${result.issue.displayName()} · no new requested fix"
                    appState.realLiveStatus = appState.realWifiEvidenceStatus
                }
                if (activeSurvey != null) appState.surveyRuntimeStatus = "$source request not accepted: ${result.issue.displayName()}"
            }
        }
    }

    private suspend fun handleWifiBatch(batch: WifiScanBatch) {
        if (appState.mode != DataMode.REAL_DEVICE) return
        if (batch.simulated) {
            appState.realWifiIssue = "Simulated batch rejected in REAL DEVICE mode"; appState.realWifiIssueCode = null
            return
        }

        appState.realWifiResultsUpdated = batch.resultsUpdated
        appState.realWifiFresh = batch.isIndependentFreshScan
        appState.realWifiIssue = batch.issue?.displayName()
        appState.realWifiIssueCode = batch.issue
        appState.realWifiThrottlingEnabled = batch.scanThrottlingEnabled
        appState.realWifiNewestAgeMillis = batch.newestResultAgeMillis
        appState.realWifiLastBatchEpochMillis = batch.receivedAtEpochMillis
        appState.realWifiNextPermittedRequestEpochMillis = batch.nextPermittedRequestAtEpochMillis
        appState.realWifiAccessPoints = batch.accessPoints.map { accessPoint ->
            WifiAccessPointUi(
                bssid = accessPoint.bssid,
                ssid = accessPoint.ssid ?: "<hidden SSID>",
                rssiDbm = accessPoint.rssiDbm,
                frequencyMhz = accessPoint.frequencyMhz,
                channel = accessPoint.channel,
                ageSeconds = ((accessPoint.ageMillisAtReceipt + 999L) / 1_000L).toInt(),
                fresh = batch.isIndependentFreshScan && accessPoint.ageMillisAtReceipt in 0L..15_000L &&
                    accessPoint.scanTimestampMicros <= batch.receivedAtElapsedMillis * 1_000L + 999L,
            )
        }
        if (appState.liveRunning) liveScanResults.trySend(Unit)

        if (appState.liveRunning) processLiveWifiBatch(batch)

        val session = activeSurvey ?: return
        if (!appState.surveyRunning) return
        // Count a snapshot only once it is stored, and count it even if re-aggregation then fails;
        // otherwise the counter, the stored rows and the auto-finish target drift apart.
        val entities = runCatching { captureService.record(session, surveyScanSequence, batch) }.getOrElse { failure ->
            appState.surveyRuntimeStatus = "Scan received but Room persistence failed"
            appState.surveySaveStatus = failure.message ?: failure::class.java.simpleName
            return
        }
        surveyScanSequence++
        appState.surveyRawObservationCount += entities.observations.size
        surveyBssids += entities.observations.map { it.bssid }
        appState.surveyDistinctBssidCount = surveyBssids.size
        if (entities.snapshot.isFresh) appState.surveyAcceptedSnapshots += 1
        else appState.surveyCachedIgnored += 1
        runCatching {
            captureService.recomputeAggregates(session.id, System.currentTimeMillis())
        }.onSuccess { aggregates ->
            appState.realSurveyAggregates = aggregates.map { aggregate ->
                FingerprintAggregateUi(
                    bssid = aggregate.bssid,
                    medianDbm = aggregate.medianRssiDbm,
                    meanDbm = aggregate.meanRssiDbm,
                    standardDeviation = aggregate.standardDeviationDb,
                    range = aggregate.minimumRssiDbm..aggregate.maximumRssiDbm,
                    observations = aggregate.observationCount,
                    detectionRatePercent = (aggregate.detectionRate * 100.0).toInt(),
                    stable = !aggregate.unstable,
                )
            }
            appState.surveyRuntimeStatus = if (entities.snapshot.isFresh) {
                "Fresh physical snapshot stored and included in aggregation"
            } else {
                "Cached/stale snapshot stored for lineage and excluded from aggregation"
            }
            appState.surveySaveStatus = "Room contains ${surveyScanSequence} snapshot record(s) for this session"
        }.onFailure { failure ->
            appState.surveyRuntimeStatus = "Snapshot stored, but recomputing the fingerprint failed; it is recomputed when the survey closes"
            appState.surveySaveStatus = failure.message ?: failure::class.java.simpleName
        }
        if (appState.surveyAcceptedSnapshots >= (session.targetSnapshotCount ?: appState.surveyTargetSnapshots)) {
            finishActiveSurvey("Target reached; bounded survey completed automatically")
        }
    }

    private suspend fun finishActiveSurvey(reason: String) {
        val session = activeSurvey ?: return
        surveyScanJob?.cancel()
        surveyScanJob = null
        appState.surveyRunning = false
        appState.surveyStarting = false
        runCatching {
            app.database.withTransaction {
                val freshCount = repositories.surveys.snapshotsForAggregation(session.id).count { it.isFresh && it.resultsUpdated }
                repositories.surveys.save(session.copy(endedAtEpochMillis = System.currentTimeMillis(),
                    completionStatus = if (session.targetSnapshotCount != null && freshCount >= session.targetSnapshotCount) "COMPLETED" else "PARTIAL"))
                captureService.recomputeAggregates(session.id, System.currentTimeMillis())
            }
        }.onSuccess { aggregates ->
            appState.realSurveyAggregates = aggregates.map { aggregate ->
                FingerprintAggregateUi(
                    bssid = aggregate.bssid,
                    medianDbm = aggregate.medianRssiDbm,
                    meanDbm = aggregate.meanRssiDbm,
                    standardDeviation = aggregate.standardDeviationDb,
                    range = aggregate.minimumRssiDbm..aggregate.maximumRssiDbm,
                    observations = aggregate.observationCount,
                    detectionRatePercent = (aggregate.detectionRate * 100.0).toInt(),
                    stable = !aggregate.unstable,
                )
            }
            appState.surveyRuntimeStatus = reason
            appState.surveySaveStatus = "Closed ${session.id}; ${aggregates.size} aggregate fingerprint row(s) stored"
            appState.surveyCloseFailed = false
            activeSurvey = null
            fingerprintCache = null
            appState.sessionLocked = false
            // The session is already saved; a failed badge refresh must not crash the app from a bare launch.
            runCatching { refreshSurveyProgress(ProjectContext(session.venueId, session.floorId)) }
            advanceToNextSurveySpot(session.referencePointId)
        }.onFailure { failure ->
            appState.surveyRuntimeStatus = "$reason; saving failed. Press Finish to retry."
            appState.surveyCloseFailed = true
            appState.surveySaveStatus = failure.message ?: failure::class.java.simpleName
        }
    }

    /**
     * "Apply to all C block floors": a quick floor survey (15 spots) on every C block floor of the open building with
     * fewer than 15 spots, saved at once (only the missing ones are added; existing spots and scans are never touched). The automatic mapper landing spots are kept (they mark the stairs and lift) but
     * do not count towards the 15.
     */
    fun applyQuickSurveyToCBlock() {
        val venueId = appState.activeProject?.venueId ?: return
        if (appState.mode != DataMode.REAL_DEVICE || !projectChangeAllowed() || appState.hasUnsavedMapChanges) {
            appState.editorStatus = "Save or discard map changes first"; return
        }
        appState.projectBusy = true
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val links = connectorRepository.connectors(venueId)
                val outcomes = mutableListOf<QuickSurveyFloorOutcome>()
                app.database.withTransaction {
                    app.database.floorPlanDao().observeFloors(venueId).first()
                        .filter { com.turn.fieldtest.core.CBlockLinks.isCBlockFloor(it.name, com.turn.fieldtest.core.CBlockLinks.mapperVenueId(it.mapperSourceJson)) }
                        .sortedBy { it.levelNumber }
                        .forEach { f ->
                            val saved = runCatching { projects.load(ProjectContext(venueId, f.id), persistRepairs = false) }.getOrElse {
                                outcomes += QuickSurveyFloorOutcome(f.name, skipped = "could not be loaded"); return@forEach
                            }
                            val floor = runCatching { saved.metricMap().floors.getValue(f.id) }.getOrNull() ?: run {
                                outcomes += QuickSurveyFloorOutcome(f.name, skipped = "no walkable map"); return@forEach
                            }
                            val (landingSpots, others) = saved.points.partition { isOptionalSpot(it.name, it.notes) }
                            val existing = others.map { MetricPoint(it.xMetres, it.yMetres) }
                            val count = (QUICK_SURVEY_SPOTS - existing.size).coerceAtLeast(0)
                            if (count == 0) { outcomes += QuickSurveyFloorOutcome(f.name, alreadyHad = existing.size); return@forEach }
                            var added = 0
                            val landings = quickSurveyLandings(f.id, links, landingSpots.map { MetricPoint(it.xMetres, it.yMetres) })
                            val plan = com.turn.fieldtest.core.QuickSurveyPlanner.plan(floor, saved.nodes.map { it.core() }, saved.edges.map { it.core() },
                                landings, existing, count, QUICK_SURVEY_SPACING_METRES)
                            val names = saved.points.map { it.name }.toMutableSet()
                            var n = 1
                            plan.forEach { spot ->
                                while ("RP-${n.toString().padStart(2, '0')}" in names) n++
                                val name = "RP-${n.toString().padStart(2, '0')}"; names += name
                                app.database.floorPlanDao().upsertReferencePoint(ReferencePointEntity("RP-${UUID.randomUUID()}", f.id, name,
                                    spot.position.x, spot.position.y, true, notes = "Quick floor survey", updatedAtEpochMillis = now))
                                added++
                            }
                            outcomes += if (plan.isEmpty()) QuickSurveyFloorOutcome(f.name, alreadyHad = existing.size, skipped = "only ${existing.size} fit on this floor")
                                else QuickSurveyFloorOutcome(f.name, added = added, alreadyHad = existing.size, wanted = count)
                        }
                }
                appState.projects = projects.observeProjects().first()
                appState.activeProject?.let { loadProject(it) }
                appState.editorStatus = quickSurveyOutcomeText(outcomes)
            } catch (error: Exception) {
                appState.editorStatus = "Quick survey not saved: ${error.message}"
            } finally { appState.projectBusy = false }
        }
    }

    /**
     * After a spot is saved, select the nearest spot not recorded yet so one Start records it (the map highlights it).
     * A spot that stayed partly recorded stays selected, so Begin collection resumes it.
     */
    private fun advanceToNextSurveySpot(finishedId: String) {
        if (appState.surveyPointProgress[finishedId]?.status !in setOf("COMPLETED", "LEGACY")) return
        val recorded = appState.referencePoints.filter { appState.surveyPointProgress[it.id]?.status in setOf("COMPLETED", "LEGACY") }.toSet()
        val finished = appState.referencePoints.firstOrNull { it.id == finishedId }
        val next = nextSurveySpot(appState.referencePoints.toList(), recorded, finished, { isOptionalSpot(it.label) }) { a, b -> (a.metres - b.metres).getDistance() }
        appState.surveyAdvancedFrom = finished?.label
        if (next != null) appState.selectedSurveyReferencePointId = next.id
    }

    fun savePilotMap() {
        if (appState.mode != DataMode.REAL_DEVICE || !appState.canEditMap) return
        appState.projectBusy = true
        viewModelScope.launch {
            try {
                val surveyPointsOnly = appState.hasOnlySurveyPointChanges()
                persistActiveMap(System.currentTimeMillis(), surveyPointsOnly)
                appState.markMapSaved()
                if (!surveyPointsOnly) savedNavigationGraph = runCatching { appState.draftNavigationGraph() }.getOrNull()
                appState.editorStatus = "Map saved on this device"
                appState.projectStatus = "Map saved · ready to reopen"
            } catch (error: Exception) { appState.editorStatus = "Map save rejected: ${error.message}" }
            finally { appState.projectBusy = false }
        }
    }

    fun deleteSavedMap() {
        if (appState.activeProject == null || appState.projectBusy || appState.restoreBusy || appState.startupLoading) return
        val context = activeContext
        if (appState.mode != DataMode.REAL_DEVICE || !appState.canEditMap || activeSurvey != null || activePositioningSession != null) {
            appState.editorStatus = "Stop physical sessions before deleting the saved map"
            return
        }
        appState.projectBusy = true
        appState.editorStatus = "Deleting saved map and linked fingerprints…"
        viewModelScope.launch { try {
            runCatching {
                app.database.withTransaction {
                    repositories.floorPlans.observeReferencePoints(context.floorId).first()
                        .forEach { repositories.floorPlans.delete(it) }
                    repositories.floorPlans.observeQrAnchors(context.floorId).first()
                        .forEach { repositories.floorPlans.delete(it) }
                    repositories.floorPlans.observeWalls(context.floorId).first()
                        .forEach { repositories.floorPlans.delete(it) }
                    repositories.floorPlans.observeWalkableRegions(context.floorId).first()
                        .forEach { repositories.floorPlans.delete(it) }
                    repositories.floorPlans.deleteAsset(context.floorId)
                    app.database.navigationDao().clearEdges(context.floorId)
                    app.database.navigationDao().removeNodes(context.floorId, emptyList())
                    app.database.navigationDao().removeDestinations(context.floorId, emptyList())
                    // Magnetic readings are tied to the deleted geometry's coordinates.
                    app.database.magneticDao().clearCells(context.floorId)
                    app.database.magneticDao().clearWalks(context.floorId)
                }
            }.onSuccess {
                appState.clearMapDraft(force = true)
                appState.removeFloorPlanImage(force = true)
                // Deletion already committed; if the reload fails, keep the conservative "has measurements" lock.
                appState.mapHasMeasurements = runCatching { projects.load(context).hasMeasurements }.getOrDefault(true)
                appState.markMapSaved()
                savedNavigationGraph = runCatching { appState.draftNavigationGraph() }.getOrNull()
                appState.editorStatus = "Saved map, linked fingerprints and magnetic paths deleted from this device"
                appState.magneticCoverage = emptyList(); appState.magneticWalkCount = 0
                appState.surveyRuntimeStatus = "Create and save a map before collecting"
            }.onFailure { error ->
                appState.editorStatus = "Delete failed: ${error.message ?: error.javaClass.simpleName}"
            }
        } finally { appState.projectBusy = false } }
    }

    fun importFloorPlan(uri: Uri) {
        if (!appState.canEditMap) return
        if (appState.mode != DataMode.REAL_DEVICE) {
            appState.editorStatus = "Switch to REAL DEVICE mode before importing a physical map"
            return
        }
        appState.projectBusy = true
        appState.editorStatus = "Reading floor-plan image…"
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    val stream = resolver.openInputStream(uri)
                        ?: error("The selected image could not be opened")
                    stream.use { BitmapFactory.decodeStream(it, null, options) }
                    require(options.outWidth > 0 && options.outHeight > 0) { "The selected file is not a readable PNG or JPEG" }
                    val directory = java.io.File(getApplication<Application>().filesDir, "floor-plans").apply { mkdirs() }
                    val localImage = java.io.File(directory, "${UUID.randomUUID()}.image")
                    try {
                        resolver.openInputStream(uri)?.use { source -> localImage.outputStream().use { source.copyTo(it) } }
                            ?: error("The selected image could not be copied")
                    } catch (error: Exception) {
                        localImage.delete()
                        throw error
                    }
                    ImportedFloorPlan(
                        uri = Uri.fromFile(localImage).toString(),
                        mimeType = resolver.getType(uri) ?: "image/*",
                        pixelWidth = options.outWidth,
                        pixelHeight = options.outHeight,
                    )
                }
            }.onSuccess { image ->
                appState.projectBusy = false
                appState.floorPlanContentUri = image.uri
                appState.floorPlanMimeType = image.mimeType
                appState.floorPlanPixelWidth = image.pixelWidth
                appState.floorPlanPixelHeight = image.pixelHeight
                appState.floorPlanMetresPerPixel = null
                appState.calibrationPoints.clear()
                val resized = if (appState.draftWalkablePolygon.isEmpty()) {
                    val height = appState.floorWidthMetres * image.pixelHeight.toFloat() / image.pixelWidth.toFloat()
                    appState.resizeFloor(appState.floorWidthMetres, height)
                } else true
                if (resized && appState.canChangeScale) {
                    appState.editorTool = com.turn.fieldtest.ui.model.EditorTool.CALIBRATION
                    appState.editorStatus = "Image imported · tap scale point A, then point B"
                } else {
                    // Scale is locked (recorded sessions exist): say so instead of inviting a calibration that will be refused.
                    appState.editorStatus = "Image imported, but scale is locked by recorded sessions · the drawing keeps the floor's current dimensions"
                }
            }.onFailure { error ->
                appState.editorStatus = "Import failed: ${error.message ?: error.javaClass.simpleName}"
            }
            appState.projectBusy = false
        }
    }

    fun onFloorPlanImportCancelled() {
        appState.editorStatus = "Image selection cancelled; current map unchanged"
    }

    private suspend fun requireSavedMapContext(referencePointId: String? = null) {
        val context = activeContext
        require(repositories.venues.venue(context.venueId) != null) { "Save the floor map before collecting" }
        require(repositories.floorPlans.floor(context.floorId) != null) { "Save the floor dimensions before collecting" }
        require(repositories.floorPlans.observeWalkableRegions(context.floorId).first().any { it.enabled }) {
            "Draw and save a walkable polygon before collecting"
        }
        if (referencePointId != null) {
            require(repositories.floorPlans.referencePoint(referencePointId)?.floorId == context.floorId) {
                "Select a saved reference point before collecting"
            }
        }
    }

    private suspend fun persistActiveMap(now: Long, surveyPointsOnly: Boolean) = app.database.withTransaction {
        val context = activeContext
        require(appState.mapEditorSupported) { "This saved map uses geometry the editor cannot safely modify" }
        val previousFloor = requireNotNull(repositories.floorPlans.floor(context.floorId))
        require(previousFloor.venueId == context.venueId)
        val regions = if (surveyPointsOnly) {
            repositories.floorPlans.observeWalkableRegions(context.floorId).first()
                .filter { it.enabled }.map { decodePolygon(it.polygonJson) }
        } else appState.draftWalkableRegions()
        regions.forEach { com.turn.fieldtest.core.validateSimpleWalkablePolygon(it) }
        persistSurveyPoints(context, regions, now, validateUnchanged = !surveyPointsOnly)
        // Saving survey spots never rewrites or validates unrelated, unchanged route geometry.
        if (surveyPointsOnly) return@withTransaction
        require(appState.venueName.isNotBlank()) { "Enter a venue name" }
        require(appState.floorName.isNotBlank()) { "Enter a floor name" }
        require(appState.floorWidthMetres > 0f && appState.floorHeightMetres > 0f) { "Enter valid floor dimensions" }
        if (appState.navigationNodes.isNotEmpty() || appState.navigationEdges.isNotEmpty()) {
            require(regions.isNotEmpty()) { "Draw a walkable area before saving navigation nodes" }
            val errors = appState.draftNavigationGraph().validationErrors()
            require(errors.isEmpty()) { errors.joinToString("; ") }
        }
        require(appState.navigationNodes.all { it.floorId == context.floorId } && appState.navigationEdges.all { it.floorId == context.floorId } && appState.destinations.all { it.floorId == context.floorId }) { "Navigation data belongs to a different floor" }
        require(appState.navigationNodes.all { node -> node.poiId == null || appState.destinations.any { it.id == node.poiId && it.xMetres == node.xMetres && it.yMetres == node.yMetres } }) { "Each destination must match its navigation node" }
        val previousVenue = requireNotNull(repositories.venues.venue(context.venueId))
        if (app.database.floorPlanDao().hasMeasurements(context.floorId, context.venueId)) {
            require(previousFloor.widthMetres.toFloat() == appState.floorWidthMetres &&
                previousFloor.heightMetres.toFloat() == appState.floorHeightMetres) { "Cannot rescale a floor with recorded measurements" }
        }
        repositories.venues.save(previousVenue.copy(name = appState.venueName.trim(), updatedAtEpochMillis = now))
        repositories.floorPlans.save(previousFloor.copy(
            name = appState.floorName.trim(), levelNumber = appState.floorLevel,
            widthMetres = if (previousFloor.widthMetres.toFloat() == appState.floorWidthMetres) previousFloor.widthMetres else appState.floorWidthMetres.toDouble(),
            heightMetres = if (previousFloor.heightMetres.toFloat() == appState.floorHeightMetres) previousFloor.heightMetres else appState.floorHeightMetres.toDouble(),
            updatedAtEpochMillis = now,
        ))
        val imageUri = appState.floorPlanContentUri
        if (imageUri == null) {
            repositories.floorPlans.deleteAsset(context.floorId)
        } else {
            val widthPixels = appState.floorPlanPixelWidth
            val heightPixels = appState.floorPlanPixelHeight
            val previousAsset = repositories.floorPlans.observeAsset(context.floorId).first()
            val a = appState.calibrationPoints.getOrNull(0)
            val b = appState.calibrationPoints.getOrNull(1)
            repositories.floorPlans.saveAsset(FloorPlanAssetEntity(
                id = previousAsset?.id ?: "ASSET-${context.floorId}",
                floorId = context.floorId,
                contentUri = imageUri,
                mimeType = appState.floorPlanMimeType ?: "image/*",
                pixelWidth = widthPixels,
                pixelHeight = heightPixels,
                calibrationImageX1 = a?.let { widthPixels?.times(it.x / appState.floorWidthMetres)?.toDouble() },
                calibrationImageY1 = a?.let { heightPixels?.times(1f - it.y / appState.floorHeightMetres)?.toDouble() },
                calibrationImageX2 = b?.let { widthPixels?.times(it.x / appState.floorWidthMetres)?.toDouble() },
                calibrationImageY2 = b?.let { heightPixels?.times(1f - it.y / appState.floorHeightMetres)?.toDouble() },
                calibrationDistanceMetres = if (a != null && b != null) MetricPoint(a.x.toDouble(), a.y.toDouble()).distanceTo(MetricPoint(b.x.toDouble(), b.y.toDouble())) else null,
                metresPerPixel = appState.floorPlanMetresPerPixel,
                importedAtEpochMillis = previousAsset?.takeIf { it.contentUri == imageUri }?.importedAtEpochMillis ?: now,
            ))
        }
        val anchorIds = appState.qrAnchors.map { it.id }.toSet()
        val savedAnchors = repositories.floorPlans.observeQrAnchors(context.floorId).first()
        savedAnchors.filter { it.enabled && it.anchorId !in anchorIds }.forEach { repositories.floorPlans.delete(it) }
        appState.qrAnchors.forEach { point ->
            val previous = savedAnchors.firstOrNull { it.anchorId == point.id }
            val anchor = previous ?: com.turn.fieldtest.data.local.QrAnchorEntity(
                id = "ANCHOR-${point.id}", floorId = context.floorId, anchorId = point.id,
                xMetres = point.metres.x.toDouble(), yMetres = point.metres.y.toDouble())
            repositories.floorPlans.save(anchor.copy(
                xMetres = if (anchor.xMetres.toFloat() == point.metres.x) anchor.xMetres else point.metres.x.toDouble(),
                yMetres = if (anchor.yMetres.toFloat() == point.metres.y) anchor.yMetres else point.metres.y.toDouble()))
        }
        val savedRegions = repositories.floorPlans.observeWalkableRegions(context.floorId).first().filter { it.enabled }
        val editedId=appState.editedRegionId ?: "REGION-${context.floorId}"
        val retainedRegionIds=appState.otherWalkableRegions.map {it.id}.toSet()+if(appState.draftWalkablePolygon.isNotEmpty()) setOf(editedId) else emptySet()
        savedRegions.filter {it.id !in retainedRegionIds}.forEach {repositories.floorPlans.delete(it)}
        if (appState.draftWalkablePolygon.isEmpty()) savedRegions.filter { it.id==editedId }.forEach { repositories.floorPlans.delete(it) }
        else repositories.floorPlans.save(WalkableRegionEntity(
            id = editedId, floorId = context.floorId,
            name = appState.editedRegionName,
            polygonJson = savedRegions.firstOrNull { it.id==editedId }?.takeIf { previous ->
                decodePolygon(previous.polygonJson).vertices.map { Offset(it.x.toFloat(), it.y.toFloat()) } == appState.draftWalkablePolygon.toList()
            }?.polygonJson ?: JsonArray(appState.draftWalkablePolygon.map {
                JsonObject(mapOf("x" to JsonPrimitive(it.x.toDouble()), "y" to JsonPrimitive(it.y.toDouble())))
            }).toString(), updatedAtEpochMillis = now,
        ))
        appState.otherWalkableRegions.forEach { require(it.floorId==context.floorId); repositories.floorPlans.save(it) }
        val savedWalls = repositories.floorPlans.observeWalls(context.floorId).first().filter { it.enabled }
        val retained = mutableSetOf<String>()
        appState.draftWalls.forEachIndexed { index, (start, end) ->
            require(start != end) { "Wall $index has zero length" }
            val previous = savedWalls.firstOrNull {
                it.id !in retained && it.startXMetres.toFloat() == start.x && it.startYMetres.toFloat() == start.y &&
                    it.endXMetres.toFloat() == end.x && it.endYMetres.toFloat() == end.y
            }
            val wall = previous ?: WallSegmentEntity(
                id = "WALL-${UUID.randomUUID()}", floorId = context.floorId,
                startXMetres = start.x.toDouble(), startYMetres = start.y.toDouble(),
                endXMetres = end.x.toDouble(), endYMetres = end.y.toDouble())
            retained += wall.id
            repositories.floorPlans.save(wall)
        }
        savedWalls.filter { it.id !in retained }.forEach { repositories.floorPlans.delete(it) }
        val navigation = app.database.navigationDao()
        navigation.clearEdges(context.floorId)
        navigation.removeNodes(context.floorId, appState.navigationNodes.map { it.id })
        navigation.removeDestinations(context.floorId, appState.destinations.map { it.id })
        navigation.saveDestinations(appState.destinations.toList())
        navigation.saveNodes(appState.navigationNodes.toList())
        navigation.saveEdges(appState.navigationEdges.toList())
    }

    private suspend fun persistSurveyPoints(
        context: ProjectContext,
        regions: List<com.turn.fieldtest.core.MetricPolygon>,
        now: Long,
        validateUnchanged: Boolean,
    ) {
        val points = appState.referencePoints.toList()
        val draftIds = points.map { it.id }.toSet()
        require(draftIds.size == points.size) { "Duplicate reference-point IDs" }
        val existing = repositories.floorPlans.observeReferencePoints(context.floorId).first().associateBy { it.id }
        val sessions = repositories.surveys.observeSessions(context.venueId).first().groupBy { it.referencePointId }
        val removed = existing.values.filter { it.id !in draftIds }
        require(removed.none { point -> sessions[point.id].orEmpty().any { it.completionStatus in setOf("COMPLETED", "LEGACY") } }) {
            "Cannot remove a spot with a completed Wi-Fi recording"
        }
        points.forEach { point ->
            val saved = existing[point.id]
            val samePosition = saved != null && saved.xMetres.toFloat() == point.metres.x && saved.yMetres.toFloat() == point.metres.y
            val position = if (samePosition && saved != null) MetricPoint(saved.xMetres, saved.yMetres)
                else MetricPoint(point.metres.x.toDouble(), point.metres.y.toDouble())
            val unchanged = samePosition && saved?.name == point.label
            if (validateUnchanged || !unchanged) require(regions.any { it.contains(position) }) {
                "${point.label} is outside walkable space. Check its location in Wi-Fi spots."
            }
            if (!unchanged) {
                require(saved != null || repositories.floorPlans.referencePoint(point.id) == null) {
                    "Reference point belongs to another floor"
                }
                require(saved == null || samePosition || sessions[point.id].isNullOrEmpty()) {
                    "${point.label} has Wi-Fi recordings. Add a new spot to use a different location."
                }
                repositories.floorPlans.save(ReferencePointEntity(point.id, context.floorId, point.label,
                    position.x, position.y, true, notes = saved?.notes, updatedAtEpochMillis = now))
            }
        }
        removed.forEach { repositories.floorPlans.delete(it) }
    }

    private fun liveMatcher(deviceOffset: Boolean = appState.deviceOffsetNormalization) = WeightedKnnWifiMatcher(
        WifiMatcherConfig(
            k = appState.knnK,
            minimumSharedBssids = 3,
            ignoreUnknownLiveBssids = true,
            missingRssiDbm = appState.missingRssi.toDouble(),
            normalization = if (deviceOffset) WifiNormalization.DEVICE_OFFSET else WifiNormalization.RAW,
        ),
    )

    private var surveyModelsVenueId: String? = null
    private var surveyDeviceModels: Set<String> = emptySet()

    /**
     * True when this phone's model differs from every phone that recorded the venue's fingerprints: its signal readings
     * sit at a different level, so the device-offset matching is used automatically (the Settings switch forces it on).
     */
    private suspend fun phoneDiffersFromSurvey(): Boolean {
        val venueId = (sessionContext ?: activeContext).venueId
        if (surveyModelsVenueId != venueId) {
            surveyDeviceModels = runCatching {
                repositories.surveys.observeSessions(venueId).first().map { it.deviceModel.trim() }.filter { it.isNotEmpty() }.toSet()
            }.getOrDefault(emptySet())
            surveyModelsVenueId = venueId
        }
        return surveyDeviceModels.isNotEmpty() && surveyDeviceModels.none { it.equals(Build.MODEL.trim(), ignoreCase = true) }
    }

    /** A fresh scan the floor vote could not use (out of the building, no Wi-Fi map, no new measurements) breaks any agreeing run. */
    private fun skippedFreshScan(batch: WifiScanBatch) { if (batch.isIndependentFreshScan) floorCoordinator?.onWifiScanSkipped() }

    private suspend fun processLiveWifiBatch(batch: WifiScanBatch) {
        val positioningSession = activePositioningSession ?: return
        liveHealth.onScan(System.currentTimeMillis(), batch.isIndependentFreshScan)
        // Building presence: until confirmed, or out of the building, scans neither correct nor re-fix.
        // The k-NN match is computed off the main thread; the live match below reuses this result when it would use
        // the same readings and fingerprints.
        var presenceRssi: Map<String, Double>? = null
        var presenceMatch: WifiMatchResult? = null
        val deviceOffset = appState.deviceOffsetNormalization || phoneDiffersFromSurvey()
        presence?.takeIf { batch.isIndependentFreshScan && it.active }?.let { tracker ->
            val aps = batch.accessPoints.map { it.bssid to it.rssiDbm }
            val best = runCatching {
                val rssi = aps.associate { it.first.lowercase() to it.second.toDouble() }
                val matcher = liveMatcher(deviceOffset)
                val fingerprints = cachedPilotFingerprints()
                // The known networks come from every floor of the building, but the match only from the session's
                // floors. With no Wi-Fi spots recorded on those floors there is nothing to match, and every scan would
                // count as "outside": the building's own networks being heard (checked by the tracker) must decide.
                if (fingerprints.isEmpty()) return@runCatching 0.0
                val result = withContext(Dispatchers.Default) { matcher.match(rssi, fingerprints, CoreWifiFreshness.FRESH) }
                presenceRssi = rssi; presenceMatch = result
                result.neighbours.minOfOrNull { it.distance }
            }.getOrNull()
            tracker.onScan(aps, best)?.let { applyPresence(it) }
            tracker.lastScan?.let { appState.presenceDetail = "Building Wi-Fi: ${it.describe()}" }
        }
        if (appState.outOfBuilding) { skippedFreshScan(batch); return }
        val freshness = when {
            batch.isIndependentFreshScan -> CoreWifiFreshness.FRESH
            else -> CoreWifiFreshness.CACHED
        }
        val fingerprints = cachedPilotFingerprints()
        if (fingerprints.isEmpty()) {
            skippedFreshScan(batch)
            appState.realWifiPosition = null
            appState.realWifiFixEpochMillis = null
            appState.realWifiEvidenceStatus = "No Wi-Fi recorded on this floor yet · Wi-Fi can't correct your position"
            appState.realLiveStatus = "No Wi-Fi recorded on this floor yet — record Wi-Fi at one or more spots first (Tools → Record Wi-Fi)"
            return
        }
        val matcher = liveMatcher(deviceOffset)
        val otherMatcher = liveMatcher(!deviceOffset)
        val matchStarted = System.currentTimeMillis()
        val eligibleAps = liveWifiEvidence.consume(batch)
        if (freshness == CoreWifiFreshness.FRESH && eligibleAps.isEmpty()) {
            skippedFreshScan(batch)
            appState.realWifiEvidenceStatus = "No new post-request AP measurements · correction not applied"
            appState.realLiveStatus = appState.realWifiEvidenceStatus
            return
        }
        // Handle cached broadcasts before matching: an empty match would otherwise blank the neighbour IDs and
        // distance shown, and saved at checkpoints, next to the still-current Wi-Fi position.
        if (freshness != CoreWifiFreshness.FRESH) {
            particleFilter?.correctWithWifi(WifiMatchResult.noEstimate(freshness))
            appState.realWifiEvidenceStatus = "Cached/stale broadcast · correction not applied"
            appState.lastCorrectionType = "cached Wi-Fi result ignored"
            appState.realLiveStatus = "Cached/stale Wi-Fi retained for diagnostics; fusion was not corrected"
            return
        }
        val liveRssi = eligibleAps.associate { it.bssid.lowercase() to it.rssiDbm.toDouble() }
        val reusable = presenceMatch?.takeIf { presenceRssi == liveRssi }
        val pilotMap = currentPilotMap()
        // The match and the walkability checks on its result are computed off the main thread.
        val computed = withContext(Dispatchers.Default) {
            val result = reusable ?: matcher.match(liveRssiByBssid = liveRssi, fingerprints = fingerprints, freshness = freshness)
            val position = result.estimatedPosition
            val floorId = result.estimatedFloorId
            val walkable = if (position != null && floorId != null) pilotMap.floors[floorId]?.isWalkable(position) == true else null
            // Diagnostics always carry both distances: the other normalization is matched only to be logged.
            val other = runCatching { otherMatcher.match(liveRssiByBssid = liveRssi, fingerprints = fingerprints, freshness = freshness) }.getOrNull()
            Triple(result, walkable, other)
        }
        val match = computed.first
        val meanWalkable = computed.second
        run {
            fun text(result: WifiMatchResult?) = result?.weightedMatchDistance?.takeIf(Double::isFinite)?.let { "%.2f dB".format(it) } ?: "no match"
            val (raw, offset) = if (deviceOffset) computed.third to match else match to computed.third
            appState.realWifiNormalizationNote = "raw ${text(raw)} · offset ${text(offset)} · using ${if (deviceOffset) "offset" else "raw"}" +
                (if (deviceOffset && !appState.deviceOffsetNormalization) " (this phone differs from the survey phone)" else "")
        }
        // The "Wi-Fi" ghost marker: where this fresh match puts the user, on its floor.
        val ghostFloor = match.estimatedFloorId ?: match.floorEvidence?.floorId
        val ghostPosition = match.estimatedPosition
        if (ghostFloor != null && ghostPosition != null) appState.wifiGhost = WifiGhost(ghostFloor, ghostPosition.toUiOffset(), System.currentTimeMillis())
        appState.realNearestFingerprintIds = match.neighbours.map {
            it.referencePointId.substringBefore("::")
        }.distinct()
        appState.realWifiMatchDistance = match.weightedMatchDistance.takeIf(Double::isFinite)
        liveHealth.onMatch(System.currentTimeMillis(), match.neighbours.maxOfOrNull { it.sharedBssidCount } ?: 0, match.weightedMatchDistance)
        appState.realWifiNeighbourDetails = match.neighbours.map {
            "${it.referencePointId}: %.1f dB · %.0f%% weight · ${it.sharedBssidCount} shared APs".format(it.distance, it.weight * 100)
        }

        // An ambiguous match, or one whose average falls off the walkable map, cannot place a lost filter, but its
        // neighbours still say which of the current particles fit: reweight only. The gates below stay for init and relocalise.
        val tracking = particleFilter?.takeIf { !it.isLost && !userRelocalizePending }
        val meanOffMap = match.estimatedPosition != null && match.estimatedFloorId != null &&
            meanWalkable == false
        // No barometer: Wi-Fi floor identity is the main floor switch (two agreeing scans, or one after a stairs/lift cue).
        val switchCoordinator = floorCoordinator
        if (tracking != null && switchCoordinator != null && !match.unlikeDatabase) {
            val switched = withContext(Dispatchers.Default) {
                switchCoordinator.onWifiFloorEvidence(match.floorEvidence, tracking, android.os.SystemClock.elapsedRealtimeNanos(),
                    routeTargetFloorId = routeLinkTarget(tracking))
            }
            drainFloorEvents()
            publishFloorDiagnostics()
            if (switched?.accepted == true) {
                val floorName = sessionFloorName(switched.summary?.floorId)
                appState.realWifiPosition = null
                appState.realWifiFixEpochMillis = null
                appState.lastCorrectionType = "Wi-Fi floor change"
                appState.realWifiEvidenceStatus = "Wi-Fi: you're on $floorName · moved through the nearest stairs or lift; position is approximate"
                appState.realLiveStatus = appState.realWifiEvidenceStatus
                updateRealParticleUi()
                return
            }
        } else switchCoordinator?.onWifiScanSkipped() // a scan the floor vote cannot use breaks any run of agreeing scans
        // Few spots per floor: the spots look alike, so the position is ambiguous, but the floor can still be clear.
        // That floor is Wi-Fi floor evidence (through the coordinator's usual gates and the Wi-Fi floor switch); the
        // position is only reweighted within the floor, never jumped.
        val floorOnly = match.takeIf { it.spatiallyAmbiguous && !it.unlikeDatabase }?.floorOnly()
        if (tracking != null && floorOnly != null) {
            val coordinator = floorCoordinator
            val floorName = sessionFloorName(floorOnly.estimatedFloorId)
            val leading = tracking.summary()?.floorId
            val result = withContext(Dispatchers.Default) {
                if (coordinator == null || floorOnly.estimatedFloorId == leading)
                    tracking.correctWithWifi(floorOnly, preserveFloorWeights = coordinator != null, reweightOnly = true)
                else coordinator.correctWithWifi(tracking, floorOnly, android.os.SystemClock.elapsedRealtimeNanos())
            }
            drainFloorEvents()
            appState.realWifiPosition = null
            appState.realWifiFixEpochMillis = null
            appState.realWifiFloorId = floorOnly.estimatedFloorId
            appState.lastCorrectionType = when (result.kind) {
                WifiCorrectionKind.GLOBAL_RELOCALIZATION -> "Wi-Fi floor change"
                WifiCorrectionKind.APPLIED -> "Wi-Fi floor known · reweight only"
                else -> "Wi-Fi floor known · waiting"
            }
            appState.realWifiEvidenceStatus = when (result.kind) {
                WifiCorrectionKind.GLOBAL_RELOCALIZATION -> "Wi-Fi: you're on $floorName · moved there; position within the floor is approximate (few Wi-Fi spots)"
                WifiCorrectionKind.DEFERRED_CROSS_FLOOR -> "Wi-Fi: you're likely on $floorName · waiting for confirmation; position within the floor unknown"
                WifiCorrectionKind.APPLIED -> "Wi-Fi: you're on $floorName · position within the floor unknown (spots look alike), so it only nudges the dot"
                else -> "Wi-Fi: floor looks like $floorName · position within the floor unknown (spots look alike)"
            }
            appState.realLiveStatus = appState.realWifiEvidenceStatus
            if (result.kind == WifiCorrectionKind.GLOBAL_RELOCALIZATION) appState.relocalizationCount += 1
            updateRealParticleUi()
            return
        }
        if (tracking != null && !match.unlikeDatabase && match.neighbours.isNotEmpty() && (match.spatiallyAmbiguous || meanOffMap)) {
            val result = withContext(Dispatchers.Default) {
                tracking.correctWithWifi(match, preserveFloorWeights = floorCoordinator != null, reweightOnly = true)
            }
            appState.realWifiPosition = null
            appState.realWifiFixEpochMillis = null
            appState.lastCorrectionType = if (result.kind == WifiCorrectionKind.APPLIED) "Wi-Fi reweight only" else "confidence degraded"
            appState.realWifiEvidenceStatus = (if (match.spatiallyAmbiguous) ambiguousWifiText(match)
                else "Wi-Fi average falls outside walkable space") + " · used to reweight the current position only"
            appState.realLiveStatus = appState.realWifiEvidenceStatus
            updateRealParticleUi()
            return
        }

        if (match.estimatedPosition == null || match.estimatedFloorId == null || match.unlikeDatabase || match.spatiallyAmbiguous) {
            appState.lastCorrectionType = "confidence degraded"
            appState.realWifiPosition = null
            appState.realWifiFixEpochMillis = null
            appState.realWifiEvidenceStatus = when {
                match.spatiallyAmbiguous -> ambiguousWifiText(match) + " · correction not applied"
                match.estimatedPosition == null -> "Insufficient shared APs: need at least 3 per candidate · correction not applied"
                else -> "Fresh scan unlike saved fingerprints · correction not applied"
            }
            appState.realLiveStatus = appState.realWifiEvidenceStatus
            return
        }

        if (meanWalkable != true) {
            appState.realWifiPosition = null
            appState.realWifiFixEpochMillis = null
            appState.realWifiEvidenceStatus = "Wi-Fi average falls outside walkable space · correction not applied"
            appState.realLiveStatus = appState.realWifiEvidenceStatus
            return
        }
        appState.realWifiPosition = match.estimatedPosition.toUiOffset()
        appState.realWifiFloorId = match.estimatedFloorId
        appState.realWifiUncertaintyMetres = match.uncertaintyRadiusMetres
        appState.realWifiFixEpochMillis = batch.receivedAtEpochMillis
        val coordinator = floorCoordinator
        val wifiNowNanos = android.os.SystemClock.elapsedRealtimeNanos()
        if (coordinator != null) appendWifiFix(match.estimatedFloorId, match.estimatedPosition.toUiOffset())
        else appState.realWifiFixes = (appState.realWifiFixes + match.estimatedPosition.toUiOffset()).takeLast(MAX_TRAIL_POINTS)
        appState.realWifiEvidenceStatus = "Fresh Wi-Fi match · ${eligibleAps.size} new APs · ${match.neighbours.size} competitive reference points"
        val prior = particleFilter?.summary()
        if (particleFilter == null || particleFilter?.isLost == true) {
            if (match.confidence < 0.55 || match.floorAgreement < 0.7) {
                appState.realLiveStatus = "Wi-Fi fix is ambiguous; waiting for stronger position/floor evidence"
                return
            }
            // Multi-floor: after a lost filter, Wi-Fi may rebuild the cloud on another floor only with confirmation.
            if (coordinator != null && !coordinator.allowWifiInit(match, wifiNowNanos, userRelocalizePending)) {
                drainFloorEvents()
                appState.realLiveStatus = wifiSuggestsFloorText(sessionFloorName(match.estimatedFloorId))
                return
            }
            val filter = ParticleFilter(
                metricMap = currentPilotMap(),
                config = ParticleFilterConfig.live(appState.particleCount),
                seed = positioningSession.startedAtEpochMillis,
                floorTopology = sessionTopology(),
            )
            runCatching {
                withContext(Dispatchers.Default) { filter.initialize(
                    AbsoluteFix(
                        position = match.estimatedPosition,
                        floorId = match.estimatedFloorId,
                        source = AbsoluteFixSource.WIFI,
                    ),
                    positionStdMetres = (match.uncertaintyRadiusMetres / 2.0).coerceIn(0.35, 4.0),
                ) }
            }.onFailure { failure ->
                appState.realLiveStatus = "Wi-Fi fix lies outside configured walkable geometry: ${failure.message}"
                return
            }
            particleFilter = filter; lastLiveMagneticObservation = null
            if (coordinator != null && match.estimatedFloorId in coordinator.topology.levels) {
                coordinator.onAbsoluteFix(match.estimatedFloorId,
                    if (userRelocalizePending) com.turn.fieldtest.core.FloorFixSource.USER_RELOCALIZE
                    else com.turn.fieldtest.core.FloorFixSource.WIFI_INIT, wifiNowNanos)
                drainFloorEvents()
            }
            userRelocalizePending = false
            val availableSteps = if (
                sensorSource.state.value.selectedStepSource == TurnSensorType.STEP_DETECTOR
            ) setOf(StepSource.STEP_DETECTOR) else emptySet()
            if (rawPdrTracker == null) {
                rawPdrTracker = PdrTracker(
                initialPosition = match.estimatedPosition,
                initialHeadingRadians = mapHeadingRadians(),
                stepProcessor = StepProcessor(availableSteps),
                strideModel = StrideModel(appState.strideMetres.toDouble()),
                adaptToCadence = true,
            )
                rawPdrFloorId = match.estimatedFloorId
                appState.realRawPdrPosition = match.estimatedPosition.toUiOffset()
                appState.realRawPdrTrail = listOf(match.estimatedPosition.toUiOffset())
                multiFloorRawPdrTrail = appState.realRawPdrTrail
            } else {
                appState.relocalizationCount += 1
            }
            appState.realLiveInitialized = true
            appState.lastCorrectionType = if (appState.relocalizationCount > 0) "globally relocalized" else "first confident Wi-Fi fix"
            appState.realLiveStatus = "Wi-Fi found your position — start walking"
            appState.presenceBanner = null
            // Only a session that was waiting for Wi-Fi was initialised by it; a later relocalisation of a
            // manual start is recorded as a correction event and must not rewrite how the session began.
            if (positioningSession.initializationType == "WAITING_FOR_FRESH_WIFI") {
                activePositioningSession = positioningSession.copy(
                    initialFloorId = match.estimatedFloorId,
                    initializationType = "FRESH_WIFI",
                ).also { repositories.positioning.saveSession(it) }
            }
        } else {
            // A healthy cloud jumps to a distant match only once a second scan agrees; until then the scan only reweights.
            // A jump to another floor is already gated by the floor coordinator's own count of agreeing scans.
            // Two confident scans agreeing on a spot more than 6 m away re-centre most of the cloud there (sensor-resetting
            // MCL); standing still, only a confident scan that agrees with the previous one may correct at all.
            val crossFloor = coordinator != null && prior != null && match.estimatedFloorId != prior.floorId
            val stationary = stationaryNow()
            val gate = if (crossFloor) com.turn.fieldtest.core.WifiGateDecision.CORRECT
                else wifiRelocalizationGate.decide(match, prior, userRequested = userRelocalizePending || appState.liveOffMap,
                    stationary = stationary, geometry = currentPilotMap().floors[match.estimatedFloorId])
            if (gate == com.turn.fieldtest.core.WifiGateDecision.IGNORE) {
                appState.lastCorrectionType = "standing still · Wi-Fi waits for an agreeing scan"
                appState.realWifiEvidenceStatus += " · you're standing still, waiting for a second scan to agree"
                appState.realLiveStatus = appState.realWifiEvidenceStatus
                return
            }
            val correction = withContext(Dispatchers.Default) {
                val filter = requireNotNull(particleFilter)
                when (gate) {
                    com.turn.fieldtest.core.WifiGateDecision.HOLD ->
                        filter.correctWithWifi(match, preserveFloorWeights = coordinator != null, reweightOnly = true)
                    com.turn.fieldtest.core.WifiGateDecision.RECENTRE -> if (filter.recentreOnWifi(match)) {
                        WifiCorrectionResult(WifiCorrectionKind.GLOBAL_RELOCALIZATION, true, 0.0, filter.summary())
                            .also { coordinator?.onWifiCorrection(prior, it, wifiNowNanos) }
                    } else coordinator?.correctWithWifi(filter, match, wifiNowNanos) ?: filter.correctWithWifi(match)
                    // Multi-floor: the coordinator gates cross-floor relocalisation and records it as an absolute fix.
                    else -> coordinator?.correctWithWifi(filter, match, wifiNowNanos) ?: filter.correctWithWifi(match)
                }
            }
            if (gate == com.turn.fieldtest.core.WifiGateDecision.HOLD)
                appState.realWifiEvidenceStatus += " · possible position jump, waiting for a second scan to agree"
            // Wi-Fi track heading: consistent fixes moving another way than the steps correct the heading bias.
            if (gate != com.turn.fieldtest.core.WifiGateDecision.HOLD && !crossFloor && match.confidence >= 0.4) {
                wifiTrackHeading.onWifiFix(match.estimatedPosition)?.let { delta ->
                    withContext(Dispatchers.Default) { particleFilter?.shiftHeadingBias(delta) }
                    appState.lastHeadingCorrection = String.format(java.util.Locale.ROOT, "Wi-Fi track turned the heading %+.0f°", Math.toDegrees(delta))
                }
            } else if (crossFloor) wifiTrackHeading.reset()
            drainFloorEvents()
            if (correction.kind == WifiCorrectionKind.GLOBAL_RELOCALIZATION) {
                appState.relocalizationCount += 1
            }
            appState.lastCorrectionType = when (correction.kind) {
                WifiCorrectionKind.APPLIED -> "fresh Wi-Fi correction"
                WifiCorrectionKind.GLOBAL_RELOCALIZATION -> "globally relocalized"
                WifiCorrectionKind.FILTER_LOST -> "filter lost"
                WifiCorrectionKind.IGNORED_NO_ESTIMATE -> "Wi-Fi produced no estimate"
                WifiCorrectionKind.IGNORED_NOT_FRESH -> "cached Wi-Fi result ignored"
                // Only a multi-floor filter returns this (single-floor sessions never build one).
                WifiCorrectionKind.DEFERRED_CROSS_FLOOR -> "Wi-Fi suggests another floor · waiting for more evidence"
            }
            appState.realLiveStatus = when (correction.kind) {
                WifiCorrectionKind.APPLIED -> "Fresh Wi-Fi corrected particle weights"
                WifiCorrectionKind.GLOBAL_RELOCALIZATION -> "Strong distant Wi-Fi match globally relocalized the filter"
                WifiCorrectionKind.FILTER_LOST -> "Particle filter lost; request Wi-Fi or re-anchor"
                WifiCorrectionKind.DEFERRED_CROSS_FLOOR -> wifiSuggestsFloorText(sessionFloorName(match.estimatedFloorId))
                else -> appState.lastCorrectionType
            }
        }
        if (particleFilter?.summary() != null && appState.lastCorrectionType in listOf(
                "first confident Wi-Fi fix", "fresh Wi-Fi correction", "globally relocalized")) {
            appState.realLastWifiCorrectionEpochMillis = batch.receivedAtEpochMillis
            appState.liveOffMap = false
        }
        updateRealParticleUi()
        persistWifiEstimate(
            session = requireNotNull(activePositioningSession),
            matchPosition = match.estimatedPosition,
            floorId = match.estimatedFloorId,
            confidence = match.confidence,
            uncertainty = match.uncertaintyRadiusMetres,
            neighbourIds = appState.realNearestFingerprintIds,
            wifiAgeMillis = batch.newestResultAgeMillis,
            latencyMillis = System.currentTimeMillis() - matchStarted,
            prior = prior?.position,
        )
    }

    /** Fingerprints of the running session, read once instead of on every live Wi-Fi batch; cleared after a survey. */
    private var fingerprintCache: Pair<Pair<String, Set<String>>, List<WifiFingerprint>>? = null

    private suspend fun cachedPilotFingerprints(): List<WifiFingerprint> {
        val context = sessionContext ?: activeContext
        val key = context.venueId to (sessionBuilding?.floorIds ?: setOf(context.floorId))
        fingerprintCache?.takeIf { it.first == key }?.let { return it.second }
        return loadPilotFingerprints().also { fingerprintCache = key to it }
    }

    private suspend fun loadPilotFingerprints(): List<WifiFingerprint> {
        // The session's start floor, not the displayed one (which follows the confirmed floor in multi-floor sessions).
        val context = sessionContext ?: activeContext
        val floorIds = sessionBuilding?.floorIds ?: setOf(context.floorId)
        val rows = repositories.surveys.matchingFingerprints(context.venueId)
        return rows.groupBy { it.referencePointId }.mapNotNull { (referencePointId, pointRows) ->
            val point = repositories.floorPlans.referencePoint(referencePointId)?.takeIf { it.floorId in floorIds } ?: return@mapNotNull null
            val vector = pointRows.groupBy { it.bssid.lowercase() }.mapValues { (_, bssidRows) ->
                bssidRows.map { it.medianRssiDbm }.sorted().let(::median)
            }
            WifiFingerprint(
                referencePointId = referencePointId,
                floorId = point.floorId,
                position = MetricPoint(point.xMetres, point.yMetres),
                rssiByBssid = vector,
            )
        }
    }

    private fun currentPilotMap(): MetricMap = requireNotNull(sessionMap) { "No saved session map" }

    private suspend fun persistWifiEstimate(
        session: PositioningSessionEntity,
        matchPosition: MetricPoint,
        floorId: String,
        confidence: Double,
        uncertainty: Double,
        neighbourIds: List<String>,
        wifiAgeMillis: Long?,
        latencyMillis: Long,
        prior: MetricPoint?,
    ) {
        val now = System.currentTimeMillis()
        val sequence = liveEstimateSequence++
        val neighboursJson = JsonArray(neighbourIds.map(::JsonPrimitive)).toString()
        repositories.positioning.saveEstimate(
            PositionEstimateEntity(
                id = "EST-${session.id}-$sequence-WIFI",
                positioningSessionId = session.id,
                sequence = sequence,
                method = "WIFI_ONLY",
                floorId = floorId,
                xMetres = matchPosition.x,
                yMetres = matchPosition.y,
                confidenceRadiusMetres = uncertainty.takeIf(Double::isFinite),
                confidenceScore = confidence,
                floorConfidence = appState.realLiveFloorConfidence,
                nearestFingerprintIdsJson = neighboursJson,
                wifiResultAgeMillis = wifiAgeMillis,
                stepCount = appState.realLiveStepCount,
                timestampEpochMillis = now,
                latencyMillis = latencyMillis,
                status = appState.lastCorrectionType,
            ),
            CorrectionEventEntity(
                id = "COR-${UUID.randomUUID()}",
                positioningSessionId = session.id,
                floorId = floorId,
                type = appState.lastCorrectionType.uppercase().replace(' ', '_'),
                sourceId = neighbourIds.firstOrNull(),
                priorXMetres = prior?.x,
                priorYMetres = prior?.y,
                correctedXMetres = appState.realLivePosition?.x?.toDouble(),
                correctedYMetres = appState.realLivePosition?.y?.toDouble(),
                accepted = particleFilter?.summary() != null && appState.lastCorrectionType in listOf(
                    "first confident Wi-Fi fix", "fresh Wi-Fi correction", "globally relocalized"),
                globalRelocalization = appState.lastCorrectionType == "globally relocalized",
                timestampEpochMillis = now,
            ),
        )
        particleFilter?.summary()?.let { summary ->
            repositories.positioning.saveEstimate(
                PositionEstimateEntity(
                    id = "EST-${session.id}-$sequence-FUSED",
                    positioningSessionId = session.id,
                    sequence = sequence,
                    method = "FUSED",
                    floorId = summary.floorId,
                    xMetres = summary.position.x,
                    yMetres = summary.position.y,
                    headingRadians = mapHeadingRadians(),
                    confidenceRadiusMetres = summary.uncertaintyRadiusMetres,
                    confidenceScore = summary.confidence,
                    floorConfidence = summary.floorConfidence,
                    particleSpreadMetres = summary.spatialSpreadMetres,
                    nearestFingerprintIdsJson = neighboursJson,
                    wifiResultAgeMillis = wifiAgeMillis,
                    stepCount = appState.realLiveStepCount,
                    timestampEpochMillis = now,
                    latencyMillis = latencyMillis,
                    status = appState.lastCorrectionType,
                ),
            )
        }
    }

    private suspend fun finishActiveLive(reason: String) {
        if (activePositioningSession == null) return
        liveScanJob?.cancel()
        liveScanJob = null
        arrivalAutoEnd?.cancel(); appState.resetArrival()
        appState.liveRunning = false
        appState.realLiveStatus = reason
        appState.headingChoiceConfirmed = false
        appState.pickingHeading = false
        appState.realHeadingAligned = false
        appState.realHeadingSampleEpochMillis = null
        appState.realHeadingStatus = "Navigation stopped · choose your starting direction before the next walk"
        // Tracking stopped at the first attempt; a later "Retry saving" must not move the recorded end time.
        val endedAt = liveEndedAtEpochMillis ?: System.currentTimeMillis().also { liveEndedAtEpochMillis = it }
        try {
            app.database.withTransaction {
                activeSensorSession?.let { repositories.positioning.saveSensorSession(it.copy(endedAtEpochMillis = endedAt)) }
                activePositioningSession?.let { repositories.positioning.saveSession(it.copy(endedAtEpochMillis = endedAt)) }
                activePositioningSession?.let { session ->
                    repositories.evaluation.observeRuns(session.venueId).first().firstOrNull { it.id == "TEST-${session.id}" }
                        ?.let { repositories.evaluation.saveRun(it.copy(endedAtEpochMillis = endedAt)) }
                }
            }
        } catch (error: Exception) {
            appState.liveCloseFailed = true
            appState.realLiveStatus = "Couldn't save the end of this navigation: ${error.message}. Tap Retry saving before switching floors."
            return
        }
        liveEndedAtEpochMillis = null
        appState.liveCloseFailed = false
        appState.clearRoute(); appState.routeStatus = "Navigation stopped"
        // You have walked away from it: the next walk must not start back at this walk's start.
        appState.manualStartPoint = null
        appState.realLiveInitialized = false; appState.realLivePosition = null
        resetLiveDisplayState()
        activeSensorSession = null
        activePositioningSession = null
        sessionMap = null
        appState.sessionLocked = false
        particleFilter = null; lastLiveMagneticObservation = null
        rawPdrTracker = null
        val followedFloor = appState.activeProject?.takeIf { floorCoordinator != null && it != sessionContext }
        clearMultiFloorSession()
        // The display followed another floor: the start floor's known start and selections do not apply there.
        if (followedFloor != null) appState.clearSelectionsFromOtherFloor()
        // The display followed another floor: its survey badges and magnetic coverage were not loaded on the way.
        followedFloor?.let { floor -> viewModelScope.launch {
            runCatching { refreshSurveyProgress(floor) }
            runCatching { refreshMagneticCoverage(floor) }
        } }
    }

    /** Clears what a finished walk left on screen, so the next one never starts with the old trail, cloud or Wi-Fi marker. */
    private fun resetLiveDisplayState() {
        appState.realFusedTrail = emptyList()
        appState.realParticleCloud = emptyList()
        appState.wifiGhost = null
        appState.realWifiPosition = null
        appState.liveEstimateEpochMillis = null
        appState.lastHeadingCorrection = null
        appState.pickingTruth = false
        appState.pickingHereNotice = null
    }

    /** Forgets the frozen session building (also after a failed start); single-floor sessions only reset nulls. */
    private fun clearMultiFloorSession() {
        sessionBuilding = null
        sessionContext = null
        sessionGraph = null
        sessionGraphs = emptyMap()
        sessionMagneticMaps = emptyMap()
        floorCoordinator = null
        floorEventLog.reset()
        resetLiveDisplayState()
        sessionRouter = null
        liveTrailsByFloor.clear()
        multiFloorRawPdrTrail = emptyList()
        userRelocalizePending = false
        appState.liveFloorTracking = null
        appState.liveDestination = null
        appState.liveSessionKey = null
        appState.sessionFloorSources = null
        presence = null
        sensorSource.setLiftMotionSampling(false)
        appState.outOfBuilding = false; appState.presenceBanner = null; appState.presenceHint = null
        appState.presenceRetry = false; wifiScanner.setUrgentPacing(false); urgentScanning = false
        motionGate.reset(); straightWalk.reset(); wifiTrackHeading.reset(); compassGate.reset(); lastDrawnPosition = null; liveHeadingBiasRadians = 0.0
        appState.floorLinkNotice = null; appState.liveOffMap = false; appState.pickingHere = false; appState.liveLastKnown = false
    }

    /**
     * Drains the coordinator's events, keeps the latest for diagnostics and persists them to floor_transition_events
     * off the main thread (plan Step 10). Events before the session row exists (CONFIG) are held and written with
     * the first drain after it is saved. A failed write is logged and never stops tracking.
     */
    private fun drainFloorEvents() {
        val events = floorCoordinator?.drainEvents().orEmpty()
        events.lastOrNull()?.let { lastFloorEvent = it }
        if (floorCoordinator == null) return
        // A floor change (or a rejected one): scan again soon, at survey pacing within Android's budget.
        if (appState.liveRunning && events.any { it.type in BURST_EVENTS } && wifiScanner.allowBurst()) liveScanWake.trySend(Unit)
        // A floor change that was not followed: name the link to look at (off, or too far from where you were).
        if (events.any { it.type == com.turn.fieldtest.core.FloorTrackingEventType.REJECTED }) sessionBuilding?.let { b ->
            val floorId = floorCoordinator?.confirmedFloorId ?: return@let
            appState.floorLinkNotice = com.turn.fieldtest.core.rejectedLinkHint(floorId, particleFilter?.summary(floorId)?.position,
                b.links, b.excluded, b.names)
        }
        val rows = floorEventLog.add(events, activePositioningSession?.id, System.currentTimeMillis(),
            android.os.SystemClock.elapsedRealtimeNanos())
        if (rows.isEmpty()) return
        val dao = app.database.floorTransitionEventDao()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { dao.insert(rows) }
                .onFailure {
                    android.util.Log.w("TURN", "Could not save ${rows.size} floor events", it)
                    withContext(Dispatchers.Main) { appState.floorEventSaveFailures += 1 }
                }
        }
    }

    /** An ambiguous Wi-Fi match: says whether the floor is still known, rather than a generic "ambiguous". */
    private fun ambiguousWifiText(match: WifiMatchResult): String = match.floorEvidence?.takeIf { it.clear }
        ?.let { "Wi-Fi: floor looks like ${sessionFloorName(it.floorId)}, but the position within it is unknown (the Wi-Fi spots look alike)" }
        ?: "Wi-Fi can't tell where you are: several distant Wi-Fi spots match equally"

    private fun sessionFloorName(floorId: String?): String = floorId?.let { id ->
        sessionBuilding?.names?.get(id) ?: appState.projects.firstOrNull { it.floorId == id }?.floorName
    } ?: "another floor"

    /** The topology for a new filter: the session's only when floor tracking is active (I1). */
    private fun sessionTopology(): com.turn.fieldtest.core.FloorTopology =
        floorCoordinator?.let { sessionBuilding?.topology } ?: com.turn.fieldtest.core.FloorTopology.NONE

    /** Adds a Wi-Fi fix to [floorId]'s trail in a multi-floor session; shown when that floor is displayed. */
    private fun appendWifiFix(floorId: String, point: Offset) {
        val trails = liveTrailsByFloor[floorId] ?: FloorTrails()
        val wifi = (trails.wifi + point).takeLast(MAX_TRAIL_POINTS)
        liveTrailsByFloor[floorId] = trails.copy(wifi = wifi)
        if (appState.activeProject?.floorId == floorId) appState.realWifiFixes = wifi
    }

    /**
     * Shows the confirmed floor (plan Step 8, invariant I3): swaps the displayed map to [floorId] from the frozen
     * session building, with no database access and no live reset, then publishes that floor's trails.
     */
    private fun followLiveFloor(floorId: String) {
        val building = sessionBuilding ?: return
        val saved = building.floorMaps[floorId] ?: return
        applyFloorDisplay(saved, ProjectContext(saved.venue.id, floorId))
        val trails = liveTrailsByFloor[floorId] ?: FloorTrails()
        appState.realFusedTrail = trails.fused
        appState.realWifiFixes = trails.wifi
        // Raw PDR has no floor model: it stays in its start floor's frame.
        appState.realRawPdrTrail = if (floorId == rawPdrFloorId) multiFloorRawPdrTrail else emptyList()
    }

    /**
     * Publishes the filter's estimate. [fresh] is false for the 1 Hz floor housekeeping tick of multi-floor sessions,
     * which refreshes the floor decision without counting as a new position estimate.
     */
    private var lastDrawnFloorId: String? = null

    /** Standing still, the drawn dot ignores changes under 0.5 m (DisplayDeadband); walking, it follows the estimate. */
    private fun drawnPosition(estimate: MetricPoint): MetricPoint =
        com.turn.fieldtest.core.DisplayDeadband.apply(lastDrawnPosition, estimate, stationaryNow()).also { lastDrawnPosition = it }

    private suspend fun updateRealParticleUi(fresh: Boolean = true) {
        // Keep the arrival view on its confirmed floor while the user decides what to do next.
        if (appState.arrival != null) return
        val filter = particleFilter ?: return
        floorCoordinator?.let { updateMultiFloorParticleUi(filter, it, fresh); return }
        // The summary and the cloud subset scan every particle: computed off the main thread (the caller holds
        // eventMutex, so nothing else changes the filter meanwhile) and published here.
        val (summary, headingBias, cloud) = withContext(Dispatchers.Default) {
            val s = filter.summary()
            val subset = if (s == null) emptyList() else filter.particles
                .let { all -> all.filterIndexed { index, _ -> index % (all.size / 100).coerceAtLeast(1) == 0 } }
                .take(100)
                .map { it.position.toUiOffset() }
            Triple(s, filter.headingBias(), subset)
        }
        if (particleFilter !== filter) return
        if (summary == null) {
            appState.realLiveInitialized = false
            appState.realLivePosition = null
            appState.realParticleCloud = emptyList()
            appState.realLiveConfidence = 0.0
            appState.realLiveFloorConfidence = 0.0
            appState.realLiveUncertaintyMetres = null
            appState.clearRoute(); appState.routeStatus = "Position lost · request a fresh fix"
            appState.realLiveStatus = "Filter lost; request a fresh Wi-Fi fix"
            return
        }
        appState.realLiveInitialized = true
        liveHeadingBiasRadians = headingBias
        appState.realLivePosition = drawnPosition(summary.position).toUiOffset()
        if (fresh) appState.liveEstimateEpochMillis = System.currentTimeMillis()
        appState.realLiveFloorId = summary.floorId; syncHeadingMirror(summary.floorId)
        appState.realLiveConfidence = summary.confidence
        appState.realLiveFloorConfidence = summary.floorConfidence
        appState.realLiveUncertaintyMetres = summary.uncertaintyRadiusMetres
        appState.realFusedTrail = (appState.realFusedTrail + summary.position.toUiOffset()).takeLast(MAX_TRAIL_POINTS)
        appState.realParticleCloud = cloud
        updateRoute(checkFreshArrival = fresh)
    }

    /**
     * Multi-floor branch of [updateRealParticleUi] (plan Step 8). The display shows only the confirmed floor of
     * [FloorTrackingCoordinator.decide] (invariant I3); position, cloud and trail come from that floor's particles.
     */
    private suspend fun updateMultiFloorParticleUi(
        filter: ParticleFilter, coordinator: com.turn.fieldtest.core.FloorTrackingCoordinator, fresh: Boolean,
    ) {
        // The floor decision, the confirmed floor's summary and its cloud subset scan every particle: computed off the
        // main thread (the caller holds eventMutex) and published here.
        val computed = withContext(Dispatchers.Default) {
            val decision = coordinator.decide(filter, android.os.SystemClock.elapsedRealtimeNanos())
            // Only the confirmed floor's own estimate is shown: never another floor's position (D2).
            val estimate = confirmedFloorEstimate(filter, decision.floorId)
            val subset = if (estimate is ConfirmedFloorEstimate.OnFloor) {
                val floorId = estimate.summary.floorId
                val onFloor = filter.particles.filter { it.floorId == floorId }
                onFloor.filterIndexed { index, _ -> index % (onFloor.size / 100).coerceAtLeast(1) == 0 }
                    .take(100).map { it.position.toUiOffset() }
            } else emptyList()
            Triple(decision, estimate, subset) to filter.headingBias()
        }
        val (decision, estimate, cloud) = computed.first
        val headingBias = computed.second
        drainFloorEvents()
        publishFloorDiagnostics()
        if (particleFilter !== filter) return
        if (estimate == ConfirmedFloorEstimate.Lost) {
            appState.realLiveInitialized = false
            appState.realLivePosition = null
            appState.realParticleCloud = emptyList()
            appState.realLiveConfidence = 0.0
            appState.realLiveFloorConfidence = 0.0
            appState.realLiveUncertaintyMetres = null
            appState.clearRoute(); appState.routeStatus = "Position lost · request a fresh fix"
            appState.realLiveStatus = "Filter lost; request a fresh Wi-Fi fix"
            return
        }
        val nowMillis = System.currentTimeMillis()
        // The view follows the tracked floor unless the user is deliberately viewing another one.
        if (appState.viewingFloorId == decision.floorId) { appState.viewingFloorId = null; appState.pickingHere = false }
        val followed = liveFloorToShow(appState.activeProject?.floorId, decision.floorId, appState.viewingFloorId)
        if (followed != null) followLiveFloor(followed)
        val building = sessionBuilding
        val previous = appState.liveFloorTracking
        appState.liveFloorTracking = LiveFloorUi(
            floorId = decision.floorId,
            floorName = sessionFloorName(decision.floorId),
            level = building?.levels?.get(decision.floorId) ?: 0,
            confidence = decision.vote,
            state = decision.state,
            barometer = coordinator.barometerHealth,
            announcedAtEpochMillis = if (followed != null || decision.changedFrom != null) nowMillis else previous?.announcedAtEpochMillis,
            sessionFloors = building?.floorIds.orEmpty().mapNotNull { id ->
                building?.floorMaps?.get(id)?.floor?.let { SessionFloorUi(id, it.name, it.levelNumber, it.widthMetres, it.heightMetres) }
            }.sortedByDescending { it.level },
            startFloorId = sessionContext?.floorId ?: decision.floorId,
            detectedBy = coordinator.lastChangeSource?.label,
        )
        if (estimate !is ConfirmedFloorEstimate.OnFloor) {
            // The cloud is on another floor: keep the last position on this floor marked as last known (none after a
            // floor swap, whose frame differs), no instructions, the destination kept.
            appState.liveLastKnown = true
            if (followed != null) { appState.realLivePosition = null; appState.realParticleCloud = emptyList() }
            appState.clearRoute(); appState.routeStatus = FINDING_POSITION_TEXT
            appState.realLiveStatus = "Finding your position on ${sessionFloorName(decision.floorId)}…"
            return
        }
        appState.liveLastKnown = false
        val summary = estimate.summary
        liveHeadingBiasRadians = headingBias
        if (lastDrawnFloorId != summary.floorId) {
            lastDrawnPosition = null
            appState.liveEstimateEpochMillis = null
        }
        lastDrawnFloorId = summary.floorId
        val point = drawnPosition(summary.position).toUiOffset()
        appState.realLiveInitialized = true
        appState.realLivePosition = point
        if (fresh) appState.liveEstimateEpochMillis = nowMillis
        appState.realLiveFloorId = summary.floorId; syncHeadingMirror(summary.floorId)
        appState.realLiveConfidence = summary.confidence
        appState.realLiveFloorConfidence = decision.vote
        appState.realLiveUncertaintyMetres = summary.uncertaintyRadiusMetres
        if (fresh) {
            val trails = liveTrailsByFloor[summary.floorId] ?: FloorTrails()
            val fused = appendTrailPoint(trails.fused, point, MAX_TRAIL_POINTS)
            liveTrailsByFloor[summary.floorId] = trails.copy(fused = fused)
            if (appState.activeProject?.floorId == summary.floorId) appState.realFusedTrail = fused
        }
        appState.realParticleCloud = cloud
        updateRoute(checkFreshArrival = fresh)
    }

    /** Arrival card "Done" (or 30 s untouched): navigation ends and the destination is cleared. */
    fun finishArrival() {
        arrivalAutoEnd?.cancel()
        val name = appState.arrival?.name ?: return
        appState.selectedDestinationId = null; appState.liveDestination = null; appState.resetArrival()
        viewModelScope.launch { eventMutex.withLock { finishActiveLive("Arrived at $name · navigation ended") } }
    }

    /** Arrival card "Navigate somewhere else": the destination goes, live tracking keeps running. */
    fun navigateSomewhereElse() {
        arrivalAutoEnd?.cancel()
        selectNavigationDestination(null)
        viewModelScope.launch {
            eventMutex.withLock {
                if (!appState.outOfBuilding) updateRealParticleUi(fresh = false)
                appState.routeStatus = "Choose a destination"
            }
        }
    }

    private var arrivalAutoEnd: Job? = null

    /** Logs a newly detected arrival (session events, raw recording) and ends navigation after 30 s untouched. */
    private fun onArrived(arrival: ArrivalUi) {
        val floorId = arrival.floorId
        val now = arrival.atEpochMillis
        appState.pickingHere = false
        appState.viewingFloorId = null
        if (appState.activeProject?.floorId != floorId) followLiveFloor(floorId)
        floorCoordinator?.let { coordinator ->
            if (coordinator.holding) coordinator.stayOnCurrentFloor()
            coordinator.onArrival(arrival.name, floorId, android.os.SystemClock.elapsedRealtimeNanos())
        }
        publishFloorDiagnostics()
        drainFloorEvents()
        rawRecorder?.let { r -> recordRaw { r.marker("ARRIVED_DESTINATION: ${arrival.name}", now) } }
        android.util.Log.i("TURN", "ARRIVED_DESTINATION ${arrival.name} (${arrival.floorName ?: floorId})")
        arrivalAutoEnd?.cancel()
        arrivalAutoEnd = viewModelScope.launch {
            delay(com.turn.fieldtest.core.ArrivalDetector.AUTO_END_MILLIS)
            if (appState.arrival == arrival) finishArrival()
        }
    }

    fun selectNavigationDestination(id: String?) {
        arrivalAutoEnd?.cancel(); appState.resetArrival()
        appState.selectedDestinationId = id
        if (appState.liveRunning && floorCoordinator != null) {
            val context = appState.activeProject
            appState.liveDestination = appState.destinations.firstOrNull { it.id == id }
                ?.let { LiveDestination(it.id, context?.floorId ?: it.floorId, it.name) }
                ?: appState.buildingPlaces.firstOrNull { it.id == id }?.let { LiveDestination(it.id, it.floorId, it.name) }
        }
        appState.clearRoute()
        viewModelScope.launch { eventMutex.withLock { updateRoute() } }
    }

    private class RouteSearch(
        val graph: com.turn.fieldtest.core.NavigationGraph, val nodeId: String, val floorId: String?, val stepFree: Boolean,
        val start: MetricPoint, val found: SameFloorRoute,
    )
    private var lastRouteSearch: RouteSearch? = null

    private suspend fun updateRoute(checkFreshArrival: Boolean = true) {
        val destination = appState.selectedDestinationId ?: return
        // Arrived: no route, no guidance and no re-route (even walking away) until the user taps the card.
        if (appState.arrival != null) return
        val position = appState.realLivePosition
        if (!appState.liveRunning || !appState.realLiveInitialized || position == null) {
            appState.clearRoute(); appState.routeStatus = "Initialize a position to calculate a route"; return
        }
        val liveDestination = appState.liveDestination?.takeIf { floorCoordinator != null && it.id == destination }
        if (liveDestination != null && liveDestination.floorId != appState.realLiveFloorId) {
            routeToOtherFloor(liveDestination, MetricPoint(position.x.toDouble(), position.y.toDouble())); return
        }
        val place = appState.destinations.firstOrNull { it.id == destination }
        val name = place?.name ?: liveDestination?.name ?: "this place"
        val destinationFloorId = liveDestination?.floorId ?: place?.floorId
        val now = System.currentTimeMillis()
        // The destination room (when the tracked floor holds it) and whether being inside it may end a floor-change hold.
        var room: com.turn.fieldtest.core.MetricPolygon? = null
        var roomCanEndHold = false
        if (destinationFloorId != null && destinationFloorId == appState.realLiveFloorId) {
            // The destination area belongs to the tracked floor even if the user is browsing another floor.
            val areas = if (appState.activeProject?.floorId == destinationFloorId) appState.destinationAreas
                else sessionBuilding?.floorMaps?.get(destinationFloorId)?.destinationAreas().orEmpty()
            room = areas.firstOrNull { it.destinationId == destination }?.polygon
            if (room != null) roomCanEndHold = floorCoordinator?.roomArrivalCanEndHold(
                destinationFloorId, android.os.SystemClock.elapsedRealtimeNanos()) == true
        }
        // ONE arrival check per update: the room and the route distance are judged together, so a hit made inside the room
        // is never reset by a second call that only knows the route. The room alone is checked on every update; the route
        // distance counts on fresh estimates, or while a first hit waits for the tick to confirm it.
        fun arrivalCheck(routeMetres: Double?, floorId: String?, floorName: String?): ArrivalUi? {
            val routeCounts = checkFreshArrival || appState.arrivalDetector.hasPendingHit
            if (room == null && !routeCounts) return null
            return appState.checkArrival(destination, name, floorName, floorId ?: return null,
                remainingRouteMetres = if (routeCounts) routeMetres else null, nowMillis = now,
                destinationRoom = room, roomArrivalCanEndHold = roomCanEndHold)
        }
        appState.liveFloorRoute = null
        val graph = liveRouteGraph(floorCoordinator != null, appState.realLiveFloorId, sessionGraphs, sessionGraph, savedNavigationGraph)
        if (graph == null && floorCoordinator != null) {
            arrivalCheck(null, destinationFloorId, sessionFloorName(destinationFloorId))?.let { onArrived(it); return }
            appState.clearRoute(); appState.routeStatus = NO_FLOOR_PATHS_TEXT; return
        }
        val node = graph?.nodes?.firstOrNull { it.poiId == destination }
        if (graph == null || node == null) {
            arrivalCheck(null, destinationFloorId, sessionFloorName(destinationFloorId))?.let { onArrived(it); return } // a room still counts without a route
            appState.clearRoute()
            // A place picked from another floor in a session that tracks one floor has no directions there.
            val elsewhere = appState.buildingPlaces.firstOrNull { it.id == destination && it.floorId != appState.realLiveFloorId }
                ?.takeIf { floorCoordinator == null && appState.destinations.none { d -> d.id == destination } }
            appState.routeStatus = elsewhere?.let { noLinkedFloorText(it) } ?: "Connect this destination to the saved path graph"; return
        }
        // Step-free applies on this floor too, including every reroute (D1). The route is searched off the main thread,
        // and only again when the position moved more than 1 m, the floor, graph, destination or step-free setting
        // changed; otherwise the 1 Hz tick and small jitter reuse the last route (the arrival check still runs).
        val start = MetricPoint(position.x.toDouble(), position.y.toDouble())
        val stepFree = appState.stepFreeRouting
        val cached = lastRouteSearch?.takeIf {
            it.graph === graph && it.nodeId == node.id && it.floorId == appState.realLiveFloorId && it.stepFree == stepFree &&
                it.start.distanceTo(start) <= REROUTE_MIN_MOVE_METRES
        }
        val found = cached?.found ?: withContext(Dispatchers.Default) { sameFloorRoute(graph, start, node.id, stepFree) }
            .also { lastRouteSearch = RouteSearch(graph, node.id, appState.realLiveFloorId, stepFree, start, it) }
        val route = found.route
        arrivalCheck(route?.distanceMetres, node.floorId, sessionFloorName(node.floorId))?.let { onArrived(it); return }
        if (route == null) {
            appState.clearRoute()
            appState.routeStatus = if (found.stepFreeBlocked) noStepFreeRouteText(name)
                else "No walkable route from here. Check the paths in Map setup, or find your position again."
            return
        }
        // The route lies on the tracked floor: while another floor is only being viewed, it is not drawn over that floor's map.
        appState.routePoints = if (appState.viewingFloorId == null) route.points.map { it.toUiOffset() } else emptyList()
        appState.remainingDistanceMetres = route.distanceMetres
        appState.routeStatus = if (appState.realLiveConfidence < 0.35)
            "Route available · position uncertain" else "Follow the blue route"
    }

    /** Phase 3: the live route to [destination] on another floor than the tracked one, from the session's router. */
    private suspend fun routeToOtherFloor(destination: LiveDestination, start: MetricPoint) {
        val fromFloorId = appState.realLiveFloorId
        val building = sessionBuilding
        val floorName = sessionFloorName(destination.floorId)
        val router = sessionRouter
        val graphs = sessionGraphs
        val stepFree = appState.stepFreeRouting
        val result = if (fromFloorId == null || building == null) MultiFloorRouteResult.Unreachable(RouteFailure.NO_FLOOR_LINK)
            else withContext(Dispatchers.Default) {
                routeToPlace(router, building.floorIds, graphs, fromFloorId, start, destination.id, destination.floorId, stepFree)
            }
        when (result) {
            is MultiFloorRouteResult.Found -> {
                val route = FloorRouteUi(result.route, destination.id, destination.floorId, destination.name, building!!.names)
                appState.liveFloorRoute = route
                appState.routePoints = floorLeg(route, appState.activeProject?.floorId)?.points.orEmpty().map { it.toUiOffset() }
                appState.remainingDistanceMetres = result.route.walkMetres
                appState.routeStatus = crossFloorRouteStatus(route)
            }
            is MultiFloorRouteResult.Unreachable -> {
                appState.clearRoute()
                appState.routeStatus = routeFailureText(result.reason, destination.name, floorName, appState.stepFreeRouting,
                    appState.useUncheckedFloorLinks)
            }
        }
    }

    /** Status for a place on another floor when the session (or preview) has no linked way to that floor. */
    private fun noLinkedFloorText(place: BuildingPlace): String =
        if (!appState.floorTrackingEnabled) floorTrackingOffRouteText(place.floorName)
        else routeFailureText(RouteFailure.NO_FLOOR_LINK, place.name, place.floorName, appState.stepFreeRouting, appState.useUncheckedFloorLinks)

    private class PreviewBuilding(
        val building: SessionBuilding, val graphs: Map<String, NavigationGraph>, val router: com.turn.fieldtest.core.MultiFloorRouter?,
    )

    /** What the route preview between floors depends on; any change re-plans it. */
    private data class CrossFloorPreviewRequest(
        val context: ProjectContext, val place: BuildingPlace, val start: MetricPoint?, val tracking: Boolean, val unchecked: Boolean,
        val stepFree: Boolean, val connectors: List<com.turn.fieldtest.data.repository.FloorConnector>, val openFloorGraph: NavigationGraph?,
    )

    /**
     * Phase 3 route preview without a session: from the start chosen on the open floor to a place on another floor.
     * The building is read like a session start (same links and options), without writing, and kept until the open
     * floor, its saved paths, the links or the link options change.
     */
    private suspend fun planCrossFloorPreview(request: CrossFloorPreviewRequest): CrossFloorPreview {
        val place = request.place
        fun result(route: FloorRouteUi?, problem: String?) = CrossFloorPreview(place.id, request.context.floorId, request.start, route, problem)
        if (!request.tracking) return result(null, floorTrackingOffRouteText(place.floorName))
        val start = request.start ?: return result(null, null)
        val key = listOf(request.context, request.unchecked, request.connectors, request.openFloorGraph)
        val loaded = previewBuilding?.takeIf { it.first == key }?.second ?: withContext(Dispatchers.IO) {
            val building = sessionLoader.load(request.context, true, request.unchecked, persistStartRepairs = false)
            val graphs = building.floorIds.mapNotNull { id ->
                val saved = building.floorMaps[id] ?: return@mapNotNull null
                val floor = building.metricMap.floors[id] ?: return@mapNotNull null
                runCatching { NavigationGraph(floor, saved.nodes.map { it.core() }, saved.edges.map { it.core() }) }.getOrNull()?.let { id to it }
            }.toMap()
            val router = if (building.multiFloor) com.turn.fieldtest.core.MultiFloorRouter(graphs, building.topology, floors = building.metricMap.floors) else null
            PreviewBuilding(building, graphs, router)
        }.also { previewBuilding = key to it }
        val outcome = withContext(Dispatchers.Default) {
            routeToPlace(loaded.router, loaded.building.floorIds.takeIf { loaded.building.multiFloor }.orEmpty(), loaded.graphs,
                request.context.floorId, start, place.id, place.floorId, request.stepFree)
        }
        return when (outcome) {
            is MultiFloorRouteResult.Found -> result(FloorRouteUi(outcome.route, place.id, place.floorId, place.name, loaded.building.names), null)
            is MultiFloorRouteResult.Unreachable -> result(null, routeFailureText(outcome.reason, place.name, place.floorName, request.stepFree, request.unchecked))
        }
    }

    /** Places on every floor of [venueId], for the destination search across floors. Read only. */
    private suspend fun loadBuildingPlaces(venueId: String): List<BuildingPlace> {
        val dao = app.database.navigationDao()
        return appState.projects.filter { it.venueId == venueId }.flatMap { floor ->
            val connected = dao.nodes(floor.floorId).mapNotNull { it.poiId }.toSet()
            dao.destinations(floor.floorId).map { BuildingPlace(it.id, it.name, floor.floorId, floor.floorName, floor.floorLevel, it.id in connected, it.kind) }
        }
    }

    /**
     * Starts the raw step tracker (and its trail) at [point]. Steps are only accepted once it exists, so every way of
     * placing the first position (known start, first Wi-Fi fix, "Set my position", "I'm on <floor>") must start it.
     */
    private fun startRawPdr(point: MetricPoint, floorId: String) {
        val sources = if (sensorSource.state.value.selectedStepSource == TurnSensorType.STEP_DETECTOR) setOf(StepSource.STEP_DETECTOR) else emptySet()
        rawPdrTracker = PdrTracker(point, mapHeadingRadians(), StepProcessor(sources),
            StrideModel(appState.strideMetres.toDouble()), adaptToCadence = true)
        rawPdrFloorId = floorId
        appState.realRawPdrPosition = point.toUiOffset(); appState.realRawPdrTrail = listOf(point.toUiOffset())
        multiFloorRawPdrTrail = appState.realRawPdrTrail
    }

    private suspend fun initializeManual(point: MetricPoint, floorId: String) {
        val session = requireNotNull(activePositioningSession)
        val filter = ParticleFilter(currentPilotMap(), ParticleFilterConfig.live(appState.particleCount), session.startedAtEpochMillis,
            sessionTopology())
        withContext(Dispatchers.Default) { filter.initialize(AbsoluteFix(point, floorId, AbsoluteFixSource.MANUAL), positionStdMetres = 0.5) }
        particleFilter = filter; lastLiveMagneticObservation = null
        floorCoordinator?.takeIf { floorId in it.topology.levels }?.let {
            it.onAbsoluteFix(floorId, com.turn.fieldtest.core.FloorFixSource.MANUAL, android.os.SystemClock.elapsedRealtimeNanos())
            drainFloorEvents()
        }
        startRawPdr(point, floorId)
        appState.lastCorrectionType = "manual known-location anchor"
        appState.realLiveStatus = "Tracking from your known start · Wi-Fi will correct drift when available"
        updateRealParticleUi()
        val summary = requireNotNull(filter.summary())
        repositories.positioning.saveEstimate(PositionEstimateEntity(
            id = "EST-${session.id}-MANUAL", positioningSessionId = session.id, sequence = liveEstimateSequence++,
            method = "FUSED", floorId = floorId, xMetres = summary.position.x, yMetres = summary.position.y,
            headingRadians = mapHeadingRadians(), confidenceRadiusMetres = summary.uncertaintyRadiusMetres,
            confidenceScore = summary.confidence, floorConfidence = summary.floorConfidence, stepCount = 0,
            timestampEpochMillis = System.currentTimeMillis(), status = "MANUAL_INITIALIZATION"))
    }

    private suspend fun refreshSurveyProgress(context: ProjectContext) {
        val sessions = repositories.surveys.observeSessions(context.venueId).first().filter { it.floorId == context.floorId }
        val values = sessions.groupBy { it.referencePointId }.mapValues { (_, rows) ->
            val session = rows.filter { it.completionStatus == "COMPLETED" }.maxByOrNull { it.startedAtEpochMillis }
                ?: rows.maxBy { it.startedAtEpochMillis }
            val count = repositories.surveys.snapshotsForAggregation(session.id).count { it.isFresh && it.resultsUpdated }
            val aggregates = repositories.surveys.aggregatesForSession(session.id)
            SurveyPointProgress(if (session.completionStatus == "COLLECTING") "PARTIAL" else session.completionStatus,
                count, session.targetSnapshotCount, aggregates.size, aggregates.count { it.medianRssiDbm >= STRONG_AP_DBM })
        }
        if (appState.activeProject == context) appState.surveyPointProgress = values
        // Every floor of the building, for "C-F3: 5/5 spots recorded" and the building summary.
        val recordedIds = sessions(context.venueId).filter { it.completionStatus in setOf("COMPLETED", "LEGACY") }.map { it.referencePointId }.toSet()
        val building = app.database.floorPlanDao().observeFloors(context.venueId).first().map { f ->
            val points = repositories.floorPlans.observeReferencePoints(f.id).first()
            floorSurveyProgress(f.id, f.name, f.levelNumber, points, { it.id in recordedIds }, { it.name }, { it.notes })
        }.sortedBy { it.level }
        if (appState.activeProject?.venueId == context.venueId) appState.buildingSurveyProgress = building
    }

    private suspend fun sessions(venueId: String) = repositories.surveys.observeSessions(venueId).first()

    private fun MetricPoint.toUiOffset() = androidx.compose.ui.geometry.Offset(x.toFloat(), y.toFloat())

    private fun median(values: List<Double>): Double {
        require(values.isNotEmpty())
        val middle = values.size / 2
        return if (values.size % 2 == 1) values[middle] else (values[middle - 1] + values[middle]) / 2.0
    }

    /** Absolute compass azimuths (TYPE_ROTATION_VECTOR, magnetic north), newest last, for "Set map direction". */
    private val compassSamples = ArrayDeque<Pair<Long, Double>>()

    private fun updateCompass(sample: SensorSample) {
        if (sample.type != TurnSensorType.ROTATION_VECTOR) return
        if (sample.kind == SensorSampleKind.ACCURACY_CHANGED) { appState.compassAccuracy = sample.accuracy; return }
        if (sample.kind != SensorSampleKind.ROTATION_VECTOR || sample.values.size < 3 || !sample.values.all { it.isFinite() }) return
        val azimuth = runCatching { DisplayHeading.azimuth(sample.values.toFloatArray(), sample.displayRotation) }.getOrNull() ?: return
        if (!azimuth.isFinite()) return
        compassSamples.addLast(sample.sensorTimestampNanos to azimuth)
        while (compassSamples.size > 1 && sample.sensorTimestampNanos - compassSamples.first().first > 3_000_000_000L) compassSamples.removeFirst()
        appState.compassAccuracy = sample.accuracy
        appState.compassAzimuthDegrees = (Math.toDegrees(azimuth) + 360.0) % 360.0
    }

    /** Circular mean of the compass over the last [seconds]; null without enough fresh readings. */
    private fun compassMean(seconds: Double): Double? {
        val newest = compassSamples.lastOrNull()?.first ?: return null
        if (android.os.SystemClock.elapsedRealtimeNanos() - newest > 1_500_000_000L) return null
        val window = compassSamples.filter { newest - it.first <= (seconds * 1e9).toLong() }.map { it.second }
        return if (window.size >= 2) com.turn.fieldtest.core.MapNorth.circularMean(window) else null
    }

    /**
     * "Set map direction": the user faces the TOP of the map; the compass averaged over about 2 s becomes the
     * building's map-up azimuth (C block floors share one building).
     */
    fun setMapDirection() {
        val venueId = appState.activeProject?.venueId ?: return
        if (appState.mapDirectionBusy) return
        appState.mapDirectionBusy = true
        appState.mapDirectionStatus = "Hold still, facing the top of the map…"
        viewModelScope.launch {
            try {
                kotlinx.coroutines.delay(2_000)
                val mean = compassMean(2.0)
                if (mean == null) {
                    appState.mapDirectionStatus = "No compass reading · this phone may lack one; use the declared direction instead"
                    return@launch
                }
                appState.mapNorthOffsets = appState.mapNorthOffsets + (venueId to mean)
                val accuracy = appState.compassAccuracy
                appState.mapDirectionStatus = "Map direction set · compass accuracy ${com.turn.fieldtest.core.MapNorth.accuracyText(accuracy)}" +
                    if (com.turn.fieldtest.core.MapNorth.accuracyLow(accuracy)) " · low: move away from metal, wave the phone in a figure-8 and set it again" else ""
            } finally { appState.mapDirectionBusy = false }
        }
    }

    private suspend fun handleSensorSample(sample: SensorSample) {
        if (appState.mode != DataMode.REAL_DEVICE || sample.simulated) return
        if (appState.liveRunning) {
            liveHealth.onProcessingDelay(System.currentTimeMillis() - sample.receivedAtEpochMillis)
            if (sample.sensorTimestampNanos - lastHealthPublishNanos >= 1_000_000_000L) {
                lastHealthPublishNanos = sample.sensorTimestampNanos
                appState.liveHealth = liveHealth.snapshot(System.currentTimeMillis())
                appState.sensorQueueDepth = sensorSource.queueDepth
            }
        }
        if (sample.sensorTimestampNanos - (lastDiagnosticValueNanos[sample.type] ?: 0L) >= 200_000_000L ||
            sample.kind == SensorSampleKind.STEP_DETECTED || sample.kind == SensorSampleKind.ACCURACY_CHANGED) {
            latestSensorValues[sample.type] = sample.displayValue()
            lastDiagnosticValueNanos[sample.type] = sample.sensorTimestampNanos
        }
        updateCompass(sample)
        updateLiveHeading(sample)
        updateMagneticFeatures(sample)
        if (sample.kind == SensorSampleKind.ACCELERATION && sample.values.size >= 3) {
            motionGate.onAcceleration(sample.sensorTimestampNanos, sample.values[0].toDouble(), sample.values[1].toDouble(), sample.values[2].toDouble())
            keepStandingEstimateFresh(sample.sensorTimestampNanos)
        }
        if (sample.kind == SensorSampleKind.MAGNETIC_FIELD && sample.values.size >= 3) {
            val bias = if (sample.values.size >= 6) DoubleArray(3) { sample.values[it + 3].toDouble() } else DoubleArray(3)
            compassGate.onMagneticField(sample.sensorTimestampNanos, sample.values[0] - bias[0], sample.values[1] - bias[1], sample.values[2] - bias[2])
        }
        if (appState.liveRunning) floorCoordinator?.let { handleFloorSample(it, sample) }
        // Single-floor sessions have no floor tick: while a first arrival hit waits, tick once a second so it can confirm.
        if (appState.liveRunning && floorCoordinator == null && appState.arrivalDetector.hasPendingHit &&
            appState.realLiveInitialized && particleFilter?.isLost == false &&
            (lastSingleFloorTickNanos == Long.MIN_VALUE || sample.sensorTimestampNanos - lastSingleFloorTickNanos >= 1_000_000_000L)) {
            lastSingleFloorTickNanos = sample.sensorTimestampNanos
            updateRoute(checkFreshArrival = false)
        }
        if (appState.diagnosticWalkRunning && sample.kind == SensorSampleKind.STEP_DETECTED) {
            appState.diagnosticWalkSteps += 1
            appState.realDiagnosticDistanceMetres = appState.diagnosticWalkSteps * appState.strideMetres.toDouble()
        }
        if (sample.kind == SensorSampleKind.STEP_DETECTED) {
            // Always consume the window, so each step gets exactly the readings since the previous step.
            val magnetic = magneticWindow.takeForStep(sample.sensorTimestampNanos)
            activeMagneticWalk?.let { walk ->
                walk.observations += magnetic
                appState.magneticWalkSteps = walk.observations.size
                appState.magneticWalkStatus = "Walking · ${walk.observations.size} steps · keep a steady pace in a straight line"
            }
            if (appState.liveRunning) {
                // Hand movements also fire the step detector: only walking-strength, walking-cadence steps move the dot.
                val steps = motionGate.onStepDetected(sample.sensorTimestampNanos)
                if (steps.isEmpty()) appState.realLiveStepStatus = "Step event held · counts once a second step follows at walking pace"
                steps.forEach { t ->
                    processLiveStep(sample.copy(sensorTimestampNanos = t), magnetic.takeIf { t == sample.sensorTimestampNanos })
                }
            }
        }
        val uiNow = android.os.SystemClock.elapsedRealtimeNanos()
        if (uiNow - lastSensorUiPublishNanos < 200_000_000L) return
        lastSensorUiPublishNanos = uiNow
        val sourceState = sensorSource.state.value
        appState.realSensorReadings = sourceState.availability.map { availability ->
            availability.toUi(
                latestValue = latestSensorValues[availability.type],
                selectedStep = sourceState.selectedStepSource,
                selectedHeading = sourceState.selectedHeadingSource,
            )
        }
    }

    /**
     * Multi-floor sessions only: barometer samples feed the coordinator, and on any sample its housekeeping runs at
     * most once per second (barometer health, pending-height expiry, lift stillness, decision holds).
     */
    private suspend fun handleFloorSample(coordinator: com.turn.fieldtest.core.FloorTrackingCoordinator, sample: SensorSample) {
        val ts = sample.sensorTimestampNanos
        // Vertical evidence moves and resamples particles, and the tick scans every particle against the portals:
        // filter work runs off the main thread like every other filter update (the caller holds eventMutex).
        val filter = particleFilter
        if (sample.kind == SensorSampleKind.PRESSURE) sample.values.firstOrNull()?.takeIf { it.isFinite() }?.let { hpa ->
            val result = withContext(Dispatchers.Default) { coordinator.onPressure(ts, hpa.toDouble(), filter) }
            drainFloorEvents()
            if (result != null) updateRealParticleUi()
        }
        // Lift motion source: the raw accelerometer along the gravity direction (up positive). The detector removes gravity
        // and any sensor bias with its own slow baseline, so a biased or low-passed gravity estimate does not matter.
        if (sample.kind == SensorSampleKind.ACCELERATION && sample.values.size >= 3 && coordinator.sources.liftMotion) {
            val g = latestGravity
            if (g != null) {
                val gNorm = kotlin.math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
                if (gNorm > 5.0) {
                    val along = (sample.values[0] * g[0] + sample.values[1] * g[1] + sample.values[2] * g[2]) / gNorm
                    // Inline: a thread hop per accelerometer sample costs more than the usual no-op check.
                    val result = coordinator.onVerticalAcceleration(ts, along, filter)
                    drainFloorEvents()
                    if (result != null) updateRealParticleUi()
                }
            }
        }
        if (lastFloorTickNanos == Long.MIN_VALUE || ts - lastFloorTickNanos >= 1_000_000_000L) {
            lastFloorTickNanos = ts
            withContext(Dispatchers.Default) { coordinator.onTick(ts, filter) }
            drainFloorEvents()
            if (particleFilter?.isLost == false) updateRealParticleUi(fresh = false)
        }
    }

    /**
     * Turns magnetometer readings into orientation-invariant features using the latest gravity direction.
     * Uncalibrated readings are corrected with Android's bias estimate; a change in that estimate, an
     * accuracy change or unreliable data marks a discontinuity so step-to-step comparison is not misled.
     */
    private fun updateMagneticFeatures(sample: SensorSample) {
        when (sample.kind) {
            SensorSampleKind.GRAVITY -> if (sample.values.size >= 3) {
                latestGravity = DoubleArray(3) { sample.values[it].toDouble() }; latestGravityNanos = sample.sensorTimestampNanos
            }
            SensorSampleKind.ACCELERATION -> if (sample.values.size >= 3 &&
                sensorSource.state.value.availability.none { it.type == TurnSensorType.GRAVITY && it.available }) {
                // Low-pass the accelerometer into a gravity estimate on phones without a gravity sensor.
                val previous = latestGravity
                latestGravity = DoubleArray(3) { i -> (previous?.get(i) ?: sample.values[i].toDouble()) * 0.8 + sample.values[i] * 0.2 }
                latestGravityNanos = sample.sensorTimestampNanos
            }
            SensorSampleKind.ACCURACY_CHANGED -> if (sample.type == TurnSensorType.MAGNETOMETER) {
                magneticWindow.markDiscontinuity(sample.sensorTimestampNanos)
                appState.magneticSensorStatus = when (sample.accuracy) {
                    android.hardware.SensorManager.SENSOR_STATUS_UNRELIABLE -> "Magnetometer unreliable · move the phone in a figure-eight to recalibrate"
                    android.hardware.SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "Magnetometer accuracy low"
                    else -> "Magnetometer ready (${sensorSource.state.value.magnetometerMode ?: "unknown"})"
                }
            }
            SensorSampleKind.MAGNETIC_FIELD -> {
                if (sample.values.size < 3 || sample.accuracy == android.hardware.SensorManager.SENSOR_STATUS_UNRELIABLE) {
                    magneticWindow.markDiscontinuity(sample.sensorTimestampNanos); return
                }
                val raw = DoubleArray(3) { sample.values[it].toDouble() }
                val field = if (sample.values.size >= 6) {
                    val bias = DoubleArray(3) { sample.values[it + 3].toDouble() }
                    val previousBias = lastMagneticBias
                    if (previousBias != null && (0..2).any { kotlin.math.abs(bias[it] - previousBias[it]) > 0.5 })
                        magneticWindow.markDiscontinuity(sample.sensorTimestampNanos)
                    lastMagneticBias = bias
                    DoubleArray(3) { raw[it] - bias[it] }
                } else raw
                val gravityAge = latestGravityNanos?.let { sample.sensorTimestampNanos - it }
                val gravity = latestGravity?.takeIf { gravityAge != null && gravityAge in -500_000_000L..500_000_000L } ?: return
                com.turn.fieldtest.core.MagneticFeature.from(field, gravity)?.let { magneticWindow.record(sample.sensorTimestampNanos, it) }
            }
            else -> Unit
        }
    }

    private fun updateLiveHeading(sample: SensorSample) {
        if (appState.liveRunning && sample.sensorTimestampNanos < headingAlignmentNotBeforeNanos) return
        val selected = sensorSource.state.value.selectedHeadingSource
        val previousRotation = lastHeadingDisplayRotation
        val displayChanged = previousRotation != null && previousRotation != sample.displayRotation
        lastHeadingDisplayRotation = sample.displayRotation
        if (displayChanged && appState.liveRunning && selected == TurnSensorType.GYROSCOPE) {
            latestMapHeadingRadians = normalizeRadians(latestMapHeadingRadians +
                DisplayHeading.rotationDeltaRadians(requireNotNull(previousRotation), sample.displayRotation))
        }
        val rotationSample = sample.kind == SensorSampleKind.RELATIVE_ROTATION_VECTOR ||
            sample.kind == SensorSampleKind.ROTATION_VECTOR
        val validRotationSample = rotationSample && sample.type == selected && sample.values.size >= 3 &&
            sample.values.all { it.isFinite() }
        if (appState.liveRunning && validRotationSample &&
            lastLiveHeadingSensorNanos?.let { sample.sensorTimestampNanos <= it } == true) return
        if (validRotationSample) {
            latestRotationVector = sample.values.toFloatArray()
        }
        if ((validRotationSample || displayChanged) &&
            selected in setOf(TurnSensorType.GAME_ROTATION_VECTOR, TurnSensorType.ROTATION_VECTOR)) {
            latestRotationVector?.let { vector ->
                runCatching {
                    val yaw = DisplayHeading.azimuth(vector, sample.displayRotation)
                    latestDeviceYawRadians = yaw
                    if (appState.liveRunning) {
                        val baseline = liveYawBaselineRadians ?: yaw.also { liveYawBaselineRadians = it }
                        // The visible screen's top is the declared forward direction in either orientation.
                        latestMapHeadingRadians = com.turn.fieldtest.core.MapHeading.fromRelativeAzimuth(sessionInitialHeadingRadians, baseline, yaw)
                        if (validRotationSample && yaw.isFinite()) {
                            lastLiveHeadingSensorNanos = sample.sensorTimestampNanos
                            lastHeadingReceiptEpochMillis = sample.receivedAtEpochMillis
                            stepHeadingHistory.record(sample.sensorTimestampNanos, mapHeadingRadians())
                            appState.realHeadingAligned = true
                            appState.realHeadingStatus = "Heading aligned · check the arrow before walking"
                        }
                    }
                }
            }
        }
        if (sample.kind == SensorSampleKind.ANGULAR_VELOCITY && sample.type == selected && selected == TurnSensorType.GYROSCOPE &&
            sample.values.getOrNull(2)?.isFinite() == true) {
            val previous = previousGyroscopeTimestampNanos
            if (previous != null && sample.sensorTimestampNanos <= previous) return
            if (appState.liveRunning && previous != null &&
                com.turn.fieldtest.core.MapHeading.gyroIntervalSeconds(previous, sample.sensorTimestampNanos) == null) {
                gyroNeedsRealignment = true
            }
            previousGyroscopeTimestampNanos = sample.sensorTimestampNanos
            if (appState.liveRunning && gyroNeedsRealignment) {
                appState.realHeadingAligned = false
                appState.realHeadingStatus = "Gyroscope gap · stop and use Correct walking direction to realign"
                return
            }
            if (appState.liveRunning) {
                lastLiveHeadingSensorNanos = sample.sensorTimestampNanos
                lastHeadingReceiptEpochMillis = sample.receivedAtEpochMillis
                appState.realHeadingAligned = true
                appState.realHeadingStatus = "Gyroscope heading aligned · check regularly for drift"
            }
            if (previous != null && appState.liveRunning) {
                val deltaSeconds = com.turn.fieldtest.core.MapHeading.gyroIntervalSeconds(previous, sample.sensorTimestampNanos) ?: return
                val z = sample.values.getOrNull(2)?.toDouble() ?: return
                // Natural-axis +z is counter-clockwise for a face-up phone; display turns are handled above.
                latestMapHeadingRadians = normalizeRadians(latestMapHeadingRadians + z * deltaSeconds)
            }
            if (appState.liveRunning) stepHeadingHistory.record(sample.sensorTimestampNanos, mapHeadingRadians())
        }
        val uiNow = android.os.SystemClock.elapsedRealtimeNanos()
        if (uiNow - lastHeadingUiPublishNanos >= 100_000_000L) {
            lastHeadingUiPublishNanos = uiNow
            // The arrow shows the corrected heading: the sensor heading plus the cloud's learned bias.
            appState.realLiveHeadingDegrees = normalizeRadians(mapHeadingRadians() + liveHeadingBiasRadians) * 180.0 / PI
            appState.realHeadingSampleEpochMillis = lastHeadingReceiptEpochMillis
        }
    }

    /**
     * Heading self-correction after an accepted step (each particle carries its own heading bias, which walls and Wi-Fi
     * select): walking straight in a corridor pulls the bias toward the corridor's axis when within 20°, and the
     * absolute compass is blended in slowly while its field looks like Earth's, is steady and is rated at least medium.
     */
    private suspend fun correctHeadingBias(filter: ParticleFilter, stride: Double, heading: Double, stepNanos: Long) {
        val notes = mutableListOf<String>()
        val offset = appState.mapNorthOffset
        val azimuth = compassSamples.lastOrNull()?.takeIf { stepNanos - it.first in -1_000_000_000L..1_000_000_000L }?.second
        val compassOpen = compassGate.open(stepNanos, appState.compassAccuracy)
        withContext(Dispatchers.Default) {
            wifiTrackHeading.onStep(stride, heading + filter.headingBias())
            straightWalk.onStep(heading)
            val summary = filter.summary() ?: return@withContext
            if (straightWalk.straight) {
                val floor = currentPilotMap().floors[summary.floorId]
                val axes = floor?.let { com.turn.fieldtest.core.CorridorAxes.alignmentAxes(it, summary.position) }.orEmpty()
                if (filter.alignHeadingToAxes(heading, axes, gain = CORRIDOR_ALIGN_GAIN) > 0) notes += "corridor"
            }
            if (!headingMirrored && offset != null && azimuth != null && compassOpen) {
                val target = com.turn.fieldtest.core.MapNorth.anchor(azimuth, offset)
                if (filter.pullHeadingBias(heading, target, compassGate.gainPerStep, compassGate.maxErrorRadians) > 0) notes += "compass"
            }
        }
        if (notes.isNotEmpty()) appState.lastHeadingCorrection = String.format(java.util.Locale.ROOT, "Heading bias %+.0f° (%s)",
            Math.toDegrees(filter.headingBias()), notes.joinToString(" + "))
    }

    private suspend fun processLiveStep(sample: SensorSample, magnetic: com.turn.fieldtest.core.MagneticObservation?) {
        val sensorSession = activeSensorSession ?: return
        val positioningSession = activePositioningSession ?: return
        // Not in the building: the dot stays where it was (no drift over a map you are not on).
        if (appState.outOfBuilding) { liveHealth.onStep(false, System.currentTimeMillis()); appState.realLiveStepStatus = "Step ignored · not in ${venueDisplayName()}"; return }
        appState.realLiveDetectedSteps += 1
        val stepHeading = stepHeadingHistory.headingForStep(sample.sensorTimestampNanos)
        val tracker = rawPdrTracker
        val rejection = when {
            sensorSource.state.value.selectedHeadingSource == null -> "HEADING_SENSOR_UNAVAILABLE"
            tracker == null -> "POSITION_NOT_INITIALIZED"
            gyroNeedsRealignment -> "GYROSCOPE_REALIGNMENT_REQUIRED"
            stepHeading == null -> "HEADING_NOT_ALIGNED_OR_STALE"
            else -> null
        }
        if (rejection != null) {
            liveHealth.onStep(false, System.currentTimeMillis())
            val sequence = livePdrSequence++
            repositories.positioning.savePdrEvent(PdrEventEntity(
                id = "PDR-${sensorSession.id}-$sequence", sensorSessionId = sensorSession.id,
                sequence = sequence, eventType = "STEP", source = StepSource.STEP_DETECTOR.name,
                timestampEpochMillis = sample.receivedAtEpochMillis, sensorTimestampNanos = sample.sensorTimestampNanos,
                stepDelta = 0, strideMetres = 0.0, headingRadians = mapHeadingRadians(),
                accepted = false, rejectionReason = rejection))
            appState.realLiveStepStatus = when (rejection) {
                "POSITION_NOT_INITIALIZED" -> "Step detected · choose a known start or wait for a confident Wi-Fi position"
                "GYROSCOPE_REALIGNMENT_REQUIRED" -> "Step detected · correct walking direction before moving"
                else -> "Step detected · no measured heading at that step's timestamp"
            }
            appState.realLiveRecordingStatus = "Step saved with reason: $rejection"
            // The filter did not move with this step, so the next magnetic change cannot be compared with it.
            lastLiveMagneticObservation = null
            return
        }
        val filter = particleFilter
        val heading = requireNotNull(stepHeading)
        val event = requireNotNull(tracker).processStep(
            signal = StepSignal(sample.sensorTimestampNanos, StepSource.STEP_DETECTOR),
            headingRadians = heading,
        )
        val pdrSequence = livePdrSequence++
        repositories.positioning.savePdrEvent(
            PdrEventEntity(
                id = "PDR-${sensorSession.id}-$pdrSequence",
                sensorSessionId = sensorSession.id,
                sequence = pdrSequence,
                eventType = "STEP",
                source = StepSource.STEP_DETECTOR.name,
                timestampEpochMillis = sample.receivedAtEpochMillis,
                sensorTimestampNanos = sample.sensorTimestampNanos,
                stepDelta = if (event.decision.acceptedForMovement) 1 else 0,
                strideMetres = event.strideMetres,
                headingRadians = heading,
                accepted = event.decision.acceptedForMovement,
                rejectionReason = event.decision.reason.takeUnless {
                    it == com.turn.fieldtest.core.StepRejectionReason.NONE
                }?.name,
                // Multi-floor sessions only; null (as before) without a floor coordinator.
                pressureHpa = floorCoordinator?.latestPressureHpa,
            ),
        )
        if (!event.decision.acceptedForMovement) {
            liveHealth.onStep(false, System.currentTimeMillis())
            appState.realLiveStepStatus = "Step ignored: ${event.decision.reason}"
            appState.realLiveRecordingStatus = "Rejected step saved"
            lastLiveMagneticObservation = null
            return
        }

        val coordinator = floorCoordinator
        // Floor-change hold (no barometer): the cloud stays at the stairs or lift while steps and time still count.
        val holding = coordinator?.holding == true
        val prediction = if (holding) null else withContext(Dispatchers.Default) {
            if (coordinator != null) filter?.predictStep(event.strideMetres, heading,
                stairsActive = coordinator.stairsActive(filter, sample.sensorTimestampNanos))
            else filter?.predictStep(event.strideMetres, heading)
        }
        // Magnetic evidence after the motion update: it judges where each particle has just moved to.
        val magneticCorrection = if (prediction?.accepted == true && filter != null && magnetic != null &&
            appState.magneticCorrectionsEnabled && sessionMagneticMaps.isNotEmpty()) {
            withContext(Dispatchers.Default) { filter.correctWithMagnetic(sessionMagneticMaps, magnetic, lastLiveMagneticObservation) }
        } else null
        lastLiveMagneticObservation = magnetic.takeIf { prediction?.accepted == true }
        if (prediction?.accepted == true && filter != null) correctHeadingBias(filter, event.strideMetres, heading, sample.sensorTimestampNanos)
        if (coordinator != null) {
            // Step timing for the vertical detector, and (without a healthy barometer) the stairs/lift dwell cues.
            withContext(Dispatchers.Default) { coordinator.onStep(sample.sensorTimestampNanos, filter) }
            drainFloorEvents()
        }
        appState.realMagneticStatus = when {
            !appState.magneticCorrectionsEnabled -> "Magnetic corrections off"
            sessionMagneticMaps.isEmpty() -> "No magnetic map for this floor · survey magnetic paths to enable"
            magnetic == null -> "No magnetometer reading for this step"
            magneticCorrection == null -> "Waiting for tracking before using magnetic evidence"
            else -> when (magneticCorrection.kind) {
                com.turn.fieldtest.core.MagneticCorrectionKind.APPLIED -> {
                    appState.realMagneticAppliedSteps += 1
                    "Magnetic evidence applied on ${appState.realMagneticAppliedSteps} steps"
                }
                com.turn.fieldtest.core.MagneticCorrectionKind.IGNORED_UNMAPPED_AREA -> "Outside surveyed magnetic paths · not applied"
                com.turn.fieldtest.core.MagneticCorrectionKind.IGNORED_DISTURBED -> "Strong magnetic interference · step not used"
                else -> "Magnetic evidence not applied"
            }
        }
        val offMap = prediction?.offMap == true
        if (prediction != null) appState.liveOffMap = offMap
        appState.realLiveStepStatus = when {
            holding -> "Step counted · holding at the stairs while the floor is checked"
            prediction?.accepted == true -> "Step accepted · position updated"
            offMap -> "Step leaves the map · position held"
            else -> "Step recorded · fused position lost; request a fresh Wi-Fi fix"
        }
        // "Moved you" means the filter really moved: a held, off-map or lost step counts as not accepted.
        liveHealth.onStep(prediction?.accepted == true, System.currentTimeMillis())
        appState.realLiveStepCount = event.stateAfter.acceptedStepCount.toLong()
        appState.realLiveDistanceMetres = event.stateAfter.estimatedDistanceMetres
        appState.realRawPdrPosition = event.stateAfter.position.toUiOffset()
        if (coordinator != null) {
            multiFloorRawPdrTrail = (multiFloorRawPdrTrail + event.stateAfter.position.toUiOffset()).takeLast(MAX_TRAIL_POINTS)
            if (appState.activeProject?.floorId == rawPdrFloorId) appState.realRawPdrTrail = multiFloorRawPdrTrail
        } else {
            appState.realRawPdrTrail = (appState.realRawPdrTrail + event.stateAfter.position.toUiOffset()).takeLast(MAX_TRAIL_POINTS)
        }
        appState.realLiveMapRejectedCount += prediction?.rejectedParticleCount ?: 0
        appState.lastCorrectionType = (if ((prediction?.rejectedParticleCount ?: 0) > 0) {
            "map constraint applied"
        } else {
            "PDR prediction"
        }) + if (magneticCorrection?.kind == com.turn.fieldtest.core.MagneticCorrectionKind.APPLIED) " + magnetic" else ""
        if (offMap) appState.lastCorrectionType = "off map · position held"
        if (holding) appState.lastCorrectionType = "floor-change hold"
        appState.realLiveStatus = when {
            holding -> AT_STAIRS_TEXT
            prediction?.accepted == true -> "Step ${event.stateAfter.acceptedStepCount}: ${appState.lastCorrectionType}"
            offMap -> OFF_MAP_TEXT
            else -> "Raw PDR continues; fused filter needs a fresh Wi-Fi fix"
        }
        updateRealParticleUi(fresh = prediction?.accepted == true)

        val sequence = liveEstimateSequence++
        repositories.positioning.saveEstimate(
            PositionEstimateEntity(
                id = "EST-${positioningSession.id}-$sequence-RAW",
                positioningSessionId = positioningSession.id,
                sequence = sequence,
                method = "RAW_PDR",
                floorId = rawPdrFloorId,
                xMetres = event.stateAfter.position.x,
                yMetres = event.stateAfter.position.y,
                headingRadians = heading,
                confidenceScore = 0.0,
                floorConfidence = appState.realLiveFloorConfidence,
                stepCount = appState.realLiveStepCount,
                timestampEpochMillis = sample.receivedAtEpochMillis,
                status = "PDR prediction",
            ),
        )
        (magneticCorrection?.summary ?: prediction?.summary)?.let { summary ->
            repositories.positioning.saveEstimate(
                PositionEstimateEntity(
                    id = "EST-${positioningSession.id}-$sequence-FUSED",
                    positioningSessionId = positioningSession.id,
                    sequence = sequence,
                    method = "FUSED",
                    floorId = summary.floorId,
                    xMetres = summary.position.x,
                    yMetres = summary.position.y,
                    headingRadians = heading,
                    confidenceRadiusMetres = summary.uncertaintyRadiusMetres,
                    confidenceScore = summary.confidence,
                    floorConfidence = summary.floorConfidence,
                    particleSpreadMetres = summary.spatialSpreadMetres,
                    stepCount = appState.realLiveStepCount,
                    timestampEpochMillis = sample.receivedAtEpochMillis,
                    status = appState.lastCorrectionType,
                ),
            )
        }
        appState.realLiveRecordingStatus = "Saved ${appState.realLiveStepCount} movement steps on this phone"
    }

    private fun SensorAvailability.toUi(
        latestValue: String?,
        selectedStep: TurnSensorType?,
        selectedHeading: TurnSensorType?,
    ) = SensorReadingUi(
        name = type.displayName(),
        value = when {
            !available -> "unavailable"
            latestValue != null -> latestValue
            else -> "no physical sample yet"
        },
        available = available,
        quality = when (type) {
            selectedStep -> "selected step source"
            selectedHeading -> "selected heading source"
            else -> vendor ?: name ?: "Android sensor"
        },
    )

    private fun SensorSample.displayValue(): String = when (kind) {
        SensorSampleKind.STEP_DETECTED -> "physical step event"
        SensorSampleKind.STEP_COUNTER_TOTAL -> "${values.firstOrNull()?.toLong() ?: 0L} total"
        SensorSampleKind.PRESSURE -> values.firstOrNull()?.let { "%.2f hPa".format(it) } ?: "empty sample"
        SensorSampleKind.ACCURACY_CHANGED -> "accuracy $accuracy"
        else -> values.take(3).joinToString(prefix = "[", postfix = "]") { "%.3f".format(it) }
    }

    private fun TurnSensorType.displayName(): String = name.lowercase().split('_').joinToString(" ") {
        it.replaceFirstChar(Char::uppercase)
    }

    private fun WifiScanIssue.displayName(): String = when (this) {
        WifiScanIssue.WIFI_DISABLED -> "Wi-Fi is disabled"
        WifiScanIssue.LOCATION_SERVICES_DISABLED -> "Location services are disabled"
        WifiScanIssue.PERMISSION_DENIED -> "Required Wi-Fi location permission is missing"
        WifiScanIssue.SCANNER_NOT_STARTED -> "Foreground Wi-Fi receiver is not started"
        WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED -> "Android rejected or throttled the scan request"
        WifiScanIssue.CLIENT_RATE_LIMITED -> "TURN is waiting for the next permitted request"
        WifiScanIssue.SECURITY_EXCEPTION -> "Android denied access to Wi-Fi results"
        WifiScanIssue.HARDWARE_OR_API_FAILURE -> "Wi-Fi hardware or API failure"
        WifiScanIssue.NO_ACCESS_POINTS -> "No access points were returned"
    }

    override fun onCleared() {
        pendingRestoreData = null
        rawRecorder?.let { r -> kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch { runCatching { r.closeSuspending() } } }
        rawRecorder = null
        // A live walk still running when the screen's owner goes away is ended in the database, even though this
        // scope is being cancelled: the write runs on its own scope and cannot be cancelled part-way.
        val sensorSession = activeSensorSession
        val positioningSession = activePositioningSession
        if (positioningSession != null) {
            val endedAt = System.currentTimeMillis()
            val repos = repositories
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch(kotlinx.coroutines.NonCancellable) {
                runCatching {
                    sensorSession?.let { repos.positioning.saveSensorSession(it.copy(endedAtEpochMillis = endedAt)) }
                    repos.positioning.saveSession(positioningSession.copy(endedAtEpochMillis = endedAt))
                }
            }
        }
        surveyScanJob?.cancel()
        liveScanJob?.cancel()
        wifiScanner.stop()
        sensorSource.stop()
        super.onCleared()
    }

    companion object {

        const val MAX_TRAIL_POINTS = 500
        /** A route is searched again only after the position moves this far (or the floor, graph or destination changes). */
        const val REROUTE_MIN_MOVE_METRES = 1.0
        /** How long a walk keeps running while a picker, share sheet or settings page TURN opened is in front. */
        const val OWN_SCREEN_GRACE_MILLIS = 3 * 60_000L
        /** "I'm on <floor>": a link this close to the estimate places you at its landing on the picked floor. */
        const val MANUAL_FLOOR_LINK_METRES = 15.0
        /** The route hint (one Wi-Fi scan at 0.6 switches) applies within this distance of the next link. */
        const val ROUTE_LINK_HINT_METRES = 8.0
        /** Live scan loop: stop waiting for a requested scan's results after this long and request again. */
        const val LIVE_SCAN_RESULT_TIMEOUT_MILLIS = 10_000L
        /** Share of the gap to the corridor axis closed per straight step. */
        const val CORRIDOR_ALIGN_GAIN = 0.1
        private const val C_LINK_UPGRADE_KEY = "c_block_links_checked_v1"
        const val OFF_MAP_TEXT = "Off the map here · tap I'm here, or keep walking to a mapped area"
        const val NO_STEP_EVENTS_TEXT = "No step events: Physical activity not allowed"
        private val BURST_EVENTS = setOf(com.turn.fieldtest.core.FloorTrackingEventType.VERTICAL_EVENT,
            com.turn.fieldtest.core.FloorTrackingEventType.APPLIED, com.turn.fieldtest.core.FloorTrackingEventType.REJECTED)
        const val SURVEY_NEEDS_MAP_SAVE = "Collection not started: save or discard your map changes in Map setup first (only Wi-Fi spot changes are saved automatically)"
    }
}

private data class ImportedFloorPlan(
    val uri: String,
    val mimeType: String,
    val pixelWidth: Int,
    val pixelHeight: Int,
)
