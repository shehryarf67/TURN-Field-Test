package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.Alignment
import com.turn.fieldtest.data.repository.ProjectContext
import com.turn.fieldtest.data.repository.ProjectInput
import com.turn.fieldtest.data.repository.ProjectSummary
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnAppState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import com.turn.fieldtest.ui.components.AdvancedSection
import com.turn.fieldtest.ui.components.EmptyState
import com.turn.fieldtest.ui.components.IconChip
import com.turn.fieldtest.ui.components.PremiumCard
import com.turn.fieldtest.ui.components.SegmentedProgress
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.model.TurnDestination

@Composable
fun ProjectsScreen(state: TurnAppState, actions: TurnAppActions) {
    var creating by remember { mutableStateOf(false) }
    var venue by remember { mutableStateOf("") }
    var floor by remember { mutableStateOf("") }
    var pendingOpen by remember { mutableStateOf<ProjectContext?>(null) }
    var opening by remember { mutableStateOf<ProjectContext?>(null) }
    var mapperImport by remember { mutableStateOf(false) }
    var floorPackage by remember { mutableStateOf("C-F4") }
    // Replacing deletes every building on the phone, so it is never the default and needs a second confirmation.
    var replaceOld by remember { mutableStateOf(false) }
    var confirmReplace by remember { mutableStateOf<String?>(null) }
    var floorChoices by remember { mutableStateOf(false) }
    /** Building the imported floor joins; null means a new building. */
    var importInto by remember { mutableStateOf<String?>(null) }
    var addFloorTo by remember { mutableStateOf<String?>(null) }
    var movingScan by remember { mutableStateOf<ProjectSummary?>(null) }
    var editingFloor by remember { mutableStateOf<ProjectSummary?>(null) }
    var deleting by remember { mutableStateOf<Pair<ProjectSummary, Boolean>?>(null) }
    var renaming by remember { mutableStateOf<ProjectSummary?>(null) }
    renaming?.let { b ->
        var newName by remember(b.venueId) { mutableStateOf(b.venueName) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text("Rename building") },
            text = { OutlinedTextField(newName, { newName = it.take(120) }, label = { Text("Building name") }, singleLine = true) },
            confirmButton = { TextButton(enabled = newName.isNotBlank(), onClick = { actions.onBuildingRenamed(b.venueId, newName); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } })
    }
    val available = !state.projectBusy && !state.startupLoading && !state.sessionLocked && !state.realEvaluationBusy
    val buildings = state.projects.groupBy { it.venueId }.values.toList()
    val canMoveScan = available && !state.hasUnsavedMapChanges && !state.floorLinksBusy &&
        state.mode == com.turn.fieldtest.ui.model.DataMode.REAL_DEVICE
    deleting?.let { (target, wholeBuilding) ->
        val label = if (wholeBuilding) target.venueName else target.floorName
        com.turn.fieldtest.ui.components.ConfirmDialog(
            title = "Delete $label?",
            message = if (wholeBuilding) {
                "Permanently deletes this building's floors, room maps, drafts, floor links, Wi-Fi recordings and local test data."
            } else {
                "Permanently deletes this floor's map, drafts, Wi-Fi recordings and links to other floors."
            },
            confirmLabel = if (wholeBuilding) "Delete building" else "Delete floor",
            onConfirm = {
                if (wholeBuilding) actions.onBuildingDeleted(target.venueId)
                else actions.onFloorDeleted(target.context)
            },
            onDismiss = { deleting = null },
        )
    }
    editingFloor?.let { floor ->
        EditFloorDialog(
            floor = floor,
            siblings = buildings.firstOrNull { it.first().venueId == floor.venueId }.orEmpty(),
            enabled = canMoveScan,
            onDismiss = { editingFloor = null },
            onSave = { name, level ->
                actions.onFloorEdited(floor.context, name, level)
                editingFloor = null
            },
            onDelete = {
                deleting = floor to (buildings.firstOrNull { it.first().venueId == floor.venueId }?.size == 1)
                editingFloor = null
            },
            onManageDrafts = if (state.testerTools && floor.hasArDrafts) ({
                editingFloor = null
                actions.onArDraftsOpened(floor.context)
            }) else null,
            onEditArMap = if (state.testerTools && floor.hasPublishedArDraft) ({
                editingFloor = null
                actions.onSavedArFloorEdit(floor.context)
            }) else null,
        )
    }
    movingScan?.let { source ->
        MoveScanDialog(source, buildings.filterNot { it.first().venueId == source.venueId },
            canMoveScan, onDismiss = { movingScan = null }) { target, name, level ->
            actions.onArFloorMoved(source.context, target, name, level)
            movingScan = null
        }
    }
    fun startImport(f: String) {
        floorPackage = f
        replaceOld = false
        // Default to the building that already holds this block's floors (e.g. C-F3 joins the building with C-F4).
        importInto = buildings.firstOrNull { b -> canJoin(b, f) && b.any { it.floorName.substringBefore('-') == f.substringBefore('-') } }
            ?.first()?.venueId
        mapperImport = true
    }
    if(mapperImport) AlertDialog(onDismissRequest={mapperImport=false}, title={Text("Add a university floor")}, text={
        Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Adds the floor's size, walkable areas, rooms and paths. Wi-Fi recordings are not included — you'll record those yourself.")
            Box {
                OutlinedButton(onClick={floorChoices=true}) {Text("Floor: $floorPackage · Change")}
                DropdownMenu(floorChoices,{floorChoices=false}) {
                    bundledMapperFloors.forEach { f ->
                        DropdownMenuItem(text={Text(f)},onClick={startImport(f);floorChoices=false})
                    }
                }
            }
            if (buildings.isNotEmpty()) {
                Text("Where should it go?", style = MaterialTheme.typography.labelLarge)
                ChoiceRow("New building", importInto == null) { importInto = null }
                buildings.forEach { b ->
                    val why = when {
                        b.any { it.floorName.equals(floorPackage, ignoreCase = true) } -> " (already has $floorPackage)"
                        b.any { it.floorLevel == bundledLevel(floorPackage) } -> " (level ${levelBadge(bundledLevel(floorPackage))} is taken)"
                        else -> ""
                    }
                    ChoiceRow("Add to ${b.first().venueName}$why", importInto == b.first().venueId, enabled = why.isEmpty()) {
                        importInto = b.first().venueId
                    }
                }
            }
            // With no saved buildings there is nothing to replace, so the option is not offered.
            if (importInto == null && buildings.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().toggleable(value=replaceOld,role=Role.Checkbox,onValueChange={replaceOld=it}),verticalAlignment=Alignment.CenterVertically) {Checkbox(replaceOld,null);Text("Replace all existing maps and fingerprints")}
                if(replaceOld) Text("This also deletes linked survey/positioning recordings and AR drafts on this device. Export anything you want to keep first.",color=MaterialTheme.colorScheme.error)
            } else if (importInto != null) Text("Other floors, fingerprints and recordings are kept. Floors stay separate until stairs and lifts are linked.",
                style = MaterialTheme.typography.bodySmall)
            Text("Room and door names were added automatically — check them on site. Some floors' sizes are estimates; C-F4 was checked against measured rooms.",
                style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton(enabled = importInto == null || buildings.any { b -> b.first().venueId == importInto && canJoin(b, floorPackage) }, onClick={
        mapperImport=false
        val into = importInto
        when {
            into != null -> actions.onBundledFloorAddedToBuilding(floorPackage, into)
            replaceOld && buildings.isNotEmpty() -> confirmReplace = floorPackage
            else -> actions.onBundledMapperImport(floorPackage, false)
        }
    }) {Text(if (importInto == null) "Import $floorPackage" else "Add $floorPackage")}},
      dismissButton={TextButton(onClick={mapperImport=false}) {Text("Cancel")}})
    confirmReplace?.let { f ->
        val names = buildings.joinToString(", ") { it.first().venueName }
        val floorCount = buildings.sumOf { it.size }
        com.turn.fieldtest.ui.components.ConfirmDialog(
            title = "Delete everything?",
            message = "Importing $f this way permanently deletes ${buildings.size} building${if (buildings.size == 1) "" else "s"} " +
                "($names) with $floorCount floor${if (floorCount == 1) "" else "s"}, their Wi-Fi fingerprints, recordings and AR drafts. This cannot be undone.",
            confirmLabel = "Delete all and import $f",
            onConfirm = { actions.onBundledMapperImport(f, true) },
            onDismiss = { confirmReplace = null },
            dismissLabel = "Keep my buildings",
        )
    }
    addFloorTo?.let { venueId ->
        var name by remember(venueId) { mutableStateOf("") }
        var level by remember(venueId) { mutableStateOf("") }
        val siblings = state.projects.filter { it.venueId == venueId }
        val clash = siblings.any { it.floorName.equals(name.trim(), ignoreCase = true) }
        val levelTaken = level.toIntOrNull()?.let { l -> siblings.any { it.floorLevel == l } } == true
        AlertDialog(onDismissRequest = { addFloorTo = null }, title = { Text("Add floor") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Adds an empty floor to ${siblings.firstOrNull()?.venueName ?: "this building"}. Then map it with your phone (Tools → Map a floor with your phone) or import a plan in Map setup.")
                OutlinedTextField(name, { name = it.take(120) }, label = { Text("Floor name") }, singleLine = true, isError = clash,
                    supportingText = { if (clash) Text("This building already has a floor with that name") })
                OutlinedTextField(level, { level = it.filter { c -> c.isDigit() || c == '-' }.take(3) }, label = { Text("Level (0 = ground, -1 = basement)") },
                    singleLine = true, isError = levelTaken, supportingText = { if (levelTaken) Text("Another floor already uses this level") })
            }
        }, confirmButton = { Button(enabled = available && name.isNotBlank() && !clash && !levelTaken && level.toIntOrNull() != null, onClick = {
            actions.onFloorAdded(venueId, name.trim(), level.toInt()); addFloorTo = null
        }) { Text("Add floor") } }, dismissButton = { TextButton(onClick = { addFloorTo = null }) { Text("Cancel") } })
    }
    fun open(context: ProjectContext) {
        if (state.hasUnsavedMapChanges) pendingOpen = context else { opening = context; actions.onProjectOpened(context, false) }
    }
    LaunchedEffect(state.projectBusy, state.activeProject, opening) {
        if (!state.projectBusy && opening != null && state.activeProject == opening && state.projectStatus.startsWith("Opened ")) {
            opening = null
            state.selectDestination(if (state.draftWalkablePolygon.size >= 3) TurnDestination.LIVE_LOCATE else TurnDestination.FLOOR_EDITOR)
        }
    }
    if (creating) AlertDialog(
        onDismissRequest = { creating = false },
        title = { Text("Add a building") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Start with one floor (for example your ground floor). You can add more floors later. Everything stays on this phone.")
                OutlinedTextField(venue, { venue = it.take(120) }, label = { Text("Building name") }, placeholder = { Text("e.g. Home") }, singleLine = true)
                OutlinedTextField(floor, { floor = it.take(120) }, label = { Text("Floor name") }, placeholder = { Text("e.g. Ground floor") }, singleLine = true)
            }
        },
        confirmButton = { Button(enabled = available && venue.isNotBlank() && floor.isNotBlank(), onClick = {
            actions.onProjectCreated(ProjectInput(venue, floor)); creating = false
        }) { Text("Add building") } },
        dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel") } },
    )
    pendingOpen?.let { context ->
        AlertDialog(
            onDismissRequest = { pendingOpen = null },
            title = { Text("Discard unsaved changes?") },
            text = { Text("You have map changes that aren't saved yet. Opening this floor throws them away. Everything you already saved (maps and Wi-Fi recordings) stays on this phone.") },
            confirmButton = { Button(enabled = available, onClick = {
                opening = context; actions.onProjectOpened(context, true); pendingOpen = null
            }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Discard changes and open") } },
            dismissButton = { TextButton(onClick = { pendingOpen = null }) { Text("Keep editing") } },
        )
    }
    val importAllowed = available && !state.hasUnsavedMapChanges && state.mode == com.turn.fieldtest.ui.model.DataMode.REAL_DEVICE
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Your buildings and their floors. Open a floor to set it up or to navigate on it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.projectBusy || state.startupLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(state.projectStatus, style = MaterialTheme.typography.bodyMedium)
        if (state.hasUnsavedMapChanges) Text("Your map has unsaved changes. Save them in Map setup — opening another floor would throw them away.")
        if (state.sessionLocked) Text("You can switch floors once the current recording has finished saving.")
        if (state.testerTools && state.mode == com.turn.fieldtest.ui.model.DataMode.REAL_DEVICE)
            CBlockImportCard(state, importAllowed, actions.onCBlockImportAll, actions.onCBlockDownload)
        if (state.projects.isEmpty() && !state.startupLoading) {
            PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                EmptyState("No buildings yet", "Tap Add a building to start. Then map each floor with your phone (Tools → Map a floor with your phone), " +
                    "or import a floor plan picture in Map setup.") {
                    if (state.testerTools) Button(onClick = { creating = true }, enabled = available && !state.hasUnsavedMapChanges) { Text("Add a building") }
                    else Button(onClick = actions.onMapperImportRequested, enabled = importAllowed) { Text("Import a map") }
                }
            }
        }
        if (buildings.isNotEmpty()) SectionTitle("Your buildings")
        buildings.forEach { floors ->
            val first = floors.first()
            val current = floors.firstOrNull { state.activeProject == it.context && state.realMapReady }
            val accent = TurnColors.current.accent
            // The open building is the hero card: an accent wash and outline, its floors and setup progress.
            PremiumCard(Modifier.fillMaxWidth().then(if (current != null) Modifier.border(1.5.dp, accent, RoundedCornerShape(20.dp)) else Modifier),
                contentPadding = PaddingValues(0.dp)) {
                Column(Modifier.then(if (current != null) Modifier.background(Brush.verticalGradient(listOf(
                    accent.copy(alpha = if (TurnColors.current.dark) 0.26f else 0.12f), Color.Transparent))) else Modifier).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        IconChip(Icons.Outlined.Apartment, size = 52.dp, filled = current != null)
                        Column(Modifier.weight(1f)) {
                            Text(first.venueName, style = MaterialTheme.typography.titleLarge)
                            Text(if (floors.size == 1) "1 floor" else "${floors.size} floors", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        var buildingMenu by remember(first.venueId) { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { buildingMenu = true }, enabled = available) {
                                Icon(Icons.Outlined.MoreVert, "Manage ${first.venueName}")
                            }
                            DropdownMenu(buildingMenu, { buildingMenu = false }) {
                                DropdownMenuItem(text = { Text("Rename building") }, onClick = { buildingMenu = false; renaming = first })
                                DropdownMenuItem(text = { Text("Delete building") }, enabled = canMoveScan, onClick = {
                                    buildingMenu = false
                                    deleting = first to true
                                })
                            }
                        }
                        if (current != null) Icon(Icons.Outlined.CheckCircle, "Current building", tint = MaterialTheme.colorScheme.primary)
                    }
                    // Highest floor first, as in a lift panel.
                    floors.sortedByDescending { it.floorLevel }.forEach { f ->
                        FloorRow(f, selected = f == current, enabled = available, onOpen = { open(f.context) },
                            onEdit = if (state.mode == com.turn.fieldtest.ui.model.DataMode.REAL_DEVICE) {
                                { editingFloor = f }
                            } else null, editEnabled = canMoveScan)
                        if (f.standaloneArFloor && buildings.size > 1) {
                            TextButton(onClick = { movingScan = f }, enabled = canMoveScan) {
                                Text("Move to building")
                            }
                        }
                    }
                    if (current != null) {
                        // Setup progress for the open floor: map, connected places, then completed Wi-Fi survey points.
                        val completed = state.surveyPointProgress.values.count { it.status == "COMPLETED" }
                        val steps = listOf(state.draftWalkablePolygon.size >= 3, state.destinations.isNotEmpty() && state.navigationNodes.isNotEmpty(),
                            completed > 0 && completed >= state.referencePoints.size)
                        Text("${current.floorName} setup", style = MaterialTheme.typography.labelLarge)
                        Box(Modifier.semantics(mergeDescendants = true) {
                            progressBarRangeInfo = ProgressBarRangeInfo(steps.count { it } / steps.size.toFloat(), 0f..1f)
                        }) { SegmentedProgress(steps) }
                        Text(when {
                            !steps[0] -> "Next: map this floor (Map setup, or Tools → Map a floor with your phone)"
                            !steps[1] -> "Next: add places and connect paths in Map setup"
                            !steps[2] -> "Next: record Wi-Fi · $completed of ${state.referencePoints.size} points done"
                            else -> "Ready to navigate · $completed points recorded"
                        }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (state.testerTools || state.draftWalkablePolygon.size >= 3) Button(onClick = { state.selectDestination(if (state.draftWalkablePolygon.size >= 3) TurnDestination.LIVE_LOCATE else TurnDestination.FLOOR_EDITOR) },
                            enabled = available, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                            Text(if (state.draftWalkablePolygon.size >= 3) "Explore floor" else "Prepare this floor")
                        }
                        if (state.testerTools) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { state.selectDestination(TurnDestination.FLOOR_EDITOR) }, enabled = available,
                                modifier = Modifier.weight(1f), shape = CircleShape) { Text("Map setup") }
                            OutlinedButton(onClick = { open(current.context) }, enabled = available,
                                modifier = Modifier.weight(1f), shape = CircleShape) { Text("Reload saved") }
                        }
                        if (state.testerTools && floors.size > 1) OutlinedButton(onClick = { state.selectDestination(TurnDestination.FLOOR_LINKS) }, enabled = available,
                            modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Link floors · stairs and lifts") }
                    }
                    if (state.testerTools) TextButton(onClick = { addFloorTo = first.venueId }, enabled = available && !state.hasUnsavedMapChanges &&
                        state.mode == com.turn.fieldtest.ui.model.DataMode.REAL_DEVICE) {
                        Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("Add floor")
                    }
                }
            }
        }
        if (!state.testerTools && state.projects.isNotEmpty()) OutlinedButton(onClick = actions.onMapperImportRequested, enabled = importAllowed, modifier = Modifier.fillMaxWidth(),
            shape = CircleShape) { Icon(Icons.Outlined.FileOpen, null); Spacer(Modifier.width(8.dp)); Text("Import a map") }
        if (state.testerTools) {
        SectionTitle("Other ways to add a floor")
        OutlinedButton(enabled = available && !state.hasUnsavedMapChanges, onClick = { creating = true }, modifier = Modifier.fillMaxWidth(),
            shape = CircleShape) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Add a building") }
        OutlinedButton(onClick = actions.onMapperImportRequested, enabled = importAllowed, modifier = Modifier.fillMaxWidth(),
            shape = CircleShape) { Icon(Icons.Outlined.FileOpen, null); Spacer(Modifier.width(8.dp)); Text("Import a TURN-Mapper file") }
        AdvancedSection(title = UNIVERSITY_FLOORS, subtitle = "Ready-made FAST-NUCES floors with rooms, walls and paths (no Wi-Fi recordings)") {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
            bundledMapperFloors.forEachIndexed { index, f ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = TurnColors.current.separator)
                val added = state.projects.any { it.floorName == f }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${f.substringBefore('-')} Block", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.width(76.dp))
                    Text(floorLabel(f), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (added) Text("Added", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp))
                    // An added floor is not offered again: re-importing it could only make a duplicate building.
                    if (!added) TextButton(onClick = { startImport(f) }, enabled = importAllowed) { Text("Add") }
                }
            }
        }
        }
        }
    }
}

