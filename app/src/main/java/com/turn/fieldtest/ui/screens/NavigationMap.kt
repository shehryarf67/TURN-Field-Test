package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.RoomType
import com.turn.fieldtest.mapper.core.ScanGeometry
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.contextZoomWindowMetres
import com.turn.fieldtest.ui.splitRouteAtPosition
import com.turn.fieldtest.ui.roomLabelVisibleWhileLive
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.theme.*
import kotlin.math.*

/** One metric projection for the image, editing hit tests and all positioning/navigation overlays. */
@Composable
internal fun NavigationMap(
    state: TurnAppState,
    modifier: Modifier = Modifier,
    showGraph: Boolean = false,
    showReferences: Boolean = false,
    showPosition: Boolean = false,
    onTap: ((Offset, Float) -> Unit)? = null,
    onDestinationTapped: ((String) -> Unit)? = null,
    viewportPadding: PaddingValues = PaddingValues(0.dp),
    controlsPadding: PaddingValues = PaddingValues(12.dp),
    compactControls: Boolean = false,
    showCalibration: Boolean = false,
    previewRoute: List<Offset>? = null,
    followRequested: Boolean = showPosition,
    focusDestination: Boolean = false,
    rotateToFit: Boolean = false,
    roomLabels: Boolean = false,
    showMagneticCoverage: Boolean = false,
    surveyView: Boolean = false,
    liveFollowView: Boolean = false,
    holdCameraBearing: Boolean = false,
) {
    var manualZoom by remember(state.activeProject) { mutableFloatStateOf(1f) }
    var pan by remember(state.activeProject) { mutableStateOf(Offset.Zero) }
    var following by remember(state.activeProject) { mutableStateOf(false) }
    var manualRotation by remember(state.activeProject) { mutableFloatStateOf(0f) }
    // Following keeps the zoom the user last pinched to (as a multiple of the automatic zoom) for the whole session.
    var userZoomFactor by remember { mutableFloatStateOf(1f) }
    // Compass button: heading-up while walking (default) or the floor drawn the same way up.
    var northUp by remember { mutableStateOf(false) }
    val tapHandler by rememberUpdatedState(onTap)
    val destinationHandler by rememberUpdatedState(onDestinationTapped)
    val palette = MaterialTheme.colorScheme
    val tokens = TurnColors.current
    val accent = tokens.accent
    val styledRooms = liveFollowView && roomLabels && !surveyView
    val roomIcons = if (styledRooms) RoomType.entries.associateWith { rememberVectorPainter(it.mapIcon()) } else emptyMap()
    val destinations = state.destinations.toList()
    val roomTypes = remember(destinations) { destinations.associate { it.id to RoomType.of(it.kind, it.name) } }
    val destinationAreas = state.destinationAreas.toList()
    val areasById = remember(destinationAreas) { destinationAreas.associateBy { it.destinationId } }
    val roomCenters = remember(styledRooms, destinationAreas) {
        if (styledRooms) destinationAreas.associateBy({ it.destinationId }, {
            runCatching { ScanGeometry.interior(it.polygon) }.getOrNull()?.let { point ->
                Offset(point.x.toFloat(), point.y.toFloat())
            }
        }) else emptyMap()
    }
    // For screen readers: where you are and how far the destination is ("You are near C-307, 12 m to Stairs 1").
    val mapDescription = if (showPosition && state.liveRunning) {
        val here = state.realLivePosition
        // "Near" only makes sense with a live position on this floor and a place within 8 m.
        val onThisFloor = com.turn.fieldtest.ui.positionOnDisplayedFloor(state.liveFloorTracking, state.realLiveFloorId, state.activeProject?.floorId) && !state.liveLastKnown
        val near = if (here == null || !onThisFloor) null else destinations
            .map { it to (Offset(it.xMetres.toFloat(), it.yMetres.toFloat()) - here).getDistance() }
            .minByOrNull { it.second }?.takeIf { it.second <= 8f }?.first?.name
        val goingTo = destinations.firstOrNull { it.id == state.selectedDestinationId }?.name
        com.turn.fieldtest.ui.mapStateDescription(near, goingTo, state.remainingDistanceMetres)
    } else null
    val reducedMotion = com.turn.fieldtest.ui.components.rememberReducedMotion()
    // Floor changes cross-fade in; the system "Remove animations" setting skips it.
    val floorFade = remember { Animatable(1f) }
    LaunchedEffect(state.activeProject?.floorId) {
        if (!reducedMotion) { floorFade.snapTo(0f); floorFade.animateTo(1f, tween(320)) }
    }
    // The destination pin drops in with a little bounce whenever the destination changes.
    val pinDrop = remember { Animatable(1f) }
    LaunchedEffect(state.selectedDestinationId) {
        if (state.selectedDestinationId != null && !reducedMotion) {
            pinDrop.snapTo(0f); pinDrop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 500f))
        } else pinDrop.snapTo(1f)
    }
    val pinPath = remember { Path() }
    // Reused every frame instead of allocating paints, text paints and paths inside the draw loop.
    val labelPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val labelBackground = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val ellipsizePaint = remember { android.text.TextPaint() }
    val roomLabelPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val badgePaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val scratchPath = remember { Path() }
    val pinColor = if (tokens.dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    // The position dot glides between estimates; large jumps (a relocalisation) snap instead of sliding across walls.
    val arrival = state.arrival
    val dotGlide = remember(state.activeProject?.floorId) { Animatable(Offset.Zero, Offset.VectorConverter) }
    var dotGlideReady by remember(state.activeProject?.floorId) { mutableStateOf(false) }
    LaunchedEffect(state.realLivePosition, state.activeProject?.floorId) {
        val target = state.realLivePosition
        if (target == null) { dotGlideReady = false; return@LaunchedEffect }
        if (!dotGlideReady || reducedMotion || (target - dotGlide.value).getDistance() > 8f) { dotGlide.snapTo(target); dotGlideReady = true }
        else dotGlide.animateTo(target, tween(450, easing = LinearOutSlowInEasing))
    }
    // A soft pulse ring while navigating (an infinite transition, which Compose tests pause automatically).
    val pulse: State<Float> = if (showPosition && state.liveRunning && arrival == null && !reducedMotion)
        rememberInfiniteTransition(label = "dot").animateFloat(0f, 1f,
            infiniteRepeatable(tween(1800, easing = LinearOutSlowInEasing), RepeatMode.Restart), label = "pulse")
        else remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier.semantics {
        contentDescription = "Floor map"
        mapDescription?.let { stateDescription = it }
    }.clipToBounds()
        .background(if (tokens.dark) Color.Black else Color(0xFFE8E8ED))) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }; val height = with(density) { maxHeight.toPx() }
        val left = with(density) { viewportPadding.calculateLeftPadding(LayoutDirection.Ltr).toPx() }
        val right = with(density) { viewportPadding.calculateRightPadding(LayoutDirection.Ltr).toPx() }
        val top = with(density) { viewportPadding.calculateTopPadding().toPx() }
        val bottom = with(density) { viewportPadding.calculateBottomPadding().toPx() }
        val availableWidth = (width - left - right).coerceAtLeast(1f)
        val availableHeight = (height - top - bottom).coerceAtLeast(1f)
        // A long floor drawn across a tall screen wastes most of it; turn it a quarter clockwise instead.
        // Decided from the whole map box, not the padded area, so opening a card never flips the map mid-route.
        val turns = if (rotateToFit && state.floorWidthMetres > state.floorHeightMetres * 1.2f && height > width * 1.1f) 1 else 0
        if (rotateToFit && !surveyView) SideEffect { state.mapQuarterTurns = turns }
        val drawnWidthMetres = if (turns == 1) state.floorHeightMetres else state.floorWidthMetres
        val drawnHeightMetres = if (turns == 1) state.floorWidthMetres else state.floorHeightMetres
        val scale = min(availableWidth / drawnWidthMetres, availableHeight / drawnHeightMetres) * 0.92f
        val imageWidth = scale * state.floorWidthMetres; val imageHeight = scale * state.floorHeightMetres
        val topLeft = Offset(left + (availableWidth - drawnWidthMetres * scale) / 2, top + (availableHeight - drawnHeightMetres * scale) / 2)
        val centre = Offset(width / 2, height / 2)
        val viewportCentre = Offset(left + availableWidth / 2, top + availableHeight / 2)
        // Unturned: +x right, +y up. One turn clockwise: +x down, +y right.
        fun projectBase(p: Offset) = if (turns == 1) Offset(topLeft.x + p.y * scale, topLeft.y + p.x * scale)
            else Offset(topLeft.x + p.x * scale, topLeft.y + drawnHeightMetres * scale - p.y * scale)
        val vectorRooms = roomLabels && state.destinationAreas.isNotEmpty()
        // Multi-floor sessions: the dot belongs to the tracked floor; hidden while another floor is shown.
        val positionHere = if (arrival != null) arrival.floorId == state.activeProject?.floorId
            else com.turn.fieldtest.ui.positionOnDisplayedFloor(state.liveFloorTracking, state.realLiveFloorId, state.activeProject?.floorId)
        val dotEstimate = arrival?.position ?: state.realLivePosition
        val liveFocus = dotEstimate?.takeIf { state.liveRunning && (state.realLiveInitialized || arrival != null) && positionHere }
        val liveCamera = liveFollowView && state.liveRunning
        val maxZoom = if (liveCamera) 32f else 12f
        // Context zoom: tight near a turn, link or the destination, wide on a long straight (pure rule in NavigationUx).
        val nextEventMetres = if (liveCamera) nextInstruction(state.routePoints, "")?.distanceMetres else null
        val windowMetres = contextZoomWindowMetres(nextEventMetres).toFloat()
        val autoFollowZoom = if (liveCamera) {
            (min(availableHeight / windowMetres, availableWidth / (windowMetres * 0.75f)) / scale).coerceIn(1.2f, maxZoom)
        } else 1f
        val followZoom = if (liveCamera) (autoFollowZoom * userZoomFactor).coerceIn(1.2f, maxZoom)
        else (min(availableWidth, availableHeight) / 18f / scale).coerceIn(1f, maxZoom)
        val animatedZoom by animateFloatAsState(
            if (liveCamera && following) followZoom else manualZoom,
            tween(if (reducedMotion || !liveCamera) 0 else 320, easing = LinearOutSlowInEasing), label = "Follow zoom",
        )
        val zoom = if (liveCamera && following) animatedZoom else manualZoom

        val bearing = remember(state.activeProject) { Animatable(0f) }
        val heading = state.realLiveHeadingDegrees.takeIf { liveCamera && following && !holdCameraBearing &&
            state.realHeadingAligned && arrival == null && it.isFinite() }
        LaunchedEffect(liveCamera, following, heading, turns, reducedMotion, manualRotation, northUp) {
            if (!liveCamera) bearing.snapTo(0f)
            else if (!following) bearing.snapTo(manualRotation)
            else if (northUp) {
                val target = shortestRotationTarget(bearing.value, 0f)
                if (reducedMotion) bearing.snapTo(target) else bearing.animateTo(target, spring(dampingRatio = 1f, stiffness = 180f))
            } else if (heading != null) {
                val target = shortestRotationTarget(bearing.value, (heading - 90.0 * (turns + 1)).toFloat())
                if (reducedMotion) bearing.snapTo(target)
                else bearing.animateTo(target, spring(dampingRatio = 1f, stiffness = 180f))
            }
        }
        val rotation = if (!liveCamera) 0f else if (following) bearing.value else manualRotation
        if (liveFollowView) SideEffect { state.navigationCameraRotation = rotation }
        val depthScale = if (liveFollowView && state.navigationTiltEnabled) 0.68f else 1f
        val projection = remember(centre, rotation, depthScale) { NavigationCameraProjection(centre, rotation, depthScale) }
        fun project(p: Offset) = projection.project(projectBase(p))
        fun screenDegrees(mapDegrees: Double): Double {
            val angle = Math.toRadians(mapDegrees - 90.0 * turns - rotation)
            return Math.toDegrees(atan2(sin(angle) * depthScale, cos(angle)))
        }
        // Plain values, not a function reference: a remembered reference kept the old size after the map was resized.
        val latestTapFrame by rememberUpdatedState(MapTapFrame(projection, turns, topLeft, scale, drawnHeightMetres))
        val latestZoom by rememberUpdatedState(zoom)
        val latestAutoZoom by rememberUpdatedState(autoFollowZoom)
        val latestRotation by rememberUpdatedState(rotation)
        fun displayedPosition(position: Offset) = if (arrival == null && dotGlideReady) dotGlide.value else position

        LaunchedEffect(followRequested, state.liveRunning, liveFocus != null, width, height, state.activeProject) {
            if (followRequested && liveFocus != null) {
                following = true
                if (!liveCamera) manualZoom = followZoom
            } else following = false
        }
        LaunchedEffect(liveCamera) {
            if (!liveCamera && liveFollowView) {
                manualRotation = 0f
                manualZoom = 1f
                pan = Offset.Zero
            }
        }
        LaunchedEffect(state.selectedDestinationId, focusDestination, previewRoute, width, height, top, bottom, turns, depthScale) {
            if (focusDestination && !state.liveRunning) state.destinations.firstOrNull { it.id == state.selectedDestinationId }?.let {
                val destination = Offset(it.xMetres.toFloat(), it.yMetres.toFloat())
                val points = previewRoute.orEmpty().ifEmpty { listOf(destination) }
                val lowX = points.minOf { p -> p.x }; val highX = points.maxOf { p -> p.x }
                val lowY = points.minOf { p -> p.y }; val highY = points.maxOf { p -> p.y }
                manualZoom = min(availableWidth / ((highX-lowX+10f)*scale), availableHeight / ((highY-lowY+10f)*scale)).coerceIn(1f, 8f)
                pan = viewportCentre-centre-(project(Offset((lowX+highX)/2,(lowY+highY)/2))-centre)*manualZoom
            }
        }
        val targetPan = if (!liveCamera && following && liveFocus != null)
            viewportCentre - centre - (project(liveFocus) - centre) * zoom else pan
        val animatedFollowPan by animateOffsetAsState(targetPan, tween(220), label="Navigation camera")
        // Finger movement must never feed back through an animation's previous frame.
        val followAnchor = Offset(viewportCentre.x, top + availableHeight * 0.69f)
        fun cameraPan(): Offset = when {
            !following -> pan
            liveCamera && liveFocus != null -> followAnchor - centre - (project(displayedPosition(liveFocus)) - centre) * zoom
            else -> animatedFollowPan
        }
        // Gestures read the camera from plain values updated every composition (a remembered function reference went stale).
        val latestFollowFrame by rememberUpdatedState(FollowCameraFrame(liveCamera && liveFocus != null, liveFocus,
            followAnchor, centre, zoom, animatedFollowPan, latestTapFrame))
        fun latestCameraPan(): Offset {
            val f = latestFollowFrame
            return when {
                !following -> pan
                f.liveFollow && f.focus != null -> f.anchor - f.centre - (f.tapFrame.project(displayedPosition(f.focus)) - f.centre) * f.zoom
                else -> f.animatedPan
            }
        }
        Box(Modifier.fillMaxSize()
            .pointerInput(state.activeProject, width, height, maxZoom, liveCamera) {
                detectTransformGestures { centroid, delta, factor, _ ->
                    val currentPan = if (following) latestCameraPan() else pan
                    val currentZoom = if (following) latestZoom else manualZoom
                    val next = (currentZoom * factor).coerceIn(1f, maxZoom)
                    pan = centroid - centre - (centroid - centre - currentPan) * (next / currentZoom) + delta
                    if (following) manualRotation = latestRotation
                    manualZoom = next
                    if (liveCamera && factor != 1f) userZoomFactor = (next / latestAutoZoom).coerceIn(0.3f, 6f)
                    following = false
                }
            }
            .pointerInput(state.activeProject, scale, topLeft, turns, width, height) {
                detectTapGestures { screen ->
                    val base = (screen - centre - latestCameraPan()) / latestZoom + centre
                    val point = latestTapFrame.unproject(base)
                    if (point.x in 0f..state.floorWidthMetres && point.y in 0f..state.floorHeightMetres) {
                        val tolerance = 22f / (scale * latestZoom)
                        val area = if (destinationHandler == null) null else state.destinationAreas.firstOrNull {
                            it.polygon.contains(com.turn.fieldtest.core.MetricPoint(point.x.toDouble(), point.y.toDouble())) &&
                                state.destinations.any { poi -> poi.id == it.destinationId }
                        }
                        val poi = if (destinationHandler == null) null else state.destinations.minByOrNull {
                            (Offset(it.xMetres.toFloat(), it.yMetres.toFloat()) - point).getDistance()
                        }?.takeIf { (Offset(it.xMetres.toFloat(), it.yMetres.toFloat()) - point).getDistance() <= tolerance }
                        if (area != null) destinationHandler?.invoke(area.destinationId)
                        else if (poi != null) destinationHandler?.invoke(poi.id) else tapHandler?.invoke(point, tolerance)
                    }
                }
            }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                val translation = cameraPan()
                scaleX = zoom; scaleY = zoom; translationX = translation.x; translationY = translation.y
                alpha = floorFade.value
            }) {
                val planImage = state.floorPlanContentUri?.takeIf { state.mapLayerVisible && (!vectorRooms || surveyView) }
                // Light floor fill under everything (only when no plan picture is shown, which it would hide).
                if (planImage == null && state.geometryLayerVisible && state.draftWalkablePolygon.size >= 3) Canvas(Modifier.fillMaxSize()) {
                    val path = Path().apply { val first = project(state.draftWalkablePolygon.first()); moveTo(first.x, first.y)
                        state.draftWalkablePolygon.drop(1).forEach { val p = project(it); lineTo(p.x, p.y) }; close() }
                    drawPath(path, tokens.mapFloor)
                }
                planImage?.let { uri ->
                    val mapMiddle = Offset(state.floorWidthMetres / 2, state.floorHeightMetres / 2)
                    if (liveCamera || depthScale < 1f) {
                        val middle = project(mapMiddle)
                        Box(Modifier.fillMaxSize().graphicsLayer { scaleY = depthScale }) {
                            FloorPlanImage(uri, Modifier.align(Alignment.Center)
                                .absoluteOffset(x = with(density) { (middle.x - centre.x).toDp() },
                                    y = with(density) { ((middle.y - centre.y) / depthScale).toDp() })
                                .requiredSize(with(density) { imageWidth.toDp() }, with(density) { imageHeight.toDp() })
                                .graphicsLayer { rotationZ = 90f * turns + rotation }, alpha = 1f)
                        }
                    } else {
                        val middle = projectBase(mapMiddle)
                        FloorPlanImage(uri, Modifier.offset(x = with(density) { (middle.x - imageWidth / 2).toDp() },
                            y = with(density) { (middle.y - imageHeight / 2).toDp() })
                            .size(with(density) { imageWidth.toDp() }, with(density) { imageHeight.toDp() })
                            .graphicsLayer { rotationZ = 90f * turns }, alpha = 1f)
                    }
                }
                Canvas(Modifier.fillMaxSize()) {
                    val roomLift = if (depthScale < 1f) Offset(0f, -8.dp.toPx() / zoom) else Offset.Zero
                    if (vectorRooms && planImage == null) state.destinationAreas.forEach { area ->
                        val floor = area.polygon.vertices.map { project(Offset(it.x.toFloat(), it.y.toFloat())) }
                        if (roomLift != Offset.Zero) floor.forEachIndexed { index, a ->
                            val b = floor[(index + 1) % floor.size]
                            scratchPath.rewind()
                            scratchPath.apply {
                                moveTo(a.x, a.y); lineTo(b.x, b.y)
                                lineTo(b.x, b.y + roomLift.y); lineTo(a.x, a.y + roomLift.y); close()
                            }
                            drawPath(scratchPath, palette.outlineVariant)
                        }
                        val path = Path().apply {
                            floor.forEachIndexed { i, point ->
                                val p = point + roomLift
                                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                            }
                            close()
                        }
                        val type = roomTypes[area.destinationId]
                        // While navigating, rooms drop their colours so the route and the dot are the only bright things.
                        val fill = if (liveCamera && styledRooms) palette.surfaceContainerHigh.copy(alpha = 0.85f)
                        else if (styledRooms && type != null) {
                            val tint = if (tokens.dark) 0.32f else 0.15f
                            type.mapAccent().copy(alpha = tint).compositeOver(palette.surfaceContainerLow)
                        } else palette.surfaceContainerLow.copy(alpha = if (roomLift == Offset.Zero) 0.7f else 1f)
                        drawPath(path, fill)
                        drawPath(path, tokens.mapWall.copy(alpha = 0.45f), style = Stroke(1.2f / zoom, join = StrokeJoin.Round))
                    }
                    if (!surveyView) state.destinationAreas.filter { it.destinationId == state.selectedDestinationId }.forEach { area ->
                        val path = Path().apply { area.polygon.vertices.forEachIndexed { i,v ->
                            val p = project(Offset(v.x.toFloat(),v.y.toFloat()))
                            if(i==0) moveTo(p.x,p.y) else lineTo(p.x,p.y)
                        }; close() }
                        drawPath(path,TurnBlue.copy(alpha=.14f))
                        drawPath(path,TurnBlue,style=Stroke(2f/zoom))
                    }
                    state.otherWalkableRegions.filter { state.geometryLayerVisible }.forEach { region ->
                        val vertices=com.turn.fieldtest.data.repository.decodePolygon(region.polygonJson).vertices.map { project(Offset(it.x.toFloat(),it.y.toFloat())) }
                        val outline=Path().apply { vertices.forEachIndexed { i,p->if(i==0) moveTo(p.x,p.y) else lineTo(p.x,p.y) }; close() }
                        drawPath(outline,palette.primary.copy(alpha=0.08f)); drawPath(outline,palette.primary.copy(alpha=0.4f),style=Stroke(1.5f/zoom))
                    }
                    fun line(points: List<Offset>, color: Color, stroke: Float) {
                        if (points.size < 2) return
                        val path = Path().apply { val first = project(points.first()); moveTo(first.x, first.y)
                            points.drop(1).forEach { val p = project(it); lineTo(p.x, p.y) } }
                        drawPath(path, color, style = Stroke(stroke / zoom, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    if (state.geometryLayerVisible && state.draftWalkablePolygon.size >= 3) {
                        val path = Path().apply { val first = project(state.draftWalkablePolygon.first()); moveTo(first.x, first.y)
                            state.draftWalkablePolygon.drop(1).forEach { val p = project(it); lineTo(p.x, p.y) }; close() }
                        drawPath(path, accent.copy(alpha = if (planImage == null) 0.03f else 0.06f))
                        drawPath(path, tokens.mapWall.copy(alpha = 0.55f), style = Stroke(1.5f / zoom, join = StrokeJoin.Round))
                    } else if (state.geometryLayerVisible) line(state.draftWalkablePolygon.toList(), palette.primary, 2f)
                    // Softer walls: rounded ends in a mid grey rather than a hard outline.
                    state.draftWalls.filter { state.geometryLayerVisible }.forEach { (a, b) ->
                        drawLine(tokens.mapWall.copy(alpha = 0.85f), project(a), project(b), 3f / zoom, StrokeCap.Round) }
                    state.pendingWallStart?.let { drawCircle(TurnAmber, 5f / zoom, project(it)) }
                    if (showCalibration) {
                        state.calibrationPoints.forEach { drawCircle(TurnAmber, 6f / zoom, project(it), style = Stroke(2f / zoom)) }
                    }
                    if (showGraph) {
                        val nodes = state.navigationNodes.associateBy { it.id }
                        state.navigationEdges.forEach { edge ->
                            val a = nodes[edge.fromNodeId]; val b = nodes[edge.toNodeId]
                            if (a != null && b != null) line(listOf(Offset(a.xMetres.toFloat(), a.yMetres.toFloat()),
                                Offset(b.xMetres.toFloat(), b.yMetres.toFloat())), if (edge.walkable) TurnCyan else TurnRed, 3f)
                        }
                        state.navigationNodes.forEach { node ->
                            val selected = node.id == state.selectedNodeId
                            drawCircle(if (selected) TurnAmber else TurnCyan, (if (selected) 8f else 5f) / zoom,
                                project(Offset(node.xMetres.toFloat(), node.yMetres.toFloat())))
                        }
                    }
                    val displayedRoute = if (surveyView) emptyList() else previewRoute ?: state.routePoints
                    // While navigating, the part already walked greys out behind the dot; the rest stays the bold route.
                    val liveSplit = if (liveCamera && previewRoute == null && !surveyView)
                        splitRouteAtPosition(displayedRoute, dotEstimate?.takeIf { positionHere }) else null
                    val aheadRoute = liveSplit?.remaining ?: displayedRoute
                    val routeWidth = when {
                        liveCamera -> 14.dp
                        state.liveRunning -> 8.dp
                        else -> 5.dp
                    }.toPx()
                    liveSplit?.walked?.let { line(it, palette.outline.copy(alpha = 0.55f), 6.dp.toPx()) }
                    // Route: a soft glow, a white casing, the accent line with rounded caps, then direction chevrons.
                    line(aheadRoute, accent.copy(alpha = 0.18f), routeWidth + with(density) { 10.dp.toPx() })
                    line(aheadRoute, Color.White.copy(alpha = 0.95f), routeWidth + (if (liveCamera) 5.dp else 3.dp).toPx())
                    line(aheadRoute, accent, routeWidth)
                    if (aheadRoute.size >= 2) {
                        val spacing = with(density) { 34.dp.toPx() } / zoom
                        val arm = routeWidth * 0.32f / zoom
                        val chevronStroke = with(density) { 1.6.dp.toPx() } / zoom
                        var carry = spacing / 2f
                        for (i in 0 until aheadRoute.size - 1) {
                            val a = project(aheadRoute[i]); val b = project(aheadRoute[i + 1])
                            val dx = b.x - a.x; val dy = b.y - a.y
                            val length = sqrt(dx * dx + dy * dy)
                            if (length < 0.01f) continue
                            val ux = dx / length; val uy = dy / length
                            var d = carry
                            while (d < length) {
                                val cx = a.x + ux * d; val cy = a.y + uy * d
                                val tip = Offset(cx + ux * arm, cy + uy * arm)
                                drawLine(Color.White, Offset(cx - ux * arm - uy * arm, cy - uy * arm + ux * arm), tip, chevronStroke, StrokeCap.Round)
                                drawLine(Color.White, Offset(cx - ux * arm + uy * arm, cy - uy * arm - ux * arm), tip, chevronStroke, StrokeCap.Round)
                                d += spacing
                            }
                            carry = d - length
                        }
                    }
                    val labelBounds = mutableListOf<android.graphics.RectF>()
                    val labelPan = cameraPan()
                    fun label(text: String, p: Offset, color: Color, priority: Boolean = false) {
                        if (!state.labelsLayerVisible) return
                        // Sized in sp, so map labels follow the system font size.
                        val paint = labelPaint.apply {
                            this.color = (if (color == Color.White) palette.onSurface else color).toArgb()
                            textSize = 11.sp.toPx() / zoom
                        }
                        val fontScale = density.fontScale.coerceIn(1f, 1.6f)
                        val pad = 4f * density.density * fontScale / zoom
                        val maxTextWidth = 112f * density.density * fontScale / zoom
                        val displayed = android.text.TextUtils.ellipsize(text, ellipsizePaint.apply { set(paint) },
                            maxTextWidth, android.text.TextUtils.TruncateAt.END).toString()
                        val textWidth = paint.measureText(displayed)
                        val gap = 10f / zoom
                        // Keep labels in the visible map viewport and omit overlapping labels.
                        // Every destination remains available through search or its map marker.
                        val candidates = listOf(p.x + gap to p.y - gap,
                            p.x - gap - textWidth to p.y - gap)
                        val candidate = candidates.firstOrNull { (x, y) ->
                            val rect = android.graphics.RectF(x - pad, y + paint.fontMetrics.ascent - pad,
                                x + textWidth + pad, y + paint.fontMetrics.descent + pad)
                            val screenLeft = centre.x + (rect.left - centre.x) * zoom + labelPan.x
                            val screenRight = centre.x + (rect.right - centre.x) * zoom + labelPan.x
                            val screenTop = centre.y + (rect.top - centre.y) * zoom + labelPan.y
                            val screenBottom = centre.y + (rect.bottom - centre.y) * zoom + labelPan.y
                            screenLeft >= left && screenRight <= width - right && screenTop >= top &&
                                screenBottom <= height - bottom && (priority || labelBounds.none {
                                    android.graphics.RectF.intersects(it, rect)
                                })
                        } ?: return
                        val (x, y) = candidate
                        val rect = android.graphics.RectF(x - pad, y + paint.fontMetrics.ascent - pad,
                            x + textWidth + pad, y + paint.fontMetrics.descent + pad)
                        labelBounds += rect
                        val background = labelBackground.apply { this.color = palette.surface.copy(alpha = 0.96f).toArgb() }
                        drawContext.canvas.nativeCanvas.drawRoundRect(rect, pad, pad, background)
                        drawContext.canvas.nativeCanvas.drawText(displayed, x, y, paint)
                    }
                    val occupiedRoomLabels = mutableListOf<Rect>()
                    val viewport = Rect(
                        centre.x + (left - centre.x - labelPan.x) / zoom,
                        centre.y + (top - centre.y - labelPan.y) / zoom,
                        centre.x + (width - right - centre.x - labelPan.x) / zoom,
                        centre.y + (height - bottom - centre.y - labelPan.y) / zoom,
                    )
                    fun claimRoomLabel(bounds: Rect): Boolean {
                        if (bounds.left < viewport.left || bounds.right > viewport.right ||
                            bounds.top < viewport.top || bounds.bottom > viewport.bottom ||
                            occupiedRoomLabels.any { it.overlaps(bounds) }
                        ) return false
                        occupiedRoomLabels += bounds
                        labelBounds += android.graphics.RectF(bounds.left, bounds.top, bounds.right, bounds.bottom)
                        return true
                    }
                    val labelledRooms = if (!styledRooms && vectorRooms && planImage == null && state.labelsLayerVisible) state.destinationAreas.mapNotNull { area ->
                        val name = state.destinations.firstOrNull { it.id == area.destinationId }?.name ?: return@mapNotNull null
                        val corners = area.polygon.vertices.map { project(Offset(it.x.toFloat(), it.y.toFloat())) }
                        val c = area.polygon.centroid().let { project(Offset(it.x.toFloat(), it.y.toFloat())) } + roomLift
                        val paint = roomLabelPaint.apply {
                            color = (if (area.destinationId == state.selectedDestinationId) TurnBlue else palette.onSurfaceVariant).toArgb()
                            textSize = 10.sp.toPx() / zoom
                            textAlign = android.graphics.Paint.Align.CENTER
                            isFakeBoldText = area.destinationId == state.selectedDestinationId
                        }
                        val roomWidth = corners.maxOf { it.x } - corners.minOf { it.x }
                        // Long names lose their generic suffix before they are shortened.
                        val shown = listOf(name, name.substringBefore(' ')).firstOrNull { paint.measureText(it) <= roomWidth * 0.9f }
                        if (shown == null) return@mapNotNull null
                        drawContext.canvas.nativeCanvas.drawText(shown, c.x, c.y - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2, paint)
                        area.destinationId
                    }.toSet() else emptySet()
                    if (!surveyView) destinations.sortedByDescending { it.id == state.selectedDestinationId }.forEach { poi ->
                        val p = project(Offset(poi.xMetres.toFloat(), poi.yMetres.toFloat()))
                        val selected = poi.id == state.selectedDestinationId
                        val roomType = roomTypes.getValue(poi.id)
                        val area = areasById[poi.id]
                        // While navigating only rooms near the dot or on the route (and the destination) keep a label.
                        if (liveCamera && styledRooms && !selected && !roomLabelVisibleWhileLive(
                                Offset(poi.xMetres.toFloat(), poi.yMetres.toFloat()), dotEstimate?.takeIf { positionHere },
                                state.routePoints, false)) return@forEach
                        val roomCenter = roomCenters[poi.id]?.let { project(it) + roomLift }
                        val styledLabel = styledRooms && state.labelsLayerVisible && drawRoomLabel(
                            name = poi.name,
                            icon = roomIcons.getValue(roomType),
                            accent = if (liveCamera) palette.onSurfaceVariant else roomType.mapAccent(),
                            center = roomCenter ?: p,
                            zoom = zoom,
                            dark = tokens.dark,
                            backdrop = if (roomCenter == null) palette.surface else null,
                            fits = { bounds ->
                                roomCenter == null || area == null || listOf(bounds.topLeft, bounds.topRight, bounds.bottomLeft, bounds.bottomRight).all {
                                    val metric = latestTapFrame.unproject(it - roomLift)
                                    area.polygon.contains(MetricPoint(metric.x.toDouble(), metric.y.toDouble()))
                                }
                            },
                            claim = ::claimRoomLabel,
                        )
                        if (styledLabel && !selected) return@forEach
                        // Entrance dots: sized in dp on the vector map, in pixels on the older research maps.
                        val unit = if (vectorRooms) density.density * 0.6f else 1f
                        // Arrived here: a mint halo marks the destination pin.
                        if (selected && state.arrival?.destinationId == poi.id) {
                            drawCircle(TurnMint.copy(alpha = 0.3f), 20f * unit / zoom, p)
                            drawCircle(TurnMint, 20f * unit / zoom, p, style = Stroke(3f * unit / zoom))
                        }
                        drawCircle(Color.White, (if (selected) 8f else 6f) * unit / zoom, p)
                        drawCircle(if (selected) TurnBlue else palette.primary, (if (selected) 6f else 4f) * unit / zoom, p)
                        if (!styledRooms && poi.id !in labelledRooms) label(poi.name, p, Color.White, priority = selected)
                    }
                    // Floor links on this floor: a lettered badge (S, L, E, R) and where it leads. Links not yet
                    // checked on site get a dashed amber ring so they never look as trustworthy as checked ones.
                    val floorId = state.activeProject?.floorId
                    // Phase 3: the link the route between floors takes from here gets a blue ring.
                    val routeLinkId = state.routeConnectorLinkId()
                    if (!surveyView && floorId != null) state.floorConnectors.forEach { c ->
                        val e = c.entity
                        val (here, otherName, otherLevel) = when (floorId) {
                            e.fromFloorId -> Triple(Offset(e.fromXMetres.toFloat(), e.fromYMetres.toFloat()), c.toFloorName, c.toLevel)
                            e.toFloorId -> if (!e.bidirectional) return@forEach
                                else Triple(Offset(e.toXMetres.toFloat(), e.toYMetres.toFloat()), c.fromFloorName, c.fromLevel)
                            else -> return@forEach
                        }
                        val p = project(here); val r = 8f * density.density * density.fontScale.coerceIn(1f, 1.6f) / zoom
                        if (e.id == routeLinkId) {
                            drawCircle(TurnBlue.copy(alpha = 0.25f), r * 2.4f, p)
                            drawCircle(TurnBlue, r * 2.4f, p, style = Stroke(3f * density.density / zoom))
                        }
                        drawCircle(Color.White, r + 1.5f * density.density / zoom, p)
                        drawCircle(if (e.verifiedOnSite) TurnMint else TurnAmber, r, p)
                        if (!e.verifiedOnSite) drawCircle(TurnAmber, r + 4f * density.density / zoom, p, style = Stroke(1.5f * density.density / zoom,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density.density / zoom, 3f * density.density / zoom))))
                        val badge = badgePaint.apply {
                            color = Color.White.toArgb(); textSize = 10.sp.toPx() / zoom
                            textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true
                        }
                        drawContext.canvas.nativeCanvas.drawText(c.kind.badge, p.x, p.y - (badge.fontMetrics.ascent + badge.fontMetrics.descent) / 2, badge)
                        label("${e.label} → ${levelBadge(otherLevel)} $otherName", p + Offset(0f, r * 2.2f), Color.White)
                    }
                    if (showMagneticCoverage) {
                        // Mapped magnetic cells as translucent squares, so gaps in coverage are obvious on site.
                        val half = state.magneticCellSizeMetres / 2f
                        state.magneticCoverage.forEach { c ->
                            val a = project(c - Offset(half, half)); val b = project(c + Offset(half, half))
                            drawRect(TurnMint.copy(alpha = 0.35f), topLeft = Offset(minOf(a.x, b.x), minOf(a.y, b.y)),
                                size = Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)))
                        }
                        listOf(state.magneticWalkFromId, state.magneticWalkToId).mapNotNull { id -> state.referencePoints.firstOrNull { it.id == id } }
                            .zipWithNext().forEach { (a, b) -> line(listOf(a.metres, b.metres), TurnAmber, 4f * density.density) }
                    }
                    if (showReferences) {
                      // Suggestions are hollow, dashed and unlabelled so they never read as surveyed points.
                      val dash = PathEffect.dashPathEffect(floatArrayOf(4f * density.density / zoom, 3f * density.density / zoom))
                      if (!surveyView) state.suggestedSurveyPoints.forEach {
                          val p = project(it)
                          drawCircle(Color.White.copy(alpha = 0.85f), 7f * density.density / zoom, p)
                          drawCircle(TurnAmber, 7f * density.density / zoom, p, style = Stroke(1.6f * density.density / zoom, pathEffect = dash))
                      }
                      state.referencePoints.forEach { point ->
                        val p = project(point.metres)
                        val color = when {
                            point.id == state.selectedSurveyReferencePointId && state.surveyRunning -> TurnAmber
                            surveyView && point.id == state.selectedSurveyReferencePointId -> palette.primary
                            state.surveyPointProgress[point.id]?.status in setOf("COMPLETED", "LEGACY") -> TurnMint
                            else -> TurnCyan
                        }
                        val radius = (if (point.id == state.selectedSurveyReferencePointId) 8f else 5.5f) * density.density * 0.8f / zoom
                        drawCircle(Color.White, radius + 1.5f * density.density / zoom, p)
                        drawCircle(color, radius, p)
                        val selected = point.id == state.selectedSurveyReferencePointId
                        if (!surveyView || selected || point.id == state.magneticWalkFromId || point.id == state.magneticWalkToId) {
                            label(point.label, p, Color.White, priority = surveyView && selected)
                        }
                      }
                    }
                    if (showPosition && state.debugOverlays) {
                        if (state.showRawPdr) { line(state.realRawPdrTrail, TurnAmber, 2f) }
                        if (state.showWifiFixes) {
                          state.realWifiPosition?.takeIf { state.liveFloorTracking == null || state.realWifiFloorId == state.activeProject?.floorId }?.let {
                            val p = project(it)
                            drawCircle(TurnMint, 7f / zoom, p, style = Stroke(2f / zoom))
                            label("Last Wi-Fi match", p, TurnMint)
                          }
                        }
                        if (state.showParticles) state.realParticleCloud.forEach { drawCircle(TurnCyan.copy(alpha = 0.6f), 2f / zoom, project(it)) }
                    }
                    // The "Wi-Fi" ghost: a hollow violet marker where the latest fresh scan puts the user, on this floor only,
                    // fading over 20 s (drawn with the other markers; no extra layer or recomposition). Shown whenever
                    // "Wi-Fi estimate" is on, not only with debug overlays: field testers rely on it (C block walk).
                    if (showPosition && state.liveRunning) {
                        val ghost = state.wifiGhost
                        val nowMillis = System.currentTimeMillis()
                        if (ghost != null && com.turn.fieldtest.ui.wifiGhostVisible(ghost, state.activeProject?.floorId, nowMillis, state.showWifiEstimate)) {
                            val fade = (1f - (nowMillis - ghost.atEpochMillis).toFloat() / com.turn.fieldtest.ui.WIFI_GHOST_MILLIS).coerceIn(0.25f, 1f)
                            val ghostColor = Color(0xFF8E44AD).copy(alpha = fade)
                            val p = project(ghost.position)
                            drawCircle(Color.White.copy(alpha = 0.6f * fade), 9f * density.density / zoom, p)
                            drawCircle(ghostColor, 8f * density.density / zoom, p, style = Stroke(2.5f * density.density / zoom))
                            label("Wi-Fi", p, ghostColor)
                        }
                    }
                    // The separate overlay animates the dot and destination pin over the floor.
                    if (showPosition && positionHere && !state.liveRunning) {
                      state.realLivePosition?.let { position ->
                        label("Last position", project(position), palette.onSurfaceVariant, priority = true)
                      }
                    }
                    if (showPosition && !state.liveRunning) {
                      state.manualStartPoint?.let {
                        val p = project(it)
                        drawCircle(TurnBlue, 9f / zoom, p, style = Stroke(3f / zoom))
                        if (state.headingChoiceConfirmed) {
                            val angle = Math.toRadians(screenDegrees(state.initialHeadingDegrees))
                            val tip = p + Offset(cos(angle).toFloat(), -sin(angle).toFloat()) * (36f / zoom)
                            drawLine(TurnAmber, p, tip, 4f / zoom, StrokeCap.Round)
                            if (!roomLabels) label("Starting direction", tip, TurnAmber, priority = true)
                        }
                      }
                    }
                }
                // Draw the pin and dot above the floor, keeping the pulse in its own layer.
                val selectedPoi = if (surveyView) null else state.destinations.firstOrNull { it.id == state.selectedDestinationId }
                val dotPosition = dotEstimate?.takeIf { showPosition && positionHere }
                Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                    val dp = density.density / zoom
                    selectedPoi?.let { poi ->
                        val s = pinDrop.value
                        if (s > 0.01f) {
                            val p = project(Offset(poi.xMetres.toFloat(), poi.yMetres.toFloat()))
                            val head = Offset(p.x, p.y - 22f * dp * s)
                            val r = 9f * dp * s
                            pinPath.reset()
                            pinPath.moveTo(p.x, p.y)
                            pinPath.lineTo(head.x - r * 0.72f, head.y + r * 0.62f)
                            pinPath.lineTo(head.x + r * 0.72f, head.y + r * 0.62f)
                            pinPath.close()
                            drawCircle(Color.Black.copy(alpha = 0.18f), 4f * dp * s, p)
                            drawPath(pinPath, pinColor)
                            drawCircle(pinColor, r, head)
                            drawCircle(Color.White, r * 0.42f, head)
                        }
                    }
                    // Not in the building (presence check): the dot greys out while the position is paused.
                    // A last-known position (the estimate is on another floor) is grey too, so it is never read as live.
                    val dotColor = if (arrival == null && (state.outOfBuilding || state.liveLastKnown)) palette.outline else accent
                    dotPosition?.let {
                        val p = project(displayedPosition(it))
                        state.realLiveUncertaintyMetres?.takeIf { state.liveRunning && arrival == null && it.isFinite() }?.let { u0 ->
                            // A huge circle (lost position) would cover the map; it is drawn at most 12 m across on screen.
            // Capped in screen space (at most 35% of the smaller viewport side) and then drawn dashed, so it never reads as the true accuracy.
                            val trueRx = u0.toFloat() * scale
                            val capRx = 0.35f * min(availableWidth, availableHeight) / zoom
                            val capped = trueRx > capRx
                            val rx = min(trueRx, capRx)
                            val radii = Offset(rx, rx * depthScale)
                            val bounds = Size(radii.x * 2, radii.y * 2)
                            drawOval(dotColor.copy(alpha = if (capped) 0.07f else 0.12f), p - radii, bounds)
                            drawOval(dotColor.copy(alpha = 0.35f), p - radii, bounds, style = Stroke(1.2f / zoom,
                                pathEffect = if (capped) PathEffect.dashPathEffect(floatArrayOf(5f * density.density / zoom, 4f * density.density / zoom)) else null))
                        }
                        if (state.liveRunning && arrival == null) {
                            // "Flashlight": a soft ~50 degree cone that fades out the way the phone points.
                            val heading = screenDegrees(state.realLiveHeadingDegrees)
                            val reach = 64f * dp
                            drawArc(Brush.radialGradient(listOf(dotColor.copy(alpha = .42f), dotColor.copy(alpha = 0f)), center = p, radius = reach),
                                (-heading - 25).toFloat(), 50f, true, topLeft = p - Offset(reach, reach), size = Size(reach * 2, reach * 2))
                            val t = pulse.value
                            if (t > 0f) drawCircle(dotColor.copy(alpha = 0.35f * (1f - t)), (10f + 20f * t) * dp, p)
                        }
                        drawCircle(Color.Black.copy(alpha = 0.16f), 12f * dp, p + Offset(0f, 1.5f * dp))
                        drawCircle(Color.White, 10f * dp, p)
                        drawCircle(if (state.liveRunning) dotColor else palette.onSurfaceVariant, 7f * dp, p)
                    }
                }
            }
        }
        // N/E/S/W rose once "Set map direction" is done (compass north as drawn on this map).
        if (showPosition) state.mapNorthOffset?.let { offset ->
            val north = screenDegrees(Math.toDegrees(com.turn.fieldtest.core.MapNorth.northOnMap(offset)))
            val roseColor = if (tokens.dark) tokens.raised.copy(alpha = 0.96f) else Color.White.copy(alpha = 0.97f)
            Box(Modifier.align(Alignment.BottomStart).padding(controlsPadding).padding(start = 12.dp).size(56.dp)
                .background(roseColor, androidx.compose.foundation.shape.CircleShape)
                .semantics { contentDescription = "Compass rose" }) {
                listOf("N" to 0.0, "E" to -90.0, "S" to 180.0, "W" to 90.0).forEach { (letter, delta) ->
                    val a = Math.toRadians(north + delta)
                    Text(letter, Modifier.align(Alignment.Center).offset(x = (cos(a) * 18).dp, y = (-sin(a) * 18).dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (letter == "N") androidx.compose.ui.text.font.FontWeight.Bold else null,
                        color = if (letter == "N") TurnRed else palette.onSurfaceVariant)
                }
            }
        }
        // Floating round map controls with a soft shadow.
        val controlShape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
        val controlColor = if (tokens.dark) tokens.raised.copy(alpha = 0.96f) else Color.White.copy(alpha = 0.97f)
        // Panning or pinching stops following; this pill brings the camera back to the dot.
        if (liveCamera && !following && liveFocus != null) Surface(onClick = { following = true },
            shape = androidx.compose.foundation.shape.CircleShape, color = palette.primary, contentColor = palette.onPrimary,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = viewportPadding.calculateBottomPadding() + 12.dp)
                .softShadow(androidx.compose.foundation.shape.CircleShape, Elevation.floating)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.MyLocation, null, Modifier.size(18.dp))
                Text("Recenter", style = MaterialTheme.typography.labelLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }
        // While following, only the follow zoom changes so the dot stays on its anchor; otherwise zoom about the viewport centre like a pinch.
        fun buttonZoom(factor: Float): () -> Unit = {
            if (liveCamera && following) {
                // Derived from the clamped follow zoom, as a pinch does, so it never drifts past what is visible.
                userZoomFactor = ((followZoom * factor).coerceIn(1.2f, maxZoom) / autoFollowZoom).coerceIn(0.3f, 6f)
            } else if (following) {
                // Following without a live camera (research view): the old behaviour, only the zoom changes.
                manualZoom = (zoom * factor).coerceIn(1f, 8f)
            } else {
                val z0 = zoom
                val z1 = (z0 * factor).coerceIn(1f, if (liveCamera) maxZoom else 8f)
                val p0 = pan
                pan = viewportCentre - centre - (viewportCentre - centre - p0) * (z1 / z0)
                manualZoom = z1
            }
        }
        Column(Modifier.align(Alignment.BottomEnd).padding(controlsPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!compactControls) {
              Surface(shape = controlShape, color = controlColor, contentColor = palette.primary,
                  modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                Column {
                    IconButton(onClick = buttonZoom(1.5f)) { Icon(Icons.Outlined.Add, "Zoom in") }
                    HorizontalDivider(Modifier.width(28.dp).align(Alignment.CenterHorizontally), thickness = 0.5.dp, color = tokens.separator)
                    IconButton(onClick = buttonZoom(1f / 1.5f)) { Icon(Icons.Outlined.Remove, "Zoom out") }
                }
              }
            }
            Surface(shape = controlShape, color = controlColor, contentColor = palette.primary,
                modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                IconButton(onClick = {
                    following = false
                    manualZoom = 1f
                    manualRotation = 0f
                    pan = Offset.Zero
                }) { Icon(Icons.Outlined.FitScreen, "Fit floor map") }
            }
            if (liveCamera) {
              Surface(shape = controlShape, color = if (northUp) palette.primary else controlColor,
                  contentColor = if (northUp) palette.onPrimary else palette.primary,
                  modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                IconButton(onClick = { northUp = !northUp }) {
                    Icon(Icons.Outlined.Explore, if (northUp) "Compass: north up. Tap to turn with you" else "Compass: turns with you. Tap for north up")
                }
              }
            }
            if (showPosition) {
              Surface(shape = controlShape, color = if (following) palette.primary else controlColor,
                  contentColor = if (following) palette.onPrimary else palette.primary,
                  modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                IconButton(onClick = { state.realLivePosition?.let {
                    following=state.liveRunning && state.realLiveInitialized
                    if (following && !liveCamera) manualZoom = followZoom
                    pan = viewportCentre - centre - (project(it) - centre) * manualZoom
                } }, enabled = state.realLivePosition != null && positionHere) {
                    Icon(Icons.Outlined.MyLocation, if (following) "Following my position" else if (state.liveRunning) "Center on my position" else "Center on last position")
                }
              }
            }
        }
    }
}

