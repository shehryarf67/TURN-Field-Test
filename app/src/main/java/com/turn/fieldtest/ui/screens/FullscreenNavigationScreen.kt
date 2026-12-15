package com.turn.fieldtest.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.theme.Elevation
import com.turn.fieldtest.ui.theme.TurnColors
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.turn.fieldtest.ui.NavigationViewOrientation
import com.turn.fieldtest.ui.TurnAppState
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.turn.fieldtest.ui.NavigationConfidence
import com.turn.fieldtest.ui.advice
import com.turn.fieldtest.ui.technicalText
import com.turn.fieldtest.ui.floorBannerVisible
import com.turn.fieldtest.ui.guidanceReady
import androidx.compose.ui.text.font.FontWeight

@Composable
fun FullscreenNavigationScreen(state: TurnAppState, actions: com.turn.fieldtest.ui.TurnAppActions = com.turn.fieldtest.ui.TurnAppActions()) {
    BackHandler { state.navigationFullscreen = false }
    val nowState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.liveRunning) {
        while (state.liveRunning) { nowState.longValue = System.currentTimeMillis(); delay(1000) }
    }
    val ageState = remember { derivedStateOf { state.liveEstimateEpochMillis?.let { (nowState.longValue - it).coerceAtLeast(0) / 1000 } } }
    val confidenceLevel by remember { derivedStateOf { navigationConfidenceLevel(state, ageState.value, nowState.longValue) } }
    val confidence = confidenceLevel.advice()
    val routeStale by remember { derivedStateOf { (ageState.value ?: 0L) > 20L } }
    val guidance by remember { derivedStateOf { guidanceReady(state.realLiveInitialized, ageState.value, state.liveFloorTracking, state.liveLastKnown) } }
    val floorBanner by remember { derivedStateOf { state.liveRunning && floorBannerVisible(state.liveFloorTracking, nowState.longValue) } }
    val otherFloorPlace = state.selectedPlaceOnOtherFloor()
    val selectedName = state.destinations.firstOrNull { it.id == state.selectedDestinationId }?.name
        ?: state.liveDestination?.takeIf { state.liveRunning && it.id == state.selectedDestinationId }?.name ?: otherFloorPlace?.name
    val nav = liveNav(state, guidance, selectedName)
    var headerHeight by remember {mutableIntStateOf(0)}
    val topInset=with(LocalDensity.current) {headerHeight.toDp()}
    val safe=WindowInsets.safeDrawing.asPaddingValues()
    val direction=LocalLayoutDirection.current
    val haptics = com.turn.fieldtest.ui.components.rememberHaptics()
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val landscape=maxWidth>maxHeight
        val mapPadding=if(landscape) PaddingValues(start=340.dp+safe.calculateLeftPadding(direction),top=safe.calculateTopPadding()+12.dp,
            end=safe.calculateRightPadding(direction)+12.dp,bottom=safe.calculateBottomPadding()+12.dp)
            else PaddingValues(top=topInset,bottom=124.dp+safe.calculateBottomPadding())
        // Screen directions as drawn on this map, for the turn arrow in the banner.
        fun mapToScreen(mapDegrees: Double): Double {
            val bearing = 90.0 * state.mapQuarterTurns + (if (state.liveRunning) state.navigationCameraRotation else 0f)
            return ((mapDegrees - bearing) % 360.0 + 360.0) % 360.0
        }
        NavigationMap(state, Modifier.fillMaxSize(), showPosition = true, showGraph = state.debugOverlays,
            rotateToFit=true,roomLabels=true,viewportPadding=mapPadding,liveFollowView=true,
            holdCameraBearing = state.pickingHere || state.pickingTruth,
            onTap = { point, _ ->
                when {
                    state.pickingHere && state.liveRunning -> { haptics.tick(); actions.onLiveHereTapped(point) }
                    state.pickingTruth && state.liveRunning -> { haptics.tick(); actions.onTruthPointTapped(point) }
                }
            },
            controlsPadding=PaddingValues(end=12.dp+safe.calculateRightPadding(direction),bottom=12.dp+safe.calculateBottomPadding()))
        Column(Modifier.align(if(landscape) Alignment.TopStart else Alignment.TopCenter)
            .then(if(landscape) Modifier.width(340.dp) else Modifier.fillMaxWidth())
            .onSizeChanged {headerHeight=it.height}.windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The same live guidance as on the Explore screen, with a small End button instead of the sheet.
        if (state.liveRunning) LiveBannerStack(state, actions, nav, selectedName, guidance, confidence, floorBanner, { mapToScreen(it) },
            showFloorPrompt = true) {
            TextButton(onClick = { actions.onRealLiveToggled(); state.navigationFullscreen = false }, enabled = !state.liveStarting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.semantics { contentDescription = if (state.liveStarting) "Starting navigation" else "End navigation" }) { Text(if (state.liveStarting) "Starting…" else "End", fontWeight = FontWeight.Bold) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Surface(modifier = Modifier.weight(1f).softShadow(RoundedCornerShape(22.dp), Elevation.floating), color = TurnColors.current.raised.copy(alpha = 0.96f), contentColor = MaterialTheme.colorScheme.onSurface, shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.floorName + com.turn.fieldtest.ui.fullscreenFloorSuffix(state.liveFloorTracking, state.testerTools), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state.debugOverlays && state.liveRunning) Text("Steps ${state.realLiveStepCount} / ${state.realLiveDetectedSteps} detected",
                        style = MaterialTheme.typography.bodySmall)
                    Text(confidence + (state.realLiveUncertaintyMetres?.let { " · ± %.1f m".format(it) } ?: ""),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    if(state.debugOverlays) Text(if (state.realHeadingAligned) "Heading %.0f° on map".format((state.realLiveHeadingDegrees + 360.0) % 360.0)
                        else state.realHeadingStatus, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                    (state.destinations.firstOrNull { it.id == state.selectedDestinationId }?.name
                        ?: state.liveDestination?.takeIf { state.liveRunning && it.id == state.selectedDestinationId }?.name)?.let { name ->
                        Text(name + (state.remainingDistanceMetres?.let { " · %.1f m remaining".format(it) } ?: ""),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Text(if (routeStale) "Route based on last known position" else state.routeStatus,
                            maxLines = 2, style = MaterialTheme.typography.bodySmall)
                    }
                    // Phase 3: near the link of a route to another floor, the same banner text as the explore screen.
                    val leg = state.liveFloorRoute?.takeIf { state.liveRunning }?.let { com.turn.fieldtest.ui.floorLeg(it, state.activeProject?.floorId) }
                    // While navigating the banner above already says it; this line is for the stopped, planned route.
                    if (!state.liveRunning) com.turn.fieldtest.ui.connectorBannerText(leg, state.realLivePosition?.let {
                        com.turn.fieldtest.core.MetricPoint(it.x.toDouble(), it.y.toDouble()) })?.let {
                        Text(it, maxLines = 2, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if(!landscape) Surface(modifier = Modifier.softShadow(CircleShape, Elevation.floating), color = TurnColors.current.raised.copy(alpha = 0.96f), contentColor = MaterialTheme.colorScheme.onSurface, shape = CircleShape) {
                TextButton(onClick = { state.navigationFullscreen = false }) { Text("Exit full screen") }
            }
        }
        }
        if(landscape) Surface(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            color=TurnColors.current.raised.copy(alpha = 0.96f),shape=CircleShape) {
            TextButton(onClick={state.navigationFullscreen=false}) {Text("Exit full screen")}
        }
        Row(Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(start = 12.dp, end = 76.dp, bottom = 72.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NavigationViewOrientation.entries.forEach { mode ->
                FilterChip(selected = state.navigationViewOrientation == mode,
                    onClick = { state.navigationViewOrientation = mode },
                    colors = FilterChipDefaults.filterChipColors(containerColor = TurnColors.current.raised.copy(alpha = 0.96f)), shape = CircleShape,
                    label = { Text(when (mode) {
                        NavigationViewOrientation.AUTO -> "Auto rotate"
                        NavigationViewOrientation.PORTRAIT -> "Portrait"
                        NavigationViewOrientation.LANDSCAPE -> "Landscape"
                    }) })
            }
            FilterChip(
                selected = state.navigationTiltEnabled,
                onClick = { state.navigationTiltEnabled = !state.navigationTiltEnabled },
                colors = FilterChipDefaults.filterChipColors(containerColor = TurnColors.current.raised.copy(alpha = 0.96f)),
                shape = CircleShape,
                label = { Text("3D map") },
            )
        }
        state.arrival?.let { arrival ->
            com.turn.fieldtest.ui.components.PremiumCard(Modifier.align(if (landscape) Alignment.BottomStart else Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).then(if (landscape) Modifier.width(340.dp) else Modifier.fillMaxWidth()),
                color = TurnColors.current.raised, elevation = Elevation.floating) {
                ArrivalCard(arrival, actions.onArrivalDone, actions.onNavigateSomewhereElse)
            }
        }
    }
}

/** "You've arrived at …" with the floor, Done and "Navigate somewhere else" (explore sheet and full screen). */
@Composable
internal fun ArrivalCard(arrival: com.turn.fieldtest.ui.ArrivalUi, onDone: () -> Unit, onElsewhere: () -> Unit) {
    val haptics = com.turn.fieldtest.ui.components.rememberHaptics()
    // Once when it is detected, not again when the card reappears (e.g. leaving full screen).
    LaunchedEffect(arrival) { if (System.currentTimeMillis() - arrival.atEpochMillis < 2_000L) haptics.confirm() }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally) {
        com.turn.fieldtest.ui.components.IconChip(Icons.Outlined.CheckCircle, color = com.turn.fieldtest.ui.theme.TurnMint, size = 52.dp)
        Spacer(Modifier.height(14.dp))
        Text(com.turn.fieldtest.ui.arrivedText(arrival.name), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        arrival.floorName?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        com.turn.fieldtest.ui.components.PrimaryButton(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text("Done", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        com.turn.fieldtest.ui.components.SecondaryButton(onClick = onElsewhere, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Navigate somewhere else")
        }
    }
}

/** The short technical status line (research view and tests); the live screens use [navigationConfidenceLevel] and plain advice. */
internal fun navigationConfidence(state: TurnAppState, ageSeconds: Long?, nowEpochMillis: Long = System.currentTimeMillis()): String =
    navigationConfidenceLevel(state, ageSeconds, nowEpochMillis).technicalText(ageSeconds) +
        // Multi-floor sessions only: single-floor sessions have no floor tracking state.
        if (state.liveRunning && state.liveFloorTracking?.state == com.turn.fieldtest.core.FloorState.UNCERTAIN) " · Floor uncertain" else ""

internal fun navigationConfidenceLevel(state: TurnAppState, ageSeconds: Long?, nowEpochMillis: Long = System.currentTimeMillis()): NavigationConfidence = when {
    !state.liveRunning -> NavigationConfidence.STOPPED
    !state.realLiveInitialized -> NavigationConfidence.POSITION_UNAVAILABLE
    !state.realHeadingAligned -> NavigationConfidence.HEADING_UNAVAILABLE
    state.realHeadingSampleEpochMillis?.let { nowEpochMillis - it > 2_000L } != false -> NavigationConfidence.HEADING_STALE
    ageSeconds != null && ageSeconds > 20 -> NavigationConfidence.ESTIMATE_OLD
    state.realLiveConfidence >= 0.65 -> NavigationConfidence.TRACKING
    else -> NavigationConfidence.LOW
}
