package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.turn.fieldtest.ui.components.PremiumCard
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.core.*
import com.turn.fieldtest.data.repository.FloorConnector
import com.turn.fieldtest.data.repository.ProjectSummary
import com.turn.fieldtest.data.repository.SavedFloorMap
import com.turn.fieldtest.data.repository.decodePolygon
import com.turn.fieldtest.data.repository.destinationAreas
import com.turn.fieldtest.ui.ConnectorSave
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.FloorLinksSave
import com.turn.fieldtest.ui.QUICK_SURVEY_SPOTS
import com.turn.fieldtest.ui.model.TurnDestination
import com.turn.fieldtest.ui.theme.TurnAmber
import com.turn.fieldtest.ui.theme.TurnMint
import com.turn.fieldtest.ui.theme.TurnRed

/** What the editor is working on; [replacingId] is set when editing a saved link. */
private data class LinkEditor(
    val kind: ConnectorKind = ConnectorKind.STAIRS, val label: String = "",
    val fromFloorId: String? = null, val from: MetricPoint? = null,
    val toFloorId: String? = null, val to: MetricPoint? = null,
    val travel: String = "", val travelEdited: Boolean = false,
    val accessible: Boolean = ConnectorKind.STAIRS.stepFree, val bidirectional: Boolean = true,
    val verified: Boolean = false, val replacingId: String? = null,
)

/** Seconds as typed: locale-independent digits, no trailing ".0". */
private fun seconds(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

private fun FloorConnector.toEditor() = LinkEditor(kind, entity.label, entity.fromFloorId, MetricPoint(entity.fromXMetres, entity.fromYMetres),
    entity.toFloorId, MetricPoint(entity.toXMetres, entity.toYMetres), seconds(entity.travelTimeSeconds), true,
    entity.accessible, entity.bidirectional, entity.verifiedOnSite, entity.id)

private fun ConnectorDraft.toEditor() = LinkEditor(kind, label, fromFloorId, from, toFloorId, to, seconds(travelTimeSeconds), false,
    kind.stepFree, true, false)

@Composable
fun FloorLinksScreen(state: TurnAppState, actions: TurnAppActions) {
    LaunchedEffect(state.activeProject?.venueId) { actions.onFloorLinksRefresh() }
    var editing by remember { mutableStateOf<LinkEditor?>(null) }
    var deleting by remember { mutableStateOf<FloorConnector?>(null) }
    val floors = state.projects.filter { it.venueId == state.activeProject?.venueId }.sortedByDescending { it.floorLevel }
    var aligning by remember { mutableStateOf(false) }
    val locked = state.floorLinksBusy || state.sessionLocked
    val alignments = buildingAlignments(state)
    // The editors stay open until the save succeeds; a failure shows its reason with Retry (D5).
    LaunchedEffect(state.floorLinksSave) {
        if (state.floorLinksSave == FloorLinksSave.Saved) { editing = null; aligning = false; state.floorLinksSave = null }
    }
    editing?.let { e -> LinkEditorPanel(state, floors, e, alignments, { editing = it }, onCancel = { editing = null; state.floorLinksSave = null }) { save -> actions.onConnectorSaved(save) }; return }
    if (aligning) { AlignFloorsPanel(state, floors, alignments, locked, onClose = { aligning = false; state.floorLinksSave = null }) { id, a -> actions.onFloorAlignmentSaved(id, a) }; return }
    deleting?.let { c ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Remove ${c.entity.label}?") },
            text = { Text("Routes and floor changes will no longer use this link. You can add it again later.") },
            confirmButton = { TextButton(onClick = { actions.onConnectorDeleted(c.entity.id); deleting = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } })
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.venueName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Connect the floors of this building. Add a link for each staircase or lift by tapping where it is on both floors — " +
            "navigation and tracking can then move between floors.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(state.floorLinksStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        if (floors.size < 2) {
            PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This building has one floor", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("Add your other floor in Buildings (Add floor), map it, then come back here to link the floors.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { state.selectDestination(TurnDestination.VENUES) }) { Text("Go to Buildings") }
                }
            }
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { editing = LinkEditor(fromFloorId = floors.getOrNull(1)?.floorId, toFloorId = floors.firstOrNull()?.floorId) },
                enabled = !locked, modifier = Modifier.weight(1f), shape = CircleShape) {
                Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("New link")
            }
            OutlinedButton(onClick = actions.onConnectorSuggestionsRequested, enabled = !locked, modifier = Modifier.weight(1f),
                shape = CircleShape) { Text("Suggest stair links") }
        }
        val cBlockFloors = floors.count { CBlockLinks.isCBlockFloor(it.floorName, null) }
        if (cBlockFloors >= 2) CBlockLinkCard(state, cBlockFloors, !locked, actions.onCBlockLinkRequested)
        if (cBlockFloors >= 2) CBlockChecklistCard(state, cBlockFloors)
        if (state.connectorSuggestions.isNotEmpty()) {
            Text("Suggested from stair landings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Landing numbers come from automatic labels and may not be the same staircase on every floor. Review each one, then check it on site.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.connectorSuggestions.forEach { s ->
                val a = floors.firstOrNull { it.floorId == s.fromFloorId }; val b = floors.firstOrNull { it.floorId == s.toFloorId }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${a?.floorName ?: "?"} ↔ ${b?.floorName ?: "?"}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { editing = s.toEditor() }, enabled = !locked) { Text("Review & add") }
                }
            }
        }
        Text("Links (${state.floorConnectors.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (state.floorConnectors.isEmpty()) Text("No links yet — tap New link and mark your stairs on both floors.", style = MaterialTheme.typography.bodySmall)
        state.floorConnectors.forEach { c -> LinkCard(c, linkProblems(state, c), linkAlignmentNote(c, alignments), !locked,
            onVerify = { actions.onConnectorVerified(c.entity.id, CBlockLinks.isEstimated(c.entity.label) || !c.entity.verifiedOnSite) }, onEdit = { editing = c.toEditor() }, onDelete = { deleting = c }) }
        Text("Optional extras", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Both help a home where floors are lower than an office building, or were mapped separately with the phone. Navigation works without them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FloorHeightsCard(state, floors, !locked, actions.onFloorHeightsSaved)
        AlignFloorsCard(floors, alignments, !locked) { aligning = true }
        BuildingLocationCard(state, !locked, actions.onBuildingLocationRequested)
    }
}

