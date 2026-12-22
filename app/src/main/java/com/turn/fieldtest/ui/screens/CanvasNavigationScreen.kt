package com.turn.fieldtest.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.turn.fieldtest.core.MapHeading
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.SheetSnap
import com.turn.fieldtest.ui.sheetStopOffsets
import com.turn.fieldtest.ui.chooseSnapOffset
import com.turn.fieldtest.ui.nextOpenerOffset
import com.turn.fieldtest.ui.remainingText
import com.turn.fieldtest.ui.instructionTitle
import com.turn.fieldtest.ui.connectorThenText
import com.turn.fieldtest.ui.floorBadgeLabel
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.Role
import com.turn.fieldtest.ui.connectorBannerText
import com.turn.fieldtest.ui.floorBannerVisible
import com.turn.fieldtest.ui.floorLeg
import com.turn.fieldtest.ui.floorLegRows
import com.turn.fieldtest.ui.sameFloorRoute
import com.turn.fieldtest.ui.noStepFreeRouteText
import com.turn.fieldtest.ui.guidanceReady
import com.turn.fieldtest.ui.FINDING_POSITION_TEXT
import com.turn.fieldtest.ui.AT_STAIRS_TEXT
import com.turn.fieldtest.ui.CLIMBING_STAIRS_TEXT
import com.turn.fieldtest.ui.HEADING_CHECK_HINT
import com.turn.fieldtest.ui.headingCheckHintVisible
import com.turn.fieldtest.ui.wifiThinksText
import com.turn.fieldtest.ui.NavigationConfidence
import com.turn.fieldtest.ui.advice
import com.turn.fieldtest.ui.wifiNotice
import com.turn.fieldtest.ui.WifiNotice
import com.turn.fieldtest.ui.viewingFloorBannerText
import com.turn.fieldtest.ui.floorTrackingOffRouteText
import com.turn.fieldtest.ui.otherFloorPlaceGroups
import com.turn.fieldtest.ui.model.TurnDestination
import androidx.compose.ui.graphics.vector.ImageVector
import com.turn.fieldtest.core.RoomType
import com.turn.fieldtest.ui.components.icon
import com.turn.fieldtest.ui.components.FrostedSurface
import com.turn.fieldtest.ui.components.IconChip
import com.turn.fieldtest.ui.components.PrimaryButton
import com.turn.fieldtest.ui.components.backdropSource
import com.turn.fieldtest.ui.components.rememberBackdrop
import com.turn.fieldtest.ui.components.rememberHaptics
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.theme.Elevation
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnAmber
import com.turn.fieldtest.ui.theme.TurnMint
import com.turn.fieldtest.ui.theme.TurnRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** "Set my position": re-seed the live position where you tap (also offered when the dot is off the map). */
internal const val IM_HERE = "Set my position"
/** First option when choosing a start: Wi-Fi works out where you are. */
internal const val WIFI_START = "Use Wi-Fi to find me"
internal const val IM_HERE_PROMPT = "Tap where you are standing"
internal const val TRUE_POSITION_PROMPT = "Tap where you really are standing (this only measures the error; it does not move the dot)"
internal const val OFF_MAP_NOTICE = "Off the map · dot held. Tap Set my position to place yourself."

/** Room types offered as search shortcuts (never "Other"); a type only appears when a place has it. */
private fun shownTypes(places: List<Pair<String, String>>): List<RoomType> =
    RoomType.choices.filter { t -> t != RoomType.OTHER && places.any { (kind, name) -> RoomType.of(kind, name) == t } }

private fun inCategory(kind: String?, name: String, category: String?): Boolean =
    category == null || RoomType.of(kind, name).name == category

/** Next guidance line from a metric route (+x right, +y up). Pure, so turn wording never depends on the screen. */
internal data class RouteInstruction(val mapHeadingDegrees: Double, val distanceMetres: Double, val then: String, val turnLeft: Boolean? = null)

internal fun nextInstruction(route: List<Offset>, destinationName: String): RouteInstruction? {
    val legs = route.zipWithNext().filter { (a, b) -> (b - a).getDistance() > 0.3f }
    if (legs.isEmpty()) return null
    fun heading(leg: Pair<Offset, Offset>) = Math.toDegrees(atan2((leg.second.y - leg.first.y).toDouble(), (leg.second.x - leg.first.x).toDouble()))
    fun turn(from: Double, to: Double) = ((to - from + 540.0) % 360.0) - 180.0
    val first = heading(legs.first())
    var distance = 0.0
    var index = 0
    while (index < legs.size && abs(turn(first, heading(legs[index]))) < 30.0) {
        distance += (legs[index].second - legs[index].first).getDistance(); index++
    }
    val then = if (index >= legs.size) "then arrive at $destinationName"
        else if (turn(first, heading(legs[index])) > 0) "then turn left" else "then turn right"
    val turnLeft = if (index >= legs.size) null else turn(first, heading(legs[index])) > 0
    return RouteInstruction(first, distance, then, turnLeft)
}

private fun walkingTime(metres: Double): String {
    val seconds = (metres / 1.2).roundToInt()
    return if (seconds < 60) "~${seconds.coerceAtLeast(1)} s" else "~${(seconds + 30) / 60} min"
}

/** Canvas is a presentation of the existing real-device session, never a second positioning engine. */
@Composable
fun CanvasNavigationScreen(state: TurnAppState, actions: TurnAppActions) {
    // With the tester tools off and no map yet, Explore is one plain message and one button.
    if (!state.testerTools && state.projects.isEmpty() && !state.realMapReady && !state.startupLoading) EmptyExplore(actions)
    else CanvasNavigationContent(state, actions)
}

@Composable
private fun EmptyExplore(actions: TurnAppActions) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(NO_MAPS_YET, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        PrimaryButton(onClick = actions.onMapperImportRequested) { Text("Import a map") }
    }
}