@Composable
private fun EditFloorDialog(
    floor: ProjectSummary,
    siblings: List<ProjectSummary>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit,
    onDelete: () -> Unit,
    onEditArMap: (() -> Unit)?,
    onManageDrafts: (() -> Unit)?,
) {
    var name by remember(floor.floorId) { mutableStateOf(floor.floorName) }
    var level by remember(floor.floorId) { mutableStateOf(floor.floorLevel.toString()) }
    val number = level.toIntOrNull()
    val otherFloors = siblings.filterNot { it.floorId == floor.floorId }
    val occupied = otherFloors.firstOrNull { it.floorLevel == number }
    val duplicateName = otherFloors.any { it.floorName.equals(name.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit floor") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(120) }, label = { Text("Floor name") },
                    singleLine = true, isError = duplicateName, modifier = Modifier.fillMaxWidth(),
                    supportingText = { if (duplicateName) Text("Another floor already has that name") })
                OutlinedTextField(level, { level = it.filterIndexed { i, c -> c.isDigit() || (i == 0 && c == '-') }.take(5) },
                    label = { Text("Level") }, singleLine = true, isError = number == null || occupied != null,
                    modifier = Modifier.fillMaxWidth(), supportingText = {
                        Text(occupied?.let { "${it.floorName} already uses this level" }
                            ?: "0 is ground, 1 is first floor, −1 is basement")
                    })
                Text("Saving floor details keeps rooms, links and Wi-Fi recordings.")
                if (onEditArMap != null) {
                    OutlinedButton(onClick = onEditArMap, enabled = enabled) { Text("Edit saved AR map") }
                }
                if (onManageDrafts != null) {
                    OutlinedButton(onClick = onManageDrafts, enabled = enabled) { Text("Manage AR drafts") }
                }
                TextButton(onClick = onDelete, enabled = enabled) {
                    Text(if (otherFloors.isEmpty()) "Delete building" else "Delete floor", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { number?.let { onSave(name.trim(), it) } },
                enabled = enabled && name.isNotBlank() && number != null && occupied == null && !duplicateName) {
                Text("Save floor details")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MoveScanDialog(
    source: ProjectSummary,
    targets: List<List<ProjectSummary>>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onMove: (String, String, Int) -> Unit,
) {
    var targetId by remember(source.floorId) { mutableStateOf<String?>(null) }
    var name by remember(source.floorId) { mutableStateOf(source.floorName) }
    var level by remember(source.floorId) { mutableStateOf(source.floorLevel.toString()) }
    val target = targets.firstOrNull { it.first().venueId == targetId }
    val chosenLevel = level.toIntOrNull()
    val nameTaken = target.orEmpty().any { it.floorLevel != chosenLevel && it.floorName.equals(name.trim(), ignoreCase = true) }
    val levelTaken = target.orEmpty().any { it.floorLevel == chosenLevel }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move ${source.floorName} to a building") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose the building that contains the other stair landing.")
                targets.forEach { floors ->
                    val building = floors.first()
                    val floorNames = floors.sortedBy { it.floorLevel }.joinToString(", ") { it.floorName }
                    ChoiceRow("${building.venueName} · $floorNames", targetId == building.venueId) {
                        targetId = building.venueId
                        val occupied = floors.map { it.floorLevel }.toSet()
                        level = if (source.floorLevel == 0 && source.floorLevel in occupied) {
                            generateSequence(0) { it + 1 }.first { it !in occupied }.toString()
                        } else source.floorLevel.toString()
                    }
                }
                OutlinedTextField(name, { name = it.take(120) }, label = { Text("Floor name") },
                    singleLine = true, isError = nameTaken, supportingText = {
                        if (nameTaken) Text("This building already has that floor name")
                    })
                OutlinedTextField(level, { level = it.take(5) }, label = { Text("Level (0 = ground, 1 = upstairs)") },
                    singleLine = true, supportingText = {
                        if (levelTaken) Text("TURN can reuse an empty setup floor at this level and keep its drafts. A saved map or recordings block the move.")
                    })
                Text("The map and recordings move with the floor.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = { onMove(requireNotNull(targetId), name.trim(), requireNotNull(chosenLevel)) },
                enabled = enabled && target != null && name.isNotBlank() && !nameTaken && chosenLevel != null) {
                Text("Move floor")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Label of the Buildings action that imports every missing C block floor into one building. */
internal const val IMPORT_ALL_C_BLOCK = "Import all 7 C block floors"

/** "Import all 7 C block floors": adds the missing C floors to one building (never replacing anything), then links them. */
@Composable
private fun CBlockImportCard(
    state: TurnAppState,
    enabled: Boolean,
    onImport: () -> Unit,
    onDownload: (String, String) -> Unit,
) {
    val plan = com.turn.fieldtest.core.CBlockLinks.importPlan(state.projects.map {
        com.turn.fieldtest.core.ImportFloor(it.venueId, it.venueName, it.floorName, it.floorLevel)
    })
    val progress = state.cBlockImportProgress
    var signIn by remember { mutableStateOf(false) }
    PremiumCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconChip(Icons.Outlined.Layers)
                Column(Modifier.weight(1f)) {
                    Text("C block field test", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(when {
                        plan.venueId == null -> "Adds B1, GF and F1–F5 as one new building, then links the stairs and lift."
                        plan.missing.isEmpty() -> "Verify access to the published C-F3 and C-F4 maps."
                        else -> "Adds ${plan.missing.joinToString(", ")} to ${plan.venueName}, then links the stairs and lift. Nothing is replaced."
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (plan.blocked.isNotEmpty()) Text("Skipped ${plan.blocked.joinToString(", ")}: another floor of ${plan.venueName} uses that level.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(progress, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            com.turn.fieldtest.ui.components.PrimaryButton(onClick = { signIn = true }, enabled = enabled && progress == null,
                modifier = Modifier.fillMaxWidth()) {
                Text(if (plan.missing.isEmpty()) "Check C Block map access" else "Download C Block maps")
            }
            if (plan.missing.isNotEmpty()) {
                OutlinedButton(onClick = onImport, enabled = enabled && progress == null,
                    modifier = Modifier.fillMaxWidth()) { Text(IMPORT_ALL_C_BLOCK) }
            }
        }
    }
    if (signIn) CBlockDownloadDialog(onDismiss = { signIn = false }, onDownload = { email, password ->
        signIn = false
        onDownload(email, password)
    })
}

@Composable
private fun CBlockDownloadDialog(onDismiss: () -> Unit, onDownload: (String, String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download C Block maps") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Sign in with your approved map account. Saved floors and Wi-Fi recordings stay on this phone.")
                OutlinedTextField(email, { email = it }, label = { Text("Team email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = {
            TextButton(onClick = { onDownload(email.trim(), password) }, enabled = email.isNotBlank() && password.isNotEmpty()) {
                Text("Sign in and download")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Title of the collapsed section holding the bundled university floors (tests expand it by this name). */
internal const val UNIVERSITY_FLOORS = "University floors"

@Composable
private fun FloorRow(floor: ProjectSummary, selected: Boolean, enabled: Boolean, onOpen: () -> Unit,
    onEdit: (() -> Unit)?, editEnabled: Boolean) {
    val accent = TurnColors.current.accent
    Surface(shape = RoundedCornerShape(14.dp), color = if (selected) accent.copy(alpha = if (TurnColors.current.dark) 0.22f else 0.10f)
        else MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Lift-button style level badge.
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center) {
                Text(levelBadge(floor.floorLevel), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(floor.floorName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("${floor.fingerprintPointCount} Wi-Fi points recorded", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected) Text("Open now", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp))
            else TextButton(onClick = onOpen, enabled = enabled) { Text("Open") }
            if (onEdit != null) IconButton(onClick = onEdit, enabled = editEnabled) {
                Icon(Icons.Outlined.Edit, "Edit floor ${floor.floorName}")
            }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, enabled: Boolean = true, onSelect: () -> Unit) {
    // One selectable radio item, so screen readers (and tests) see the label and its selected state together.
    Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled); Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A bundled floor can join a building that lacks both its name and its level (levels are unique per building). */
private fun canJoin(building: List<ProjectSummary>, floorId: String) =
    building.none { it.floorName.equals(floorId, ignoreCase = true) || it.floorLevel == bundledLevel(floorId) }

/** Level of a bundled mapper floor from its id: GF is 0, Bn is -n, Fn is n. */
private fun bundledLevel(floorId: String) = when (val l = floorId.substringAfter('-')) {
    "GF" -> 0
    else -> if (l.startsWith("B")) -(l.drop(1).toIntOrNull() ?: 1) else l.removePrefix("F").toIntOrNull() ?: 0
}

/** Short lift-style level label: G for 0, B1 for -1, otherwise the number. */
internal fun levelBadge(level: Int) = when {
    level == 0 -> "G"
    level < 0 -> "B${-level}"
    else -> level.toString()
}

/** Floors bundled under assets/mapper, in the order the import picker has always offered them. */
private val bundledMapperFloors = listOf("C-F4","C-F3","B-GF","B-F1","C-F2","C-F5","C-B1","C-GF","C-F1","A-GF","A-F1","A-F2","A-F3","B-F2")

private fun floorLabel(id: String) = when (val level = id.substringAfter('-')) {
    "GF" -> "Ground floor"
    "B1" -> "Basement"
    else -> "Floor ${level.removePrefix("F")}"
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
}
