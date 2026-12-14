package com.turn.fieldtest.platform.sensors

import android.content.Context
import com.turn.fieldtest.platform.permissions.TurnCapability
import com.turn.fieldtest.platform.permissions.TurnPermissionChecker
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.turn.fieldtest.platform.PlatformClock
import com.turn.fieldtest.platform.SystemPlatformClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TurnSensorType {
    STEP_DETECTOR,
    STEP_COUNTER,
    ACCELEROMETER,
    GYROSCOPE,
    GAME_ROTATION_VECTOR,
    ROTATION_VECTOR,
    BAROMETER,
    MAGNETOMETER,
    GRAVITY,
}

enum class SensorSampleKind {
    STEP_DETECTED,
    STEP_COUNTER_TOTAL,
    ACCELERATION,
    ANGULAR_VELOCITY,
    RELATIVE_ROTATION_VECTOR,
    ROTATION_VECTOR,
    PRESSURE,
    /** Microtesla; 6 values (raw x,y,z then estimated bias x,y,z) when uncalibrated, else 3. */
    MAGNETIC_FIELD,
    GRAVITY,
    ACCURACY_CHANGED,
}

data class SensorAvailability(
    val type: TurnSensorType,
    val available: Boolean,
    val name: String? = null,
    val vendor: String? = null,
    val powerMilliAmps: Float? = null,
)

data class SensorSourceState(
    val running: Boolean = false,
    val selectedStepSource: TurnSensorType? = null,
    val selectedHeadingSource: TurnSensorType? = null,
    /** "uncalibrated", "calibrated" or null when the phone has no magnetometer. */
    val magnetometerMode: String? = null,
    val availability: List<SensorAvailability> = emptyList(),
    /** Sensors Android refused to register at the last start (the walk runs without them). */
    val registrationFailures: Int = 0,
)

data class SensorSample(
    val type: TurnSensorType,
    val kind: SensorSampleKind,
    val values: List<Float>,
    val sensorTimestampNanos: Long,
    val receivedAtEpochMillis: Long,
    val accuracy: Int,
    val simulated: Boolean,
    /** Display orientation at receipt; Android sensor axes themselves never rotate with the UI. */
    val displayRotation: Int = Surface.ROTATION_0,
)

data class SensorSourceConfig(
    val enableAccelerometerFallback: Boolean = false,
    val allowAbsoluteRotationVectorHeading: Boolean = false,
    val samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_GAME,
)

interface SensorSource {
    val samples: Flow<SensorSample>
    val state: StateFlow<SensorSourceState>
    fun start()
    fun stop()

    /**
     * Lift motion floor source: keep the accelerometer on (~16 Hz) while a live multi-floor session with lift motion runs,
     * even when it is neither the step nor the gravity source. Off by default.
     */
    fun setLiftMotionSampling(enabled: Boolean) {}

    /** Readings waiting to be processed; 0 for sources that do not queue. Shown in Diagnostics. */
    val queueDepth: Int get() = 0
}

/** Lifecycle adapter that keeps collection strictly foreground-only. */
class LifecycleSensorController(
    private val source: SensorSource,
) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) = source.start()
    override fun onStop(owner: LifecycleOwner) = source.stop()
}