/**
 * Links saved by the C block linker at an estimated landing that nobody has confirmed on site yet. They are saved as
 * checked so tracking uses them, and keep the "estimated position" note until Confirm position removes it.
 */
internal fun estimatedUncheckedLinks(links: List<FloorConnector>) =
    links.count { CBlockLinks.isEstimated(it.entity.label) }

/** One tap links the bundled C block floors: east and west stairs between neighbouring floors and the lift to every floor. */
@Composable
private fun CBlockLinkCard(state: TurnAppState, cBlockFloors: Int, enabled: Boolean, onLink: () -> Unit) {
    val estimated = estimatedUncheckedLinks(state.floorConnectors)
    PremiumCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("C block", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("This building has $cBlockFloors C block floors. TURN knows where both staircases and the lift are on each one, " +
                "and links them for you. Links already saved are kept, never doubled.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            com.turn.fieldtest.ui.components.PrimaryButton(onClick = onLink, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Link, null); Spacer(Modifier.width(6.dp)); Text("Link C block automatically")
            }
            if (estimated > 0) Text("$estimated link${if (estimated == 1) " is" else "s are"} estimated. Tracking already uses " +
                "${if (estimated == 1) "it" else "them"} with a wider 4 m area. Walk to each, then tap Confirm position, or Edit to move it.",
                style = MaterialTheme.typography.bodySmall, color = TurnAmber, fontWeight = FontWeight.Bold)
        }
    }
}

/** Optional building location for the building presence GPS check (one coarse fix at Live locate start). */
@Composable
private fun BuildingLocationCard(state: TurnAppState, enabled: Boolean, onUseHere: () -> Unit) {
    val venue = state.buildingFloorMaps.values.firstOrNull()?.venue
    PremiumCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Building location", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Optional. When set, starting navigation far from here (more than about ${(venue?.locationRadiusMetres ?: 300.0).toInt()} m) " +
                "says straight away that you don't seem to be in the building. It never blocks: indoors GPS can be poor.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (venue?.latitude != null && venue.longitude != null)
                String.format(java.util.Locale.ROOT, "Set · %.5f, %.5f", venue.latitude, venue.longitude) else "Not set",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = onUseHere, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                Text("Use my current location as the building location")
            }
        }
    }
}

/** The C block test-day steps, each ticked when the app can see it is done (FIELD_TEST_PROTOCOL.md §0). */
internal fun cBlockChecklist(cBlockFloors: Int, links: List<FloorConnector>, survey: List<com.turn.fieldtest.ui.FloorSurveyProgress>): List<Pair<String, Boolean>> {
    val cLinks = links.count { l -> listOf("East stairs", "West stairs", "Lift").any { l.entity.label.startsWith(it) } }
    val linked = cLinks >= 2 * (cBlockFloors - 1) + cBlockFloors * (cBlockFloors - 1) / 2
    return listOf(
        "Import all 7 floors ($cBlockFloors of 7)" to (cBlockFloors >= 7),
        "Link C block automatically" to linked,
        "Quick Wi-Fi survey: $QUICK_SURVEY_SPOTS spots × 6 scans per floor, about 15 min per floor with scan throttling off" to (survey.isNotEmpty() && survey.all { it.done }),
        "Check the estimated landings on site" to (linked && estimatedUncheckedLinks(links) == 0),
        "Test with each source alone (Diagnostics → Floor detection sources), raw recording and markers on" to false,
    )
}

