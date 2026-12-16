package com.turn.fieldtest.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.ui.model.TurnDestination
import com.turn.fieldtest.ui.screens.*
import com.turn.fieldtest.ui.theme.TurnTheme

data class TurnAppActions(
    val onMapperImportRequested: () -> Unit = {},
    val onBundledMapperImport: (String, Boolean) -> Unit = { _, _ -> },
    /** Adds a bundled mapper floor to an existing building (floor id, venue id). */
    val onBundledFloorAddedToBuilding: (String, String) -> Unit = { _, _ -> },
    /** Adds an empty floor to a building (venue id, floor name, level). */
    val onFloorAdded: (String, String, Int) -> Unit = { _, _, _ -> },
    /** Renames a building (venue id, new name). */
    val onBuildingRenamed: (String, String) -> Unit = { _, _ -> },
    val onFloorDeleted: (com.turn.fieldtest.data.repository.ProjectContext) -> Unit = {},
    val onBuildingDeleted: (String) -> Unit = {},
    val onFloorEdited: (com.turn.fieldtest.data.repository.ProjectContext, String, Int) -> Unit = { _, _, _ -> },
    val onArDraftsOpened: (com.turn.fieldtest.data.repository.ProjectContext) -> Unit = {},
    val onSavedArFloorEdit: (com.turn.fieldtest.data.repository.ProjectContext) -> Unit = {},
    val onArFloorMoved: (com.turn.fieldtest.data.repository.ProjectContext, String, String, Int) -> Unit = { _, _, _, _ -> },
    val onDestinationSelected: (String?) -> Unit = {},
    val onProjectCreated: (com.turn.fieldtest.data.repository.ProjectInput) -> Unit = {},
    val onProjectOpened: (com.turn.fieldtest.data.repository.ProjectContext, Boolean) -> Unit = { _, _ -> },
    val onRealExport: (android.net.Uri, com.turn.fieldtest.data.export.ResearchDataset) -> Unit = { _, _ -> },
    val onRestorePicked: (android.net.Uri) -> Unit = {},
    val onRestoreConfirmed: () -> Unit = {},
    val onRestoreCancelled: () -> Unit = {},
    val onMapSaved: () -> Unit = {},
    val onMapDeleted: () -> Unit = {},
    val onFloorPlanImportRequested: () -> Unit = {},
    val onWalkMapperRequested: () -> Unit = {},
    val onCheckpointCaptured: (com.turn.fieldtest.ui.screens.CheckpointInput) -> Unit = {},
    val onModeChanged: (DataMode) -> Unit = {},
    val onDiagnosticScanRequested: () -> Unit = {},
    val onDiagnosticWalkToggled: () -> Unit = {},
    val onRawRecordingToggled: () -> Unit = {},
    val onRawRecordingSaveRequested: () -> Unit = {},
    /** Save… and Share on one recording of the Diagnostics list (its file name). */
    val onRawRecordingFileSaveRequested: (String) -> Unit = {},
    val onRawRecordingShareRequested: (String) -> Unit = {},
    val onRawMarker: (String) -> Unit = {},
    /** Item "Mark true position": the map point where the tester really stands. */
    val onTruthPointTapped: (androidx.compose.ui.geometry.Offset) -> Unit = {},
    /** Diagnostics: share the session zip (asks for a place to save it), replay a saved recording, stop the replay. */
    val onSessionShareRequested: () -> Unit = {},
    val onReplayRequested: (String) -> Unit = {},
    val onReplayStopped: () -> Unit = {},
    /** Android's app details page (permissions), and the Location settings page. */
    val onOpenAppSettings: () -> Unit = {},
    val onOpenLocationSettings: () -> Unit = {},
    /** The Wi-Fi quick panel (Android 10+) or the Wi-Fi settings page. */
    val onOpenWifiSettings: () -> Unit = {},
    val onRealSurveyStarted: (SurveyCaptureMetadata) -> Unit = {},
    val onRealSurveyFinished: () -> Unit = {},
    val onFloorLinksRefresh: () -> Unit = {},
    val onConnectorSaved: (ConnectorSave) -> Unit = {},
    val onConnectorDeleted: (id: String) -> Unit = {},
    val onConnectorVerified: (id: String, verified: Boolean) -> Unit = { _, _ -> },
    val onConnectorSuggestionsRequested: () -> Unit = {},
    /** Links the open building's C block floors (both staircases and the lift) from the bundled landing table. */
    val onCBlockLinkRequested: () -> Unit = {},
    /** Imports every missing C block floor (never replacing anything) into one building, then links the block. */
    val onCBlockImportAll: () -> Unit = {},
    val onCBlockDownload: (String, String) -> Unit = { _, _ -> },
    /** Quick floor survey (5 Wi-Fi spots) on every C block floor of the open building, saved at once. */
    val onQuickSurveyAllCBlock: () -> Unit = {},
    /** Banner action "Retry" while the presence check says you are not in the building. */
    val onPresenceRetry: () -> Unit = {},
    /** Saves the phone's coarse location as the open building's location (asks for location permission first). */
    val onBuildingLocationRequested: () -> Unit = {},
    /** Saves the open building's floor elevations (floor id -> metres; all null clears them). */
    val onFloorElevationsSaved: (Map<String, Double?>) -> Unit = {},
    /** Saves heights with their ± uncertainties (floor id -> σ metres; all null = none). Defaults to [onFloorElevationsSaved]. */
    val onFloorHeightsSaved: (Map<String, Double?>, Map<String, Double?>) -> Unit = { heights, _ -> onFloorElevationsSaved(heights) },
    /** Saves (or with null removes) a floor's alignment onto another floor (floor id, alignment). */
    val onFloorAlignmentSaved: (String, com.turn.fieldtest.core.FloorAlignment?) -> Unit = { _, _ -> },
    val onMagneticWalkStarted: (fromPointId: String, toPointId: String) -> Unit = { _, _ -> },
    val onMagneticWalkFinished: () -> Unit = {},
    val onMagneticWalkCancelled: () -> Unit = {},
    val onRealHeadingAligned: (Double) -> Unit = {},
    val onRealLiveToggled: () -> Unit = {},
    /** Arrival card "Done": navigation ends. */
    val onArrivalDone: () -> Unit = {},
    /** Arrival card "Navigate somewhere else": the destination is cleared, live tracking keeps running. */
    val onNavigateSomewhereElse: () -> Unit = {},
    val onRealLiveScanRequested: () -> Unit = {},
    val onRealLiveRelocalizationRequested: () -> Unit = {},
    /** "I'm here" during navigation: the map point where the user says they are standing. */
    val onLiveHereTapped: (androidx.compose.ui.geometry.Offset) -> Unit = {},
    /** "I'm on <floor>" during navigation (floor id). */
    val onLiveFloorPicked: (String) -> Unit = {},
    /** While live: view another floor (tracking unchanged; a tap there sets floor and position). */
    val onLiveFloorViewed: (String) -> Unit = {},
    /** "Did you change floors?": Up/Down to a floor, or Same floor. */
    val onFloorPromptAnswered: (String) -> Unit = {},
    val onFloorPromptSameFloor: () -> Unit = {},
    /** Stairs/Lift ↑↓ chip near a link: start the floor-change hold (kind, up). */
    val onFloorHoldMarker: (com.turn.fieldtest.core.ConnectorKind, Boolean) -> Unit = { _, _ -> },
    /** "Set map direction" (compass calibration, per building). */
    val onSetMapDirection: () -> Unit = {},
    /** Wi-Fi self-test over the recorded data (Record Wi-Fi ⋮ and Diagnostics). */
    val onWifiSelfTest: () -> Unit = {},
)

