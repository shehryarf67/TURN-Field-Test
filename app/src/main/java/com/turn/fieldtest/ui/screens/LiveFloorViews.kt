package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Stairs
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.FloorState
import com.turn.fieldtest.ui.FloorLegRow
import com.turn.fieldtest.ui.LiveFloorUi
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.barometerStatusText
import com.turn.fieldtest.ui.floorBannerOffersRelocalize
import com.turn.fieldtest.ui.floorBannerText
import com.turn.fieldtest.ui.floorChipText
import androidx.compose.ui.graphics.Color
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnAmber
import com.turn.fieldtest.ui.theme.TurnMint

/** The confirmed floor in the live card's pill row (multi-floor sessions only); amber while uncertain. */
@Composable
internal fun FloorChip(floor: LiveFloorUi, onFloorPicked: ((String) -> Unit)? = null, onFloorViewed: ((String) -> Unit)? = null,
    displayedFloorId: String? = null, testerTools: Boolean = true) {
    val colour = when (floor.state) {
        FloorState.CONFIRMED -> TurnMint
        FloorState.CHANGING, FloorState.UNCERTAIN -> TurnAmber
    }
    val tone = if (colour == TurnMint) TurnColors.current.success else TurnColors.current.warning
    var open by remember { mutableStateOf(false) }
    // Tapping the chip offers "I'm on <floor>" (a testing fallback when floor detection misses a change).
    Box {
        Surface(onClick = { open = true }, enabled = onFloorPicked != null, shape = CircleShape,
            color = colour.copy(alpha = if (TurnColors.current.dark) 0.20f else 0.14f),
            modifier = Modifier.minimumInteractiveComponentSize().semantics { contentDescription = "Floor ${floor.floorName}, tap if you are on another floor" }) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(Modifier.size(7.dp), shape = CircleShape, color = tone) {}
                Text(floorChipText(floor, testerTools), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, color = tone)
            }
        }
        if (onFloorPicked != null) DropdownMenu(open, { open = false }, shape = RoundedCornerShape(16.dp), containerColor = TurnColors.current.raised) {
            // Viewing another floor never changes tracking; a tap on its map then sets floor and position.
            if (onFloorViewed != null) floor.sessionFloors.forEach { f ->
                val shown = f.id == (displayedFloorId ?: floor.floorId)
                DropdownMenuItem(text = { Text("View ${f.name}", fontWeight = if (shown) FontWeight.Bold else FontWeight.Normal) },
                    enabled = !shown, onClick = { open = false; onFloorViewed(f.id) })
            }
            if (onFloorViewed != null) HorizontalDivider()
            floor.sessionFloors.forEach { f ->
                val current = f.id == floor.floorId
                DropdownMenuItem(text = { Text("I'm on ${f.name}", fontWeight = if (current) FontWeight.Bold else FontWeight.Normal) },
                    enabled = !current, onClick = { open = false; onFloorPicked(f.id) })
            }
        }
    }
}

/** Announces a floor change for a few seconds, and stays while the floor is uncertain with a Relocalize action. */
@Composable
internal fun LiveFloorBanner(floor: LiveFloorUi, onRelocalize: () -> Unit, testerTools: Boolean = true) {
    val uncertain = floor.state == FloorState.UNCERTAIN
    // Amber banner text is always near-black so it keeps AA contrast in light and dark mode.
    val ink = if (uncertain) Color(0xFF1C1C1E) else MaterialTheme.colorScheme.onSurface
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.softShadow(RoundedCornerShape(22.dp), 12.dp),
        color = if (uncertain) TurnAmber.copy(alpha = 0.97f) else TurnColors.current.raised, contentColor = ink) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Layers, null, tint = if (uncertain) ink else MaterialTheme.colorScheme.primary)
            Text(floorBannerText(floor, testerTools), Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold, color = ink)
            if (floorBannerOffersRelocalize(floor)) TextButton(onClick = onRelocalize,
                colors = if (uncertain) ButtonDefaults.textButtonColors(contentColor = ink) else ButtonDefaults.textButtonColors()) { Text("Find me again") }
        }
    }
}