class AndroidSensorSource(
    context: Context,
    private val config: SensorSourceConfig = SensorSourceConfig(),
    private val sensorManager: SensorManager = context.applicationContext.getSystemService(SensorManager::class.java),
    private val clock: PlatformClock = SystemPlatformClock,
) : SensorSource, SensorEventListener {
    private val permissions = TurnPermissionChecker(context)
    private val displays = context.applicationContext.getSystemService(DisplayManager::class.java)
    // Sensor callbacks arrive on their own thread, so a slow main thread never delays reading or queueing them.
    private var sensorThread: android.os.HandlerThread? = null
    @Volatile private var startedAtNanos = Long.MIN_VALUE
    @Volatile private var cachedDisplayRotation: Int =
        displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY)
                cachedDisplayRotation = displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: cachedDisplayRotation
        }
    }
    private val registeredTypes = mutableSetOf<Int>()
    private var liftMotionSampling = false
    // Non-blocking callbacks must not silently drop step events behind diagnostic/heading traffic.
    private val pendingSamples = SensorEventQueue()
    private val mutableState = MutableStateFlow(SensorSourceState())
    private val sensorsByAndroidType: Map<Int, Sensor?> = sensorTypes.associate { (_, androidType) ->
        androidType to sensorManager.getDefaultSensor(androidType)
    }

    override val samples: Flow<SensorSample> = pendingSamples.samples
    override val queueDepth: Int get() = pendingSamples.depth
    override val state: StateFlow<SensorSourceState> = mutableState.asStateFlow()

    init {
        mutableState.value = stateFromSensors(running = false)
    }

    override fun start() {
        if (mutableState.value.running) return
        // Events stamped before this moment belong to an earlier session (queued on the old thread) and are dropped.
        startedAtNanos = clock.elapsedRealtimeNanos()
        val selectedStep = selectedStepSource()
        val thread = android.os.HandlerThread("turn-sensors").also { it.start() }
        sensorThread = thread
        val handler = android.os.Handler(thread.looper)
        cachedDisplayRotation = displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        runCatching { displays.registerDisplayListener(displayListener, handler) }
        var registrationFailures = 0
        sensorsToRegister(selectedStep).forEach { sensor ->
            if (sensor.type in listOf(Sensor.TYPE_STEP_DETECTOR, Sensor.TYPE_STEP_COUNTER) &&
                !permissions.isGranted(TurnCapability.PDR_MOTION)) return@forEach
            val registered = runCatching {
                val turnType = sensor.type.toTurnSensorAndKind()?.first
                val period = when {
                    turnType == selectedHeadingSource() -> config.samplingPeriodUs
                    // Magnetic features need several readings per step; ~16 Hz is cheap even on old phones.
                    turnType == TurnSensorType.MAGNETOMETER || turnType == TurnSensorType.GRAVITY ||
                        turnType == TurnSensorType.ACCELEROMETER -> SensorManager.SENSOR_DELAY_UI
                    else -> SensorManager.SENSOR_DELAY_NORMAL
                }
                sensorManager.registerListener(this, sensor, period, handler)
            }.getOrDefault(false)
            if (registered) registeredTypes += sensor.type else registrationFailures++
        }
        mutableState.value = stateFromSensors(running = true).copy(registrationFailures = registrationFailures)
    }

    override fun setLiftMotionSampling(enabled: Boolean) {
        // The accelerometer is now always registered (the stationary detector and step check need it), so lift motion
        // sampling needs no extra registration; the flag is kept for callers.
        liftMotionSampling = enabled
    }

    override fun stop() {
        sensorManager.unregisterListener(this)
        runCatching { displays.unregisterDisplayListener(displayListener) }
        sensorThread?.quit() // after unregistering: drop whatever is still queued instead of delivering it later
        sensorThread = null
        registeredTypes.clear()
        pendingSamples.clear()
        mutableState.value = stateFromSensors(running = false)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.timestamp < startedAtNanos) return
        val mapped = event.sensor.type.toTurnSensorAndKind() ?: return
        pendingSamples.offer(
            SensorSample(
                type = mapped.first,
                kind = mapped.second,
                values = event.values.copyOf().toList(),
                sensorTimestampNanos = event.timestamp,
                receivedAtEpochMillis = clock.epochMillis(),
                accuracy = event.accuracy,
                simulated = false,
                displayRotation = cachedDisplayRotation,
            ),
        )
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
        val type = sensor.type.toTurnSensorAndKind()?.first ?: return
        pendingSamples.offer(
            SensorSample(
                type = type,
                kind = SensorSampleKind.ACCURACY_CHANGED,
                values = emptyList(),
                sensorTimestampNanos = clock.elapsedRealtimeNanos(),
                receivedAtEpochMillis = clock.epochMillis(),
                accuracy = accuracy,
                simulated = false,
                displayRotation = cachedDisplayRotation,
            ),
        )
    }

    private fun sensorsToRegister(selectedStep: TurnSensorType?): List<Sensor> = buildList {
        sensorTypes.forEach { (turnType, androidType) ->
            val sensor = sensorsByAndroidType[androidType] ?: return@forEach
            val shouldRegister = when (turnType) {
                TurnSensorType.ACCELEROMETER ->
                    // Always: the stationary detector and the step peak check (MotionGate) need it while tracking.
                    true
                // Prefer the uncalibrated field: Android's own recalibration can otherwise jump mid-walk.
                TurnSensorType.MAGNETOMETER -> androidType == preferredMagnetometerType()
                else -> true
            }
            if (shouldRegister) add(sensor)
        }
    }

    private fun selectedStepSource(): TurnSensorType? = when {
        sensorsByAndroidType[Sensor.TYPE_STEP_DETECTOR] != null -> TurnSensorType.STEP_DETECTOR
        config.enableAccelerometerFallback && sensorsByAndroidType[Sensor.TYPE_ACCELEROMETER] != null ->
            TurnSensorType.ACCELEROMETER
        else -> null
    }

    private fun preferredMagnetometerType(): Int? = when {
        sensorsByAndroidType[Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED] != null -> Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED
        sensorsByAndroidType[Sensor.TYPE_MAGNETIC_FIELD] != null -> Sensor.TYPE_MAGNETIC_FIELD
        else -> null
    }

    private fun selectedHeadingSource(): TurnSensorType? = when {
        sensorsByAndroidType[Sensor.TYPE_GAME_ROTATION_VECTOR] != null -> TurnSensorType.GAME_ROTATION_VECTOR
        sensorsByAndroidType[Sensor.TYPE_GYROSCOPE] != null -> TurnSensorType.GYROSCOPE
        config.allowAbsoluteRotationVectorHeading && sensorsByAndroidType[Sensor.TYPE_ROTATION_VECTOR] != null ->
            TurnSensorType.ROTATION_VECTOR
        else -> null
    }

    private fun stateFromSensors(running: Boolean) = SensorSourceState(
        running = running,
        selectedStepSource = selectedStepSource().takeIf { selected ->
            !running || sensorTypes.any { it.first == selected && it.second in registeredTypes }
        },
        selectedHeadingSource = selectedHeadingSource().takeIf { selected ->
            !running || sensorTypes.any { it.first == selected && it.second in registeredTypes }
        },
        magnetometerMode = when (preferredMagnetometerType()) {
            Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> "uncalibrated"
            Sensor.TYPE_MAGNETIC_FIELD -> "calibrated"
            else -> null
        }?.takeIf { !running || preferredMagnetometerType() in registeredTypes },
        // Two Android types back the magnetometer; list the one in use (or the first) once.
        availability = sensorTypes.map { (turnType, androidType) ->
            val sensor = sensorsByAndroidType[androidType]
            SensorAvailability(
                type = turnType,
                available = sensor != null,
                name = sensor?.name,
                vendor = sensor?.vendor,
                powerMilliAmps = sensor?.power,
            )
        }.sortedByDescending { it.available }.distinctBy { it.type }
            .sortedBy { a -> sensorTypes.indexOfFirst { it.first == a.type } },
    )

    private fun Int.toTurnSensorAndKind(): Pair<TurnSensorType, SensorSampleKind>? = when (this) {
        Sensor.TYPE_STEP_DETECTOR -> TurnSensorType.STEP_DETECTOR to SensorSampleKind.STEP_DETECTED
        Sensor.TYPE_STEP_COUNTER -> TurnSensorType.STEP_COUNTER to SensorSampleKind.STEP_COUNTER_TOTAL
        Sensor.TYPE_ACCELEROMETER -> TurnSensorType.ACCELEROMETER to SensorSampleKind.ACCELERATION
        Sensor.TYPE_GYROSCOPE -> TurnSensorType.GYROSCOPE to SensorSampleKind.ANGULAR_VELOCITY
        Sensor.TYPE_GAME_ROTATION_VECTOR -> TurnSensorType.GAME_ROTATION_VECTOR to SensorSampleKind.RELATIVE_ROTATION_VECTOR
        Sensor.TYPE_ROTATION_VECTOR -> TurnSensorType.ROTATION_VECTOR to SensorSampleKind.ROTATION_VECTOR
        Sensor.TYPE_PRESSURE -> TurnSensorType.BAROMETER to SensorSampleKind.PRESSURE
        Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED, Sensor.TYPE_MAGNETIC_FIELD -> TurnSensorType.MAGNETOMETER to SensorSampleKind.MAGNETIC_FIELD
        Sensor.TYPE_GRAVITY -> TurnSensorType.GRAVITY to SensorSampleKind.GRAVITY
        else -> null
    }

    companion object {
        private val sensorTypes = listOf(
            TurnSensorType.STEP_DETECTOR to Sensor.TYPE_STEP_DETECTOR,
            TurnSensorType.STEP_COUNTER to Sensor.TYPE_STEP_COUNTER,
            TurnSensorType.ACCELEROMETER to Sensor.TYPE_ACCELEROMETER,
            TurnSensorType.GYROSCOPE to Sensor.TYPE_GYROSCOPE,
            TurnSensorType.GAME_ROTATION_VECTOR to Sensor.TYPE_GAME_ROTATION_VECTOR,
            TurnSensorType.ROTATION_VECTOR to Sensor.TYPE_ROTATION_VECTOR,
            TurnSensorType.BAROMETER to Sensor.TYPE_PRESSURE,
            TurnSensorType.MAGNETOMETER to Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED,
            TurnSensorType.MAGNETOMETER to Sensor.TYPE_MAGNETIC_FIELD,
            TurnSensorType.GRAVITY to Sensor.TYPE_GRAVITY,
        )
    }
}