@Composable
private fun CBlockChecklistCard(state: TurnAppState, cBlockFloors: Int) {
    val steps = cBlockChecklist(cBlockFloors, state.floorConnectors, state.buildingSurveyProgress)
    com.turn.fieldtest.ui.components.GroupedList(header = "C BLOCK TEST CHECKLIST",
        footer = "The full test plan, with a run per floor source, is in FIELD_TEST_PROTOCOL.md.") {
        steps.forEachIndexed { i, (text, done) ->
            if (i > 0) com.turn.fieldtest.ui.components.ListDivider()
            com.turn.fieldtest.ui.components.ListRow("${i + 1}. $text", icon = if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                iconColor = if (done) TurnMint else MaterialTheme.colorScheme.outline, value = if (done) "Done" else null)
        }
    }
}

/** Every floor's saved alignment in the open building (floor id -> alignment onto another floor). */
private fun buildingAlignments(state: TurnAppState): Map<String, FloorAlignment> =
    state.buildingFloorMaps.mapNotNull { (id, saved) -> FloorAlignment.fromJsonOrNull(saved.floor.frameAlignmentJson)?.let { id to it } }.toMap()

/** What the saved alignments say about a link's two ends, or null when its floors are not aligned. */
private fun linkAlignmentNote(c: FloorConnector, alignments: Map<String, FloorAlignment>): LinkAlignmentCheck? {
    val t = FloorAlignmentSolver.transformBetween(c.entity.fromFloorId, c.entity.toFloorId, alignments) ?: return null
    return FloorLinkAlignment.check(c.kind, MetricPoint(c.entity.fromXMetres, c.entity.fromYMetres), MetricPoint(c.entity.toXMetres, c.entity.toYMetres), t)
}

/** The per-storey σ behind saved per-floor uncertainties (σₙ = √n · σ from the floor nearest 0 m), or null when unset. */
internal fun storeySigmaOf(levels: Map<String, Int>, elevations: Map<String, Double?>, sigmas: Map<String, Double?>): Double? {
    if (levels.isEmpty() || levels.keys.any { sigmas[it] == null || elevations[it] == null }) return null
    val ref = levels.keys.minBy { kotlin.math.abs(elevations.getValue(it)!!) }.let { levels.getValue(it) }
    return levels.entries.filter { it.value != ref }.map { sigmas.getValue(it.key)!! / kotlin.math.sqrt(kotlin.math.abs(it.value - ref).toDouble()) }
        .maxOrNull() ?: 0.0
}

/** Fixed-format metres for text fields: locale-independent, no trailing zeros beyond two decimals. */
private fun metres(value: Double) = String.format(java.util.Locale.ROOT, "%.2f", value)

/**
 * Floor heights (schema 8): each floor's height above the ground floor, so stairs and lift rides are judged against
 * the building's real storeys (a 2.7 m house storey is one floor, not 0.77 of a standard 3.5 m one).
 */
