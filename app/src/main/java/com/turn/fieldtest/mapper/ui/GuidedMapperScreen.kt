package com.turn.fieldtest.mapper.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment as UiAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.turn.fieldtest.mapper.WalkMapperViewModel
import com.turn.fieldtest.mapper.ar.ArScanView
import com.turn.fieldtest.mapper.ar.Reticle
import com.turn.fieldtest.mapper.core.*
import com.turn.fieldtest.core.RoomType
import com.turn.fieldtest.ui.components.RoomTypeChips
import com.turn.fieldtest.ui.components.icon
import com.turn.fieldtest.ui.components.AdvancedSection
import com.turn.fieldtest.ui.components.HelpTip
import com.turn.fieldtest.ui.components.StepHeader
import com.turn.fieldtest.ui.components.FrostedSurface
import com.turn.fieldtest.ui.components.SegmentedProgress
import com.turn.fieldtest.ui.components.rememberHaptics
import com.turn.fieldtest.ui.components.softShadow
import com.turn.fieldtest.ui.theme.TurnColors
import kotlin.math.abs
import kotlin.math.max

/** The wizard's pages. Capture covers steps 1–3 (chosen from the camera state); the others are one step each. */
internal enum class MapperStage { CAPTURE, REVIEW, MEASURE, SAVE }
internal const val MAPPER_STEPS = 6

/** Plain names for the capture tools, shared by the wizard and the Advanced editor. */
internal val MapperTools = listOf(
    "CORNER" to "Corner",
    "WALL_CORNER" to "Corner behind furniture",
    "DOOR" to "Doorway",
    "ABOVE_CORNER" to "Above corner",
    "WALL" to "Wall (two ends)",
    "ENTRANCE" to "Entrance corner",
    "BOUNDARY" to "Open-side corner",
)

/** Readable name of a saved corner, matching the numbers drawn on the map: "Kitchen corner 2". */
internal fun cornerName(doc: ScanDocument, id: String?): String =
    doc.rooms.firstNotNullOfOrNull { r -> r.corners.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { "${r.name} corner ${it + 1}" } } ?: "a saved corner"

private const val FLOOR_HELP = "Why the floor? The camera sees the room in 3D. To draw a flat floor plan, TURN needs to know where the floor is: " +
    "every corner you tap later is dropped straight down onto it, so distances are measured flat along the ground, like a tape measure. " +
    "Pick plain, well-lit floor — not a table, bed or sofa. No photos or video are kept; only the points you tap are saved, on this phone."
internal const val TRACKING_LOST_HINT = "Tracking was lost, so this camera session can't add more points. Tap Pause camera, " +
    "then Continue with camera to line up with your map again — everything you've marked is saved."
private const val ALIGN_WHY = "Tapping two corners you have already marked lets the camera line up with your saved map, so new corners land in the right place."