/** A floor link as edited on screen: [replacingId] is set when editing an existing link. */
data class ConnectorSave(
    val draft: com.turn.fieldtest.core.ConnectorDraft,
    val bidirectional: Boolean, val accessible: Boolean, val verifiedOnSite: Boolean,
    val replacingId: String? = null,
)

@Composable
fun TurnApp(state: TurnAppState = rememberTurnAppState(), actions: TurnAppActions = TurnAppActions()) {
    TurnTheme(darkTheme = state.darkTheme) {
        CanvasAppShell(state, actions)
        // At app level so the question is answered wherever the person is, and never left behind a closed screen.
        com.turn.fieldtest.ui.screens.RestoreConfirmDialog(state, actions.onRestoreConfirmed, actions.onRestoreCancelled)
    }
}

@Composable
internal fun TurnScreen(state: TurnAppState, actions: TurnAppActions, compact: Boolean) {
    if (state.mode == DataMode.REAL_DEVICE && !state.realMapReady && state.destination in listOf(
        TurnDestination.FLOOR_EDITOR, TurnDestination.SURVEY, TurnDestination.LIVE_LOCATE, TurnDestination.EVALUATE)) {
        com.turn.fieldtest.ui.screens.ProjectsScreen(state, actions)
        return
    }
    when (state.destination) {
        TurnDestination.VENUES -> if (state.mode == DataMode.REAL_DEVICE) com.turn.fieldtest.ui.screens.ProjectsScreen(state, actions) else VenuesScreen(state, compact)
        TurnDestination.FLOOR_EDITOR -> if (state.mode == DataMode.REAL_DEVICE) com.turn.fieldtest.ui.screens.MapSetupScreen(state, actions) else FloorEditorScreen(
            state,
            compact,
            onSave = actions.onMapSaved,
            onImportImage = actions.onFloorPlanImportRequested,
            onDeleteSavedMap = actions.onMapDeleted,
        )
        TurnDestination.RADIO_DIAGNOSTICS -> DiagnosticsScreen(
            state,
            compact,
            onRequestScan = actions.onDiagnosticScanRequested,
            onToggleDiagnosticWalk = actions.onDiagnosticWalkToggled,
            onToggleRawRecording = actions.onRawRecordingToggled,
            onSaveRawRecording = actions.onRawRecordingSaveRequested,
            onSaveRawRecordingFile = actions.onRawRecordingFileSaveRequested,
            onShareRawRecording = actions.onRawRecordingShareRequested,
            onRawMarker = actions.onRawMarker,
            onShareSession = actions.onSessionShareRequested,
            onReplayRecording = actions.onReplayRequested,
            onStopReplay = actions.onReplayStopped,
            onOpenAppSettings = actions.onOpenAppSettings,
            onOpenLocationSettings = actions.onOpenLocationSettings,
            onWifiSelfTest = actions.onWifiSelfTest,
        )
        TurnDestination.SURVEY -> if (state.mode == DataMode.REAL_DEVICE) com.turn.fieldtest.ui.screens.FieldSurveyScreen(state, actions) else SurveyScreen(
            state,
            compact,
            onStartRealSurvey = actions.onRealSurveyStarted,
            onFinishRealSurvey = actions.onRealSurveyFinished,
        )
        TurnDestination.LIVE_LOCATE -> if (state.mode == DataMode.REAL_DEVICE) com.turn.fieldtest.ui.screens.CanvasNavigationScreen(state, actions) else LiveLocateScreen(
            state,
            compact,
            onRealLiveToggle = actions.onRealLiveToggled,
            onRealScanRequested = actions.onRealLiveScanRequested,
            onRealRelocalizationRequested = actions.onRealLiveRelocalizationRequested,
        )
        TurnDestination.EVALUATE -> EvaluateScreen(state, compact, actions.onCheckpointCaptured)
        TurnDestination.DATA_EXPORT -> DataExportScreen(state, compact, actions.onRealExport, actions.onRestorePicked)
        TurnDestination.SETTINGS -> SettingsScreen(state, compact, actions.onModeChanged, actions.onOpenAppSettings, actions.onOpenLocationSettings)
        TurnDestination.FLOOR_LINKS -> com.turn.fieldtest.ui.screens.FloorLinksScreen(state, actions)
    }
}


@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun TurnPhonePreview() { TurnApp() }
