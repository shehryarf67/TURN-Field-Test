package com.turn.fieldtest.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.*
import com.turn.fieldtest.ui.model.TurnDestination

private enum class SurveyDialog { SPOTS, OPTIONS, PROGRESS }

@Composable
fun FieldSurveyScreen(state: TurnAppState, actions: TurnAppActions) {
    var details by rememberSaveable { mutableStateOf(false) }
    var magneticMode by rememberSaveable { mutableStateOf(false) }
    var selfTestOpen by rememberSaveable { mutableStateOf(false) }
    var expandedMap by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<SurveyDialog?>(null) }
    var notes by rememberSaveable(state.activeProject?.floorId) { mutableStateOf("") }
    LaunchedEffect(state.magneticWalkRunning) { if (state.magneticWalkRunning) magneticMode = true }

    val selected = state.referencePoints.firstOrNull { it.id == state.selectedSurveyReferencePointId }
    val saved = selected?.let { state.surveyPointProgress[it.id] }
    val collecting = state.surveyRunning || state.surveyCloseFailed
    val locked = state.sessionLocked || state.surveyStarting || collecting || state.projectBusy
    val surveyed = state.referencePoints.filter { state.surveyPointProgress[it.id]?.status in setOf("COMPLETED", "LEGACY") }.toSet()
    val next = nextSurveySpot(state.referencePoints, surveyed, selected, { isOptionalSpot(it.label) }) { a, b -> (a.metres - b.metres).getDistance() }
    val floorProgress = floorSurveyProgress("", state.floorName, 0, state.referencePoints.toList(), { it in surveyed }, { it.label })
    val advancedFrom = state.surveyAdvancedFrom
    val advancing = advancedFrom != null && selected != null && !collecting && selected !in surveyed
    val openMapSetup = {
        state.mapSetupSection = "Points"
        state.selectDestination(TurnDestination.FLOOR_EDITOR)
    }

    BackHandler(details || expandedMap || magneticMode) {
        when {
            details -> details = false
            expandedMap -> expandedMap = false
            else -> magneticMode = false
        }
    }
    if (details) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { details = false }) { Text("Back to Record Wi-Fi") }
            Box(Modifier.weight(1f)) {
                SurveyScreen(state, true, actions.onRealSurveyStarted, actions.onRealSurveyFinished)
            }
        }
        return
    }

    val map: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.clip(RoundedCornerShape(20.dp))) {
            NavigationMap(state, Modifier.fillMaxSize(), showReferences = true, roomLabels = true,
                showMagneticCoverage = magneticMode, compactControls = !expandedMap, surveyView = true,
                rotateToFit = true, onTap = { p, tolerance ->
                    val point = if (locked) null else state.referencePoints.minByOrNull { (it.metres - p).getDistance() }
                        ?.takeIf { (it.metres - p).getDistance() < tolerance * 2 }
                    if (point != null) {
                        if (!magneticMode) state.selectedSurveyReferencePointId = point.id
                        else if (state.magneticWalkFromId == null || state.magneticWalkToId != null) {
                            state.magneticWalkFromId = point.id
                            state.magneticWalkToId = null
                        } else if (point.id != state.magneticWalkFromId) state.magneticWalkToId = point.id
                    }
                })
            Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = CircleShape,
                color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary) {
                IconButton(onClick = { expandedMap = !expandedMap }) {
                    Icon(if (expandedMap) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                        if (expandedMap) "Exit expanded map" else "Expand survey map")
                }
            }
        }
    }
    val panel: @Composable () -> Unit = {
        if (magneticMode) MagneticPathPanel(state, actions)
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val fresh = if (collecting) state.surveyAcceptedSnapshots else saved?.freshCount ?: 0
            val target = if (collecting) state.surveyTargetSnapshots else saved?.target ?: state.surveyTargetSnapshots
            val aps = if (collecting) state.surveyDistinctBssidCount else saved?.accessPointCount ?: 0
            if (advancing) Text("$advancedFrom saved", color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge)
            Text(when {
                advancing -> "Next spot: ${selected?.label}, walk there"
                selected != null -> selected.label
                state.referencePoints.isEmpty() -> "No Wi-Fi spots yet"
                else -> "Choose a Wi-Fi spot"
            }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val summary = when {
                state.referencePoints.isEmpty() -> "Add survey spots in Map setup."
                selected == null -> "Tap a dot on the map or open the spot list."
                collecting -> state.surveyRuntimeStatus
                state.surveyStarting -> "Getting ready to record…"
                state.surveyRuntimeStatus.startsWith("Collection not started") -> state.surveyRuntimeStatus
                saved?.status == "PARTIAL" -> "Partly recorded ($fresh of $target). Continue here to finish."
                saved?.status == "LEGACY" -> "Saved with an earlier version of TURN."
                selected in surveyed -> "Recorded and saved on this phone."
                else -> "Stand at the selected spot and hold the phone normally."
            }
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.realWifiIssue?.takeUnless { it in summary }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            PermissionNoticeCard(state, com.turn.fieldtest.platform.permissions.PermissionSource.SURVEY,
                actions.onOpenAppSettings, actions.onOpenLocationSettings)
            if (selected != null) {
                if (collecting) LinearProgressIndicator(
                    progress = { (fresh.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth())
                Text("$fresh / $target scans · $aps Wi-Fi networks seen", style = MaterialTheme.typography.labelMedium)
                // Spot quality from the saved fingerprint: scans, access points and how many are strong.
                val quality = if (collecting) state.realSurveyAggregates.let { a ->
                    com.turn.fieldtest.ui.surveySpotQualityText(fresh, a.size, a.count { it.medianDbm >= com.turn.fieldtest.ui.STRONG_AP_DBM }) }
                    else saved?.takeIf { it.freshCount > 0 }?.let {
                        com.turn.fieldtest.ui.surveySpotQualityText(it.freshCount, it.accessPointCount, it.strongAccessPointCount) }
                quality?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (state.referencePoints.isNotEmpty() && !locked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { dialog = SurveyDialog.SPOTS }, modifier = Modifier.weight(1f)) { Text("Choose spot") }
                if (next != null && selected in surveyed) {
                    TextButton(onClick = { state.selectedSurveyReferencePointId = next.id },
                        modifier = Modifier.weight(1f)) { Text("Go to ${next.label}") }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val sideBySide = maxWidth >= 580.dp && maxWidth > maxHeight
        // Reserve room for the selection and scan summary on normal phones. The page can scroll on shorter windows.
        val mapHeight = (maxHeight * 0.52f).coerceAtLeast(208.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FloorSwitcher(state, actions)
                Text(if (magneticMode) "Magnetic paths" else floorProgress.text(),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                var menuOpen by remember { mutableStateOf(false) }
                if (selfTestOpen) AlertDialog(onDismissRequest = { selfTestOpen = false },
                    confirmButton = { TextButton(onClick = { selfTestOpen = false }) { Text("Close") } },
                    title = { Text("Wi-Fi self-test") },
                    text = { Column(Modifier.verticalScroll(rememberScrollState())) { WifiSelfTestCard(state, actions.onWifiSelfTest) } })
                Box {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "Survey options") }
                    DropdownMenu(menuOpen, { menuOpen = false }) {
                        if (!magneticMode) DropdownMenuItem(text = { Text("Recording options") }, enabled = !locked,
                            onClick = { menuOpen = false; dialog = SurveyDialog.OPTIONS })
                        if (state.buildingSurveyProgress.size > 1) DropdownMenuItem(text = { Text("Building progress") },
                            onClick = { menuOpen = false; dialog = SurveyDialog.PROGRESS })
                        DropdownMenuItem(text = { Text(if (magneticMode) "Wi-Fi points" else "Magnetic paths") }, enabled = !locked,
                            onClick = { menuOpen = false; magneticMode = !magneticMode })
                        DropdownMenuItem(text = { Text("Signal and recording details") },
                            onClick = { menuOpen = false; details = true })
                        if (!magneticMode) DropdownMenuItem(text = { Text("Wi-Fi self-test") }, enabled = !locked,
                            onClick = { menuOpen = false; selfTestOpen = true; actions.onWifiSelfTest() })
                        DropdownMenuItem(text = { Text("Add or suggest more spots") }, enabled = !locked,
                            onClick = { menuOpen = false; openMapSetup() })
                        if (surveyed.isNotEmpty()) DropdownMenuItem(text = { Text("Continue to Explore") }, enabled = !locked,
                            onClick = { menuOpen = false; state.selectDestination(TurnDestination.LIVE_LOCATE) })
                    }
                }
            }
            when {
                expandedMap -> map(Modifier.weight(1f).fillMaxWidth().padding(bottom = 6.dp))
                sideBySide -> Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    map(Modifier.weight(1.4f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { panel() }
                }
                else -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    map(Modifier.fillMaxWidth().height(mapHeight))
                    panel()
                }
            }
            if (!magneticMode && !expandedMap) Button(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).heightIn(min = 48.dp), shape = CircleShape,
                enabled = !state.surveyStarting && !state.projectBusy && !state.liveRunning &&
                    (collecting || !locked && (selected != null || state.referencePoints.isEmpty())),
                onClick = {
                    when {
                        collecting -> actions.onRealSurveyFinished()
                        selected != null -> actions.onRealSurveyStarted(SurveyCaptureMetadata(selected.id, null, null, notes))
                        else -> openMapSetup()
                    }
                },
            ) {
                Text(when {
                    state.surveyStarting -> "Starting…"
                    state.surveyCloseFailed -> "Retry saving"
                    state.surveyRunning -> "Finish and save"
                    state.referencePoints.isEmpty() -> "Add Wi-Fi spots"
                    selected == null -> "Begin collection"
                    advancing -> "I'm at ${selected.label} · Start"
                    saved?.status == "PARTIAL" -> "Start · finish this spot"
                    selected in surveyed -> "Record again"
                    else -> "Begin collection"
                })
            }
        }
    }

    when (dialog) {
        SurveyDialog.SPOTS -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Choose a spot") }, text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(state.referencePoints, key = { it.id }) { point ->
                    val progress = state.surveyPointProgress[point.id]
                    val status = when (progress?.status) {
                        "COMPLETED" -> "Recorded"
                        "LEGACY" -> "Recorded (older)"
                        null -> "Not recorded"
                        else -> "Partly recorded (${progress.freshCount})"
                    }
                    TextButton(onClick = { state.selectedSurveyReferencePointId = point.id; dialog = null },
                        modifier = Modifier.fillMaxWidth(), enabled = !locked) {
                        Text("${point.label} · $status", modifier = Modifier.fillMaxWidth(),
                            fontWeight = if (point.id == selected?.id) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { dialog = null }) { Text("Close") } })
        SurveyDialog.OPTIONS -> RecordingOptions(state.surveyTargetSnapshots, notes, onDismiss = { dialog = null },
            onSave = { target, newNotes ->
                if (!locked) {
                    state.surveyTargetSnapshots = target
                    notes = newNotes
                }
                dialog = null
            })
        SurveyDialog.PROGRESS -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Building progress") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    buildingSurveySummary(state.buildingSurveyProgress)?.let { summary -> item { Text(summary, fontWeight = FontWeight.Bold) } }
                    items(state.buildingSurveyProgress) { floor -> Text(floor.text()) }
                }
            }, confirmButton = { TextButton(onClick = { dialog = null }) { Text("Close") } })
        null -> Unit
    }
}