/** Step-by-step mapper over the persisted scan document and the ARCore capture view. */
@Composable
fun WalkMapperScreen(vm: WalkMapperViewModel, camera: ArScanView?, availability: String, arSupported: Boolean,
    onStartCamera: () -> Unit, onStopCamera: () -> Unit, onExit: () -> Unit,
    onPublish: () -> Unit, onJson: () -> Unit, onPng: () -> Unit, onCheckSupport: () -> Unit = {},
    openDrafts: Boolean = false) {
    var stage by rememberSaveable { mutableStateOf(MapperStage.CAPTURE) }
    var details by rememberSaveable { mutableStateOf(false) }
    var roomDialog by remember { mutableStateOf<String?>(null) } // "new" or "rename"
    var measured by rememberSaveable { mutableStateOf(false) }
    var outline by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var showFloorPlans by rememberSaveable { mutableStateOf(openDrafts) }
    var wizardDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    var wizardDraftRevision by rememberSaveable { mutableIntStateOf(vm.draftRevision) }
    val doc = vm.doc
    LaunchedEffect(camera) { outline = false }
    LaunchedEffect(doc?.id,vm.draftRevision) {
        val id = doc?.id ?: return@LaunchedEffect
        if (wizardDraftId != null && (wizardDraftId != id || wizardDraftRevision != vm.draftRevision)) {
            stage = MapperStage.CAPTURE
            measured = false
            outline = false
            details = false
            roomDialog = null
        }
        wizardDraftId = id
        wizardDraftRevision = vm.draftRevision
    }
    if (details) {
        BackHandler { details = false }
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TextButton(onClick = { details = false }) { Icon(Icons.Outlined.ArrowBack, null); Text("Back to step-by-step") }
            Box(Modifier.weight(1f)) {
                MapperDetailsScreen(vm, null, availability, arSupported, onStartCamera = { details = false; onStartCamera() },
                    onStopCamera, onExit = { details = false }, onPublish, onJson, onPng, onCheckSupport,
                    initialSection = when (stage) { MapperStage.CAPTURE -> DETAIL_MARK; MapperStage.REVIEW -> DETAIL_EDIT; else -> DETAIL_SAVE })
            }
        }
        return
    }
    BackHandler { leaving = true }
    if (leaving) AlertDialog(onDismissRequest = { leaving = false }, title = { Text("Leave the mapper?") },
        text = { Text("Everything you've marked is saved on this phone. Next time, you'll line the camera up with two corners you've already marked, then carry on.") },
        confirmButton = { TextButton(onClick = { onStopCamera(); onExit() }) { Text("Save and leave") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Keep mapping") } })
    roomDialog?.let { mode -> RoomNameDialog(vm, mode) { roomDialog = null } }
    if (showFloorPlans) FloorPlanDrafts(vm, onStopCamera) { showFloorPlans = false }
    fun goTo(next: MapperStage) { if (next != MapperStage.CAPTURE) onStopCamera(); outline = false; stage = next }
    val anotherRoom: () -> Unit = { goTo(MapperStage.CAPTURE); vm.chooseTool("CORNER"); roomDialog = "new" }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = UiAlignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Map a floor", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val plan = doc?.name?.ifBlank { "Mapped floor" } ?: "Opening floor plan…"
                    Text(listOfNotNull(plan, vm.room?.name).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { showFloorPlans = true }, enabled = doc != null && !vm.busy) { Text("Floor plans") }
                TextButton(onClick = { onStopCamera(); details = true }, enabled = doc != null) { Text("Advanced") }
                IconButton(onClick = { leaving = true }) { Icon(Icons.Outlined.Close, "Close mapper") }
            }
            if (doc == null) {
                if (!vm.openFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(vm.status, Modifier.padding(20.dp))
                if (vm.openFailed) TextButton(onClick = onExit) { Text("Go back") }
                return@Column
            }
            val resuming = doc.points().isNotEmpty()
            // Once the camera session is lined up with the map it stays on step 3, even if tracking is later lost;
            // losing tracking only disables marking (see CornersStep), it never sends the user back to step 2.
            val started = camera != null && doc.segments.any { it.id == vm.activeSegment }
            val aligned = started && doc.segments.any { it.id == vm.activeSegment && it.aligned && !it.interrupted }
            val step = wizardStep(stage, cameraOn = camera != null, sessionStarted = started, originSet = vm.arStatus.originSet,
                floorPending = vm.floorDescription.isNotEmpty(), hasPoints = resuming, measured = measured)
            // Segmented progress for the six steps (keeps the progress semantics of the bar it replaces).
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(step / MAPPER_STEPS.toFloat(), 0f..1f)
            }) { SegmentedProgress(List(MAPPER_STEPS) { it < step }) }
            // A light haptic each time a corner, wall end or doorway side is saved.
            val haptics = rememberHaptics()
            val markedCount = doc.points().size
            var lastMarked by remember(doc.id) { mutableIntStateOf(markedCount) }
            LaunchedEffect(markedCount) { if (markedCount > lastMarked) haptics.confirm(); lastMarked = markedCount }
            val visual: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.softShadow(RoundedCornerShape(28.dp), 8.dp).clip(RoundedCornerShape(28.dp))) {
                    if (camera != null) AndroidView(factory = { camera }, modifier = Modifier.fillMaxSize(), update = { view ->
                        view.tool = vm.tool; view.overlay = doc.allWalls()
                        view.mapAlignment = doc.segments.firstOrNull { it.id == vm.activeSegment }?.alignment ?: Alignment()
                        view.thresholds = doc.thresholds
                    })
                    if (camera == null || outline) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        if (doc.points().isEmpty() && vm.hiddenDraft.isEmpty) Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = UiAlignment.CenterHorizontally) {
                            Icon(Icons.Outlined.ViewInAr, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(12.dp)); Text("Your floor plan will appear here", style = MaterialTheme.typography.titleMedium)
                            Text("Each corner you mark is added to the map as you go.", style = MaterialTheme.typography.bodyMedium)
                        } else ScanPreview(doc, vm.selectedPointId ?: vm.selectedWallId, false, Modifier.fillMaxSize(),
                            onPoint = { vm.selectedPointId = it; vm.selectedWallId = null }, onWall = { vm.selectedWallId = it; vm.selectedPointId = null },
                            wallSamples = vm.hiddenDraft)
                    }
                    if (camera != null && !outline) {
                        val (aimLabel, aimTone) = when (vm.arStatus.reticle) {
                            Reticle.VALID -> "Aim here: surface ready" to ReticleTone.VALID
                            Reticle.APPROXIMATE -> "Aim here: approximate or elevated surface" to ReticleTone.APPROXIMATE
                            Reticle.SEARCHING -> "Aim here: looking for a surface" to ReticleTone.NEUTRAL
                        }
                        ArReticle(aimLabel, aimTone, Modifier.align(UiAlignment.Center))
                        CoachingBanner(vm.arNotice ?: vm.arStatus.text, vm.arNotice != null, Modifier.align(UiAlignment.TopCenter).padding(12.dp))
                        if (doc.points().isNotEmpty() || !vm.hiddenDraft.isEmpty) Box(Modifier.align(UiAlignment.BottomEnd).padding(12.dp).size(120.dp)
                            .softShadow(RoundedCornerShape(20.dp), 12.dp).clip(RoundedCornerShape(20.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(20.dp))) {
                            ScanPreview(doc, vm.selectedPointId ?: vm.selectedWallId, false, Modifier.fillMaxSize(), {}, {}, showFit = false, wallSamples = vm.hiddenDraft)
                            Box(Modifier.matchParentSize().clickable(onClickLabel = "Show the map full size") { outline = true })
                        }
                    }
                    if (camera != null) Button(onClick = { outline = !outline }, shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.55f), contentColor = Color.White),
                        modifier = Modifier.align(UiAlignment.BottomStart).padding(12.dp)) {
                        Text(if (outline) "Show camera" else "Show map")
                    }
                }
            }
            val controls: @Composable (Modifier) -> Unit = { modifier ->
                // Glass control panel: a translucent raised sheet (camera previews can't be blurred, so it is a solid frost).
                FrostedSurface(modifier.padding(top = 10.dp), shape = RoundedCornerShape(28.dp), tint = TurnColors.current.raised, shadow = 12.dp) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (stage) {
                            MapperStage.CAPTURE -> CaptureStep(vm, doc, camera, step, aligned, arSupported, availability, measured,
                                CameraView(outline) { outline = false },
                                onMeasured = { measured = it }, onStartCamera = { outline = false; onStartCamera() }, onStopCamera = onStopCamera,
                                onCheckSupport = onCheckSupport, onRoomDialog = { roomDialog = it }, onFinishFloor = { goTo(MapperStage.REVIEW) })
                            MapperStage.REVIEW -> ReviewStep(vm, doc, onBack = { goTo(MapperStage.CAPTURE) }, onNext = { goTo(MapperStage.MEASURE) }, onAnotherRoom = anotherRoom,
                                onEdit = { onStopCamera(); details = true })
                            MapperStage.MEASURE -> MeasureStep(vm, doc, onBack = { goTo(MapperStage.REVIEW) }, onNext = { goTo(MapperStage.SAVE) }, onAnotherRoom = anotherRoom)
                            MapperStage.SAVE -> SaveStep(vm, doc, onPublish, onExit, onJson, onPng, onBack = { goTo(MapperStage.MEASURE) }, onAnotherRoom = anotherRoom)
                        }
                        Text(vm.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Text(vm.saveStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (landscape) Row(Modifier.weight(1f).padding(8.dp)) {
                visual(Modifier.weight(1f).fillMaxHeight()); controls(Modifier.width(340.dp).fillMaxHeight())
            } else Column(Modifier.weight(1f)) {
                visual(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)); controls(Modifier.fillMaxWidth().weight(1.15f))
            }
        }
    }
}

