package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.components.GroupedList
import com.turn.fieldtest.ui.components.IconChip
import com.turn.fieldtest.ui.components.ListDivider
import com.turn.fieldtest.ui.components.ListRow
import com.turn.fieldtest.ui.components.PremiumCard
import com.turn.fieldtest.ui.components.SegmentedProgress
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.TurnDestination
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnTheme

@Composable
fun ToolsScreen(state: TurnAppState, actions: TurnAppActions) {
    val c = TurnColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Set up a floor, then explore it", style = MaterialTheme.typography.titleLarge)
            Text("Work through the numbered steps in order. Each floor of a building is set up on its own.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!state.realMapReady || state.activeProject == null) {
            ToolCard("Choose a building", "Open a saved floor, or add a building to begin.", Icons.Outlined.Apartment,
                onClick = { state.selectDestination(TurnDestination.VENUES) })
        } else {
            // Hero card for the open floor: where you are and how far its setup has come.
            val completed = state.surveyPointProgress.values.count { it.status == "COMPLETED" }
            val steps = listOf(state.draftWalkablePolygon.size >= 3, state.destinations.isNotEmpty() && state.navigationNodes.isNotEmpty(),
                completed > 0 && completed >= state.referencePoints.size)
            PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(c.accent.copy(alpha = if (c.dark) 0.28f else 0.14f),
                    Color.Transparent))).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        IconChip(Icons.Outlined.Apartment, size = 48.dp)
                        Text("Open floor: ${state.venueName} · ${state.floorName}", style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f))
                    }
                    SegmentedProgress(steps)
                }
            }
            GroupedList {
                ListRow(MAP_WITH_PHONE, subtitle = "Step by step: walk around with the camera and tap room corners. Saves a new floor plan.",
                    icon = Icons.Outlined.ViewInAr, iconColor = Color(0xFF5E5CE6),
                    enabled = state.canEditMap && !state.hasUnsavedMapChanges && state.mode == DataMode.REAL_DEVICE,
                    onClick = actions.onWalkMapperRequested)
                if (state.hasUnsavedMapChanges) Text("Save your changes in Map setup first.", style = MaterialTheme.typography.bodySmall,
                    color = c.warning, modifier = Modifier.padding(start = 58.dp, end = 16.dp, bottom = 8.dp))
                ListDivider()
                ListRow("1 · Map setup", subtitle = if (state.hasUnsavedMapChanges) "You have unsaved changes · save them before recording Wi-Fi"
                    else "Check the floor plan and its size, add rooms and places, and draw walking paths", icon = Icons.Outlined.DesignServices,
                    iconColor = Color(0xFFFF9500), onClick = { state.selectDestination(TurnDestination.FLOOR_EDITOR) })
                ListDivider()
                ListRow("2 · Record Wi-Fi", subtitle = "Stand at each survey point and record the Wi-Fi there · " +
                    "${state.surveyPointProgress.values.count { it.status == "COMPLETED" }} of ${state.referencePoints.size} points done",
                    icon = Icons.Outlined.Wifi, iconColor = Color(0xFF32ADE6), onClick = { state.selectDestination(TurnDestination.SURVEY) })
                ListDivider()
                ListRow("3 · Explore & navigate", subtitle = "Choose where you are and where to go, then follow the directions",
                    icon = Icons.Outlined.NearMe, iconColor = c.accent, onClick = { state.selectDestination(TurnDestination.LIVE_LOCATE) })
                if (state.projects.count { it.venueId == state.activeProject?.venueId } > 1) {
                    ListDivider()
                    ListRow("Link floors", subtitle = "Stairs and lifts between floors, floor heights and lining floors up · ${state.floorConnectors.size} " +
                        if (state.floorConnectors.size == 1) "link" else "links", icon = Icons.Outlined.Stairs, iconColor = Color(0xFF34C759),
                        enabled = !state.sessionLocked, onClick = { state.selectDestination(TurnDestination.FLOOR_LINKS) })
                }
            }
        }
        GroupedList(header = "More") {
            listOf(Triple(TurnDestination.SETTINGS, Icons.Outlined.Settings, "Appearance, map options and how positioning works"),
                Triple(TurnDestination.DATA_EXPORT, Icons.Outlined.FileDownload, "Back up, restore and export your data"),
                Triple(TurnDestination.EVALUATE, Icons.AutoMirrored.Outlined.FactCheck, "Measure how accurate positioning is at known points"),
                Triple(TurnDestination.RADIO_DIAGNOSTICS, Icons.Outlined.Sensors, "Technical: Wi-Fi, sensors, raw recordings and markers"))
                .forEachIndexed { index, (destination, icon, detail) ->
                    if (index > 0) ListDivider()
                    ListRow(destination.title, subtitle = detail, icon = icon, iconColor = moreColors[index],
                        onClick = { state.selectDestination(destination) })
                }
        }
        Spacer(Modifier.height(8.dp))
    }
}

private val moreColors = listOf(Color(0xFF8E8E93), Color(0xFF34C759), Color(0xFFFF9500), Color(0xFFFF2D55))

/** Name of the step-by-step camera mapper, used on every screen that opens it. */
internal const val MAP_WITH_PHONE = "Map a floor with your phone"

/** A single tappable card row with an icon chip, title, detail and chevron. */
@Composable
internal fun ToolCard(title: String, detail: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    PremiumCard(Modifier.fillMaxWidth(), onClick = onClick, enabled = enabled, contentPadding = PaddingValues(0.dp)) {
        ListRow(title, subtitle = detail, icon = icon, enabled = enabled, chevron = true)
    }
}

@Preview(name = "Tools · light", widthDp = 390, heightDp = 844)
@Composable
private fun ToolsLightPreview() {
    TurnTheme(darkTheme = false) { Surface(color = MaterialTheme.colorScheme.background) { ToolsScreen(TurnAppState(), TurnAppActions()) } }
}

@Preview(name = "Tools · dark", widthDp = 390, heightDp = 844)
@Composable
private fun ToolsDarkPreview() {
    TurnTheme(darkTheme = true) { Surface(color = MaterialTheme.colorScheme.background) { ToolsScreen(TurnAppState(), TurnAppActions()) } }
}
