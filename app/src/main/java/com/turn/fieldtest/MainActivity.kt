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

class MainActivity : ComponentActivity() {
    private val runtimeViewModel by viewModels<TurnRuntimeViewModel>()
    private val mapperPackageLauncher=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) runtimeViewModel.importMapperPackage(uri=uri)
    }
    private val rawRecordingLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runtimeViewModel.saveRawRecording(uri)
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
        else runtimeViewModel.onMotionPermissionDenied()
    }

    private val wifiPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        runtimeViewModel.refreshWifiPermissionStatus()
        val pending = afterWifiPermission
        afterWifiPermission = null
        if (runtimeViewModel.missingWifiPermissions().isEmpty()) pending?.invoke()
        else runtimeViewModel.onWifiPermissionDenied()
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
                    onMapperImportRequested = { mapperPackageLauncher.launch(arrayOf("application/json","application/octet-stream")) },
                    onBundledMapperImport = { floor,replace -> runtimeViewModel.importMapperPackage(asset="mapper/$floor.json",replace=replace) },
                    onBundledFloorAddedToBuilding = { floor, venue -> runtimeViewModel.importMapperPackage(asset = "mapper/$floor.json", intoVenueId = venue) },
                    onFloorAdded = runtimeViewModel::addFloor,
                    onArFloorMoved = runtimeViewModel::moveArFloor,
                    onFloorLinksRefresh = runtimeViewModel::refreshFloorLinks,
                    onConnectorSaved = runtimeViewModel::saveConnector,
                    onConnectorDeleted = runtimeViewModel::deleteConnector,
                    onConnectorVerified = runtimeViewModel::setConnectorVerified,
                    onConnectorSuggestionsRequested = runtimeViewModel::suggestConnectors,
                    onCBlockLinkRequested = runtimeViewModel::linkCBlock,
                    onQuickSurveyAllCBlock = runtimeViewModel::applyQuickSurveyToCBlock,
                    onPresenceConfirmed = runtimeViewModel::confirmInBuilding,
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
                            withWifiPermissions { runtimeViewModel.refreshWifiPermissionStatus() }
                        }
                    },
                    onDiagnosticScanRequested = {
                        withWifiPermissions(runtimeViewModel::requestDiagnosticScan)
                    },
                    onDiagnosticWalkToggled = {
                        withMotionPermissions(runtimeViewModel::toggleDiagnosticWalk)
                    },
                    onRawRecordingToggled = {
                        withMotionPermissions(runtimeViewModel::toggleRawRecording)
                    },
                    onRawMarker = runtimeViewModel::addRawMarker,
                    onRawRecordingSaveRequested = {
                        rawRecordingLauncher.launch("turn-raw-sensors-${java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())}.csv")
                    },
                    onRealSurveyStarted = { metadata ->
                        withWifiPermissions { runtimeViewModel.beginRealSurvey(metadata) }
                    },
                    onRealSurveyFinished = runtimeViewModel::finishRealSurvey,
                    onMagneticWalkStarted = { from, to ->
                        withMotionPermissions { runtimeViewModel.startMagneticWalk(from, to) }
                    },
                    onMagneticWalkFinished = runtimeViewModel::finishMagneticWalk,
                    onMagneticWalkCancelled = runtimeViewModel::cancelMagneticWalk,
                    onRealLiveToggled = {
                        if (runtimeViewModel.appState.liveRunning || runtimeViewModel.appState.liveCloseFailed) {
                            runtimeViewModel.toggleRealLive()
                        } else {
                            withWifiPermissions {
                                withMotionPermissions(runtimeViewModel::toggleRealLive)
                            }
                        }
                    },
                    onRealHeadingAligned = runtimeViewModel::alignLiveHeading,
                    onRealLiveScanRequested = {
                        withWifiPermissions(runtimeViewModel::requestLiveScan)
                    },
                    onRealLiveRelocalizationRequested = runtimeViewModel::relocalizeWithNextWifi,
                    onRealExport = runtimeViewModel::exportRealData,
                    onMapSaved = runtimeViewModel::savePilotMap,
                    onDestinationSelected = runtimeViewModel::selectNavigationDestination,
                    onProjectCreated = runtimeViewModel::createProject,
                    onProjectOpened = runtimeViewModel::openProject,
                    onMapDeleted = runtimeViewModel::deleteSavedMap,
                    onFloorPlanImportRequested = {
                        floorPlanLauncher.launch(arrayOf("image/png", "image/jpeg"))
                    },
                    onWalkMapperRequested = {
                        val s=runtimeViewModel.appState
                        val context=s.activeProject
                        if(s.mode==DataMode.REAL_DEVICE && s.canEditMap && !s.hasUnsavedMapChanges && context!=null) {
                            mapperLauncher.launch(Intent(this,com.turn.fieldtest.mapper.WalkMapperActivity::class.java)
                                .putExtra("venueId",context.venueId).putExtra("floorId",context.floorId))
                        } else s.editorStatus="Open a Real Device project, save map edits and stop active sessions before scanning"
                    },
                    onCheckpointCaptured = runtimeViewModel::captureCheckpoint,
                ),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        runtimeViewModel.onForeground()
    }

    override fun onStop() {
        runtimeViewModel.onBackground()
        super.onStop()
    }

    private fun withWifiPermissions(action: () -> Unit) {
        val missing = runtimeViewModel.missingWifiPermissions()
        if (missing.isEmpty()) {
            runtimeViewModel.refreshWifiPermissionStatus()
            action()
            return
        }
        afterWifiPermission = action
        wifiPermissionLauncher.launch(missing)
    }

    private fun withMotionPermissions(action: () -> Unit) {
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