internal fun shortestRotationTarget(current: Float, target: Float): Float =
    current + ((target - current + 180f) % 360f + 360f) % 360f - 180f

/** Rotates and foreshortens the floor about the viewport centre before uniform zoom and pan. */
/** The camera's follow state as plain values, so gesture handlers never use a stale camera. */
internal data class FollowCameraFrame(
    val liveFollow: Boolean, val focus: Offset?, val anchor: Offset, val centre: Offset, val zoom: Float,
    val animatedPan: Offset, val tapFrame: MapTapFrame,
)

/** Everything a tap needs to turn a camera-space point back into map metres. */
internal data class MapTapFrame(
    val projection: NavigationCameraProjection, val turns: Int, val topLeft: Offset, val scale: Float, val drawnHeightMetres: Float,
) {
    fun project(p: Offset): Offset = projection.project(
        if (turns == 1) Offset(topLeft.x + p.y * scale, topLeft.y + p.x * scale)
        else Offset(topLeft.x + p.x * scale, topLeft.y + drawnHeightMetres * scale - p.y * scale))

    fun unproject(screen: Offset): Offset {
        val s = projection.unproject(screen)
        return if (turns == 1) Offset((s.y - topLeft.y) / scale, (s.x - topLeft.x) / scale)
            else Offset((s.x - topLeft.x) / scale, (topLeft.y + drawnHeightMetres * scale - s.y) / scale)
    }
}

internal class NavigationCameraProjection(
    private val centre: Offset,
    rotationDegrees: Float,
    private val depthScale: Float,
) {
    private val radians = Math.toRadians(rotationDegrees.toDouble())
    private val cosine = cos(radians).toFloat()
    private val sine = sin(radians).toFloat()

    fun project(point: Offset): Offset {
        val delta = point - centre
        return centre + Offset(delta.x * cosine - delta.y * sine, (delta.x * sine + delta.y * cosine) * depthScale)
    }

    fun unproject(point: Offset): Offset {
        val delta = point - centre
        val y = delta.y / depthScale
        return centre + Offset(delta.x * cosine + y * sine, y * cosine - delta.x * sine)
    }
}
