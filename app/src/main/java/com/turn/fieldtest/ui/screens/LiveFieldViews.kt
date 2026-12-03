package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.ConnectorKind
import com.turn.fieldtest.core.MapNorth
import com.turn.fieldtest.ui.FloorPromptUi
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.components.rememberHaptics
import com.turn.fieldtest.ui.theme.TurnColors

/**
 * Explore map options → "Set map direction": a one-time compass calibration per building. Stand in a corridor facing
 * the TOP of the map, hold the phone flat and tap Set; afterwards a live start needs no declared direction.
 */
@Composable
internal fun MapDirectionSection(state: TurnAppState, live: Boolean, onSet: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Map direction", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(if (state.mapNorthOffset != null) "Set for this building · Go uses the compass, no direction to pick"
            else "Stand in a corridor, face the TOP of the map (e.g. toward Stairs 1 on C-F3), hold the phone flat in front of you, tap Set.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val accuracy = state.compassAccuracy
        Text(state.compassAzimuthDegrees?.let { "Compass %.0f° · accuracy %s".format(it, MapNorth.accuracyText(accuracy)) } ?: "Compass: no reading yet",
            style = MaterialTheme.typography.bodySmall,
            color = if (state.compassAzimuthDegrees != null && MapNorth.accuracyLow(accuracy)) TurnColors.current.warning else MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.compassAzimuthDegrees != null && MapNorth.accuracyLow(accuracy))
            Text("Low compass accuracy: move away from metal, wave the phone in a figure-8", style = MaterialTheme.typography.bodySmall,
                color = TurnColors.current.warning)
        OutlinedButton(onClick = onSet, enabled = !live && !state.mapDirectionBusy, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
            Text(if (state.mapDirectionBusy) "Hold still…" else if (state.mapNorthOffset != null) "Set map direction again" else "Set map direction")
        }
        state.mapDirectionStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

/** Live card diagnostics: the Wi-Fi floor vote (tappable as "I'm on" when Wi-Fi thinks another floor) and the cue. */
@Composable
internal fun FloorDiagnosticsLines(state: TurnAppState, wifiThinks: String?, wifiThinksFloorId: String?, onFloorPicked: (String) -> Unit) {
    val vote = state.wifiFloorVoteText
    val cue = state.floorCueText
    if (vote == null && cue == null && wifiThinks == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (wifiThinks != null && wifiThinksFloorId != null)
            TextButton(onClick = { onFloorPicked(wifiThinksFloorId) }, contentPadding = PaddingValues(0.dp)) {
                Text("$wifiThinks · tap if right", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        Text(listOfNotNull(vote ?: "Wi-Fi floor vote: no scan yet", cue).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Did you change floors?" with Up/Down to the floors the link connects and "Same floor" (light haptic on show). */
@Composable
internal fun FloorPromptCard(prompt: FloorPromptUi, onFloor: (String) -> Unit, onSame: () -> Unit) {
    val haptics = rememberHaptics()
    LaunchedEffect(prompt) { haptics.tick() }
    Surface(shape = RoundedCornerShape(18.dp), color = TurnColors.current.raised, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Did you change floors?", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                prompt.options.forEach { o -> Button(onClick = { onFloor(o.floorId) }, shape = CircleShape) { Text(o.label) } }
                OutlinedButton(onClick = onSame, shape = CircleShape) { Text("Same floor") }
            }
        }
    }
}

/** Stairs ↑/↓ and Lift ↑/↓ near a link: start the floor-change hold (and, while recording, write the marker too). */
@Composable
internal fun FloorHoldChips(onHold: (ConnectorKind, Boolean) -> Unit) {
    val haptics = rememberHaptics()
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Triple("Stairs ↑", ConnectorKind.STAIRS, true), Triple("Stairs ↓", ConnectorKind.STAIRS, false),
            Triple("Lift ↑", ConnectorKind.LIFT, true), Triple("Lift ↓", ConnectorKind.LIFT, false)).forEach { (label, kind, up) ->
            AssistChip(onClick = { haptics.confirm(); onHold(kind, up) }, label = { Text(label, maxLines = 1) })
        }
    }
}

/**
 * Wi-Fi self-test (Diagnostics, and Record Wi-Fi ⋮): leave-one-scan-out over the recorded scans with the live matcher.
 * Per floor: floor-ID accuracy, own-spot hits, median and 90th-percentile error; the spots that look alike; a verdict.
 */
@Composable
internal fun WifiSelfTestCard(state: TurnAppState, onRun: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = TurnColors.current.raised, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Wi-Fi self-test", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("Holds out each recorded scan in turn and matches it against the rest, like live navigation does.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = onRun, enabled = !state.wifiSelfTestBusy, shape = CircleShape) {
                Text(if (state.wifiSelfTestBusy) "Testing…" else "Run Wi-Fi self-test")
            }
            state.wifiSelfTestText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The pending-floor quick pick: "I'm on <floor>" for each session floor but the tracked one. */
@Composable
internal fun FloorQuickPick(state: TurnAppState, onFloorPicked: (String) -> Unit) {
    val tracking = state.liveFloorTracking ?: return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tracking.sessionFloors.filter { it.id != tracking.floorId }.forEach { f ->
            AssistChip(onClick = { onFloorPicked(f.id) }, label = { Text("I'm on ${f.name}", maxLines = 1) })
        }
    }
}