@Composable
private fun FloorHeightsCard(state: TurnAppState, floors: List<ProjectSummary>, enabled: Boolean,
    onSave: (Map<String, Double?>, Map<String, Double?>) -> Unit) {
    val saved = floors.associate { it.floorId to state.buildingFloorMaps[it.floorId]?.floor?.elevationMetres }
    val savedSigma = floors.associate { it.floorId to state.buildingFloorMaps[it.floorId]?.floor?.elevationSigmaMetres }
    val levels = floors.associate { it.floorId to it.floorLevel }
    val cBlock = floors.count { CBlockLinks.isCBlockFloor(it.floorName, null) } >= 2
    var storey by remember { mutableStateOf(if (cBlock) "3.81" else "2.7") }
    // The per-storey uncertainty behind the saved per-floor values (σₙ = √n · σ), or the C block default.
    var spread by remember(savedSigma) { mutableStateOf(storeySigmaOf(levels, saved, savedSigma)?.let(::metres) ?: if (cBlock) "0.15" else "") }
    var inputs by remember(saved) { mutableStateOf(saved.mapValues { (_, v) -> v?.let(::metres).orEmpty() }) }
    val names = floors.associate { it.floorId to it.floorName }
    val parsed = inputs.mapValues { (_, v) -> v.trim().toDoubleOrNull() }
    val anyTyped = inputs.values.any { it.isNotBlank() }
    val spreadValue = spread.trim().toDoubleOrNull()
    val error = when {
        !anyTyped -> null
        inputs.any { (_, v) -> v.isNotBlank() && v.trim().toDoubleOrNull() == null } -> "Enter heights as numbers in metres, e.g. 2.7"
        spread.isNotBlank() && (spreadValue == null || FloorElevations.sigmaError(spreadValue) != null) -> "Enter the ± uncertainty in metres (0-3), e.g. 0.15, or leave it empty"
        else -> FloorElevations.validationError(levels, parsed, names)
    }
    val sigmas: Map<String, Double?> = if (spreadValue == null || error != null || !anyTyped) levels.mapValues { null }
        else FloorElevations.sigmasFromStorey(levels, parsed, spreadValue).mapValues { (_, v) -> Math.round(v * 1000.0) / 1000.0 }
    PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Floor heights", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("How high each floor is above the ground floor (a typical house storey is about 2.7 m). TURN uses it to recognise when you've gone up or down a floor; if unset it assumes 3.5 m per floor.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("± uncertainty: how far each storey could be off, e.g. 0.15 m for steps counted by hand. It adds up over several floors, " +
                "and close calls stay open until the stairs, lift or Wi-Fi settle them. Leave it empty to judge as before.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (saved.values.all { it == null }) "Not set · standard 3.5 m storeys"
                else "Set · " + floors.sortedBy { it.floorLevel }.joinToString(" · ") { "${levelBadge(it.floorLevel)} ${saved[it.floorId]?.let(::metres) ?: "?"} m" } +
                    (storeySigmaOf(levels, saved, savedSigma)?.let { " · ± ${metres(it)} m per storey" } ?: ""),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(storey, { storey = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text("Storey height (m)") },
                    singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(spread, { spread = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text("± uncertainty (m)") },
                    singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = {
                    storey.toDoubleOrNull()?.let { h -> runCatching { FloorElevations.fromStoreyHeight(levels, h) }.getOrNull() }
                        ?.let { e -> inputs = e.mapValues { (_, v) -> metres(v) } }
                }, enabled = enabled && storey.toDoubleOrNull()?.let { it in FloorElevations.MIN_STOREY_METRES..FloorElevations.MAX_STOREY_METRES } == true) {
                    Text("Fill all floors")
                }
            }
            floors.sortedByDescending { it.floorLevel }.forEach { f ->
                OutlinedTextField(inputs[f.floorId].orEmpty(), { v -> inputs = inputs + (f.floorId to v.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(7)) },
                    label = { Text("${levelBadge(f.floorLevel)} · ${f.floorName} height (m)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(parsed, sigmas) }, enabled = enabled && anyTyped && error == null && (parsed != saved || sigmas != savedSigma),
                    modifier = Modifier.weight(1f), shape = CircleShape) { Text("Save heights") }
                OutlinedButton(onClick = { onSave(saved.mapValues { null }, saved.mapValues { null }) }, enabled = enabled && saved.values.any { it != null },
                    modifier = Modifier.weight(1f), shape = CircleShape) { Text("Clear heights") }
            }
        }
    }
}

@Composable
private fun AlignFloorsCard(floors: List<ProjectSummary>, alignments: Map<String, FloorAlignment>, enabled: Boolean, onAlign: () -> Unit) {
    PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Line up floors at the stairs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Each floor mapped with the phone has its own starting point and 'up' direction. Tap the same two spots on two floors (e.g. two corners at the foot of the stairs) so TURN knows how they sit on top of each other. Link ends can then be placed straight above each other and checked. Tracking doesn't need it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val name = floors.associate { it.floorId to "${levelBadge(it.floorLevel)} ${it.floorName}" }
            if (alignments.isEmpty()) Text("No floors lined up yet", style = MaterialTheme.typography.labelMedium)
            alignments.forEach { (id, a) ->
                Text(String.format(java.util.Locale.ROOT, "%s lined up with %s · turned %.1f° · points match within %.2f m%s", name[id] ?: id, name[a.toFloorId] ?: a.toFloorId,
                    a.transform.rotationDegrees, a.maxResidualMetres, if (a.scaleWarning) " · the floors' sizes disagree — check both maps" else ""),
                    style = MaterialTheme.typography.labelMedium, color = if (a.scaleWarning) TurnAmber else TurnMint, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = onAlign, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Text("Align two floors") }
        }
    }
}

/**
 * Pick two matching points on each of two floors; shows the fitted rotation and translation, the residual error, any
 * scale disagreement, and what the alignment says about the links between the two floors.
 */
