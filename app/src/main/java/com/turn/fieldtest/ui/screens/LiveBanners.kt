package com.turn.fieldtest.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.North
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.ui.AT_STAIRS_TEXT
import com.turn.fieldtest.ui.CLIMBING_STAIRS_TEXT
import com.turn.fieldtest.ui.FINDING_POSITION_TEXT
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.arrivedText
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.connectorBannerText
import com.turn.fieldtest.ui.connectorThenText
import com.turn.fieldtest.ui.floorLeg
import com.turn.fieldtest.ui.instructionTitle
import com.turn.fieldtest.ui.theme.Elevation
import com.turn.fieldtest.ui.viewingFloorBannerText

/** What the turn banner says right now; one computation shared by the Explore screen and full screen. */
internal class LiveNav(val instruction: RouteInstruction?, val bannerThen: String?, val connectorBanner: String?, val destinationFloorTarget: String?)

internal fun liveNav(state: TurnAppState, guidance: Boolean, selectedName: String?): LiveNav {
    // Phase 3: on a route to another floor, the shown floor's leg leads to its link rather than the destination.
    val liveLeg = if (state.liveRunning) state.liveFloorRoute?.let { floorLeg(it, state.activeProject?.floorId) } else null
    val instruction = if (state.liveRunning && guidance && selectedName != null && state.routePoints.size >= 2)
        nextInstruction(state.routePoints, liveLeg?.target ?: selectedName) else null
    // "then stairs up to Floor 4" when this leg ends at a link rather than a turn or the destination.
    val bannerThen = instruction?.let { step ->
        val link = liveLeg?.connector
        if (step.turnLeft == null && link != null) connectorThenText(link.kind.label, link.levelDelta,
            state.liveFloorRoute?.floorNames?.get(link.toFloorId) ?: link.toFloorId) else step.then
    }
    val connectorBanner = if (state.liveRunning) connectorBannerText(liveLeg,
        state.realLivePosition?.let { MetricPoint(it.x.toDouble(), it.y.toDouble()) }) else null
    return LiveNav(instruction, bannerThen, connectorBanner, liveLeg?.target)
}

/**
 * The live guidance on top of the map: the turn banner (with [buttons] at its end), then the one notice that needs
 * the user (which floor, set my position, presence, floor change, link notice) and the floor question when asked.
 */
@Composable
internal fun LiveBannerStack(
    state: TurnAppState, actions: TurnAppActions, nav: LiveNav, selectedName: String?, guidance: Boolean, confidence: String,
    floorBanner: Boolean, mapToScreen: (Double) -> Double, showFloorPrompt: Boolean, buttons: @Composable RowScope.() -> Unit,
) {
    val instruction = nav.instruction
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.softShadow(RoundedCornerShape(24.dp), Elevation.floating).animateContentSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (instruction != null) Icon(Icons.Outlined.North, null, Modifier.size(36.dp)
                .rotate((90.0 - mapToScreen(instruction.mapHeadingDegrees)).toFloat()))
            else Icon(Icons.Outlined.MyLocation, null, Modifier.size(26.dp))
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(when {
                    state.arrival != null -> arrivedText(state.arrival!!.name)
                    instruction != null -> instructionTitle(instruction.distanceMetres, instruction.turnLeft)
                    state.liveStarting -> "Starting…"
                    state.liveRunning && state.floorChangePending -> if (state.floorHoldActive) AT_STAIRS_TEXT else CLIMBING_STAIRS_TEXT
                    !state.realLiveInitialized -> "Finding your position"
                    state.liveRunning && selectedName != null && !guidance -> FINDING_POSITION_TEXT
                    selectedName == null -> "Showing your position"
                    else -> state.routeStatus
                }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(nav.bannerThen ?: confidence, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            buttons()
        }
    }
    val tracking = state.liveFloorTracking
    val presence = state.presenceBanner
    val linkNotice = state.floorLinkNotice
    val viewing = state.viewingFloorId?.takeIf { state.liveRunning }
    if (viewing != null && tracking != null) LiveNoticeBanner(viewingFloorBannerText(
        tracking.sessionFloors.firstOrNull { it.id == viewing }?.name ?: viewing, tracking.floorName), "Back") { actions.onLiveFloorViewed(tracking.floorId) }
    else if (state.pickingHere && state.liveRunning) LiveNoticeBanner(state.pickingHereNotice ?: IM_HERE_PROMPT, "Cancel") {
        state.pickingHere = false; state.pickingHereNotice = null
    }
    else if (state.pickingTruth && state.liveRunning) LiveNoticeBanner(TRUE_POSITION_PROMPT, "Cancel") { state.pickingTruth = false }
    else if (presence != null) PresenceBanner(presence, state.outOfBuilding, state.presenceRetry, actions.onPresenceRetry, actions.onRealLiveRelocalizationRequested)
    else if (state.liveOffMap && state.liveRunning) LiveNoticeBanner(OFF_MAP_NOTICE, IM_HERE) { state.pickingHere = true }
    else if (floorBanner && tracking != null) LiveFloorBanner(tracking, actions.onRealLiveRelocalizationRequested, state.testerTools)
    else if (linkNotice != null && state.liveRunning) LiveNoticeBanner(linkNotice, "Dismiss") { state.floorLinkNotice = null }
    else nav.connectorBanner?.let { ConnectorBanner(it) }
    if (showFloorPrompt) state.floorPrompt?.let { FloorPromptCard(it, actions.onFloorPromptAnswered, actions.onFloorPromptSameFloor) }
}
