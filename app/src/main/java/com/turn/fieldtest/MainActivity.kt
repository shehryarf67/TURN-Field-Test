package com.turn.fieldtest

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.turn.fieldtest.ui.NavigationViewOrientation
import com.turn.fieldtest.ui.TurnApp
import com.turn.fieldtest.ui.TurnAppActions
import com.turn.fieldtest.ui.TurnRuntimeViewModel
import com.turn.fieldtest.ui.model.DataMode
import com.turn.fieldtest.platform.permissions.PermissionSource

class MainActivity : ComponentActivity() {
    private val runtimeViewModel by viewModels<TurnRuntimeViewModel>()
    private val mapperPackageLauncher=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) runtimeViewModel.importMapperPackage(uri=uri)
    }
    /** The recording a Save… on the Diagnostics list asked for; null saves the newest finished one. */
    private var pendingRawSaveName: String? = null
    private val rawRecordingLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val name = pendingRawSaveName
        pendingRawSaveName = null
        // A cancelled picker changes nothing: the recording stays on the phone, still pending export.
        if (uri != null) runtimeViewModel.saveRawRecording(uri, name)
    }

    private val sessionZipLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        // A cancelled picker changes nothing.
        if (uri != null) runtimeViewModel.saveSessionBundle(uri)
    }

    /**
     * True while one of TURN's own pickers, share sheets or settings pages is in front: leaving for it must not end the
     * walk or the recording the way going home does (see [TurnRuntimeViewModel.onLeftForOwnScreen]).
     */
    private var leavingForOwnScreen = false

    /** Runs [open] (a picker, share sheet or settings page) as a short trip away from TURN; a failure to open clears it. */
    private fun openOwnScreen(open: () -> Unit) {
        leavingForOwnScreen = true
        try { open() } catch (error: RuntimeException) { leavingForOwnScreen = false; throw error }
    }

    private fun shareRawRecording(name: String) {
        val file = runtimeViewModel.rawRecordingFileFor(name) ?: return
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.rawrecordings", file)
            leavingForOwnScreen = true
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share ${file.name}"))
        }.onFailure { leavingForOwnScreen = false; runtimeViewModel.appState.rawRecordingStatus = "Could not share ${file.name}: ${it.message}" }
    }
    private var afterWifiPermission: (() -> Unit)? = null
    private var afterMotionPermission: (() -> Unit)? = null
    private val mapperLauncher=registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result->
        if(result.resultCode==RESULT_OK) {
            val venue=result.data?.getStringExtra("venueId"); val floor=result.data?.getStringExtra("floorId")
            if(venue!=null && floor!=null) runtimeViewModel.openProject(com.turn.fieldtest.data.repository.ProjectContext(venue,floor))
        }
    }
    private val floorPlanLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) {
            runtimeViewModel.onFloorPlanImportCancelled()
            return@registerForActivityResult
        }
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runtimeViewModel.importFloorPlan(uri)
    }
    private val motionPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val pending = afterMotionPermission
        afterMotionPermission = null
        runtimeViewModel.refreshMotionSources()
        if (runtimeViewModel.missingMotionPermissions().isEmpty()) pending?.invoke()
        else runtimeViewModel.onMotionPermissionDenied(blocked(runtimeViewModel.missingMotionPermissions()))
    }

    private val wifiPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        runtimeViewModel.refreshWifiPermissionStatus()
        val pending = afterWifiPermission
        afterWifiPermission = null
        if (runtimeViewModel.missingWifiPermissions().isEmpty()) pending?.invoke()
        else runtimeViewModel.onWifiPermissionDenied(blocked(runtimeViewModel.missingWifiPermissions()))
    }

    /** Asked only when "Use my current location as the building location" is tapped. */
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) runtimeViewModel.useCurrentLocationAsBuildingLocation()
        else runtimeViewModel.appState.floorLinksStatus = "Location permission is needed to save the building location"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 12-style launch screen on every version; it hands over to the app theme straight away.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = runtimeViewModel.appState.darkTheme
            val fullscreen = runtimeViewModel.appState.isNavigationFullscreen
            val orientation = runtimeViewModel.appState.navigationViewOrientation
            val keepAwake = runtimeViewModel.appState.keepScreenAwake
            DisposableEffect(keepAwake) {
                if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { if (keepAwake) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            DisposableEffect(fullscreen) {
                val previousOrientation = requestedOrientation
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                val previousBehavior = controller.systemBarsBehavior
                if (fullscreen) {
                    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                }
                onDispose {
                    if (fullscreen) {
                        requestedOrientation = previousOrientation
                        controller.systemBarsBehavior = previousBehavior
                        controller.show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }
            SideEffect {
                val barStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                if (fullscreen) {
                    requestedOrientation = when (orientation) {
                        NavigationViewOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_USER
                        NavigationViewOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                        NavigationViewOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
                    }
                    WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
                }
            }
            TurnApp(
                state = runtimeViewModel.appState,
                actions = TurnAppActions(
                    onMapperImportRequested = { openOwnScreen { mapperPackageLauncher.launch(arrayOf("application/json","application/octet-stream")) } },
                    onBundledMapperImport = { floor,replace -> runtimeViewModel.importMapperPackage(asset="mapper/$floor.json",replace=replace) },
                    onBundledFloorAddedToBuilding = { floor, venue -> runtimeViewModel.importMapperPackage(asset = "mapper/$floor.json", intoVenueId = venue) },
                    onFloorAdded = runtimeViewModel::addFloor,
                    onBuildingRenamed = runtimeViewModel::renameBuilding,
                    onFloorDeleted = runtimeViewModel::deleteFloor,
                    onBuildingDeleted = runtimeViewModel::deleteBuilding,
                    onFloorEdited = runtimeViewModel::editFloor,
                    onArDraftsOpened = { openWalkMapper(it, openDrafts = true) },
                    onSavedArFloorEdit = { openWalkMapper(it, editSavedFloor = true) },
                    onArFloorMoved = runtimeViewModel::moveArFloor,
                    onFloorLinksRefresh = runtimeViewModel::refreshFloorLinks,
                    onConnectorSaved = runtimeViewModel::saveConnector,
                    onConnectorDeleted = runtimeViewModel::deleteConnector,
                    onConnectorVerified = runtimeViewModel::setConnectorVerified,
                    onConnectorSuggestionsRequested = runtimeViewModel::suggestConnectors,
                    onCBlockLinkRequested = runtimeViewModel::linkCBlock,
                    onCBlockImportAll = runtimeViewModel::importAllCBlockFloors,
                    onCBlockDownload = runtimeViewModel::downloadCBlockFloors,
                    onQuickSurveyAllCBlock = runtimeViewModel::applyQuickSurveyToCBlock,
                    onPresenceRetry = runtimeViewModel::retryPresence,
                    onBuildingLocationRequested = {
                        if (com.turn.fieldtest.platform.location.CoarseLocation.permitted(this)) runtimeViewModel.useCurrentLocationAsBuildingLocation()
                        else locationPermissionLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    onFloorElevationsSaved = { runtimeViewModel.saveFloorElevations(it) },
                    onFloorHeightsSaved = runtimeViewModel::saveFloorElevations,
                    onFloorAlignmentSaved = runtimeViewModel::saveFloorAlignment,
                    onModeChanged = { mode ->
                        runtimeViewModel.setMode(mode)
                        if (mode == DataMode.REAL_DEVICE && runtimeViewModel.appState.mode == mode) {
                            withWifiPermissions(PermissionSource.SETTINGS) { runtimeViewModel.refreshWifiPermissionStatus() }
                        }
                    },
                    onDiagnosticScanRequested = {
                        withWifiPermissions(PermissionSource.DIAGNOSTICS, runtimeViewModel::requestDiagnosticScan)
                    },
                    onDiagnosticWalkToggled = {
                        withMotionPermissions(PermissionSource.DIAGNOSTICS, runtimeViewModel::toggleDiagnosticWalk)
                    },
                    // Raw recording does not need Physical activity: without it only step events are missing.
                    onRawRecordingToggled = runtimeViewModel::toggleRawRecording,
                    onRawMarker = runtimeViewModel::addRawMarker,
                    onTruthPointTapped = runtimeViewModel::markTruePosition,
                    onSessionShareRequested = {
                        openOwnScreen { sessionZipLauncher.launch("turn-session-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.zip") }
                    },
                    onReplayRequested = runtimeViewModel::replayRecording,
                    onReplayStopped = runtimeViewModel::stopReplay,
                    onOpenAppSettings = ::openAppSettings,
                    onOpenLocationSettings = ::openLocationSettings,
                    onOpenWifiSettings = ::openWifiSettings,
                    onRawRecordingSaveRequested = {
                        pendingRawSaveName = null
                        openOwnScreen { rawRecordingLauncher.launch(runtimeViewModel.rawRecordingFileFor(null)?.name
                            ?: "turn-raw-sensors-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.csv") }
                    },
                    onRawRecordingFileSaveRequested = { name -> pendingRawSaveName = name; openOwnScreen { rawRecordingLauncher.launch(name) } },
                    onRawRecordingShareRequested = ::shareRawRecording,
                    onRealSurveyStarted = { metadata ->
                        withWifiPermissions(PermissionSource.SURVEY) { runtimeViewModel.beginRealSurvey(metadata) }
                    },
                    onRealSurveyFinished = runtimeViewModel::finishRealSurvey,
                    onMagneticWalkStarted = { from, to ->
                        withMotionPermissions(PermissionSource.SURVEY) { runtimeViewModel.startMagneticWalk(from, to) }
                    },
                    onMagneticWalkFinished = runtimeViewModel::finishMagneticWalk,
                    onMagneticWalkCancelled = runtimeViewModel::cancelMagneticWalk,
                    onRealLiveToggled = {
                        if (runtimeViewModel.appState.liveRunning || runtimeViewModel.appState.liveCloseFailed) {
                            runtimeViewModel.toggleRealLive()
                        } else {
                            withWifiPermissions(PermissionSource.NAVIGATION) {
                                withMotionPermissions(PermissionSource.NAVIGATION, runtimeViewModel::toggleRealLive)
                            }
                        }
                    },
                    onRealHeadingAligned = runtimeViewModel::alignLiveHeading,
                    onRealLiveScanRequested = {
                        withWifiPermissions(PermissionSource.NAVIGATION, runtimeViewModel::requestLiveScan)
                    },
                    onRealLiveRelocalizationRequested = runtimeViewModel::relocalizeWithNextWifi,
                    onLiveHereTapped = runtimeViewModel::placeLiveHere,
                    onLiveFloorPicked = runtimeViewModel::pickLiveFloor,
                    onLiveFloorViewed = runtimeViewModel::viewLiveFloor,
                    onFloorPromptAnswered = runtimeViewModel::answerFloorPrompt,
                    onFloorPromptSameFloor = runtimeViewModel::answerSameFloor,
                    onFloorHoldMarker = runtimeViewModel::startHoldFromMarker,
                    onSetMapDirection = runtimeViewModel::setMapDirection,
                    onWifiSelfTest = runtimeViewModel::runWifiSelfTest,
                    onRealExport = runtimeViewModel::exportRealData,
                    onRestorePicked = runtimeViewModel::previewRestore,
                    onRestoreConfirmed = runtimeViewModel::confirmRestore,
                    onRestoreCancelled = runtimeViewModel::cancelRestore,
                    onMapSaved = runtimeViewModel::savePilotMap,
                    onDestinationSelected = runtimeViewModel::selectNavigationDestination,
                    onArrivalDone = runtimeViewModel::finishArrival,
                    onNavigateSomewhereElse = runtimeViewModel::navigateSomewhereElse,
                    onProjectCreated = runtimeViewModel::createProject,
                    onProjectOpened = runtimeViewModel::openProject,
                    onMapDeleted = runtimeViewModel::deleteSavedMap,
                    onFloorPlanImportRequested = {
                        floorPlanLauncher.launch(arrayOf("image/png", "image/jpeg"))
                    },
                    onWalkMapperRequested = {
                        openWalkMapper(runtimeViewModel.appState.activeProject)
                    },
                    onCheckpointCaptured = runtimeViewModel::captureCheckpoint,
                ),
            )
        }
    }

    private fun openWalkMapper(context: com.turn.fieldtest.data.repository.ProjectContext?, editSavedFloor: Boolean = false,
        openDrafts: Boolean = false) {
        val state = runtimeViewModel.appState
        if (context == null || !state.canOpenArMapper) {
            val message = "Open a saved floor, save map edits and stop active sessions before opening the AR mapper"
            state.editorStatus = message
            if (editSavedFloor || openDrafts) state.projectStatus = message
            return
        }
        mapperLauncher.launch(Intent(this, com.turn.fieldtest.mapper.WalkMapperActivity::class.java)
            .putExtra("venueId", context.venueId)
            .putExtra("floorId", context.floorId)
            .putExtra(com.turn.fieldtest.mapper.EDIT_SAVED_AR_FLOOR, editSavedFloor)
            .putExtra(com.turn.fieldtest.mapper.OPEN_AR_DRAFTS, openDrafts))
    }

    override fun onStart() {
        super.onStart()
        leavingForOwnScreen = false
        runtimeViewModel.onForeground()
    }

    override fun onStop() {
        // A rotation or theme change recreates the activity; the session and recording carry on through it.
        // A picker, share sheet or settings page TURN opened is a short trip: the walk keeps running for a while.
        if (!isChangingConfigurations) {
            if (leavingForOwnScreen) runtimeViewModel.onLeftForOwnScreen() else runtimeViewModel.onBackground()
        }
        super.onStop()
    }

    /** After a denial: Android will not show the dialog again for one of [missing], so only app settings can grant it. */
    private fun blocked(missing: Array<String>): Boolean = missing.any { !shouldShowRequestPermissionRationale(it) }

    private fun openAppSettings() {
        runCatching { openOwnScreen { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", packageName, null))) } }
    }

    private fun openLocationSettings() {
        runCatching { openOwnScreen { startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }
    }

    private fun openWifiSettings() {
        val panel = if (android.os.Build.VERSION.SDK_INT >= 29) android.provider.Settings.Panel.ACTION_WIFI else android.provider.Settings.ACTION_WIFI_SETTINGS
        runCatching { openOwnScreen { startActivity(Intent(panel)) } }
    }

    private fun withWifiPermissions(source: PermissionSource, action: () -> Unit) {
        runtimeViewModel.permissionSource = source
        runtimeViewModel.appState.permissionNotice = null
        val missing = runtimeViewModel.missingWifiPermissions()
        if (missing.isEmpty()) {
            runtimeViewModel.refreshWifiPermissionStatus()
            action()
            return
        }
        afterWifiPermission = action
        wifiPermissionLauncher.launch(missing)
    }

    private fun withMotionPermissions(source: PermissionSource, action: () -> Unit) {
        runtimeViewModel.permissionSource = source
        val missing = runtimeViewModel.missingMotionPermissions()
        if (missing.isEmpty()) {
            runtimeViewModel.refreshMotionSources()
            action()
        } else {
            afterMotionPermission = action
            motionPermissionLauncher.launch(missing)
        }
    }
}
