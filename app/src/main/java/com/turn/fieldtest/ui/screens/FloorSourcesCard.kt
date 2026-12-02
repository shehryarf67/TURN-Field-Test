package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Elevator
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stairs
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.FloorSources
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.components.GroupedList
import com.turn.fieldtest.ui.components.ListDivider
import com.turn.fieldtest.ui.components.ListRow
import com.turn.fieldtest.ui.theme.TurnAmber

/** Plain-language status of the switches, e.g. "Testing: Barometer only". */
internal fun floorSourcesSummary(s: FloorSources): String {
    val on = listOfNotNull("Barometer".takeIf { s.barometer }, "Wi-Fi".takeIf { s.wifi },
        "Step cues".takeIf { s.stepCues }, "Lift motion".takeIf { s.liftMotion })
    return when {
        on.isEmpty() -> "All off · floors change only when you relocalise"
        on.size == 4 -> "All on"
        s == FloorSources.DEFAULT -> "Default (lift motion off)"
        else -> "Testing: ${on.joinToString(" + ")} only"
    }
}

/**
 * "Floor detection sources" (Diagnostics, and Map options while not navigating): switch each source that can change the
 * floor on or off to test it on its own. Saved with the other preferences, read when a session starts and locked while
 * it runs, and written into the session's floor-change log.
 */
@Composable
internal fun FloorSourcesCard(state: TurnAppState, modifier: Modifier = Modifier) {
    val locked = state.liveRunning || state.liveStarting
    val s = state.sessionFloorSources?.takeIf { locked } ?: state.floorSources
    fun set(next: FloorSources) { if (!locked) state.floorSources = next }
    Column(modifier.fillMaxWidth()) {
        GroupedList(header = "FLOOR DETECTION SOURCES",
            footer = if (locked) "Locked while navigating: this session uses the sources it started with."
                else "For testing: turn sources off to see what each one does on its own. Applies from the next session, and is saved in its log.") {
            ListRow("Barometer (air pressure)", subtitle = "Height change on stairs and in the lift", icon = Icons.Outlined.Speed,
                checked = s.barometer, onCheckedChange = { set(s.copy(barometer = it)) }, enabled = !locked)
            ListDivider()
            ListRow("Wi-Fi floor detection", subtitle = "Off: Wi-Fi still fixes your position on this floor, but never changes floor",
                icon = Icons.Outlined.Wifi, checked = s.wifi, onCheckedChange = { set(s.copy(wifi = it)) }, enabled = !locked)
            ListDivider()
            ListRow("Step and pause cues", subtitle = "Stairs and lift without the barometer", icon = Icons.Outlined.Stairs,
                checked = s.stepCues, onCheckedChange = { set(s.copy(stepCues = it)) }, enabled = !locked)
            ListDivider()
            ListRow("Lift motion (accelerometer)", subtitle = "Feels the lift start and stop; a hint only, or a check with the barometer",
                icon = Icons.Outlined.Elevator, checked = s.liftMotion, onCheckedChange = { set(s.copy(liftMotion = it)) }, enabled = !locked)
            ListDivider()
            ListRow("Magnetic map matching", subtitle = "Uses recorded magnetic paths to steady your position", icon = Icons.Outlined.Explore,
                checked = state.magneticCorrectionsEnabled, onCheckedChange = { if (!locked) state.magneticCorrectionsEnabled = it }, enabled = !locked)
            ListDivider()
            val demo = state.mode == com.turn.fieldtest.ui.model.DataMode.DEMO
            ListRow("Check I'm in the building", subtitle = "Pauses your position when none of the building's Wi-Fi is heard (e.g. at home)",
                icon = Icons.Outlined.WifiOff, checked = state.presenceCheckEnabled && !demo,
                onCheckedChange = { if (!locked) state.presenceCheckEnabled = it }, enabled = !locked && !demo)
        }
        state.presenceHint?.let { Text(it, Modifier.padding(start = 16.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(floorSourcesSummary(s), Modifier.padding(start = 16.dp, top = 6.dp), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold, color = if (s.noneOn) TurnAmber else MaterialTheme.colorScheme.primary)
        if (s.noneOn) Text("No floor source is on. The floor will only change when you tap Relocalise.",
            Modifier.padding(start = 16.dp, top = 2.dp), style = MaterialTheme.typography.bodySmall, color = TurnAmber)
    }
}