/** Coaching message as a floating pill at the top of the camera; new messages slide and fade in. */
@Composable
private fun CoachingBanner(text: String, notice: Boolean, modifier: Modifier) {
    val bg by animateColorAsState(if (notice) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = .96f) else Color.Black.copy(alpha = .62f), label = "coach")
    Surface(modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(24.dp), color = bg,
        contentColor = if (notice) MaterialTheme.colorScheme.onTertiaryContainer else Color.White) {
        AnimatedContent(text, transitionSpec = {
            (fadeIn(tween(220)) + slideInVertically(tween(220)) { -it / 3 }) togetherWith fadeOut(tween(120))
        }, label = "coach text") { shown ->
            Text(shown, Modifier.padding(horizontal = 18.dp, vertical = 11.dp), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * Colour of the centre "+" reticle. The wizard maps ArScanView's Reticle.VALID to [VALID] (green) and Reticle.APPROXIMATE
 * to [APPROXIMATE] (amber); anything else, and [ArReticle]'s default, is [NEUTRAL] white.
 */
internal enum class ReticleTone { NEUTRAL, VALID, APPROXIMATE }

/** Large centre "+" with a ring; it eases to a slightly larger size and changes colour when the aim state changes. */
@Composable
internal fun ArReticle(contentDescription: String, tone: ReticleTone = ReticleTone.NEUTRAL, modifier: Modifier = Modifier) {
    val color by animateColorAsState(when (tone) {
        ReticleTone.VALID -> Color(0xFF30D158)
        ReticleTone.APPROXIMATE -> Color(0xFFFF9F0A)
        ReticleTone.NEUTRAL -> Color.White
    }, label = "reticle colour")
    val scale by animateFloatAsState(if (tone == ReticleTone.VALID) 1.12f else 1f, spring(dampingRatio = 0.5f, stiffness = 400f), label = "reticle")
    Canvas(modifier.size(64.dp).graphicsLayer { scaleX = scale; scaleY = scale }.semantics { this.contentDescription = contentDescription }) {
        val c = center; val arm = size.minDimension * 0.22f; val w = 3.dp.toPx()
        // Dark halo first so the + stays visible on bright floors.
        drawCircle(Color.Black.copy(alpha = 0.25f), size.minDimension * 0.40f, c, style = Stroke(w + 2.dp.toPx()))
        drawCircle(color.copy(alpha = 0.9f), size.minDimension * 0.40f, c, style = Stroke(1.5.dp.toPx()))
        drawLine(Color.Black.copy(alpha = 0.3f), c - Offset(arm, 0f), c + Offset(arm, 0f), w + 2.dp.toPx(), StrokeCap.Round)
        drawLine(Color.Black.copy(alpha = 0.3f), c - Offset(0f, arm), c + Offset(0f, arm), w + 2.dp.toPx(), StrokeCap.Round)
        drawLine(color, c - Offset(arm, 0f), c + Offset(arm, 0f), w, StrokeCap.Round)
        drawLine(color, c - Offset(0f, arm), c + Offset(0f, arm), w, StrokeCap.Round)
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "AR reticle and coaching pill · light", widthDp = 320, heightDp = 260)
@Composable
private fun ArOverlayLightPreview() = ArOverlaySampler(false)

@androidx.compose.ui.tooling.preview.Preview(name = "AR reticle and coaching pill · dark", widthDp = 320, heightDp = 260)
@Composable
private fun ArOverlayDarkPreview() = ArOverlaySampler(true)

@Composable
private fun ArOverlaySampler(dark: Boolean) {
    com.turn.fieldtest.ui.theme.TurnTheme(darkTheme = dark) {
        Box(Modifier.fillMaxSize().background(Color(0xFF6B6157))) {
            CoachingBanner("Move your phone slowly to find the floor", false, Modifier.align(UiAlignment.TopCenter).padding(12.dp))
            ArReticle("Aim here", ReticleTone.VALID, Modifier.align(UiAlignment.Center))
        }
    }
}

@Composable
private fun RoomNameDialog(vm: WalkMapperViewModel, mode: String, onDone: () -> Unit) {
    var name by remember { mutableStateOf(if (mode == "rename") vm.room?.name.orEmpty() else "") }
    val newRoom = mode != "rename"
    var type by remember { mutableStateOf(if (newRoom) null else RoomType.fromKind(vm.room?.type)) }
    var suggested by remember { mutableStateOf<String?>(null) }
    val others = vm.doc?.rooms?.filter { newRoom || it.id != vm.currentRoomId }?.map { it.name }.orEmpty()
    AlertDialog(onDismissRequest = onDone,
        title = { Text(if (!newRoom) "Rename this room" else if (vm.room == null) "Name this room" else "Next room") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (newRoom && vm.room != null) Text("Walk into the next room and mark its corners. Mark the doorway between the rooms with the Doorway tool so they're connected.",
                style = MaterialTheme.typography.bodyMedium)
            Text("What kind of room is it?", style = MaterialTheme.typography.labelLarge)
            RoomTypeChips(type, { picked ->
                // A name you typed yourself is never replaced; an empty or suggested one follows the type.
                if (name.isBlank() || name == suggested) { suggested = RoomType.suggestName(picked, others); name = suggested.orEmpty() }
                type = picked
            })
            OutlinedTextField(name, { name = it }, label = { Text("Room name") }, placeholder = { Text("e.g. Kitchen") }, singleLine = true)
        } },
        confirmButton = { TextButton(onClick = {
            runCatching {
                if (newRoom) vm.addRoom(name, type ?: RoomType.guess(name)) else { vm.renameRoom(name); type?.let { vm.setRoomType(it) } }
            }.onFailure { vm.message(it.message ?: "Type a room name") }; onDone()
        }, enabled = name.isNotBlank() && !vm.busy) { Text(if (newRoom) "Start room" else "Save") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } })
}

/** Shows the current room's type and lets it be changed at any time. */
@Composable
private fun RoomTypeMenu(vm: WalkMapperViewModel, room: ScanRoom) {
    var open by remember { mutableStateOf(false) }
    val current = RoomType.fromKind(room.type)
    Box {
        AssistChip(onClick = { open = true }, enabled = !vm.busy, label = { Text("Type: ${current?.label ?: "not set"} ▾") },
            leadingIcon = { Icon((current ?: RoomType.OTHER).icon(), contentDescription = null, modifier = Modifier.size(18.dp)) })
        DropdownMenu(open, { open = false }) {
            RoomType.choices.forEach { t ->
                DropdownMenuItem(text = { Text(t.label) }, leadingIcon = { Icon(t.icon(), contentDescription = null) },
                    onClick = { open = false; vm.setRoomType(t, room.id) })
            }
        }
    }
}
/**
 * Which wizard step to show. Capture is steps 1–3: with the camera on, a session that has been lined up with the map
 * (its segment exists) is step 3 even after tracking is lost; before that, step 2 once the starting point is confirmed.
 */
internal fun wizardStep(stage: MapperStage, cameraOn: Boolean, sessionStarted: Boolean, originSet: Boolean,
    floorPending: Boolean, hasPoints: Boolean, measured: Boolean): Int = when (stage) {
    MapperStage.CAPTURE -> when {
        !cameraOn -> if (hasPoints || measured) 3 else 1
        sessionStarted -> 3
        originSet && !floorPending -> 2
        else -> 1
    }
    MapperStage.REVIEW -> 4
    MapperStage.MEASURE -> 5
    MapperStage.SAVE -> 6
}

/**
 * Whether the full-size map currently covers the camera ([outline]). Marking is refused while it does, because
 * the user cannot see what the + is pointing at; [show] switches back to the camera picture before a mark.
 */
internal class CameraView(val outline: Boolean, val show: () -> Unit)

/** Every "mark at the +" button switches back to the camera picture first (the buttons are also disabled while the map covers it). */
private fun ArScanView.markVisible(view: CameraView) { view.show(); markAtCentre() }

/** Steps 1–3: starting point, map direction, then the corners of each room. */
@Composable
private fun CaptureStep(vm: WalkMapperViewModel, doc: ScanDocument, camera: ArScanView?, step: Int, aligned: Boolean,
    arSupported: Boolean, availability: String, measured: Boolean, view: CameraView, onMeasured: (Boolean) -> Unit,
    onStartCamera: () -> Unit, onStopCamera: () -> Unit, onCheckSupport: () -> Unit,
    onRoomDialog: (String) -> Unit, onFinishFloor: () -> Unit) {
    val resuming = doc.points().isNotEmpty()
    val bigButton = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    when {
        // Step 1, camera off, new map.
        camera == null && step == 1 -> {
            if (arSupported) {
                StepHeader(1, MAPPER_STEPS, "Set the starting point",
                    "Tap Start camera, point your phone at a clear patch of floor near where you're standing, and tap it.",
                    "This spot becomes the corner of your map (0,0).", FLOOR_HELP)
                Button(onClick = onStartCamera, enabled = vm.cameraMayStart && !vm.busy, shape = CircleShape, modifier = bigButton) {
                    Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text("Start camera")
                }
                TextButton(onClick = { onMeasured(true) }) { Text("No camera? Enter measurements instead") }
            } else {
                StepHeader(1, MAPPER_STEPS, "Enter your measurements",
                    "This phone can't map with the camera, so you'll type in the corners you measure with a tape.",
                    availability)
                Button(onClick = { onMeasured(true) }, shape = CircleShape, modifier = bigButton) { Text("Enter measurements") }
                TextButton(onClick = onCheckSupport) { Text("Check camera support again") }
            }
        }
        // Step 1 with the camera on: tap the floor, then confirm it.
        camera != null && step == 1 -> {
            if (vm.floorDescription.isNotEmpty()) {
                StepHeader(1, MAPPER_STEPS, if (resuming) "Find saved corner A" else "Set the starting point",
                    "Is this the floor?", vm.floorDescription, FLOOR_HELP)
                Button(onClick = { camera.confirmFloor() }, enabled = vm.arStatus.tracking, shape = CircleShape, modifier = bigButton) { Text("Yes, this is the floor") }
                OutlinedButton(onClick = { camera.rejectFloor() }, modifier = Modifier.fillMaxWidth()) { Text("No, try again") }
            } else {
                if (resuming) StepHeader(1, MAPPER_STEPS, "Find saved corner A",
                    "Stand near ${cornerName(doc, vm.alignmentA)} and tap the floor exactly at that corner.", ALIGN_WHY, FLOOR_HELP)
                else StepHeader(1, MAPPER_STEPS, "Set the starting point",
                    "Point your phone at a clear patch of floor near where you're standing and tap it on the screen.",
                    "This spot becomes the corner of your map (0,0).", FLOOR_HELP)
                Button(onClick = { camera.markVisible(view) }, enabled = vm.arStatus.tracking && !view.outline, shape = CircleShape, modifier = bigButton) {
                    Text("Use the spot under the +")
                }
                // Step 1 has nothing earlier to go back to with the camera on, so Back is the camera pause.
                OutlinedButton(onClick = onStopCamera, modifier = Modifier.fillMaxWidth()) { Text("Pause camera") }
            }
        }
        // Step 2: direction ("up" on the map).
        camera != null && step == 2 -> {
            if (resuming) StepHeader(2, MAPPER_STEPS, "Find saved corner B",
                "Now tap the floor exactly at ${cornerName(doc, vm.alignmentB)}.", ALIGN_WHY,
                "Tap as close to the real corner as you can. If the two spots you tap are a different distance apart than the saved corners, TURN will ask you to try again.")
            else StepHeader(2, MAPPER_STEPS, "Set which way is 'up' on the map",
                "Tap another floor point a few steps in front of you, e.g. along a hallway.",
                "The map will be drawn with this direction pointing up. It doesn't need to be north.",
                "Any direction works — pick one that's easy, like straight down a hallway or along a long wall. The point must be on the same floor and at least half a metre (one step) away. This only turns the map on screen; it doesn't change any distances.")
            Button(onClick = { camera.markVisible(view) }, enabled = vm.arStatus.tracking && !view.outline, shape = CircleShape, modifier = bigButton) {
                Text("Use the spot under the +")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { camera.rejectFloor() }, modifier = Modifier.weight(1f)) { Text("Back") }
                OutlinedButton(onClick = onStopCamera, modifier = Modifier.weight(1f)) { Text("Pause camera") }
            }
        }
        // Step 3: corners of each room.
        else -> CornersStep(vm, doc, camera, aligned, arSupported, measured, view, onMeasured, onStartCamera, onStopCamera, onCheckSupport, onRoomDialog, onFinishFloor)
    }
}

/** Where the current room is in its loop: name it → mark its corners → mark its doorways → room done → next room or finish. */
internal enum class RoomPhase { NAME_ROOM, CORNERS, DOORWAYS, DONE }
internal fun roomPhase(room: ScanRoom?): RoomPhase = when {
    room == null -> RoomPhase.NAME_ROOM
    room.confirmed -> RoomPhase.DONE
    room.corners.size < 3 -> RoomPhase.CORNERS
    else -> RoomPhase.DOORWAYS
}

/** The one thing to do next, in plain words, with its buttons. Shown at the top of step 3 whether the camera is on or off. */
@Composable
private fun NowCard(vm: WalkMapperViewModel, doc: ScanDocument, onRoomDialog: (String) -> Unit, onFinishFloor: () -> Unit) {
    val room = vm.room
    val doorways = room?.let { r -> doc.doors.count { r.id in it.roomIds } } ?: 0
    val doorwayWord = if (doorways == 1) "doorway" else "doorways"
    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("What to do now", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            when (roomPhase(room)) {
                RoomPhase.NAME_ROOM -> {
                    Text("Give the room you're standing in a name, for example Bedroom.", style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { onRoomDialog("new") }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Name this room") }
                }
                RoomPhase.CORNERS -> Text("Mark every corner of ${room!!.name}, going round the room in one direction. " +
                    "${room.corners.size} marked so far (at least 3 needed).", style = MaterialTheme.typography.bodyLarge)
                RoomPhase.DOORWAYS -> if (vm.tool == "DOOR") {
                    Text(if (vm.pendingEndpoint == null) "Doorway: tap the floor at one side of the opening."
                        else "Now tap the floor at the other side of the opening.", style = MaterialTheme.typography.bodyLarge)
                    Text("$doorways $doorwayWord marked in ${room!!.name}. Mark every doorway that leads out of this room, then tap Room done.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.chooseTool("CORNER") }, modifier = Modifier.weight(1f)) { Text("Back to corners") }
                        Button(onClick = { vm.finishRoom() }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Room done") }
                    }
                } else {
                    Text("${room!!.name} has ${room.corners.size} corners. Missed one? Keep marking corners.", style = MaterialTheme.typography.bodyLarge)
                    Text("All corners marked? Next, mark each doorway out of this room, then tap Room done.", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.chooseTool("DOOR") }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Mark a doorway") }
                        Button(onClick = { vm.finishRoom() }, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Room done") }
                    }
                }
                RoomPhase.DONE -> {
                    Text("${room!!.name} is done ✓  (${room.corners.size} corners, $doorways $doorwayWord)",
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text("Walk into the next room and map it, or finish if every room on this floor is mapped.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { vm.chooseTool("CORNER"); onRoomDialog("new") }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Map the next room") }
                    OutlinedButton(onClick = onFinishFloor, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("All rooms are mapped") }
                    OutlinedButton(onClick = { vm.unconfirmRoom(); vm.chooseTool("DOOR") }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Add a doorway to ${room.name}") }
                    TextButton(onClick = vm::unconfirmRoom) { Text("Reopen ${room.name} to change it") }
                }
            }
        }
    }
}

@Composable
private fun CornersStep(vm: WalkMapperViewModel, doc: ScanDocument, camera: ArScanView?, aligned: Boolean, arSupported: Boolean,
    measured: Boolean, view: CameraView, onMeasured: (Boolean) -> Unit, onStartCamera: () -> Unit, onStopCamera: () -> Unit,
    onCheckSupport: () -> Unit, onRoomDialog: (String) -> Unit, onFinishFloor: () -> Unit) {
    val room = vm.room
    val phase = roomPhase(room)
    val bigButton = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val title = when (phase) {
        RoomPhase.NAME_ROOM -> "Name the room"
        RoomPhase.CORNERS -> "Mark the corners of ${room!!.name}"
        RoomPhase.DOORWAYS -> if (vm.tool == "DOOR") "Mark the doorways of ${room!!.name}" else "Corners and doorways of ${room!!.name}"
        RoomPhase.DONE -> "${room!!.name} is done"
    }
    StepHeader(3, MAPPER_STEPS, title,
        if (measured && camera == null) "Type in where each corner is, measured with a tape, going round the room in order."
        else "Each room: mark its corners, then its doorways, then tap Room done.",
        "The corners make the room's outline on the map; doorways connect the rooms so TURN can route between them.",
        "Go round the room in one direction. If furniture covers the bottom of a corner, choose 'Above corner' and aim at the wall or ceiling straight above it — TURN drops the point down to the floor. " +
            "If a wardrobe or sofa hides the whole corner, choose 'Corner behind furniture' and tap 2 or more points along each of the two walls — " +
                "on the wall, or on the floor right where it meets the wall (the skirting line), on either side of the furniture. " +
            "Doorways: tap the floor at each side of the opening, on the line of the wall. TURN finds the wall itself.")
    NowCard(vm, doc, onRoomDialog, onFinishFloor)
    if (doc.rooms.size > 1) Choice("Room", vm.currentRoomId, doc.rooms.map { it.id to "${it.name}${if (it.confirmed) " ✓" else ""}" }, vm::chooseRoom)
    if (room != null) { RoomTypeMenu(vm, room); TextButton(onClick = { onRoomDialog("rename") }) { Text("Rename ${room.name}") } }
    if (phase == RoomPhase.CORNERS || (phase == RoomPhase.DOORWAYS && vm.tool != "DOOR")) ToolPicker(vm)
    if (camera != null) {
        val label = when (vm.tool) {
            "CORNER", "ENTRANCE", "BOUNDARY", "ABOVE_CORNER" -> "Mark corner ${(room?.corners?.size ?: 0) + 1}"
            "WALL_CORNER" -> "Mark wall point"
            "DOOR" -> if (vm.pendingEndpoint == null) "Mark first side of doorway" else "Mark other side of doorway"
            else -> if (vm.pendingEndpoint == null) "Mark first end of wall" else "Mark other end of wall"
        }
        val canMark = room != null && (if (vm.tool in HiddenCorners.CORNER_TOOLS) !room.confirmed else true)
        if (phase != RoomPhase.NAME_ROOM && phase != RoomPhase.DONE) Button(onClick = { camera.markVisible(view) },
            enabled = aligned && vm.arStatus.tracking && !view.outline && canMark,
            shape = CircleShape, modifier = bigButton) { Text(label) }
        if (!aligned) Text(TRACKING_LOST_HINT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        else if (view.outline) Text("Tap Show camera to mark points.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (phase != RoomPhase.DONE) Text("Put the + on the spot and press the button, or tap the spot on the camera picture.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::undo, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("Undo") }
            OutlinedButton(onClick = onStopCamera, modifier = Modifier.weight(1f)) { Text("Pause camera") }
        }
        return
    }
    if (measured || !arSupported) {
        MeasuredEntry(vm, onRoomDialog)
        if (arSupported) TextButton(onClick = { onMeasured(false) }) { Text("Use the camera instead") }
        else TextButton(onClick = onCheckSupport) { Text("Check camera support again") }
    } else {
        Text("Continue with the camera", style = MaterialTheme.typography.titleMedium)
        Text("The camera is paused. To keep marking, it needs to line up with your map again: pick two corners you've already marked that you can easily find, at least half a metre apart (further is better).",
            style = MaterialTheme.typography.bodyMedium)
        PointChoice("Saved corner A", vm.alignmentA, doc) { vm.alignmentA = it }
        PointChoice("Saved corner B", vm.alignmentB, doc) { vm.alignmentB = it }
        Button(onClick = onStartCamera, enabled = vm.cameraMayStart && !vm.busy, shape = CircleShape, modifier = bigButton) {
            Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text("Continue with camera")
        }
        TextButton(onClick = { onMeasured(true) }) { Text("Enter measurements instead") }
    }
    OutlinedButton(onClick = vm::undo, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Undo") }
}

@Composable
private fun ToolPicker(vm: WalkMapperViewModel) {
    var more by remember { mutableStateOf(false) }
    Text("What are you marking?", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = UiAlignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        MapperTools.take(3).forEach { (id, label) -> FilterChip(vm.tool == id, { vm.chooseTool(id) }, label = { Text(label) }) }
        Box {
            FilterChip(vm.tool in MapperTools.drop(3).map { it.first }, { more = true },
                label = { Text(MapperTools.drop(3).firstOrNull { it.first == vm.tool }?.second ?: "More…") })
            DropdownMenu(more, { more = false }) {
                MapperTools.drop(3).forEach { (id, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { vm.chooseTool(id); more = false }) }
            }
        }
    }
    val hint = when (vm.tool) {
        "ABOVE_CORNER" -> "Aim directly above the floor corner at the vertical seam or the ceiling corner."
        "WALL_CORNER" -> null
        "DOOR" -> "Doorway: mark this room's corners first. Then tap the floor at each side of the opening, on the line of the wall. TURN finds the wall itself."
        "WALL" -> "Wall: mark both ends of an inside wall that isn't part of a room outline."
        "ENTRANCE" -> "Entrance corner: a corner of the outline at the edge of an entrance. It's part of the room outline; doorways are still marked with Doorway."
        "BOUNDARY" -> "Open-side corner: a corner where the room has no wall (for example where it opens into another space). It's part of the room outline."
        else -> null
    }
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
    if (vm.tool == "WALL_CORNER") HiddenCornerControls(vm)
}


@Composable
private fun MeasuredEntry(vm: WalkMapperViewModel, onRoomDialog: (String) -> Unit) {
    var x by remember { mutableStateOf("") }; var y by remember { mutableStateOf("") }
    HelpTip("Pick one corner as the start (X 0, Y 0). For every other corner, measure how far it is to the right (X) and forward (Y) from there, in metres.",
        "Choose two walls at right angles that meet at your starting corner: X is measured along one, Y along the other. Enter corners in order around the room, " +
            "for example a 4 × 3 m room is (0,0), (4,0), (4,3), (0,3). Use the same starting corner for every room on this floor. " +
            "The values must come from real measurements of your home.")
    if (vm.room == null) Button(onClick = { onRoomDialog("new") }, modifier = Modifier.fillMaxWidth()) { Text("Name room") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(x, { x = it }, label = { Text("X (m)") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(y, { y = it }, label = { Text("Y (m)") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    Button(onClick = { runCatching { vm.measuredPoint(x.toDouble(), y.toDouble()) }.onFailure { vm.message(it.message ?: "Enter both numbers in metres") } },
        enabled = vm.room != null && !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Add measured corner") }
}

/** Step 4: check each room's outline and mark it finished. */
@Composable
private fun ReviewStep(vm: WalkMapperViewModel, doc: ScanDocument, onBack: () -> Unit, onNext: () -> Unit, onAnotherRoom: () -> Unit, onEdit: () -> Unit) {
    StepHeader(4, MAPPER_STEPS, "Check the outline",
        "Look at the map: does each room's shape match the real room? If it does, tap Looks right.",
        "TURN uses these outlines to know where you can walk.",
        "Corners are numbered in the order you marked them. A room needs at least three corners and its edges must not cross. " +
            "If a corner is in the wrong place, tap 'Fix corners, walls and doorways' to move or delete it. " +
            "Two rooms joined by a doorway need that doorway ticked for both rooms (also under Fix…).")
    if (doc.rooms.size > 1) Choice("Room", vm.currentRoomId, doc.rooms.map { it.id to "${it.name}${if (it.confirmed) " ✓" else ""}" }, vm::chooseRoom)
    val room = vm.room
    if (room == null) Text("No rooms yet — go back and mark some corners.", style = MaterialTheme.typography.bodyMedium)
    else Text("${room.name}: ${room.corners.size} corners · ${if (room.confirmed) "finished ✓" else "not finished yet"}", style = MaterialTheme.typography.titleMedium)
    if (doc.segments.any { it.interrupted && !it.reviewedAfterLoss }) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("The camera was paused or lost track while you mapped (this always happens when the camera stops). Check that the rooms still line up with each other, then confirm.",
                    style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = vm::reviewInterruptedSections, modifier = Modifier.fillMaxWidth()) { Text("Rooms line up") }
            }
        }
    }
    if (doc.rooms.any { it.corners.size >= 3 }) {
        Text("Walls look slanted, or rooms don't line up? Square up turns the plan straight, makes nearly-square corners exactly 90°, and joins walls that neighbouring rooms share, so doorways connect them.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = vm::tidyPlan, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Square up and join rooms") }
        TextButton(onClick = vm::undo, enabled = !vm.busy) { Text("Undo") }
    }
    val bigButton = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val unfinished = doc.rooms.firstOrNull { !it.confirmed }
    when {
        room != null && !room.confirmed -> Button(onClick = { vm.finishRoom() }, enabled = room.corners.size >= 3 && !vm.busy,
            shape = CircleShape, modifier = bigButton) { Text("Looks right — finish ${room.name}") }
        unfinished != null -> Button(onClick = { vm.chooseRoom(unfinished.id) }, shape = CircleShape, modifier = bigButton) {
            Text("Next: check ${unfinished.name}") }
        else -> Button(onClick = onNext, enabled = doc.rooms.isNotEmpty(), shape = CircleShape, modifier = bigButton) { Text("Next: check the size") }
    }
    if (room?.confirmed == true) TextButton(onClick = vm::unconfirmRoom) { Text("Reopen ${room.name} to change it") }
    OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Fix corners, walls and doorways") }
    TextButton(onClick = onBack) { Text("Back to marking corners") }
    TextButton(onClick = onAnotherRoom) { Text("Map another room") }
}

/** Step 5: one tape measurement checks the scale. */
@Composable
private fun MeasureStep(vm: WalkMapperViewModel, doc: ScanDocument, onBack: () -> Unit, onNext: () -> Unit, onAnotherRoom: () -> Unit) {
    var a by remember { mutableStateOf<String?>(null) }; var b by remember { mutableStateOf<String?>(null) }
    var length by remember { mutableStateOf("") }; var calibration by remember { mutableStateOf(false) }
    StepHeader(5, MAPPER_STEPS, "Check the size with a tape measure",
        "Measure one wall with a tape and type its length — this checks the scale.",
        "The camera can be slightly off. One real measurement shows whether the map's distances are right.",
        "Pick the two corners at the ends of a wall you can measure easily — the numbers match the corner numbers on the map. " +
            "Measure along the floor, corner to corner, in metres (for example 3.42). TURN compares it with the map: if it's off by more than about 5 % " +
            "(at least 15 cm), measure again or fix the corners. Checking a second wall in the other direction makes the check stronger.")
    PointChoice("From corner", a, doc) { a = it }; PointChoice("To corner", b, doc) { b = it }
    OutlinedTextField(length, { length = it }, label = { Text("Length you measured (m)") }, placeholder = { Text("e.g. 3.42") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(onClick = { runCatching { vm.measurement(requireNotNull(a), requireNotNull(b), length.toDouble(), if (calibration) "CALIBRATION" else "VALIDATION") }
        .onFailure { vm.message(it.message ?: "Check the length you typed") }; length = "" },
        enabled = a != null && b != null && a != b && length.toDoubleOrNull()?.let { it.isFinite() && it > 0 } == true && !vm.busy,
        shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(if (calibration) "Use this length to fix the size" else "Check this length")
    }
    val points = doc.points().associateBy { it.id }
    doc.measurements.forEach { m ->
        val now = points[m.pointA]?.p?.let { p -> points[m.pointB]?.p?.let(p::distance) }
        val pair = "${cornerName(doc, m.pointA)} → ${cornerName(doc, m.pointB)}"
        if (m.purpose == "CALIBRATION") {
            Text("$pair: used to fix the size (%.2f m)%s".format(m.measured, if (m.calibrationApplied) " · applied" else ""), style = MaterialTheme.typography.bodyMedium)
            if (!m.calibrationApplied) OutlinedButton(onClick = { vm.applyCalibration(m.id) }) { Text("Apply size fix") }
        } else if (now != null) {
            val error = abs(now - m.measured)
            val ok = error <= max(doc.thresholds.validationAbsoluteTolerance, m.measured * doc.thresholds.validationRelativeTolerance)
            Text("$pair: you measured %.2f m, the map says %.2f m (%.0f %% off) %s".format(m.measured, now, 100 * error / m.measured, if (ok) "✓ good" else "✗ too far off"),
                style = MaterialTheme.typography.bodyMedium, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
            if (!ok) TextButton(onClick = { vm.removeMeasurement(m.id) }, enabled = !vm.busy) { Text("Remove this measurement") }
        }
    }
    if (doc.measurements.any { it.purpose == "VALIDATION" }) {
        Text("Trust your tape more than the camera? Set each measured wall to its tape length. Works on squared rooms, for walls between two neighbouring corners.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = vm::applyTapeLengths, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("Set walls to my tape lengths") }
    }
    AdvancedSection(title = "Fix the map size", subtitle = "Only if the whole map is consistently too big or too small") {
        Row(verticalAlignment = UiAlignment.CenterVertically) {
            Checkbox(calibration, { calibration = it }); Text("Use the next length to correct the map size instead of checking it")
        }
        Text("After fixing the size, measure a different wall to check the result — the same wall can't do both.", style = MaterialTheme.typography.bodySmall)
    }
    Button(onClick = onNext, enabled = doc.measurements.any { it.purpose == "VALIDATION" }, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
        Text("Next: name and save")
    }
    TextButton(onClick = onBack) { Text("Back to the outline") }
    TextButton(onClick = onAnotherRoom) { Text("Map another room") }
}

/** Button text for a one-tap fix offered next to a save problem. */
internal fun fixLabel(fix: IssueFix): String = when (fix) {
    is IssueFix.RemoveMeasurement -> "Remove this measurement"
    is IssueFix.FinishRoom -> "Mark this room finished"
    is IssueFix.RemoveDoor -> "Remove this doorway"
    IssueFix.ReviewSections -> "The rooms line up"
    IssueFix.JoinRooms -> "Square up and join rooms"
    IssueFix.ForgetSizeFixes -> "Forget old size fixes"
}

/** Step 6: name the floor and save it as a TURN map. */
@Composable
private fun SaveStep(vm: WalkMapperViewModel, doc: ScanDocument, onPublish: () -> Unit, onExit: () -> Unit, onJson: () -> Unit, onPng: () -> Unit, onBack: () -> Unit, onAnotherRoom: () -> Unit) {
    StepHeader(6, MAPPER_STEPS, "Name and save the floor plan",
        "Give this floor a name (for example 'Ground floor') and tap Save floor plan.",
        "TURN saves it as a map you can navigate on. Saving again updates the same floor, so nothing is duplicated.",
        "Saving creates a building containing this floor (or updates the one you already saved): an image of the plan, the rooms, walls, doorways and suggested walking paths. " +
            "Some paths may need finishing by hand afterwards (Map Setup → Paths). You can come back to the mapper later to add or fix rooms, doorways or stairs and save again; it updates the same floor.")
    val issues = remember(doc) { ScanGeometry.issues(doc) }
    val blocking = issues.filter { it.blocking }
    if (blocking.isNotEmpty()) {
        Text("Before you can save:", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
        blocking.forEach { issue ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(issue.message, style = MaterialTheme.typography.bodySmall)
                    val fix = issue.fix
                    if (fix != null) TextButton(onClick = { vm.applyFix(fix) }, enabled = !vm.busy) { Text(fixLabel(fix)) }
                    else if (issue.message.startsWith("Measure one wall")) TextButton(onClick = onBack) { Text("Go to the tape check") }
                }
            }
        }
    }
    issues.filterNot { it.blocking }.forEach { Text("Note: ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    OutlinedTextField(doc.name, vm::name, label = { Text("Floor name") }, placeholder = { Text("e.g. Ground floor") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(doc.buildingName.orEmpty(), vm::buildingName, label = { Text("Building name") },
        placeholder = { Text(vm.savedBuildingName ?: "e.g. My home") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        supportingText = { Text(if (vm.savedBuildingName != null) "Now called ${vm.savedBuildingName}. Leave empty to keep it." else "Leave empty to call it My building. You can rename it later.") })
    Button(onClick = onPublish, enabled = !vm.busy && doc.name.isNotBlank() && blocking.isEmpty(), shape = CircleShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (vm.busy) "Saving…" else if (doc.publishedFloorId != null) "Save changes to the floor plan" else "Save floor plan") }
    doc.publicationIssues.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    if (doc.publishedFloorId != null) Button(onClick = onExit, modifier = Modifier.fillMaxWidth()) { Text("Open saved floor") }
    AdvancedSection(title = "Export", subtitle = "Save a copy of the map data or image to your files") {
        OutlinedButton(onClick = onJson, modifier = Modifier.fillMaxWidth()) { Text("Export map data (JSON)") }
        if (doc.publishedFloorId != null) OutlinedButton(onClick = onPng, modifier = Modifier.fillMaxWidth()) { Text("Export image (PNG)") }
    }
    TextButton(onClick = onBack) { Text("Back to the tape check") }
    TextButton(onClick = onAnotherRoom) { Text("Map another room") }
}

/** "Corner behind furniture": progress of the two wall-point sets and the steps to place the corner where they meet. */
@Composable
internal fun HiddenCornerControls(vm: WalkMapperViewModel) {
    val second = vm.hiddenWallB
    Text(if (second == null) "Tap two spots on the first wall face, at least 30 cm apart sideways."
        else "Tap two spots on the other wall face, then place the corner where the walls meet.",
        style = MaterialTheme.typography.bodySmall)
    Text(if (second == null) "First wall: ${vm.hiddenWallA.size} points (need 2, spread out by at least 30 cm)"
        else "First wall: ${vm.hiddenWallA.size} points ✓ · Second wall: ${second.size} points (need 2)", style = MaterialTheme.typography.labelLarge)
    Text("The walls must meet at an angle of at least ${HiddenCorners.MIN_ANGLE_DEGREES.toInt()}°. Check the corner with a tape later.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    vm.hiddenCornerFeedback?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    val canMark = vm.room?.confirmed == false && !vm.busy
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (second == null) OutlinedButton(onClick = vm::nextHiddenWall, enabled = vm.hiddenWallA.size >= 2 && canMark) { Text("Next wall") }
        else Button(onClick = vm::placeHiddenCorner, enabled = second.size >= 2 && canMark) { Text("Place corner") }
        TextButton(onClick = vm::clearHiddenCorner, enabled = vm.hiddenWallA.isNotEmpty()) { Text("Start over") }
    }
}