internal const val NO_MAPS_YET = "No maps on this phone yet. Import one."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CanvasNavigationContent(state: TurnAppState, actions: TurnAppActions) {
    var sheet by rememberSaveable(state.screenStateKey) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(state.screenStateKey) { mutableStateOf("") }
    var category by rememberSaveable(state.screenStateKey) { mutableStateOf<String?>(null) }
    var startQuery by rememberSaveable(state.screenStateKey) { mutableStateOf("") }
    var showReferences by rememberSaveable(state.screenStateKey) { mutableStateOf(false) }
    var wifiStartChosen by rememberSaveable(state.screenStateKey) { mutableStateOf(false) }
    var startLabel by rememberSaveable(state.screenStateKey) { mutableStateOf<String?>(null) }
    var startPlaceId by rememberSaveable(state.screenStateKey) { mutableStateOf<String?>(null) }
    var positionOnly by rememberSaveable(state.screenStateKey) { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var startAttempted by rememberSaveable(state.screenStateKey) { mutableStateOf(false) }
    // Counts compass start attempts so a repeated failure (same status text) still opens the manual direction picker.
    var compassAttempt by rememberSaveable(state.screenStateKey) { mutableIntStateOf(0) }
    var confirmClearDestination by remember { mutableStateOf(false) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    var topBarPx by remember { mutableIntStateOf(0) }
    // The 1 Hz clock is read only by the live card and by derived values that change rarely, so the whole screen
    // does not recompose every second.
    val nowState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.liveRunning) { while (state.liveRunning) { nowState.longValue = System.currentTimeMillis(); delay(1000) } }
    val ageState = remember { derivedStateOf { state.liveEstimateEpochMillis?.let { (nowState.longValue - it).coerceAtLeast(0) / 1000 } } }
    val confidenceLevel by remember { derivedStateOf { navigationConfidenceLevel(state, ageState.value, nowState.longValue) } }
    val confidence = confidenceLevel.advice()
    val estimateStale by remember { derivedStateOf { (ageState.value ?: 0L) > 20L } }
    val guidance by remember { derivedStateOf { guidanceReady(state.realLiveInitialized, ageState.value, state.liveFloorTracking, state.liveLastKnown) } }
    val floorBannerNow by remember { derivedStateOf { floorBannerVisible(state.liveFloorTracking, nowState.longValue) } }
    val selected = state.destinations.firstOrNull { it.id == state.selectedDestinationId }
    // Phase 3: a destination picked from another floor of the building (null for places on the open floor).
    val otherFloorPlace = if (selected == null) state.selectedPlaceOnOtherFloor() else null
    // Multi-floor sessions: the destination keeps its name while the display shows another floor.
    val selectedName = selected?.name ?: state.liveDestination?.takeIf { state.liveRunning && it.id == state.selectedDestinationId }?.name
        ?: otherFloorPlace?.name
    LaunchedEffect(selected?.id, otherFloorPlace?.id) { if (selected != null || otherFloorPlace != null) positionOnly = false }
    // A start picked on the map no longer matches the label it was given when it changes elsewhere.
    LaunchedEffect(state.manualStartPoint) { if (state.manualStartPoint == null && !wifiStartChosen) { startLabel = null; startPlaceId = null } }
    val hasWalkableMap = state.allWalkablePolygons().any { it.size >= 3 }
    val busy = state.projectBusy || state.liveStarting || state.surveyRunning || state.surveyStarting || state.realHeadingAlignmentBusy
    val previewGraph = remember(state.activeProject, state.navigationPreviewGraph, state.hasUnsavedMapChanges, state.navigationNodes.toList(),
        state.navigationEdges.toList(), state.draftWalkablePolygon.toList(), state.draftWalls.toList(), state.otherWalkableRegions.toList()) {
        if(state.hasUnsavedMapChanges) null else state.navigationPreviewGraph ?: runCatching { state.draftNavigationGraph() }.getOrNull()
    }
    val previewStart = state.manualStartPoint
    val startChosen = previewStart != null || wifiStartChosen
    val destinationNode = previewGraph?.nodes?.firstOrNull { it.poiId == selected?.id && selected != null }
    // Step-free routes apply to the preview and the distances in the list too (D1).
    val previewResult = remember(previewGraph, previewStart, selected?.id, state.liveRunning, state.stepFreeRouting) {
        if (state.liveRunning || previewStart == null || destinationNode == null || previewGraph == null) null else runCatching {
            sameFloorRoute(previewGraph, MetricPoint(previewStart.x.toDouble(), previewStart.y.toDouble()), destinationNode.id, state.stepFreeRouting)
        }.getOrNull()
    }
    val routePreview = previewResult?.route
    // Distances to every place are worked out off the main thread (a big floor has hundreds of routes).
    val stepFree = state.stepFreeRouting
    var placeDistances by remember { mutableStateOf(emptyMap<String, Double>()) }
    LaunchedEffect(previewGraph, previewStart, stepFree) {
        placeDistances = if (previewGraph == null || previewStart == null) emptyMap() else withContext(Dispatchers.Default) {
            previewGraph.nodes.filter { it.poiId != null }.mapNotNull { node ->
                runCatching { sameFloorRoute(previewGraph, MetricPoint(previewStart.x.toDouble(), previewStart.y.toDouble()), node.id,
                    stepFree).route }.getOrNull()?.let { node.poiId!! to it.distanceMetres }
            }.toMap()
        }
    }
    // Route preview to another floor: planned by the view model for the chosen start (phase 3).
    val crossRoute = if (otherFloorPlace != null && !state.liveRunning) state.shownFloorRoute() else null
    val crossPreview = state.crossFloorPreview?.takeIf { otherFloorPlace != null && it.destinationId == otherFloorPlace.id &&
        it.floorId == state.activeProject?.floorId && it.start == previewStart?.let { p -> MetricPoint(p.x.toDouble(), p.y.toDouble()) } }
    val routeProblem = when {
        state.hasUnsavedMapChanges -> "Save map changes in Map setup to preview directions."
        otherFloorPlace != null -> when {
            !state.floorTrackingEnabled -> floorTrackingOffRouteText(otherFloorPlace.floorName)
            previewStart == null && wifiStartChosen -> "The route appears once Wi-Fi finds you."
            previewStart == null -> null
            crossPreview == null -> "Finding a route to ${otherFloorPlace.floorName}…"
            else -> crossPreview.problem
        }
        selected == null -> null
        destinationNode == null -> "${selected.name} has no connected path yet. Connect its entrance in Map setup."
        previewStart == null && wifiStartChosen -> "The route appears once Wi-Fi finds you."
        previewStart != null && routePreview == null && previewResult?.stepFreeBlocked == true -> noStepFreeRouteText(selected.name)
        previewStart != null && routePreview == null -> "No walkable route from this start. Choose another start or check paths in Map setup."
        else -> null
    }
    // Whether the chosen destination can be navigated to from the chosen start (unchanged for places on this floor).
    val destinationReady = when {
        otherFloorPlace != null -> state.floorTrackingEnabled && (previewStart == null || crossRoute != null)
        selected == null -> true
        else -> destinationNode != null && (previewStart == null || routePreview != null)
    }
    val canStart = !busy && !state.sessionLocked && !state.hasUnsavedMapChanges &&
        (if (selected == null && otherFloorPlace == null) positionOnly else destinationReady)
    // Screen directions as drawn on this map, converted to and from the map frame used for headings.
    fun cameraBearing() = 90.0 * state.mapQuarterTurns +
        (if (state.liveRunning) state.navigationCameraRotation else 0f)
    fun screenToMap(screenDegrees: Double) = ((screenDegrees + cameraBearing()) % 360.0 + 360.0) % 360.0
    fun mapToScreen(mapDegrees: Double) = ((mapDegrees - cameraBearing()) % 360.0 + 360.0) % 360.0
    fun openStart() { startQuery = ""; sheet = "start" }
    fun openDestinations(withCategory: String? = null) { query = ""; category = withCategory; sheet = "destinations" }
    fun openDirection() {
        state.headingChoiceConfirmed = false
        state.realHeadingStatus = "Stand still and choose the direction you are facing for this session"
        sheet = "direction"
    }
    fun primaryAction() = when {
        state.liveRunning || state.liveCloseFailed -> actions.onRealLiveToggled()
        !startChosen -> openStart()
        selected == null && otherFloorPlace == null && !positionOnly -> openDestinations()
        // With a map direction set the compass gives the facing direction, so Start is one tap (the sheet opens if it cannot).
        // The last compass start failed: do not retry it, go straight to choosing the direction.
        startAttempted && state.mapNorthOffset != null && state.realLiveStatus.startsWith("Compass") -> openDirection()
        !state.liveRunning && state.mapNorthOffset != null && canStart -> { state.startWithCompass = true; startAttempted = true; compassAttempt++; actions.onRealLiveToggled() }
        else -> openDirection()
    }
    LaunchedEffect(state.realLiveStatus, compassAttempt) {
        // The compass could not start the walk (unreliable or not ready): offer the manual direction instead.
        if (startAttempted && !state.liveRunning && !state.liveStarting && state.mapNorthOffset != null && state.realLiveStatus.startsWith("Compass") &&
            sheet == null) sheet = "direction"
    }
    fun selectStart(point: Offset, label: String, placeId: String? = null) {
        wifiStartChosen = false
        state.chooseKnownStart(point)
        startLabel = label; startPlaceId = placeId
        sheet = if (selected == null && otherFloorPlace == null && !positionOnly) { query = ""; category = null; "destinations" } else null
    }
    fun chooseDestination(id: String) {
        positionOnly = false
        actions.onDestinationSelected(id)
        sheet = if (!startChosen && !state.liveRunning) { startQuery = ""; "start" } else null
    }
    /** × on FROM: the start goes back to "Where are you?" (Your location while live, otherwise choose a start). */
    fun clearStart() {
        wifiStartChosen = false; startLabel = null; startPlaceId = null
        state.chooseKnownStart(null)
    }
    /** × on TO: no destination, no route, no guidance; back to browsing the map. */
    fun dropDestination() {
        positionOnly = false; sheet = null
        actions.onDestinationSelected(null)
        state.clearRoute()
    }
    fun clearDestination() { if (state.liveRunning) confirmClearDestination = true else dropDestination() }
    fun swap() {
        val formerStart = startPlaceId ?: return
        val target = destinationNode ?: return
        selectStart(Offset(target.point.x.toFloat(), target.point.y.toFloat()), "${selected?.name} entrance", selected?.id)
        actions.onDestinationSelected(formerStart)
    }
    fun chooseDirection(degrees: Double) {
        if (state.liveRunning) actions.onRealHeadingAligned(degrees)
        else {
            state.initialHeadingDegrees = degrees
            state.headingChoiceConfirmed = true
            state.realHeadingStatus = "Starting direction chosen · check the arrow before walking"
        }
    }
    BackHandler(state.pickingStart || state.pickingHeading || state.pickingHere || state.pickingTruth) { state.pickingStart = false; state.pickingHeading = false; state.pickingHere = false; state.pickingTruth = false }
    if (details) {
        Dialog(onDismissRequest = { details = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding()) {
                    TextButton(onClick = { details = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null); Text("Back to Explore") }
                    // The complete existing controls, raw PDR, Wi-Fi diagnostics and research views remain reachable.
                    NavigationScreen(state, actions)
                }
            }
        }
    }
    val live = state.liveRunning || state.liveStarting || state.liveCloseFailed
    val nav = liveNav(state, guidance, selectedName)
    val instruction = nav.instruction
    val floorBanner = live && floorBannerNow
    val connectorBanner = nav.connectorBanner
    val backdrop = rememberBackdrop()
    val tokens = TurnColors.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    // Draggable sheet (portrait): the downward offset in px (0 = fully open) and the stop (peek / half / full) it rests on.
    var sheetDrag by remember { mutableFloatStateOf(0f) }
    var sheetSnap by rememberSaveable(state.screenStateKey) { mutableIntStateOf(if (live) SheetSnap.PEEK else SheetSnap.FULL) }
    // Starting navigation tucks the sheet down to its peek; ending it brings it back to half height.
    var sheetLive by rememberSaveable(state.screenStateKey) { mutableStateOf(live) }
    LaunchedEffect(live) { if (live != sheetLive) { sheetLive = live; sheetSnap = if (live) SheetSnap.PEEK else SheetSnap.FULL } }
    val arrival = state.arrival
    LaunchedEffect(arrival) { if (arrival != null) { sheet = null; sheetSnap = SheetSnap.FULL } }
    // Something needs the user (floor question, off the map, lost presence, a floor notice): open to half height.
    // A drag afterwards wins until the next such event.
    val wifiNeedsYou = cardWifiNotice(state)?.let { it.action != com.turn.fieldtest.ui.WifiNoticeAction.NONE } == true
    val attentionKey = if (live) listOf(state.floorPrompt != null, state.liveOffMap, state.presenceBanner != null, state.floorLinkNotice, wifiNeedsYou) else null
    LaunchedEffect(attentionKey) {
        if (attentionKey != null && attentionKey.any { it == true || (it is String) } && sheetSnap == SheetSnap.PEEK) sheetSnap = SheetSnap.HALF
    }
    // A light buzz when the next instruction changes and when the confirmed floor changes.
    var lastThen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(instruction?.then) {
        val then = instruction?.then
        if (then != null && lastThen != null && then != lastThen) haptics.tick()
        if (then != null) lastThen = then
    }
    val shownFloorId = state.activeProject?.floorId
    var lastFloorId by remember { mutableStateOf(shownFloorId) }
    LaunchedEffect(shownFloorId) { if (state.liveRunning && shownFloorId != lastFloorId) haptics.tick(); lastFloorId = shownFloorId }
    // The tap handler reads the latest state each time but keeps one identity, so the map is not handed a new lambda every frame.
    val latestMapTap by rememberUpdatedState<(Offset, Float) -> Unit> { point, _ ->

            when {
                state.pickingHere && state.liveRunning -> { haptics.tick(); actions.onLiveHereTapped(point) }
                state.pickingTruth && state.liveRunning -> { haptics.tick(); actions.onTruthPointTapped(point) }
                state.pickingStart && !state.sessionLocked -> selectStart(point, "Point on map")
                state.pickingHeading -> {
                    val origin = if (state.liveRunning) state.realLivePosition else state.manualStartPoint
                    if (origin != null) runCatching {
                        MapHeading.toward(MetricPoint(origin.x.toDouble(), origin.y.toDouble()), MetricPoint(point.x.toDouble(), point.y.toDouble()))
                    }.onSuccess {
                        chooseDirection((Math.toDegrees(it) + 360.0) % 360.0)
                        state.pickingHeading = false; sheet = if (state.liveRunning) "options" else "direction"
                    }.onFailure { state.realHeadingStatus = it.message ?: "Choose a point farther ahead" }
                }
        }
    }
    val mapTap = remember { { point: Offset, tolerance: Float -> latestMapTap(point, tolerance) } }
    val floorIdForPreview = state.activeProject?.floorId
    val previewRouteOffsets = remember(routePreview, crossRoute, floorIdForPreview, state.liveRunning) {
        if (state.liveRunning) null
        else (routePreview?.points ?: crossRoute?.let { floorLeg(it, floorIdForPreview) }?.points)?.map { Offset(it.x.toFloat(), it.y.toFloat()) } ?: emptyList()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val density = LocalDensity.current
        val cardWidth = if (landscape) 340.dp else maxWidth.coerceAtMost(480.dp)
        val peekPx = with(density) { (120f * density.fontScale.coerceIn(1f, 1.6f)).dp.toPx() }
        val halfPx = with(density) { (maxHeight * 0.45f).toPx() }
        val sheetMaxHeight = if (landscape) maxHeight - 24.dp else maxHeight * 0.55f - 12.dp
        val canDrag = !landscape && arrival == null
        val stops = if (landscape) listOf(0f, 0f, 0f) else sheetStopOffsets(cardHeightPx.toFloat(), peekPx, halfPx)
        val stopsNow by rememberUpdatedState(stops)
        val canDragNow by rememberUpdatedState(canDrag)
        val maxSheetDrag = stops[SheetSnap.PEEK]
        fun animateSheetTo(offset: Float) {
            scope.launch { animate(sheetDrag, offset, animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)) { v, _ -> sheetDrag = v } }
        }
        fun settleSheet(offset: Float) {
            val index = stopsNow.indexOfLast { abs(it - offset) < 1f }.coerceAtLeast(0)
            if (abs(offset - sheetDrag) > 1f && index != sheetSnap) haptics.tick()
            sheetSnap = index
            animateSheetTo(offset)
        }
        // Rest on the chosen stop whenever it, the content height or the screen size changes.
        LaunchedEffect(stops, sheetSnap, canDrag) {
            val target = if (canDrag) stops[sheetSnap.coerceIn(0, 2)] else 0f
            if (abs(target - sheetDrag) > 1f) animate(sheetDrag, target, animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)) { v, _ -> sheetDrag = v }
        }
        // Dragging anywhere on the sheet: when the inner list is at its top, a downward drag moves the sheet and an
        // upward one opens it before the content scrolls. A fling (or letting go) settles on the nearest stop.
        val sheetConnection = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (!canDragNow || available.y >= 0f || sheetDrag <= 0f) return Offset.Zero
                    val moved = (sheetDrag + available.y).coerceAtLeast(0f) - sheetDrag
                    sheetDrag += moved
                    return Offset(0f, moved)
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    val max = stopsNow[SheetSnap.PEEK]
                    if (!canDragNow || available.y <= 0f || sheetDrag >= max) return Offset.Zero
                    val moved = (sheetDrag + available.y).coerceAtMost(max) - sheetDrag
                    sheetDrag += moved
                    return Offset(0f, moved)
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (!canDragNow) return Velocity.Zero
                    // Dragged fully open by the content: rest on FULL so the map insets and controls follow.
                    if (sheetDrag <= 0.5f) { if (sheetSnap != SheetSnap.FULL) sheetSnap = SheetSnap.FULL; return Velocity.Zero }
                    settleSheet(chooseSnapOffset(sheetDrag, available.y, stopsNow))
                    return available
                }
                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    if (canDragNow && sheetDrag <= 0.5f && sheetSnap != SheetSnap.FULL) sheetSnap = SheetSnap.FULL
                    // A slow fling can leave the sheet between stops: settle on the nearest one.
                    if (canDragNow && available.y <= 600f && abs(sheetDrag - stopsNow[sheetSnap.coerceIn(0, 2)]) > 1f) {
                        settleSheet(stopsNow.minByOrNull { abs(it - sheetDrag) } ?: 0f); return Velocity.Zero
                    }
                    if (!canDragNow || available.y <= 600f) return Velocity.Zero
                    settleSheet(chooseSnapOffset(sheetDrag, available.y, stopsNow))
                    return available
                }
            }
        }
        // The map viewport follows the visible sheet while navigating (the follow camera keeps the dot above it);
        // planning keeps the open sheet's height, so moving the sheet never re-fits the camera.
        val cardHeight = with(density) { cardHeightPx.toDp() }
        // Follows the resting stop, not every frame of a drag, so dragging the sheet never recomposes the map.
        val restingDrag = if (arrival == null) stops[sheetSnap.coerceIn(0, 2)].coerceIn(0f, maxSheetDrag) else 0f
        val visibleCardHeight = with(density) { (cardHeightPx - restingDrag).coerceAtLeast(0f).toDp() }
        // The banner column's measured height (not a guess) is how far down the map's usable area starts.
        val fallbackTop = if (live) 104.dp else if (state.pickingStart || state.pickingHeading) 76.dp else 124.dp
        val topInset = if (topBarPx > 0) with(density) { topBarPx.toDp() } else fallbackTop
        val mapInsets = if (landscape) PaddingValues(start = cardWidth + 16.dp, top = topInset, end = 8.dp, bottom = 8.dp)
            else PaddingValues(top = topInset, bottom = (if (state.liveRunning) visibleCardHeight else cardHeight) + 8.dp,
                start = 8.dp, end = 8.dp)
        NavigationMap(state, Modifier.fillMaxSize().backdropSource(backdrop), showPosition = true, showGraph = state.debugOverlays,
            showReferences = state.pickingStart, viewportPadding = mapInsets, compactControls = false,
            previewRoute = previewRouteOffsets,
            focusDestination = !state.pickingStart && !state.pickingHeading,
            controlsPadding = if (landscape) PaddingValues(12.dp) else PaddingValues(end = 12.dp, bottom = visibleCardHeight + 16.dp),
            rotateToFit = true, roomLabels = true,
            liveFollowView = true, holdCameraBearing = state.pickingHeading || state.pickingHere || state.pickingTruth || sheet == "direction",
            // While navigating to a place, a tap on another room must not silently swap the destination (pocket taps,
            // panning): change it from the destination field instead.
            onDestinationTapped = if (state.pickingStart || state.pickingHeading || state.pickingHere || state.pickingTruth ||
                (state.liveRunning && state.selectedDestinationId != null)) null else actions.onDestinationSelected,
            onTap = mapTap)
        // In landscape the sheet sits at the start, so the banners start after it (the floor badge below does the same).
        Column(Modifier.align(if (landscape) Alignment.TopStart else Alignment.TopCenter)
            .onSizeChanged { topBarPx = it.height }
            .then(if (landscape) Modifier.padding(start = cardWidth + 28.dp, end = 72.dp, top = 10.dp, bottom = 10.dp)
                else Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live) {
                LiveBannerStack(state, actions, nav, selectedName, guidance, confidence, floorBanner, { mapToScreen(it) }, showFloorPrompt = false) {
                    IconButton(onClick = { state.navigationFullscreen = true }) { Icon(Icons.Outlined.Fullscreen, "Full screen map") }
                    IconButton(onClick = { sheet = "options" }) { Icon(Icons.Outlined.MoreHoriz, "Map options") }
                }
            } else if (state.pickingStart || state.pickingHeading) {
                FrostedSurface(shape = CircleShape, backdrop = backdrop, shadow = Elevation.floating) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (state.pickingStart) Icons.Outlined.TouchApp else Icons.Outlined.Explore, null, tint = MaterialTheme.colorScheme.primary)
                        Text(if (state.pickingStart) "Tap where you are standing" else "Tap a point ahead of you, at least 1 m away",
                            Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = {
                            val wasPickingHeading=state.pickingHeading
                            state.pickingStart = false; state.pickingHeading = false
                            sheet = if (state.liveRunning) "options" else if (wasPickingHeading) "direction" else "start"
                        }) { Text("Cancel") }
                    }
                }
            } else {
                // Frosted search pill floating over the map. "Search places" has its own wide tap zone; the floor chip and the
                // two buttons sit compactly at the end, so a tap in the middle of the bar always opens search.
                FrostedSurface(shape = CircleShape, backdrop = backdrop, shadow = Elevation.floating) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "Search places") { openDestinations() }.padding(start = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Search places", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        FloorSwitcher(state, actions)
                        IconButton(onClick = { state.navigationFullscreen = true }) {
                            Icon(Icons.Outlined.Fullscreen, "Full screen map", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = { sheet = "options" }) {
                            Icon(Icons.Outlined.MoreVert, "Map options", tint = MaterialTheme.colorScheme.primary) }
                    }
                }
                val shownCategories = shownTypes(state.destinations.map { it.kind to it.name })
                if (shownCategories.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shownCategories.forEach { c ->
                        Surface(onClick = { openDestinations(c.name) }, shape = CircleShape, color = tokens.frost.copy(alpha = 0.96f),
                            modifier = Modifier.padding(vertical = 2.dp).softShadow(CircleShape, 6.dp)) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(c.icon(), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(c.plural, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
        // Floor badge over the map while navigating, so the floor is clear without opening the sheet.
        val badgeFloor = if (state.liveRunning) state.liveFloorTracking?.let { t ->
            t.sessionFloors.firstOrNull { it.id == state.activeProject?.floorId }?.name ?: t.floorName } else null
        if (badgeFloor != null) Surface(shape = CircleShape, color = tokens.raised.copy(alpha = 0.95f), contentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.TopStart).padding(start = if (landscape) cardWidth + 28.dp else 14.dp, top = topInset + 8.dp)
                .softShadow(CircleShape, Elevation.floating).clearAndSetSemantics { contentDescription = "Floor ${floorBadgeLabel(badgeFloor)}" }) {
            Text(floorBadgeLabel(badgeFloor), Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        if (!state.pickingStart && !state.pickingHeading) FrostedSurface(
            modifier = Modifier.align(if (landscape) Alignment.BottomStart else Alignment.BottomCenter).width(cardWidth)
                .then(if (landscape) Modifier.padding(12.dp) else Modifier).onSizeChanged { cardHeightPx = it.height }
                // Placement-only offset (a lambda, no recomposition) so the frosted blur origin follows the sheet.
                .offset { androidx.compose.ui.unit.IntOffset(0, if (arrival == null) sheetDrag.coerceIn(0f, maxSheetDrag).roundToInt() else 0) },
            shape = if (landscape) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            backdrop = backdrop) {
          Column(Modifier.nestedScroll(sheetConnection)) {
            // Grab handle: drag the sheet between peek, half and full, or tap it to step through them (portrait only).
            if (!landscape && arrival == null) Box(Modifier.fillMaxWidth().height(32.dp)
                .semantics { contentDescription = "Details sheet" }
                .draggable(rememberDraggableState { delta -> sheetDrag = (sheetDrag + delta).coerceIn(0f, maxSheetDrag) },
                    Orientation.Vertical, onDragStopped = { velocity -> settleSheet(chooseSnapOffset(sheetDrag, velocity, stopsNow)) })
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Resize details") {
                    settleSheet(nextOpenerOffset(sheetDrag, stopsNow)) },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)))
            }
            Column(Modifier.padding(horizontal = 18.dp).padding(top = if (landscape || arrival != null) 20.dp else 0.dp, bottom = 14.dp)
                .heightIn(max = sheetMaxHeight)
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (arrival == null) PermissionNoticeCard(state, com.turn.fieldtest.platform.permissions.PermissionSource.NAVIGATION,
                    actions.onOpenAppSettings, actions.onOpenLocationSettings)
                if (live && arrival != null) ArrivalCard(arrival, actions.onArrivalDone, actions.onNavigateSomewhereElse)
                else if (live) LiveCard(state, actions, selectedName, confidenceLevel, estimateStale, busy, onDirection = { sheet = "direction" },
                    onDestination = { openDestinations() }, onStop = actions.onRealLiveToggled,
                    onImHere = { state.pickingHere = true; sheetSnap = SheetSnap.PEEK },
                    onMarkTruth = { state.pickingHere = false; state.pickingTruth = true; sheetSnap = SheetSnap.PEEK },
                    onMarker = actions.onRawMarker, onFloorPicked = actions.onLiveFloorPicked, nowState = nowState,
                    onFloorViewed = actions.onLiveFloorViewed, onPromptFloor = actions.onFloorPromptAnswered,
                    onPromptSame = actions.onFloorPromptSameFloor, onHold = actions.onFloorHoldMarker)
                else {
                    Text("Plan your route", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    FromToCard(
                        from = when { previewStart != null -> startLabel ?: "Point on map"; wifiStartChosen -> "Wi-Fi will find me"; else -> null },
                        to = selected?.name ?: otherFloorPlace?.let { "${it.name} · ${it.floorName}" } ?: if (positionOnly) "Just my position" else null,
                        onFrom = { openStart() }, onTo = { openDestinations() },
                        onSwap = if (startPlaceId != null && destinationNode != null) ({ swap() }) else null,
                        enabled = !busy && !state.sessionLocked,
                        onClearFrom = { clearStart() }, onClearTo = { clearDestination() },
                    )
                    if (routePreview != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RouteStat("%.0f m".format(routePreview.distanceMetres), "Walking distance", Modifier.weight(1f))
                        RouteStat(walkingTime(routePreview.distanceMetres), "At walking pace", Modifier.weight(1f))
                    }
                    if (crossRoute != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RouteStat("%.0f m".format(crossRoute.route.walkMetres), "Walking distance", Modifier.weight(1f))
                            RouteStat("~${kotlin.math.ceil(crossRoute.route.seconds / 60.0).toInt().coerceAtLeast(1)} min",
                                "With stairs or lifts", Modifier.weight(1f))
                        }
                        FloorLegList(floorLegRows(crossRoute, state.activeProject?.floorId))
                    }
                    routeProblem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (state.testerTools && selected != null && (destinationNode == null || (previewStart != null && routePreview == null)))
                        TextButton(onClick = { state.selectDestination(TurnDestination.FLOOR_EDITOR) }) { Text("Open Map setup") }
                    val planNotice = cardWifiNotice(state)
                    if (planNotice != null) WifiProblemCard(planNotice, actions.onOpenWifiSettings, actions.onOpenLocationSettings, actions.onOpenAppSettings)
                    else if (startAttempted || state.realWifiIssue != null) Text(state.realWifiIssue ?: state.realLiveStatus,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!hasWalkableMap && !state.testerTools) Text("This floor has no map yet.", style = MaterialTheme.typography.bodyMedium)
                    else PrimaryButton(onClick = { if (hasWalkableMap) primaryAction() else state.selectDestination(TurnDestination.FLOOR_EDITOR) },
                        enabled = !busy && !state.sessionLocked && (!hasWalkableMap || !state.hasUnsavedMapChanges) && destinationReady,
                        modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.NearMe, null); Spacer(Modifier.width(8.dp))
                        Text(if (!hasWalkableMap) "Prepare this floor" else "Start navigation", fontWeight = FontWeight.Bold)
                    }
                    if (state.realLivePosition != null) Text("Grey dot: where you were when navigation ended", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.destinations.isEmpty()) Text(if (hasWalkableMap) "No places yet — add places and paths in Map setup to get directions."
                        else "No map yet — map this floor with your phone (Tools) or import a floor plan picture in Map setup.", style = MaterialTheme.typography.bodySmall)
                }
            }
          }
        }
    }
    // Clearing the destination while navigating ends navigation, so it asks first (the same dialog as Back on Explore).
    if (confirmClearDestination) com.turn.fieldtest.ui.components.ConfirmDialog(
        title = "End navigation?", message = "Navigation stops and the destination is cleared.", confirmLabel = "End navigation",
        onConfirm = { if (state.liveRunning) actions.onRealLiveToggled(); dropDestination() },
        onDismiss = { confirmClearDestination = false }, dismissLabel = "Keep going")
    if (sheet != null) ModalBottomSheet(onDismissRequest = { sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tokens.raised, tonalElevation = 0.dp, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        val listModifier = Modifier.fillMaxWidth().heightIn(max = 600.dp).imePadding()
        val listPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
        // Long place lists scroll as lazy lists: only the rows on screen are built.
        when (sheet) {
            "destinations" -> {
                // Phase 3: places on the building's other floors, grouped by floor below this floor's list.
                val otherFloorPlaces = state.buildingPlaces.filter { it.floorId != state.activeProject?.floorId }
                val shownCategories = shownTypes(state.destinations.map { it.kind to it.name } + otherFloorPlaces.map { it.kind to it.name })
                val filtered = state.destinations.filter { it.id != startPlaceId && it.name.contains(query.trim(), ignoreCase = true) && inCategory(it.kind, it.name, category) }
                    .sortedWith(compareBy({ placeDistances[it.id] ?: Double.MAX_VALUE }, { it.name }))
                val otherGroups = otherFloorPlaceGroups(state.activeProject?.floorId, otherFloorPlaces) {
                    it.name.contains(query.trim(), ignoreCase = true) && inCategory(it.kind, it.name, category) }
                LazyColumn(listModifier, contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text("Where to?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                    if (startChosen) item { Text("Start set. Now choose where you want to go.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    item { OutlinedTextField(query, { query = it }, placeholder = { Text("Search rooms & places") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape) }
                    if (shownCategories.size > 1) item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            shownCategories.forEach { c -> FilterChip(category == c.name, { category = if (category == c.name) null else c.name }, { Text(c.plural) },
                                leadingIcon = { Icon(c.icon(), null, Modifier.size(18.dp)) }) }
                        }
                    }
                    if (filtered.isEmpty() && otherGroups.isEmpty()) item {
                        Column {
                            Text(if (state.destinations.isEmpty() && otherFloorPlaces.isEmpty()) "There are no places on this floor yet." else "No places match your search.")
                            if (state.testerTools) TextButton(onClick = { sheet = null; state.selectDestination(TurnDestination.FLOOR_EDITOR) }) { Text("Add places in Map setup") }
                        }
                    }
                    if (otherGroups.isNotEmpty() && filtered.isNotEmpty()) item { FloorGroupHeader("${state.floorName} · this floor") }
                    items(filtered, key = { it.id }) { poi ->
                        val connected = state.navigationNodes.any { it.poiId == poi.id }
                        PlaceRow(poi.name, if (!connected) "Entrance not connected" else state.floorName,
                            trailing = placeDistances[poi.id]?.let { "%.0f m".format(it) }, selected = poi.id == state.selectedDestinationId,
                            badge = poi.name.filter { it.isDigit() }.takeLast(3).ifEmpty { null }, icon = RoomType.of(poi.kind, poi.name).icon()) { chooseDestination(poi.id) }
                    }
                    otherGroups.forEach { group ->
                        item(key = "floor-${group.floorName}") { FloorGroupHeader("${levelBadge(group.level)} · ${group.floorName}") }
                        items(group.places, key = { "other-${it.id}" }) { place ->
                            PlaceRow(place.name, if (place.connected) "On ${place.floorName} · directions between floors"
                                else "On ${place.floorName} · entrance not connected", trailing = null,
                                selected = place.id == state.selectedDestinationId,
                                badge = place.name.filter { it.isDigit() }.takeLast(3).ifEmpty { null }, icon = RoomType.of(place.kind, place.name).icon()) { chooseDestination(place.id) }
                        }
                    }
                    item {
                        TextButton(onClick = {
                            actions.onDestinationSelected(null); positionOnly = true
                            sheet = if (startChosen) null else { startQuery = ""; "start" }
                        }, enabled = !busy && !state.sessionLocked && hasWalkableMap && !state.hasUnsavedMapChanges) {
                            Icon(Icons.Outlined.MyLocation, null); Spacer(Modifier.width(8.dp)); Text("Just show my position")
                        }
                    }
                }
            }
            "start" -> {
                val enabled = !busy && !state.sessionLocked
                val places = state.destinations.filter { it.name.contains(startQuery.trim(), ignoreCase = true) }
                val points = state.referencePoints.filter { it.label.contains(startQuery.trim(), ignoreCase = true) }
                LazyColumn(listModifier, contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text("Where are you now?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                    item { OutlinedTextField(startQuery, { startQuery = it }, placeholder = { Text("Search rooms & Wi-Fi spots") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) }
                    if (startQuery.isBlank()) {
                        // Fastest first: let Wi-Fi find you; no tapping needed.
                        item { ActionRow(Icons.Outlined.Wifi, WIFI_START, "Works once you've recorded Wi-Fi on this floor · waits until it's sure", enabled) {
                            state.chooseKnownStart(null); wifiStartChosen = true; startLabel = null; startPlaceId = null
                            sheet = if (positionOnly || selected != null) null else { query = ""; category = null; "destinations" }
                        } }
                        item { ActionRow(Icons.Outlined.TouchApp, "Pick on map", "Tap the spot you're standing on", enabled) {
                            state.pickingStart = true; state.pickingHeading = false; sheet = null
                        } }
                    }
                    if (places.isNotEmpty()) item { Text("Stand at a room's door", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(places, key = { it.id }) { place ->
                        val node = previewGraph?.nodes?.firstOrNull { it.poiId == place.id }
                        val valid = node != null && previewGraph.floor.isWalkable(node.point)
                        PlaceRow(place.name, if (valid) "Entrance" else "Entrance not connected · pick on map instead", trailing = null,
                            selected = place.id == startPlaceId, badge = place.name.filter { it.isDigit() }.takeLast(3).ifEmpty { null },
                            enabled = valid && enabled) {
                            node?.let { selectStart(Offset(it.point.x.toFloat(), it.point.y.toFloat()), "${place.name} entrance", place.id) }
                        }
                    }
                    if (points.isNotEmpty()) {
                        if (startQuery.isBlank()) item { TextButton(onClick = { showReferences = !showReferences }) {
                            Text(if (showReferences) "Hide Wi-Fi spots" else "Show Wi-Fi spots (${points.size})")
                        } }
                        if (showReferences || startQuery.isNotBlank()) items(points, key = { "spot-${it.id}" }) { point ->
                            PlaceRow(point.label, "Wi-Fi spot · stand exactly on its floor sticker", trailing = null, selected = false,
                                badge = null, enabled = enabled) { selectStart(point.metres, point.label) }
                        }
                    }
                    if (startQuery.isNotBlank() && places.isEmpty() && points.isEmpty()) item { Text("No locations match your search.") }
                }
            }
            else -> Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (sheet) {
                "direction" -> {
                    Text(if (state.liveRunning) "Adjust your direction" else "Which way are you facing?",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    // With "Set map direction" done, the compass gives the facing direction: one tap starts. The manual choice
                    // below stays as the fallback (and overrides the compass).
                    if (!state.liveRunning && state.mapNorthOffset != null) {
                        Text("Your compass already knows which way you are facing.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { state.startWithCompass = true; startAttempted = true; compassAttempt++; sheet = null; actions.onRealLiveToggled() },
                            enabled = canStart, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) {
                            Text("Go · direction from the compass", fontWeight = FontWeight.Bold)
                        }
                        Text("Or choose the direction yourself", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text("Hold the phone flat and point its top edge the way you'll walk. Then pick the matching direction on the map.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val chosenScreen = if (state.headingChoiceConfirmed || state.liveRunning)
                        mapToScreen(if (state.liveRunning) state.realLiveHeadingDegrees else state.initialHeadingDegrees) else null
                    DirectionDial(chosenScreen, Modifier.align(Alignment.CenterHorizontally))
                    listOf(listOf("↑ Up" to 90.0, "↓ Down" to 270.0), listOf("← Left" to 180.0, "Right →" to 0.0)).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (name, screenDegrees) ->
                                val on = !state.liveRunning && state.headingChoiceConfirmed && chosenScreen != null && abs(chosenScreen - screenDegrees) < 0.5
                                if (on) Button(onClick = { chooseDirection(screenToMap(screenDegrees)) }, enabled = !busy, modifier = Modifier.weight(1f),
                                    shape = CircleShape) { Text(name) }
                                else OutlinedButton(onClick = { chooseDirection(screenToMap(screenDegrees)) }, enabled = !busy, modifier = Modifier.weight(1f),
                                    shape = CircleShape) { Text(name) }
                            }
                        }
                    }
                    OutlinedButton(onClick = { state.pickingHeading = true; state.pickingStart = false; sheet = null },
                        enabled = !busy && (if (state.liveRunning) state.realLivePosition != null else state.manualStartPoint != null),
                        modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                        Icon(Icons.Outlined.Explore, null); Spacer(Modifier.width(8.dp)); Text("Tap a point ahead on the map")
                    }
                    Text(state.realHeadingStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    routeProblem?.takeIf { !state.liveRunning }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (!state.liveRunning) Button(onClick = { state.startWithCompass = false; startAttempted = true; sheet = null; actions.onRealLiveToggled() },
                        enabled = canStart && state.headingChoiceConfirmed, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = CircleShape) { Text("I'm facing this way · Go", fontWeight = FontWeight.Bold) }
                    else Button(onClick = { sheet = null }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Done") }
                    TextButton(onClick = { sheet = null; details = true }) { Text("Advanced: all direction controls") }
                }
                "options" -> {
                    Text("Map & tracking", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (state.darkTheme) Icons.Outlined.DarkMode else Icons.Outlined.LightMode, null)
                        Text("Dark mode", Modifier.weight(1f).padding(start = 12.dp))
                        Switch(state.darkTheme, { state.darkTheme = it }, modifier = Modifier.semantics { contentDescription = "Dark mode" })
                    }
                    TextButton(onClick = { sheet = null; state.navigationFullscreen = true }) { Icon(Icons.Outlined.Fullscreen, null); Text("Full screen map") }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("3D map view", Modifier.weight(1f))
                        Switch(state.navigationTiltEnabled, { state.navigationTiltEnabled = it },
                            modifier = Modifier.semantics { contentDescription = "3D map view" })
                    }
                    if (state.liveRunning) {
                        val wait = (((state.realWifiNextPermittedRequestEpochMillis ?: 0L) - nowState.longValue + 999) / 1000).coerceAtLeast(0)
                        OutlinedButton(onClick = actions.onRealLiveScanRequested, enabled = wait == 0L && !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (wait > 0) "Wi-Fi scan available in ${wait}s" else "Scan Wi-Fi now")
                        }
                        if (state.testerTools) Text(state.realWifiEvidenceStatus, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = actions.onRealLiveRelocalizationRequested, enabled = !busy) { Text("Find me again") }
                        TextButton(onClick = { sheet = "direction" }, enabled = !busy) { Text("Adjust direction") }
                        if (state.testerTools) Text(state.realLiveRecordingStatus, style = MaterialTheme.typography.bodySmall)
                    }
                    StepFreeRouteOption(state)
                    MapDirectionSection(state, live, actions.onSetMapDirection)
                    // Real settings, not tester tools: the app text points users here to turn them on.
                    // Per floor; off by default (only an explicit choice turns it on).
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Mirror left/right")
                            Text("Swaps the dot's left and right turns on this floor (off by default). Flip it only if turning on the spot turns the arrow the other way.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(state.floorMirrored, { state.floorMirrored = it }, enabled = !live,
                            modifier = Modifier.semantics { contentDescription = "Mirror left/right" })
                    }
                    FloorTrackingOptions(state, live)
                    if (state.testerTools) {
                    HorizontalDivider()
                    Text("Advanced", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("For testing how tracking works. Settings that affect a recording can't change while navigating.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Show tracking details on the map")
                            Text("Paths, nodes and the raw tracking layers below", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(state.debugOverlays, { state.debugOverlays = it },
                            modifier = Modifier.semantics { contentDescription = "Show tracking details on the map" })
                    }
                    if (state.debugOverlays) {
                        OverlayChoice("Raw step path (PDR)", state.showRawPdr) { state.showRawPdr = it }
                        OverlayChoice("Wi-Fi fixes", state.showWifiFixes) { state.showWifiFixes = it }
                        OverlayChoice("Particles", state.showParticles) { state.showParticles = it }
                    }
                    // Locked while tracking so a recorded session never mixes runs with and without magnetic evidence.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Magnetic corrections")
                            Text(if (live) state.realMagneticStatus else "Uses recorded magnetic paths · ${state.magneticCoverage.size} map cells recorded on this floor",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(state.magneticCorrectionsEnabled, { state.magneticCorrectionsEnabled = it }, enabled = !live,
                            modifier = Modifier.semantics { contentDescription = "Magnetic corrections" })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Show Wi-Fi estimate")
                            Text("A hollow \"Wi-Fi\" marker where the latest scan puts you", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(state.showWifiEstimate, { state.showWifiEstimate = it },
                            modifier = Modifier.semantics { contentDescription = "Show Wi-Fi estimate" })
                    }
                    // The source switches live in Diagnostics (locked while a session runs); this only names them and links there.
                    TextButton(onClick = { sheet = null; state.navigationFullscreen = false; state.selectDestination(com.turn.fieldtest.ui.model.TurnDestination.RADIO_DIAGNOSTICS) }) {
                        Text("Floor detection sources: ${floorSourcesSummary(state.sessionFloorSources ?: state.floorSources)} · change in Diagnostics")
                    }
                    TextButton(onClick = { sheet = null; details = true }) { Text("All controls and research details") }
                    }
                    TextButton(onClick = { sheet = null; state.openTools() }) { Text("Open Tools (Map setup, Record Wi-Fi…)") }
                }
            }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun LiveCard(state: TurnAppState, actions: TurnAppActions, destination: String?, level: NavigationConfidence, stale: Boolean, busy: Boolean,
    onDirection: () -> Unit, onDestination: () -> Unit, onStop: () -> Unit, onImHere: () -> Unit, onMarkTruth: () -> Unit = {}, onMarker: (String) -> Unit = {}, onFloorPicked: (String) -> Unit = {},
    nowState: State<Long> = mutableLongStateOf(System.currentTimeMillis()), onFloorViewed: (String) -> Unit = {}, onPromptFloor: (String) -> Unit = {},
    onPromptSame: () -> Unit = {}, onHold: (com.turn.fieldtest.core.ConnectorKind, Boolean) -> Unit = { _, _ -> }) {
    // Read here, in the live card only, so the 1 Hz clock recomposes this card and not the whole screen.
    val now = nowState.value
    val (pill, pillColor) = when {
        state.liveStarting -> "Starting" to TurnAmber
        !state.realLiveInitialized -> "Locating" to TurnAmber
        stale -> "Signal lost" to TurnRed
        level == NavigationConfidence.HEADING_UNAVAILABLE || level == NavigationConfidence.HEADING_STALE -> "Heading paused" to TurnAmber
        state.realLiveConfidence >= 0.65 -> "Good signal" to TurnMint
        else -> "Low accuracy" to TurnAmber
    }
    // The first row is all the collapsed sheet shows: where you are going, what is left, and a way to stop.
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(destination ?: "Live position", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val left = state.remainingDistanceMetres
            if (destination != null && left != null) Text(remainingText(left), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        FilledTonalButton(onClick = onStop, enabled = !busy || state.liveCloseFailed, shape = CircleShape) {
            Text(if (state.liveCloseFailed) "Retry saving" else if (state.liveStarting) "Starting…" else "End navigation")
        }
    }
    state.floorPrompt?.let { FloorPromptCard(it, onPromptFloor, onPromptSame) }
    WifiProblem(state, actions)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val tokens = TurnColors.current
        val pillText = when (pillColor) { TurnMint -> tokens.success; TurnRed -> tokens.danger; else -> tokens.warning }
        Surface(shape = CircleShape, color = pillColor.copy(alpha = if (tokens.dark) 0.20f else 0.14f)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(Modifier.size(7.dp), shape = CircleShape, color = pillText) {}
                Text(pill, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = pillText)
            }
        }
        Spacer(Modifier.weight(1f))
        state.liveFloorTracking?.let { Spacer(Modifier.width(6.dp)); FloorChip(it, onFloorPicked, onFloorViewed, state.activeProject?.floorId, state.testerTools) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (destination != null) RouteStat(state.remainingDistanceMetres?.let { "%.0f m".format(it) } ?: "–",
            if (stale) "Last known" else "Left", Modifier.weight(1f))
        RouteStat(state.realLiveUncertaintyMetres?.let { "±%.1f m".format(it) } ?: "–", "Accuracy", Modifier.weight(1f))
        RouteStat("${state.realLiveStepCount}", "Steps", Modifier.weight(1f))
    }
    // Phase 3: the legs of a route to another floor; the confirmed floor's leg is bold and moves on with it.
    state.liveFloorRoute?.let { FloorLegList(floorLegRows(it, state.activeProject?.floorId)) }
    if (state.testerTools && headingCheckHintVisible(state.liveStartedEpochMillis, now))
        Text(HEADING_CHECK_HINT, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    if (state.floorChangePending) FloorQuickPick(state, onFloorPicked)
    if (state.testerTools && state.liveFloorTracking != null) {
        val names: (String) -> String = { id -> state.liveFloorTracking?.sessionFloors?.firstOrNull { it.id == id }?.name ?: id }
        val thinks = wifiThinksText(state.wifiGhost, state.liveFloorTracking?.floorId, now, names)
        FloorDiagnosticsLines(state, thinks)
    }
    if (state.nearStairsOrLift && !state.rawRecording) FloorHoldChips(onHold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = onDestination, contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Outlined.Place, null); Spacer(Modifier.width(6.dp)); Text(if (destination == null) "Choose destination" else "Change destination")
        }
        // Re-seed the dot where you stand, e.g. after walking somewhere the map does not cover.
        TextButton(onClick = onImHere, enabled = state.liveRunning && !state.liveStarting, contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Outlined.TouchApp, null); Spacer(Modifier.width(6.dp)); Text(IM_HERE)
        }
        // Test tool: says where you really are, to measure the error (nothing moves).
        if (state.testerTools) TextButton(onClick = onMarkTruth, enabled = state.liveRunning && !state.liveStarting, contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Outlined.MyLocation, null); Spacer(Modifier.width(6.dp)); Text("Mark true position")
        }
    }
    if (state.testerTools && state.realTestSamples.isNotEmpty()) {
        val truth = com.turn.fieldtest.data.repository.TruthSummary.of(state.realTestSamples.toList())
        Text("True-position checks: ${truth.count} · mean error ${truth.meanErrorMetres?.let { "%.1f m".format(it) } ?: "-"}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (state.testerTools && state.realEvaluationStatus.startsWith("Capture rejected")) Text(state.realEvaluationStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (state.rawRecording) LiveMarkerStrip(state, onMarker, onHold)
    OutlinedButton(onClick = onDirection, enabled = !busy && state.liveRunning, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
        Text("Adjust direction")
    }
}

/** Wi-Fi trouble on the live card: plain words and the fix when we know the cause, else the short status. */
@Composable
private fun WifiProblem(state: TurnAppState, actions: TurnAppActions) {
    val notice = cardWifiNotice(state)
    if (notice != null) WifiProblemCard(notice, actions.onOpenWifiSettings, actions.onOpenLocationSettings, actions.onOpenAppSettings)
    else if (!state.realLiveInitialized || state.realWifiIssue != null || state.liveCloseFailed)
        Text(state.realWifiIssue ?: state.realLiveStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/**
 * While a raw recording runs: ground-truth markers at hand on the navigation card (same grammar as Diagnostics). Each
 * tap buzzes and the line below names what was marked, with the floor as the user knows it.
 */
@Composable
private fun LiveMarkerStrip(state: TurnAppState, onMarker: (String) -> Unit,
    onHold: (com.turn.fieldtest.core.ConnectorKind, Boolean) -> Unit = { _, _ -> }) {
    val haptics = rememberHaptics()
    val markers = com.turn.fieldtest.platform.sensors.TraceMarkers
    val stairs = com.turn.fieldtest.core.ConnectorKind.STAIRS
    val lift = com.turn.fieldtest.core.ConnectorKind.LIFT
    val venueId = state.activeProject?.venueId
    val floors = state.projects.filter { it.venueId == venueId }.sortedByDescending { it.floorLevel }
        .mapNotNull { f -> runCatching { markers.arrived(f.floorId) }.getOrNull()?.let { "Arrived on ${f.floorName}" to it } }
    val holdFor = mapOf("Stairs ↑" to (stairs to true), "Stairs ↓" to (stairs to false), "Lift ↑" to (lift to true), "Lift ↓" to (lift to false))
    val chips = listOf(
        "Stairs ↑" to markers.verticalStart(stairs, up = true), "Stairs ↓" to markers.verticalStart(stairs, up = false),
        "Lift ↑" to markers.verticalStart(lift, up = true), "Lift ↓" to markers.verticalStart(lift, up = false),
        "Standing still" to markers.STILL,
    ) + floors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Recording · mark what happens", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = TurnColors.current.danger)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chips.forEach { (label, text) ->
                androidx.compose.material3.AssistChip(onClick = {
                    haptics.confirm(); onMarker(text)
                    // Stairs/Lift chips also start the floor-change hold in that direction.
                    holdFor[label]?.let { (kind, up) -> onHold(kind, up) }
                }, label = { Text(label, maxLines = 1) })
            }
        }
        state.rawMarkerFeedback?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

@Composable
internal fun FromToCard(from: String?, to: String?, onFrom: () -> Unit, onTo: () -> Unit, onSwap: (() -> Unit)?, enabled: Boolean,
                        onClearFrom: (() -> Unit)? = null, onClearTo: (() -> Unit)? = null) {
    Surface(shape = RoundedCornerShape(18.dp), color = TurnColors.current.card,
        modifier = Modifier.softShadow(RoundedCornerShape(18.dp), 4.dp)) {
        Box {
            // Room on the right for the swap button, so the clear (×) buttons sit beside it, not under it.
            val end = if (onSwap != null) 58.dp else 0.dp
            Column {
                FromToRow(true, "From", from, "Where are you?", enabled, onFrom,
                    onClear = onClearFrom.takeIf { from != null }, clearDescription = "Clear start", endPadding = end)
                HorizontalDivider(Modifier.padding(start = 42.dp), thickness = 0.5.dp, color = TurnColors.current.separator)
                FromToRow(false, "To", to, "Choose a destination", enabled, onTo,
                    onClear = onClearTo.takeIf { to != null }, clearDescription = "Clear destination", endPadding = end)
            }
            if (onSwap != null) FilledTonalIconButton(onClick = onSwap, enabled = enabled,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).size(48.dp)) {
                Icon(Icons.Outlined.SwapVert, "Swap start and destination")
            }
        }
    }
}

@Composable
private fun FromToRow(start: Boolean, label: String, value: String?, placeholder: String, enabled: Boolean, onClick: () -> Unit,
                      onClear: (() -> Unit)? = null, clearDescription: String = "", endPadding: androidx.compose.ui.unit.Dp = 0.dp) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        // With the 48 dp clear button the row keeps its height (48 + 2 × 7 ≈ the text's 40 + 2 × 11).
        .padding(start = 14.dp, end = if (onClear != null) endPadding else 14.dp + endPadding,
            top = if (onClear != null) 7.dp else 11.dp, bottom = if (onClear != null) 7.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (start) Surface(Modifier.size(14.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(3.5.dp, MaterialTheme.colorScheme.primary)) {}
        else Icon(Icons.Outlined.Place, null, tint = TurnRed, modifier = Modifier.size(18.dp).offset(x = (-2).dp))
        Column(Modifier.weight(1f)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold)
            Text(value ?: placeholder, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (value != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (value != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // A 48 dp touch target, as in map apps; the row itself still opens the picker.
        if (onClear != null) IconButton(onClick = onClear, enabled = enabled, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Outlined.Close, clearDescription, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun RouteStat(value: String, label: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = TurnColors.current.card.copy(alpha = 0.9f)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun DirectionDial(screenDegrees: Double?, modifier: Modifier = Modifier) {
    val ring = MaterialTheme.colorScheme.outlineVariant
    val fill = MaterialTheme.colorScheme.primaryContainer
    val arrow = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val inner = MaterialTheme.colorScheme.surface
    Box(modifier.size(150.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(fill.copy(alpha = 0.5f), r)
            drawCircle(ring, r, style = Stroke(1.dp.toPx()))
            drawCircle(inner, r * 0.62f)
            if (screenDegrees != null) {
                val a = Math.toRadians(screenDegrees)
                val tip = center + Offset(cos(a).toFloat(), -sin(a).toFloat()) * (r * 0.5f)
                drawLine(arrow, center, tip, 7.dp.toPx(), StrokeCap.Round)
                drawCircle(arrow, 9.dp.toPx(), tip)
            }
            drawCircle(arrow, 6.dp.toPx(), center)
        }
        Text("Up", Modifier.align(Alignment.TopCenter).padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = muted)
        Text("Down", Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = muted)
        Text("Left", Modifier.align(Alignment.CenterStart).padding(start = 6.dp), style = MaterialTheme.typography.labelSmall, color = muted)
        Text("Right", Modifier.align(Alignment.CenterEnd).padding(end = 6.dp), style = MaterialTheme.typography.labelSmall, color = muted)
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconChip(icon, size = 40.dp, filled = false)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OverlayChoice(name: String, selected: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f)); Switch(selected, change)
    }
}

@Composable
private fun PlaceRow(name: String, subtitle: String, trailing: String?, selected: Boolean, badge: String?,
    enabled: Boolean = true, icon: ImageVector = Icons.Outlined.Place, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(Modifier.size(40.dp), shape = RoundedCornerShape(11.dp),
            color = if (enabled) TurnColors.current.accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant) {
            Box(contentAlignment = Alignment.Center) {
                if (badge != null) Text(badge, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary)
                else Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) Icon(Icons.Outlined.Check, "Selected", tint = MaterialTheme.colorScheme.primary)
        else if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Floor heading in the destination search across floors (phase 3). */
@Composable
private fun FloorGroupHeader(text: String) {
    Text(text, Modifier.padding(top = 6.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
}

/** The Wi-Fi card, except when the permission card (or its own location/permission cause) already says it. */
private fun cardWifiNotice(state: TurnAppState): WifiNotice? = cardWifiNotice(state.realWifiIssueCode,
    state.permissionNotice?.source == com.turn.fieldtest.platform.permissions.PermissionSource.NAVIGATION)

/** Hidden only when the permission card is already up AND the cause is location or permission; every other case shows. */
internal fun cardWifiNotice(code: com.turn.fieldtest.platform.wifi.WifiScanIssue?, navigationPermissionCardShowing: Boolean): WifiNotice? {
    val sameCause = code == com.turn.fieldtest.platform.wifi.WifiScanIssue.LOCATION_SERVICES_DISABLED ||
        code == com.turn.fieldtest.platform.wifi.WifiScanIssue.PERMISSION_DENIED ||
        code == com.turn.fieldtest.platform.wifi.WifiScanIssue.SECURITY_EXCEPTION
    return if (navigationPermissionCardShowing && sameCause) null else wifiNotice(code)
}