@Composable
private fun RecordingOptions(target: Int, notes: String, onDismiss: () -> Unit, onSave: (Int, String) -> Unit) {
    var scans by rememberSaveable { mutableStateOf(target.toString()) }
    var draftNotes by rememberSaveable { mutableStateOf(notes) }
    val scanCount = scans.toIntOrNull()?.takeIf { it in 1..20 }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Recording options") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(scans, { scans = it.filter(Char::isDigit).take(2) }, label = { Text("Scans per spot") },
                supportingText = { Text("1–20 fresh scans") }, isError = scanCount == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            OutlinedTextField(draftNotes, { draftNotes = it }, label = { Text("Notes (optional)") }, singleLine = true)
        }
    }, confirmButton = {
        TextButton(onClick = { scanCount?.let { onSave(it, draftNotes) } }, enabled = scanCount != null) { Text("Done") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun MagneticPathPanel(state: TurnAppState, actions: TurnAppActions) {
    val from = state.referencePoints.firstOrNull { it.id == state.magneticWalkFromId }
    val to = state.referencePoints.firstOrNull { it.id == state.magneticWalkToId }
    Column(Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(state.magneticSensorStatus, style = MaterialTheme.typography.bodySmall,
            color = if (state.magneticSensorStatus.startsWith("Magnetometer ready")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Text("%d cells mapped · %d walks saved".format(state.magneticCoverage.size, state.magneticWalkCount),
            style = MaterialTheme.typography.labelLarge)
        if (state.referencePoints.size < 2) {
            Text("Add at least two Wi-Fi spots along a hallway in Map setup first.")
            TextButton(onClick = { state.mapSetupSection = "Points"; state.selectDestination(TurnDestination.FLOOR_EDITOR) }) { Text("Add Wi-Fi spots") }
            return@Column
        }
        Text("Tap two spots on the map: where you start, then where you stop.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text("FROM", style = MaterialTheme.typography.labelSmall); Text(from?.label ?: "Tap a point", fontWeight = FontWeight.Bold) } }
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text("TO", style = MaterialTheme.typography.labelSmall); Text(to?.label ?: "Tap a point", fontWeight = FontWeight.Bold) } }
        }
        if (from != null && to != null) Text("%.1f m straight line · about %d steps".format((from.metres - to.metres).getDistance(),
            ((from.metres - to.metres).getDistance() / 0.7f).toInt().coerceAtLeast(1)), style = MaterialTheme.typography.bodySmall)
        if (state.magneticWalkRunning) {
            Text("${state.magneticWalkSteps} steps", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.magneticWalkStatus, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = actions.onMagneticWalkFinished, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = CircleShape) { Text("I'm at ${to?.label ?: "the end"} · Finish") }
            TextButton(onClick = actions.onMagneticWalkCancelled) { Text("Cancel walk") }
        } else {
            Text(state.magneticWalkStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Button(onClick = { if (from != null && to != null) actions.onMagneticWalkStarted(from.id, to.id) },
                enabled = from != null && to != null && !state.sessionLocked && !state.hasUnsavedMapChanges,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = CircleShape) {
                Text(if (from != null) "I'm at ${from.label} · Start walk" else "Start walk")
            }
            if (from != null && to != null) TextButton(onClick = { state.magneticWalkFromId = to.id; state.magneticWalkToId = from.id }) {
                Text("Swap direction (walk each path both ways)")
            }
            Text("Hold the phone the way you will when navigating, keep away from laptops and metal trolleys, and walk at your normal pace.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