@Composable
private fun AlignFloorsPanel(state: TurnAppState, floors: List<ProjectSummary>, alignments: Map<String, FloorAlignment>, locked: Boolean,
    onClose: () -> Unit, onSave: (String, FloorAlignment?) -> Unit) {
    var reference by remember { mutableStateOf(floors.minByOrNull { it.floorLevel }?.floorId) }
    var moving by remember { mutableStateOf(floors.sortedBy { it.floorLevel }.getOrNull(1)?.floorId) }
    var here by remember(moving) { mutableStateOf(listOf<MetricPoint>()) }
    var there by remember(reference) { mutableStateOf(listOf<MetricPoint>()) }
    // Point 1 stays point 1: once two are picked, a tap moves the nearest pick in place (never a reordering shift).
    fun pick(list: List<MetricPoint>, p: MetricPoint) = FloorAlignmentSolver.repick(list, p)
    val solved = if (reference != null && moving != null && reference != moving && here.size == 2 && there.size == 2)
        runCatching { FloorAlignmentSolver.solve(reference!!, here, there, System.currentTimeMillis()) } else null
    BackHandlerCompat(onClose)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Align two floors", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Close") }
        }
        Text("Tap the same two real spots on both floors, in the same order: point 1, then point 2 (e.g. the two corners at the foot of the stairs). " +
            "The reference floor stays where it is; the other floor is turned and moved to match. Keep the points at least 0.5 m apart — further apart is more accurate.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AlignPointPicker("Reference floor", floors, reference, there, state, { reference = it; there = emptyList() }) { there = pick(there, it) }
        AlignPointPicker("Floor to align", floors.filter { it.floorId != reference }, moving, here, state, { moving = it; here = emptyList() }) { here = pick(here, it) }
        TextButton(onClick = { here = emptyList(); there = emptyList() }) { Text("Clear points") }
        when {
            solved == null -> Text("Tap ${2 - there.size.coerceAtMost(2)} more on the reference floor and ${2 - here.size.coerceAtMost(2)} more on the floor to align.",
                style = MaterialTheme.typography.bodySmall)
            solved.isFailure -> Text(solved.exceptionOrNull()?.message ?: "Cannot align these points", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            else -> {
                val r = solved.getOrThrow()
                val a = r.alignment
                Text(String.format(java.util.Locale.ROOT, "Turned %.1f° and moved %.2f, %.2f m · points match within %.2f m",
                    a.transform.rotationDegrees, a.transform.tx, a.transform.ty, a.maxResidualMetres),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(String.format(java.util.Locale.ROOT, "Details: residual %.2f m (rms %.2f m) · distance ratio %.3f (1.000 means both floors measure the same distance)",
                    a.maxResidualMetres, a.rmsResidualMetres, a.scaleRatio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                r.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = TurnAmber) }
                val links = state.floorConnectors.filter { setOf(it.entity.fromFloorId, it.entity.toFloorId) == setOf(moving, reference) }
                val trial = alignments.filterKeys { it != moving && it != reference } + (moving!! to a)
                links.forEach { c -> linkAlignmentNote(c, trial)?.let { check ->
                    Text("${c.entity.label}: ${check.message}", style = MaterialTheme.typography.bodySmall,
                        color = if (check.consistent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                } }
                // One alignment slot per floor: say where it goes, and refuse to drop an alignment to a third floor.
                val names = floors.associate { it.floorId to it.floorName }
                val placement = runCatching { FloorAlignmentSolver.placement(moving!!, a, alignments[moving!!], alignments[reference!!], names) }
                placement.exceptionOrNull()?.let { Text(it.message ?: "Cannot save this alignment", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error) }
                placement.getOrNull()?.let { p ->
                    if (p.storeOnFloorId != moving) Text("${names[moving] ?: moving} already has an alignment to another floor, so this one is saved the other way round on ${names[reference] ?: reference}.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { onSave(moving!!, a) }, enabled = !locked && placement.isSuccess, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = CircleShape) { Text("Save alignment") }
                EditorSaveStatus(state) { onSave(moving!!, a) }
            }
        }
        // The pair's alignment may be stored on either floor.
        val storedOn = listOfNotNull(moving, reference).firstOrNull { id -> alignments[id]?.toFloorId == (if (id == moving) reference else moving) }
        var removing by remember { mutableStateOf(false) }
        if (removing && storedOn != null) com.turn.fieldtest.ui.components.ConfirmDialog("Remove the alignment?",
            "These two floors will no longer be lined up. Your links stay; you can line the floors up again later.", "Remove",
            onConfirm = { onSave(storedOn, null) }, onDismiss = { removing = false })
        if (storedOn != null) OutlinedButton(onClick = { removing = true }, enabled = !locked, modifier = Modifier.fillMaxWidth(),
            shape = CircleShape) { Text("Remove these floors' alignment…") }
    }
}

@Composable
private fun AlignPointPicker(title: String, floors: List<ProjectSummary>, floorId: String?, points: List<MetricPoint>, state: TurnAppState,
    onFloor: (String) -> Unit, onPoint: (MetricPoint) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val floor = floors.firstOrNull { it.floorId == floorId }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(floor?.let { "${levelBadge(it.floorLevel)} · ${it.floorName}" } ?: "Choose floor") }
            DropdownMenu(open, { open = false }) {
                floors.forEach { f -> DropdownMenuItem(text = { Text("${levelBadge(f.floorLevel)} · ${f.floorName}") }, onClick = { open = false; onFloor(f.floorId) }) }
            }
        }
        Text("${points.size} of 2 points", style = MaterialTheme.typography.bodySmall)
    }
    val saved = floorId?.let { state.buildingFloorMaps[it] }
    when {
        floorId == null -> Unit
        saved == null -> Text("Loading this floor's map…", style = MaterialTheme.typography.bodySmall)
        else -> FloorPickMap(saved, null, state.floorConnectors, onPoint,
            Modifier.fillMaxWidth().height(230.dp).semantics { contentDescription = "$title map" }, numbered = points)
    }
}

/** Problems with a saved link against the floors' current saved maps (a later map edit can strand a point). */
private fun linkProblems(state: TurnAppState, c: FloorConnector): List<String> {
    val a = state.buildingFloorMaps[c.entity.fromFloorId]; val b = state.buildingFloorMaps[c.entity.toFloorId]
    if (a == null || b == null) return emptyList() // still loading
    return ConnectorRules.problems(ConnectorDraft(c.kind, c.entity.fromFloorId, MetricPoint(c.entity.fromXMetres, c.entity.fromYMetres),
        c.entity.toFloorId, MetricPoint(c.entity.toXMetres, c.entity.toYMetres), c.entity.label, c.entity.travelTimeSeconds, c.entity.activationRadiusMetres),
        a.walkableFloor(), b.walkableFloor(), a.floor.levelNumber, b.floor.levelNumber)
}

private fun SavedFloorMap.walkableFloor(): MapFloor? = runCatching { metricMap().floors[floor.id] }.getOrNull()

@Composable
private fun LinkCard(c: FloorConnector, problems: List<String>, alignment: LinkAlignmentCheck?, enabled: Boolean,
    onVerify: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(Modifier.size(36.dp), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Box(contentAlignment = Alignment.Center) { Text(c.kind.badge, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary) }
                }
                Column(Modifier.weight(1f)) {
                    Text(c.entity.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${levelBadge(c.fromLevel)} ${c.fromFloorName} ${if (c.entity.bidirectional) "↔" else "→"} ${levelBadge(c.toLevel)} ${c.toFloorName}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("${c.kind.label} · %.0f s · ${if (c.entity.accessible) "step-free" else "has steps"}".format(c.entity.travelTimeSeconds),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val estimated = CBlockLinks.isEstimated(c.entity.label)
            Text(when { estimated -> "Estimated position · used for tracking, confirm on site"
                    c.entity.verifiedOnSite -> "Checked on site"
                    else -> "Not yet checked on site" }, style = MaterialTheme.typography.labelMedium,
                color = if (c.entity.verifiedOnSite && !estimated) TurnMint else TurnAmber, fontWeight = FontWeight.Bold)
            problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            alignment?.let { Text(it.message, style = MaterialTheme.typography.bodySmall,
                color = if (it.consistent) MaterialTheme.colorScheme.onSurfaceVariant else TurnAmber) }
            Row {
                TextButton(onClick = onVerify, enabled = enabled) { Text(when { estimated -> "Confirm position"
                    c.entity.verifiedOnSite -> "Mark not checked"; else -> "Mark checked on site" }) }
                TextButton(onClick = onEdit, enabled = enabled) { Text("Edit") }
                TextButton(onClick = onDelete, enabled = enabled) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun LinkEditorPanel(state: TurnAppState, floors: List<ProjectSummary>, e: LinkEditor, alignments: Map<String, FloorAlignment>,
    update: (LinkEditor) -> Unit, onCancel: () -> Unit, onSave: (ConnectorSave) -> Unit) {
    // With aligned floors, the far end can be placed straight above or below the first one, and the pair checked.
    val frame = if (e.fromFloorId != null && e.toFloorId != null && e.fromFloorId != e.toFloorId)
        FloorAlignmentSolver.transformBetween(e.fromFloorId, e.toFloorId, alignments) else null
    val fromLevel = floors.firstOrNull { it.floorId == e.fromFloorId }?.floorLevel
    val toLevel = floors.firstOrNull { it.floorId == e.toFloorId }?.floorLevel
    // Travel time follows kind and floor gap until the user types their own measured value.
    LaunchedEffect(e.kind, fromLevel, toLevel) {
        if (!e.travelEdited && fromLevel != null && toLevel != null)
            update(e.copy(travel = seconds(ConnectorRules.defaultTravelSeconds(e.kind, fromLevel, toLevel))))
    }
    val draft = if (e.fromFloorId != null && e.toFloorId != null && e.from != null && e.to != null)
        ConnectorDraft(e.kind, e.fromFloorId, e.from, e.toFloorId, e.to, e.label.trim(), e.travel.toDoubleOrNull() ?: Double.NaN) else null
    val problems = buildList {
        if (e.from == null || e.to == null) add("Tap the link's position on both floors")
        if (draft != null) addAll(ConnectorRules.problems(draft, state.buildingFloorMaps[draft.fromFloorId]?.walkableFloor(),
            state.buildingFloorMaps[draft.toFloorId]?.walkableFloor(), fromLevel, toLevel))
    }
    BackHandlerCompat(onCancel)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (e.replacingId == null) "New floor link" else "Edit floor link", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ConnectorKind.entries.forEach { k ->
                FilterChip(e.kind == k, { update(e.copy(kind = k, accessible = k.stepFree)) }, label = { Text(k.label) })
            }
        }
        OutlinedTextField(e.label, { update(e.copy(label = it.take(60))) }, label = { Text("Name, e.g. Stairs 1 or Main lift") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        FloorPointPicker("From", floors, e.fromFloorId, e.from, state.buildingFloorMaps, state.floorConnectors, e.replacingId,
            { update(e.copy(fromFloorId = it, from = null)) }) { update(e.copy(from = it)) }
        FloorPointPicker("To", floors, e.toFloorId, e.to, state.buildingFloorMaps, state.floorConnectors, e.replacingId,
            { update(e.copy(toFloorId = it, to = null)) }) { update(e.copy(to = it)) }
        if (frame != null) {
            if (e.from != null) {
                val placed = FloorLinkAlignment.placeOtherEnd(e.from, frame)
                val inside = placed.x in 0.0..(state.buildingFloorMaps[e.toFloorId]?.floor?.widthMetres ?: 0.0) &&
                    placed.y in 0.0..(state.buildingFloorMaps[e.toFloorId]?.floor?.heightMetres ?: 0.0)
                OutlinedButton(onClick = { update(e.copy(to = placed)) }, enabled = inside, modifier = Modifier.fillMaxWidth()) {
                    Text(if (inside) "Put the To end straight above/below the From end" else "The From end is outside the other floor's map")
                }
            }
            if (e.from != null && e.to != null) {
                val check = FloorLinkAlignment.check(e.kind, e.from, e.to, frame)
                Text(check.message, style = MaterialTheme.typography.bodySmall,
                    color = if (check.consistent) MaterialTheme.colorScheme.onSurfaceVariant else TurnAmber)
            }
        }
        OutlinedTextField(e.travel, { update(e.copy(travel = it.filter { c -> c.isDigit() || c == '.' }.take(5), travelEdited = true)) },
            label = { Text("Travel time (seconds)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        SwitchRow("Step-free (usable without steps)", e.accessible) { update(e.copy(accessible = it)) }
        SwitchRow("Two-way", e.bidirectional) { update(e.copy(bidirectional = it)) }
        SwitchRow("Checked on site: these two points really connect", e.verified) { update(e.copy(verified = it)) }
        problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Button(onClick = { draft?.let { onSave(ConnectorSave(it, e.bidirectional, e.accessible, e.verified, e.replacingId)) } },
            enabled = problems.isEmpty() && !state.floorLinksBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = CircleShape) { Text("Save link") }
        EditorSaveStatus(state) { draft?.let { onSave(ConnectorSave(it, e.bidirectional, e.accessible, e.verified, e.replacingId)) } }
    }
}

/** Under an editor's Save: "Saving…", or why the save failed with Retry. Nothing once idle. */
@Composable
private fun EditorSaveStatus(state: TurnAppState, onRetry: () -> Unit) {
    when (val save = state.floorLinksSave) {
        FloorLinksSave.Saving -> Text("Saving…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        is FloorLinksSave.Failed -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Not saved: ${save.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onRetry, enabled = !state.floorLinksBusy, modifier = Modifier.fillMaxWidth()) { Text("Retry") }
        }
        else -> Unit
    }
}

@Composable
private fun BackHandlerCompat(onBack: () -> Unit) = androidx.activity.compose.BackHandler(onBack = onBack)

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Switch(checked, onChange)
    }
}

@Composable
private fun FloorPointPicker(title: String, floors: List<ProjectSummary>, floorId: String?, point: MetricPoint?,
    maps: Map<String, SavedFloorMap>, connectors: List<FloorConnector>, editingId: String?,
    onFloor: (String) -> Unit, onPoint: (MetricPoint) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val floor = floors.firstOrNull { it.floorId == floorId }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(floor?.let { "${levelBadge(it.floorLevel)} · ${it.floorName}" } ?: "Choose floor") }
            DropdownMenu(open, { open = false }) {
                floors.forEach { f -> DropdownMenuItem(text = { Text("${levelBadge(f.floorLevel)} · ${f.floorName}") }, onClick = { open = false; onFloor(f.floorId) }) }
            }
        }
        if (point != null) Text("%.1f, %.1f m".format(point.x, point.y), style = MaterialTheme.typography.bodySmall)
    }
    val saved = floorId?.let { maps[it] }
    when {
        floorId == null -> Unit
        saved == null -> Text("Loading this floor's map…", style = MaterialTheme.typography.bodySmall)
        else -> FloorPickMap(saved, point, connectors.filter { it.entity.id != editingId }, onPoint,
            Modifier.fillMaxWidth().height(230.dp).semantics { contentDescription = "$title floor map" })
    }
}

/**
 * Tap-to-pick view of any saved floor of the building: walkable space, rooms, walls, numbered stair landings
 * (amber) and other links (mint), so points can be placed on floors other than the one that is open.
 */
@Composable
internal fun FloorPickMap(saved: SavedFloorMap, marker: MetricPoint?, connectors: List<FloorConnector>, onPick: (MetricPoint) -> Unit, modifier: Modifier = Modifier,
    /** Numbered picks (1, 2, …), e.g. the matching points of a floor alignment. */
    numbered: List<MetricPoint> = emptyList()) {
    val regions = remember(saved) { saved.regions.filter { it.enabled }.mapNotNull { runCatching { decodePolygon(it.polygonJson) }.getOrNull() } }
    val rooms = remember(saved) { runCatching { saved.destinationAreas() }.getOrDefault(emptyList()) }
    val landings = remember(saved) { saved.points.mapNotNull { p -> StairLandingMatcher.landingNumber(p.name)?.let { it to MetricPoint(p.xMetres, p.yMetres) } } }
    val stairwells = remember(saved) { saved.destinations.filter { it.kind.equals("STAIRS", ignoreCase = true) }.map { MetricPoint(it.xMetres, it.yMetres) } }
    val links = connectors.mapNotNull { c -> when (saved.floor.id) {
        c.entity.fromFloorId -> c.kind.badge to MetricPoint(c.entity.fromXMetres, c.entity.fromYMetres)
        c.entity.toFloorId -> c.kind.badge to MetricPoint(c.entity.toXMetres, c.entity.toYMetres)
        else -> null } }
    val palette = MaterialTheme.colorScheme
    val density = LocalDensity.current.density
    val w = saved.floor.widthMetres; val h = saved.floor.heightMetres
    var size by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    fun scale() = minOf(size.width / w, size.height / h).toFloat() * 0.94f
    fun origin() = Offset((size.width - (w * scale()).toFloat()) / 2f, (size.height - (h * scale()).toFloat()) / 2f)
    fun project(p: MetricPoint) = origin() + Offset((p.x * scale()).toFloat(), ((h - p.y) * scale()).toFloat())
    // The tap loop outlives recompositions; always call the latest callback, which carries the current editor state.
    val pick by rememberUpdatedState(onPick)
    Canvas(modifier.pointerInput(saved) {
        detectTapGestures { tap ->
            val s = scale(); if (s <= 0f) return@detectTapGestures
            val o = origin()
            val p = MetricPoint(((tap.x - o.x) / s).toDouble(), h - ((tap.y - o.y) / s).toDouble())
            // A tap near a mapped stairwell lands exactly on it, so both floors line up on the same spot.
            val snapped = stairwells.filter { it.distanceTo(p) <= 1.5 }.minByOrNull { it.distanceTo(p) } ?: p
            if (p.x in 0.0..w && p.y in 0.0..h) pick(snapped)
        }
    }) {
        size = this.size
        drawRect(palette.surfaceContainerLow)
        fun poly(vertices: List<MetricPoint>) = Path().apply {
            vertices.forEachIndexed { i, v -> val q = project(v); if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close()
        }
        regions.forEach { drawPath(poly(it.vertices), palette.primary.copy(alpha = 0.10f)) }
        rooms.forEach { drawPath(poly(it.polygon.vertices), palette.surface); drawPath(poly(it.polygon.vertices), palette.outlineVariant, style = Stroke(1f)) }
        saved.walls.filter { it.enabled }.forEach { drawLine(palette.outline, project(MetricPoint(it.startXMetres, it.startYMetres)),
            project(MetricPoint(it.endXMetres, it.endYMetres)), 1.5f * density) }
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; textSize = 10f * density; color = Color.White.toArgb()
        }
        fun badge(p: MetricPoint, label: String, color: Color) {
            val q = project(p); drawCircle(color, 8f * density, q)
            drawContext.canvas.nativeCanvas.drawText(label, q.x, q.y + 3.5f * density, text)
        }
        landings.forEach { (n, p) -> badge(p, n.toString(), TurnAmber) }
        stairwells.forEach { badge(it, "S", TurnAmber) }
        links.forEach { (b, p) -> badge(p, b, TurnMint) }
        numbered.forEachIndexed { i, p -> badge(p, (i + 1).toString(), palette.primary) }
        marker?.let { val q = project(it); drawCircle(Color.White, 11f * density, q); drawCircle(palette.primary, 8f * density, q)
            drawCircle(palette.primary, 16f * density, q, style = Stroke(2f * density)) }
    }
}
