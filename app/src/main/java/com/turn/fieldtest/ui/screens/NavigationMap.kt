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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.turn.fieldtest.ui.TurnAppState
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
) {
    var zoom by remember(state.activeProject) { mutableFloatStateOf(1f) }
    var pan by remember(state.activeProject) { mutableStateOf(Offset.Zero) }
    var following by remember(state.activeProject) { mutableStateOf(false) }
    val tapHandler by rememberUpdatedState(onTap)
    val destinationHandler by rememberUpdatedState(onDestinationTapped)
    val palette = MaterialTheme.colorScheme
    val tokens = TurnColors.current
    val accent = tokens.accent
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
    val pinColor = if (tokens.dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    // The position dot glides between estimates; large jumps (a relocalisation) snap instead of sliding across walls.
    val dotGlide = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var dotGlideReady by remember { mutableStateOf(false) }
    LaunchedEffect(state.realLivePosition, state.activeProject?.floorId) {
        val target = state.realLivePosition
        if (target == null) { dotGlideReady = false; return@LaunchedEffect }
        if (!dotGlideReady || reducedMotion || (target - dotGlide.value).getDistance() > 8f) { dotGlide.snapTo(target); dotGlideReady = true }
        else dotGlide.animateTo(target, tween(450, easing = LinearOutSlowInEasing))
    }
    // A soft pulse ring while navigating (an infinite transition, which Compose tests pause automatically).
    val pulse: State<Float> = if (showPosition && state.liveRunning && !reducedMotion)
        rememberInfiniteTransition(label = "dot").animateFloat(0f, 1f,
            infiniteRepeatable(tween(1800, easing = LinearOutSlowInEasing), RepeatMode.Restart), label = "pulse")
        else remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(modifier.semantics { contentDescription = "Floor map" }.clipToBounds()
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
        fun project(p: Offset) = if (turns == 1) Offset(topLeft.x + p.y * scale, topLeft.y + p.x * scale)
            else Offset(topLeft.x + p.x * scale, topLeft.y + drawnHeightMetres * scale - p.y * scale)
        fun unproject(s: Offset) = if (turns == 1) Offset((s.y - topLeft.y) / scale, (s.x - topLeft.x) / scale)
            else Offset((s.x - topLeft.x) / scale, (topLeft.y + drawnHeightMetres * scale - s.y) / scale)
        /** Map-frame degrees (0 = +x, counter-clockwise) to the angle as drawn on screen. */
        fun screenDegrees(mapDegrees: Double) = mapDegrees - 90.0 * turns
        val vectorRooms = roomLabels && state.destinationAreas.isNotEmpty()
        // Multi-floor sessions: the dot belongs to the tracked floor; hidden while another floor is shown.
        val positionHere = com.turn.fieldtest.ui.positionOnDisplayedFloor(state.liveFloorTracking, state.realLiveFloorId, state.activeProject?.floorId)
        val liveFocus = state.realLivePosition?.takeIf { state.liveRunning && state.realLiveInitialized && positionHere }
        LaunchedEffect(followRequested, state.liveRunning, liveFocus != null, width, height, state.activeProject) {
            if (followRequested && state.liveRunning && liveFocus != null) {
                following = true
                zoom = (min(availableWidth, availableHeight) / 18f / scale).coerceIn(1f, 12f)
            } else following = false
        }
        LaunchedEffect(state.selectedDestinationId, focusDestination, previewRoute, width, height, top, bottom, turns) {
            if (focusDestination && !state.liveRunning) state.destinations.firstOrNull { it.id == state.selectedDestinationId }?.let {
                val destination = Offset(it.xMetres.toFloat(), it.yMetres.toFloat())
                val points = previewRoute.orEmpty().ifEmpty { listOf(destination) }
                val lowX = points.minOf { p -> p.x }; val highX = points.maxOf { p -> p.x }
                val lowY = points.minOf { p -> p.y }; val highY = points.maxOf { p -> p.y }
                zoom = min(availableWidth / ((highX-lowX+10f)*scale), availableHeight / ((highY-lowY+10f)*scale)).coerceIn(1f, 8f)
                pan = viewportCentre-centre-(project(Offset((lowX+highX)/2,(lowY+highY)/2))-centre)*zoom
            }
        }
        val targetPan = if (following && liveFocus != null) viewportCentre-centre-(project(liveFocus)-centre)*zoom else pan
        val animatedFollowPan by animateOffsetAsState(targetPan, tween(220), label="Navigation camera")
        // Finger movement must never feed back through an animation's previous frame.
        val cameraPan = if (following) animatedFollowPan else pan
        val latestCameraPan by rememberUpdatedState(cameraPan)
        Box(Modifier.fillMaxSize()
            .pointerInput(state.activeProject, width, height) {
                detectTransformGestures { centroid, delta, factor, _ ->
                    val currentPan = if (following) latestCameraPan else pan
                    val next = (zoom * factor).coerceIn(1f, 12f)
                    pan = centroid - centre - (centroid - centre - currentPan) * (next / zoom) + delta
                    following = false
                    zoom = next
                }
            }
            .pointerInput(state.activeProject, scale, topLeft, turns, width, height) {
                detectTapGestures { screen ->
                    val base = (screen - centre - latestCameraPan) / zoom + centre
                    val point = unproject(base)
                    if (point.x in 0f..state.floorWidthMetres && point.y in 0f..state.floorHeightMetres) {
                        val tolerance = 22f / (scale * zoom)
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
                scaleX = zoom; scaleY = zoom; translationX = cameraPan.x; translationY = cameraPan.y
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
                    val middle = project(Offset(state.floorWidthMetres / 2, state.floorHeightMetres / 2))
                    FloorPlanImage(uri, Modifier.offset(x = with(density) { (middle.x - imageWidth / 2).toDp() },
                        y = with(density) { (middle.y - imageHeight / 2).toDp() })
                        .size(with(density) { imageWidth.toDp() }, with(density) { imageHeight.toDp() })
                        .graphicsLayer { rotationZ = 90f * turns }, alpha = 1f)
                }
                Canvas(Modifier.fillMaxSize()) {
                    if (vectorRooms && planImage == null) state.destinationAreas.forEach { area ->
                        val path = Path().apply { area.polygon.vertices.forEachIndexed { i, v ->
                            val p = project(Offset(v.x.toFloat(), v.y.toFloat()))
                            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                        }; close() }
                        drawPath(path, palette.surfaceContainerLow.copy(alpha = 0.7f))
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
                    val routeWidth = with(density) { (if (state.liveRunning) 8.dp else 5.dp).toPx() }
                    // Route: a soft glow, a white casing, the accent line with rounded caps, then direction chevrons.
                    line(displayedRoute, accent.copy(alpha = 0.18f), routeWidth + with(density) { 10.dp.toPx() })
                    line(displayedRoute, Color.White.copy(alpha = 0.95f), routeWidth + with(density) { 3.dp.toPx() })
                    line(displayedRoute, accent, routeWidth)
                    if (displayedRoute.size >= 2) {
                        val spacing = with(density) { 34.dp.toPx() } / zoom
                        val arm = routeWidth * 0.32f / zoom
                        val chevronStroke = with(density) { 1.6.dp.toPx() } / zoom
                        var carry = spacing / 2f
                        for (i in 0 until displayedRoute.size - 1) {
                            val a = project(displayedRoute[i]); val b = project(displayedRoute[i + 1])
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
                    fun label(text: String, p: Offset, color: Color, priority: Boolean = false) {
                        if (!state.labelsLayerVisible) return
                        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            this.color = (if (color == Color.White) palette.onSurface else color).toArgb()
                            textSize = 11f * density.density / zoom
                        }
                        val pad = 4f * density.density / zoom
                        val maxTextWidth = 112f * density.density / zoom
                        val displayed = android.text.TextUtils.ellipsize(text, android.text.TextPaint(paint),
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
                            val screenLeft = centre.x + (rect.left - centre.x) * zoom + cameraPan.x
                            val screenRight = centre.x + (rect.right - centre.x) * zoom + cameraPan.x
                            val screenTop = centre.y + (rect.top - centre.y) * zoom + cameraPan.y
                            val screenBottom = centre.y + (rect.bottom - centre.y) * zoom + cameraPan.y
                            screenLeft >= left && screenRight <= width - right && screenTop >= top &&
                                screenBottom <= height - bottom && (priority || labelBounds.none {
                                    android.graphics.RectF.intersects(it, rect)
                                })
                        } ?: return
                        val (x, y) = candidate
                        val rect = android.graphics.RectF(x - pad, y + paint.fontMetrics.ascent - pad,
                            x + textWidth + pad, y + paint.fontMetrics.descent + pad)
                        labelBounds += rect
                        val background = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = palette.surface.copy(alpha = 0.96f).toArgb() }
                        drawContext.canvas.nativeCanvas.drawRoundRect(rect, pad, pad, background)
                        drawContext.canvas.nativeCanvas.drawText(displayed, x, y, paint)
                    }
                    val labelledRooms = if (vectorRooms && planImage == null && state.labelsLayerVisible) state.destinationAreas.mapNotNull { area ->
                        val name = state.destinations.firstOrNull { it.id == area.destinationId }?.name ?: return@mapNotNull null
                        val corners = area.polygon.vertices.map { project(Offset(it.x.toFloat(), it.y.toFloat())) }
                        val c = area.polygon.centroid().let { project(Offset(it.x.toFloat(), it.y.toFloat())) }
                        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = (if (area.destinationId == state.selectedDestinationId) TurnBlue else palette.onSurfaceVariant).toArgb()
                            textSize = 10f * density.density / zoom
                            textAlign = android.graphics.Paint.Align.CENTER
                            isFakeBoldText = area.destinationId == state.selectedDestinationId
                        }
                        val roomWidth = corners.maxOf { it.x } - corners.minOf { it.x }
                        // Long names lose their generic suffix before they are shortened.
                        val shown = listOf(name, name.substringBefore(' ')).firstOrNull { paint.measureText(it) <= roomWidth * 0.9f }
                        shown?.let { drawContext.canvas.nativeCanvas.drawText(it, c.x, c.y - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2, paint) }
                        area.destinationId
                    }.toSet() else emptySet()
                    if (!surveyView) state.destinations.sortedByDescending { it.id == state.selectedDestinationId }.forEach { poi ->
                        val p = project(Offset(poi.xMetres.toFloat(), poi.yMetres.toFloat()))
                        val selected = poi.id == state.selectedDestinationId
                        // Entrance dots: sized in dp on the vector map, in pixels on the older research maps.
                        val unit = if (vectorRooms) density.density * 0.6f else 1f
                        // Arrived here: a mint halo marks the destination pin.
                        if (selected && state.arrival?.destinationId == poi.id) {
                            drawCircle(TurnMint.copy(alpha = 0.3f), 20f * unit / zoom, p)
                            drawCircle(TurnMint, 20f * unit / zoom, p, style = Stroke(3f * unit / zoom))
                        }
                        drawCircle(Color.White, (if (selected) 8f else 6f) * unit / zoom, p)
                        drawCircle(if (selected) TurnBlue else palette.primary, (if (selected) 6f else 4f) * unit / zoom, p)
                        if (poi.id !in labelledRooms) label(poi.name, p, Color.White, priority = selected)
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
                        val p = project(here); val r = 8f * density.density / zoom
                        if (e.id == routeLinkId) {
                            drawCircle(TurnBlue.copy(alpha = 0.25f), r * 2.4f, p)
                            drawCircle(TurnBlue, r * 2.4f, p, style = Stroke(3f * density.density / zoom))
                        }
                        drawCircle(Color.White, r + 1.5f * density.density / zoom, p)
                        drawCircle(if (e.verifiedOnSite) TurnMint else TurnAmber, r, p)
                        if (!e.verifiedOnSite) drawCircle(TurnAmber, r + 4f * density.density / zoom, p, style = Stroke(1.5f * density.density / zoom,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * density.density / zoom, 3f * density.density / zoom))))
                        val badge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.White.toArgb(); textSize = 10f * density.density / zoom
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
                    // fading over 20 s (drawn with the other markers; no extra layer or recomposition).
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
                    // The position dot itself is drawn by the overlay canvas below (its own layer), so its animation never redraws this canvas.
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
                // Overlay: destination pin and position dot, in its own graphics layer. The pulse and glide are read only in
                // this draw phase, so each frame re-records just this small layer, never the floor canvas (no recomposition or relayout).
                val selectedPoi = if (surveyView) null else state.destinations.firstOrNull { it.id == state.selectedDestinationId }
                val dotPosition = state.realLivePosition?.takeIf { showPosition && positionHere }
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
                    val dotColor = if (state.outOfBuilding || state.liveLastKnown) palette.outline else accent
                    dotPosition?.let {
                        val p = project(if (dotGlide.isRunning || dotGlideReady) dotGlide.value else it)
                        state.realLiveUncertaintyMetres?.takeIf { state.liveRunning && it.isFinite() }?.let { u ->
                            drawCircle(dotColor.copy(alpha = 0.12f), u.toFloat() * scale, p)
                            drawCircle(dotColor.copy(alpha = 0.35f), u.toFloat() * scale, p, style = Stroke(1.2f / zoom))
                        }
                        if (state.liveRunning) {
                            // Heading cone: a wide faint arc and a tighter brighter one, plus a short pointer.
                            val heading = screenDegrees(state.realLiveHeadingDegrees)
                            val outer = 54f * dp; val inner = 34f * dp
                            drawArc(dotColor.copy(alpha = .10f), (-heading - 36).toFloat(), 72f, true, topLeft = p - Offset(outer, outer), size = Size(outer * 2, outer * 2))
                            drawArc(dotColor.copy(alpha = .22f), (-heading - 24).toFloat(), 48f, true, topLeft = p - Offset(inner, inner), size = Size(inner * 2, inner * 2))
                            val angle = Math.toRadians(heading)
                            drawLine(dotColor, p, p + Offset(cos(angle).toFloat(), -sin(angle).toFloat()) * (24f * dp), 3f * dp, StrokeCap.Round)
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
        Column(Modifier.align(Alignment.BottomEnd).padding(controlsPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!compactControls) {
              Surface(shape = controlShape, color = controlColor, contentColor = palette.primary,
                  modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                Column {
                    IconButton(onClick = { zoom = (zoom * 1.5f).coerceAtMost(8f) }) { Icon(Icons.Outlined.Add, "Zoom in") }
                    HorizontalDivider(Modifier.width(28.dp).align(Alignment.CenterHorizontally), thickness = 0.5.dp, color = tokens.separator)
                    IconButton(onClick = { zoom = (zoom / 1.5f).coerceAtLeast(1f) }) { Icon(Icons.Outlined.Remove, "Zoom out") }
                }
              }
            }
            Surface(shape = controlShape, color = controlColor, contentColor = palette.primary,
                modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                IconButton(onClick = { following=false; zoom = 1f; pan = Offset.Zero }) { Icon(Icons.Outlined.FitScreen, "Fit floor map") }
            }
            if (showPosition) {
              Surface(shape = controlShape, color = if (following) palette.primary else controlColor,
                  contentColor = if (following) palette.onPrimary else palette.primary,
                  modifier = Modifier.softShadow(controlShape, Elevation.floating)) {
                IconButton(onClick = { state.realLivePosition?.let {
                    following=state.liveRunning && state.realLiveInitialized
                    if(following) zoom=(min(availableWidth,availableHeight)/18f/scale).coerceIn(1f,12f)
                    pan = viewportCentre - centre - (project(it) - centre) * zoom
                } }, enabled = state.realLivePosition != null && positionHere) {
                    Icon(Icons.Outlined.MyLocation, if (following) "Following my position" else if (state.liveRunning) "Center on my position" else "Center on last position")
                }
              }
            }
        }
    }
}
