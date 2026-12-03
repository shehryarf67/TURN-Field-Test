package com.turn.fieldtest.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.turn.fieldtest.ui.components.LargeTitleTopBar
import com.turn.fieldtest.ui.components.rememberCollapsingTitleState
import com.turn.fieldtest.ui.components.rememberHaptics
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.TurnDestination
import com.turn.fieldtest.ui.screens.FullscreenNavigationScreen
import com.turn.fieldtest.ui.screens.LocalShellTitle
import com.turn.fieldtest.ui.screens.ToolsScreen
import com.turn.fieldtest.ui.theme.TurnColors
import kotlinx.coroutines.delay

/** Pages that read best with an iOS large title; map and editor pages keep the compact bar for space. */
private val largeTitlePages = setOf(TurnDestination.VENUES, TurnDestination.SETTINGS, TurnDestination.DATA_EXPORT,
    TurnDestination.EVALUATE, TurnDestination.RADIO_DIAGNOSTICS)

/** Only presentation navigation changes here; hardware and repository actions retain their owners. */
@Composable
internal fun CanvasAppShell(state: TurnAppState, actions: TurnAppActions) {
    LaunchedEffect(state.mode, state.liveRunning) {
        if (state.mode == DataMode.DEMO) while (state.liveRunning) { delay(900); state.stepReplay() }
    }
    // Older research screens use this flag to open the section menu.
    LaunchedEffect(state.compactMenuOpen) { if (state.compactMenuOpen) state.openTools() }
    if (state.isNavigationFullscreen) { FullscreenNavigationScreen(state, actions); return }
    val exploring = !state.toolsHome && state.destination == TurnDestination.LIVE_LOCATE
    val buildings = !state.toolsHome && state.destination == TurnDestination.VENUES
    BackHandler(enabled = state.toolsHome || (!exploring && !buildings)) {
        if (state.toolsHome) state.selectDestination(if (state.realMapReady) TurnDestination.LIVE_LOCATE else TurnDestination.VENUES)
        else state.openTools()
    }
    // Back on Explore would leave TURN and stop navigation and any raw recording, so it asks first.
    var confirmEnd by remember { mutableStateOf(false) }
    BackHandler(enabled = exploring && state.mode == DataMode.REAL_DEVICE && (state.liveRunning || state.rawRecording)) { confirmEnd = true }
    if (confirmEnd) com.turn.fieldtest.ui.components.ConfirmDialog(
        title = if (state.liveRunning) "End navigation?" else "Stop recording?",
        message = listOfNotNull(if (state.liveRunning) "Navigation stops" else null,
            if (state.rawRecording) "the raw recording is finished and kept for saving" else null)
            .joinToString(" and ").replaceFirstChar { it.uppercase() } + ".",
        confirmLabel = if (state.liveRunning) "End navigation" else "Stop recording",
        onConfirm = {
            if (state.liveRunning) actions.onRealLiveToggled()
            if (state.rawRecording) actions.onRawRecordingToggled()
        },
        onDismiss = { confirmEnd = false },
        dismissLabel = "Keep going",
    )
    val titleState = rememberCollapsingTitleState()
    val pageKey = if (state.toolsHome) null else state.destination
    // Each page fades and rises in (Compose scales this with the system animation setting; "Remove animations" skips it).
    val enter = remember { Animatable(1f) }
    LaunchedEffect(pageKey) {
        titleState.reset()
        enter.snapTo(0f)
        enter.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    val risePx = with(LocalDensity.current) { 12.dp.toPx() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (state.startupLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator(strokeWidth = 3.dp); Text("Opening your saved floors…",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            val barTitle = if (state.toolsHome) "Tools" else if (buildings) "Buildings" else state.destination.title
            val largeTitle = !exploring && (state.toolsHome || pageKey in largeTitlePages)
            // Compact-bar pages (and Explore) must scroll exactly as before, so the title consumes no scroll there.
            SideEffect { titleState.enabled = largeTitle }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    if (!exploring) LargeTitleTopBar(
                        title = barTitle,
                        state = titleState,
                        large = largeTitle,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                        navigationIcon = if (!state.toolsHome && !buildings) ({
                            IconButton(onClick = state::openTools) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to tools", tint = MaterialTheme.colorScheme.primary)
                            }
                        }) else null,
                        actions = {
                            IconButton(onClick = { state.darkTheme = !state.darkTheme }) {
                                Icon(if (state.darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                    if (state.darkTheme) "Use light mode" else "Use dark mode", tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                    )
                },
                bottomBar = {
                    if (!(exploring && state.liveRunning && state.mode == DataMode.REAL_DEVICE)) TurnTabBar(
                        exploring = exploring, buildings = buildings,
                        onExplore = { state.selectDestination(TurnDestination.LIVE_LOCATE) },
                        onBuildings = { state.selectDestination(TurnDestination.VENUES) },
                        onTools = state::openTools,
                    )
                }
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).then(if (largeTitle) Modifier.nestedScroll(titleState.connection) else Modifier)) {
                    // Status strips: label-coloured text on a light tint, with the colour carried by a dot or icon (AA in both themes).
                    if (state.mode == DataMode.DEMO) Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(CircleShape)
                            .background(TurnColors.current.warning.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(TurnColors.current.warning))
                        Text("Demo mode · simulated data (change in Settings)", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (state.liveRunning && !exploring) TextButton(
                        onClick = { state.selectDestination(TurnDestination.LIVE_LOCATE) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.textButtonColors(containerColor = TurnColors.current.accent.copy(alpha = 0.10f),
                            contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Icon(Icons.Outlined.MyLocation, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp))
                        Text("Navigation is running · back to the map")
                    }
                    state.backgroundStop?.let { stop -> BackgroundStopBanner(stop, onStartAgain = {
                        state.backgroundStop = null
                        if (stop.navigation) { state.selectDestination(TurnDestination.LIVE_LOCATE); actions.onRealLiveToggled() }
                        if (stop.recording && !state.rawRecording) actions.onRawRecordingToggled()
                    }, onDismiss = { state.backgroundStop = null }) }
                    if (state.rawRecording) RecordingPill(state.rawRecordingRows)
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        alpha = enter.value
                        translationY = (1f - enter.value) * risePx
                    }) {
                        CompositionLocalProvider(LocalShellTitle provides if (exploring) null else barTitle) {
                            if (state.toolsHome) ToolsScreen(state, actions)
                            else TurnScreen(state, actions, compact = true)
                        }
                    }
                }
            }
        }
    }
}

/** Translucent tab bar; the selected tab gets a filled icon, a soft indicator and a light haptic tick. */
@Composable
private fun TurnTabBar(exploring: Boolean, buildings: Boolean, onExplore: () -> Unit, onBuildings: () -> Unit, onTools: () -> Unit) {
    val haptics = rememberHaptics()
    val c = TurnColors.current
    Column {
        HorizontalDivider(thickness = 0.5.dp, color = c.separator)
        NavigationBar(containerColor = c.frost.copy(alpha = 0.96f), tonalElevation = 0.dp) {
            val colors = NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary,
                indicatorColor = c.accent.copy(alpha = if (c.dark) 0.22f else 0.12f),
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TabItem(exploring, Icons.Filled.Map, Icons.Outlined.Map, "Explore", colors) { haptics.tick(); onExplore() }
            TabItem(buildings, Icons.Filled.Apartment, Icons.Outlined.Apartment, "Buildings", colors) { haptics.tick(); onBuildings() }
            TabItem(!exploring && !buildings, Icons.Filled.Tune, Icons.Outlined.Tune, "Tools", colors) { haptics.tick(); onTools() }
        }
    }
}

@Composable
private fun RowScope.TabItem(selected: Boolean, on: ImageVector, off: ImageVector, label: String,
    colors: NavigationBarItemColors, onClick: () -> Unit) {
    NavigationBarItem(selected = selected, onClick = onClick, colors = colors,
        icon = { Icon(if (selected) on else off, null) },
        label = { Text(label, style = MaterialTheme.typography.labelMedium) })
}

/** "● REC" shown on every page while a raw sensor recording runs, so it is never left running by accident. */
@Composable
private fun RecordingPill(rows: Long) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.End) {
        com.turn.fieldtest.ui.screens.StatusPill("REC · $rows rows", com.turn.fieldtest.ui.model.EventSeverity.ERROR,
            Modifier.semantics(mergeDescendants = true) { contentDescription = "Raw recording running, $rows rows" })
    }
}

/** Why navigation or a raw recording stopped while TURN was not on screen, with a way to start again. */
@Composable
private fun BackgroundStopBanner(stop: BackgroundStop, onStartAgain: () -> Unit, onDismiss: () -> Unit) {
    com.turn.fieldtest.ui.components.PremiumCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
        Text(stop.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text("Dismiss") }
            TextButton(onClick = onStartAgain) { Text("Start again") }
        }
    }
}