/** Prerecorded emulator source; every emitted sample is explicitly labelled simulated. */
class ReplaySensorSource(
    private val scope: CoroutineScope,
    private val trace: List<ReplaySensorSample>,
    private val clock: PlatformClock = SystemPlatformClock,
) : SensorSource {
    private val mutableSamples = MutableSharedFlow<SensorSample>(extraBufferCapacity = 128)
    private val mutableState = MutableStateFlow(
        SensorSourceState(
            availability = TurnSensorType.entries.map { SensorAvailability(it, true, name = "SIMULATED ${it.name}") },
            selectedStepSource = TurnSensorType.STEP_DETECTOR,
            selectedHeadingSource = TurnSensorType.GAME_ROTATION_VECTOR,
        ),
    )
    private var replayJob: Job? = null

    override val samples: SharedFlow<SensorSample> = mutableSamples.asSharedFlow()
    override val state: StateFlow<SensorSourceState> = mutableState.asStateFlow()

    override fun start() {
        if (replayJob?.isActive == true) return
        mutableState.value = mutableState.value.copy(running = true)
        replayJob = scope.launch {
            var previousOffset = 0L
            for (item in trace.sortedBy(ReplaySensorSample::offsetMillis)) {
                if (!isActive) break
                delay((item.offsetMillis - previousOffset).coerceAtLeast(0L))
                previousOffset = item.offsetMillis
                mutableSamples.emit(
                    SensorSample(
                        type = item.type,
                        kind = item.kind,
                        values = item.values,
                        sensorTimestampNanos = clock.elapsedRealtimeNanos(),
                        receivedAtEpochMillis = clock.epochMillis(),
                        accuracy = item.accuracy,
                        simulated = true,
                    ),
                )
            }
            mutableState.value = mutableState.value.copy(running = false)
        }
    }

    override fun stop() {
        replayJob?.cancel()
        replayJob = null
        mutableState.value = mutableState.value.copy(running = false)
    }
}

data class ReplaySensorSample(
    val offsetMillis: Long,
    val type: TurnSensorType,
    val kind: SensorSampleKind,
    val values: List<Float>,
    val accuracy: Int = SensorManager.SENSOR_STATUS_ACCURACY_HIGH,
)