/**
 * A short live notice with one action, e.g. which floor link is off after a rejected floor change, or "off the map"
 * with I'm here. Amber, with near-black text for AA contrast in light and dark mode.
 */
@Composable
internal fun LiveNoticeBanner(text: String, actionLabel: String, onAction: () -> Unit) {
    val ink = Color(0xFF1C1C1E)
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.softShadow(RoundedCornerShape(22.dp), 12.dp),
        color = TurnAmber.copy(alpha = 0.97f), contentColor = ink) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Stairs, null, tint = ink)
            Text(text, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold, color = ink, maxLines = 6)
            TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = ink)) { Text(actionLabel) }
        }
    }
}

/**
 * Building presence: while tracking is blocked ([out]), an amber banner, with "Retry" when [retry] (you don't seem to be
 * in the building; never an "I'm here anyway" override); once back and waiting for a Wi-Fi fix, "Find me again"
 * (re-scan) in case nothing matches.
 */
@Composable
internal fun PresenceBanner(text: String, out: Boolean, retry: Boolean, onRetry: () -> Unit, onSetPosition: () -> Unit) {
    val ink = if (out) Color(0xFF1C1C1E) else MaterialTheme.colorScheme.onSurface
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.softShadow(RoundedCornerShape(22.dp), 12.dp),
        color = if (out) TurnAmber.copy(alpha = 0.97f) else TurnColors.current.raised, contentColor = ink) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WifiOff, null, tint = if (out) ink else MaterialTheme.colorScheme.primary)
            Text(text, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink)
            if (out && retry) TextButton(onClick = onRetry, colors = ButtonDefaults.textButtonColors(contentColor = ink)) { Text("Retry") }
            else if (!out) TextButton(onClick = onSetPosition) { Text("Find me again") }
        }
    }
}

/** Options-sheet switches for floor tracking; locked while a session runs so one session never mixes modes. */
@Composable
internal fun FloorTrackingOptions(state: TurnAppState, live: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Multi-floor tracking")
            Text("Follow stairs and lifts through saved floor links", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(state.floorTrackingEnabled, { state.floorTrackingEnabled = it }, enabled = !live,
            modifier = Modifier.semantics { contentDescription = "Multi-floor tracking" })
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Use unchecked floor links")
            Text("Also follow stairs and lifts you have not checked on site (they count for less)", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(state.useUncheckedFloorLinks, { state.useUncheckedFloorLinks = it }, enabled = !live && state.floorTrackingEnabled,
            modifier = Modifier.semantics { contentDescription = "Use unchecked floor links" })
    }
    if (live) {
        state.liveFloorTracking?.let { Text(barometerStatusText(it.barometer), style = MaterialTheme.typography.bodySmall) }
        state.floorTrackingStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * Options-sheet switch for step-free routes (phase 3). It only changes routes between floors (lifts and ramps
 * only), so same-floor routes stay as they are; it can change while tracking because it never touches the session.
 */
@Composable
internal fun StepFreeRouteOption(state: TurnAppState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Accessibility, null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text("Step-free routes")
            Text("Avoid stairs and steps, on this floor and between floors", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(state.stepFreeRouting, { state.stepFreeRouting = it },
            modifier = Modifier.semantics { contentDescription = "Step-free routes" })
    }
}

/** "Go up 2 floors to F4 by Stairs 1" near the link to take; shares the floor banner's slot. */
@Composable
internal fun ConnectorBanner(text: String) {
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.softShadow(RoundedCornerShape(22.dp), 12.dp),
        color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Stairs, null, tint = MaterialTheme.colorScheme.primary)
            Text(text, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** The legs of a route between floors, the shown floor's leg in bold. */
@Composable
internal fun FloorLegList(rows: List<FloorLegRow>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEachIndexed { i, row ->
            Row(verticalAlignment = Alignment.Top) {
                Text("${i + 1}.", Modifier.width(22.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(row.text, style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (row.current) FontWeight.Bold else FontWeight.Normal,
                    color = if (row.current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
