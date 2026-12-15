package com.turn.fieldtest.data.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.turn.fieldtest.BuildConfig
import com.turn.fieldtest.core.FloorDetectionOverrides
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

enum class TurnDataMode { DEMO, REAL_DEVICE }

data class TurnSettings(
    val dataMode: TurnDataMode = TurnDataMode.REAL_DEVICE,
    val activeVenueId: String? = null,
    val activeFloorId: String? = null,
    val wifiK: Int = 4,
    val missingRssiDbm: Int = -100,
    val normalizeDeviceOffset: Boolean = false,
    val defaultStrideMetres: Double = 0.73,
    val particleCount: Int = 600,
    val accelerometerFallbackEnabled: Boolean = false,
    val absoluteRotationVectorEnabled: Boolean = false,
    val bleFeatureEnabled: Boolean = BuildConfig.BLE_DEFAULT_ENABLED,
    val darkTheme: Boolean = false,
    val floorTrackingEnabled: Boolean = true,
    val useUncheckedFloorLinks: Boolean = false,
    val stepFreeRouting: Boolean = false,
    /** Diagnostics overrides of floor-detection thresholds (key -> value); empty = FloorDetectionConfig() defaults. */
    val floorDetectionOverrides: Map<String, Double> = emptyMap(),
    /** Floor detection sources switched on for testing (Diagnostics); all on by default. */
    val floorSources: com.turn.fieldtest.core.FloorSources = com.turn.fieldtest.core.FloorSources(),
    /** Magnetic map matching (was session-only before). */
    val magneticCorrectionsEnabled: Boolean = true,
    /** Wi-Fi survey scans per spot (1-20). */
    val surveyScanTarget: Int = 6,
    /** Settings → Advanced (testing): track and navigate even when the building presence check says you are not there. */
    val allowTrackingOutsideBuilding: Boolean = false,
    /** Settings → Advanced: show the AR floor mapper (labs). */
    val showArMapper: Boolean = false,
    /** Settings: show the tester tools (true-position checks, floor detection details, building setup). On by default. */
    val testerTools: Boolean = true,
    /** Per-floor "Mirror left/right" choices (floor id -> on); a floor without one uses MirroredFrame.defaultFor. */
    val mirrorOverrides: Map<String, Boolean> = emptyMap(),
    /** "Set map direction": per building (venue id), the compass azimuth of map-up in radians (MapNorth). */
    val mapNorthOffsets: Map<String, Double> = emptyMap(),
) {
    fun normalized(): TurnSettings = copy(
        wifiK = wifiK.coerceIn(1, 20),
        missingRssiDbm = missingRssiDbm.coerceIn(-120, -30),
        defaultStrideMetres = defaultStrideMetres.coerceIn(0.25, 1.5),
        particleCount = particleCount.coerceIn(100, 5_000),
        surveyScanTarget = surveyScanTarget.coerceIn(1, 20),
        floorDetectionOverrides = FloorDetectionOverrides.sanitize(floorDetectionOverrides),
    )
}

interface TurnSettingsRepository {
    val settings: Flow<TurnSettings>
    suspend fun update(transform: (TurnSettings) -> TurnSettings)
    suspend fun setDataMode(mode: TurnDataMode)
    suspend fun setBleFeatureEnabled(enabled: Boolean)
}

private val Context.turnSettingsDataStore by preferencesDataStore(name = "turn-settings")

class DataStoreTurnSettingsRepository(context: Context) : TurnSettingsRepository {
    private val dataStore = context.applicationContext.turnSettingsDataStore

    override val settings: Flow<TurnSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }
        .map { fromPreferences(it) }

    override suspend fun update(transform: (TurnSettings) -> TurnSettings) {
        dataStore.edit { preferences ->
            write(preferences, transform(fromPreferences(preferences)).normalized())
        }
    }

    override suspend fun setDataMode(mode: TurnDataMode) = update { it.copy(dataMode = mode) }

    override suspend fun setBleFeatureEnabled(enabled: Boolean) = update {
        it.copy(bleFeatureEnabled = enabled)
    }

    companion object {
    /** Reads settings from DataStore preferences (internal for the round-trip test). */
    internal fun fromPreferences(preferences: Preferences): TurnSettings = TurnSettings(
        dataMode = preferences[Keys.DATA_MODE]
            ?.let { stored -> TurnDataMode.entries.firstOrNull { it.name == stored } }
            ?: TurnDataMode.REAL_DEVICE,
        activeVenueId = preferences[Keys.ACTIVE_VENUE],
        activeFloorId = preferences[Keys.ACTIVE_FLOOR],
        wifiK = preferences[Keys.WIFI_K] ?: 4,
        missingRssiDbm = preferences[Keys.MISSING_RSSI_DBM] ?: -100,
        normalizeDeviceOffset = preferences[Keys.NORMALIZE_DEVICE_OFFSET] ?: false,
        defaultStrideMetres = preferences[Keys.DEFAULT_STRIDE_METRES] ?: 0.73,
        particleCount = preferences[Keys.PARTICLE_COUNT] ?: 600,
        accelerometerFallbackEnabled = preferences[Keys.ACCELEROMETER_FALLBACK] ?: false,
        absoluteRotationVectorEnabled = preferences[Keys.ABSOLUTE_ROTATION_VECTOR] ?: false,
        bleFeatureEnabled = preferences[Keys.BLE_FEATURE_ENABLED] ?: BuildConfig.BLE_DEFAULT_ENABLED,
        darkTheme = preferences[Keys.DARK_THEME] ?: false,
        floorTrackingEnabled = preferences[Keys.FLOOR_TRACKING] ?: true,
        useUncheckedFloorLinks = preferences[Keys.UNCHECKED_FLOOR_LINKS] ?: false,
        stepFreeRouting = preferences[Keys.STEP_FREE_ROUTING] ?: false,
        floorDetectionOverrides = FloorDetectionOverrides.decode(preferences[Keys.FLOOR_DETECTION_OVERRIDES]),
        floorSources = com.turn.fieldtest.core.FloorSources(
            barometer = preferences[Keys.SOURCE_BAROMETER] ?: true, wifi = preferences[Keys.SOURCE_WIFI] ?: true,
            stepCues = preferences[Keys.SOURCE_STEP_CUES] ?: true, liftMotion = preferences[Keys.SOURCE_LIFT_MOTION] ?: false),
        magneticCorrectionsEnabled = preferences[Keys.MAGNETIC_CORRECTIONS] ?: true,
        surveyScanTarget = preferences[Keys.SURVEY_SCAN_TARGET] ?: 6,
        allowTrackingOutsideBuilding = preferences[Keys.ALLOW_OUTSIDE_BUILDING] ?: false,
        showArMapper = preferences[Keys.SHOW_AR_MAPPER] ?: false,
        testerTools = preferences[Keys.TESTER_TOOLS] ?: true,
        mirrorOverrides = com.turn.fieldtest.core.MirroredFrame.decode(preferences[Keys.MIRROR_OVERRIDES]),
        mapNorthOffsets = com.turn.fieldtest.core.MapNorth.decode(preferences[Keys.MAP_NORTH_OFFSETS]),
    ).normalized()

    /** Writes [value] into DataStore preferences (internal for the round-trip test). */
    internal fun write(preferences: androidx.datastore.preferences.core.MutablePreferences, value: TurnSettings) {
        preferences[Keys.DATA_MODE] = value.dataMode.name
        value.activeVenueId?.let { preferences[Keys.ACTIVE_VENUE] = it } ?: preferences.remove(Keys.ACTIVE_VENUE)
        value.activeFloorId?.let { preferences[Keys.ACTIVE_FLOOR] = it } ?: preferences.remove(Keys.ACTIVE_FLOOR)
        preferences[Keys.WIFI_K] = value.wifiK
        preferences[Keys.MISSING_RSSI_DBM] = value.missingRssiDbm
        preferences[Keys.NORMALIZE_DEVICE_OFFSET] = value.normalizeDeviceOffset
        preferences[Keys.DEFAULT_STRIDE_METRES] = value.defaultStrideMetres
        preferences[Keys.PARTICLE_COUNT] = value.particleCount
        preferences[Keys.ACCELEROMETER_FALLBACK] = value.accelerometerFallbackEnabled
        preferences[Keys.ABSOLUTE_ROTATION_VECTOR] = value.absoluteRotationVectorEnabled
        preferences[Keys.BLE_FEATURE_ENABLED] = value.bleFeatureEnabled
        preferences[Keys.DARK_THEME] = value.darkTheme
        preferences[Keys.FLOOR_TRACKING] = value.floorTrackingEnabled
        preferences[Keys.UNCHECKED_FLOOR_LINKS] = value.useUncheckedFloorLinks
        preferences[Keys.STEP_FREE_ROUTING] = value.stepFreeRouting
        FloorDetectionOverrides.encode(value.floorDetectionOverrides).takeIf { it.isNotEmpty() }
            ?.let { preferences[Keys.FLOOR_DETECTION_OVERRIDES] = it } ?: preferences.remove(Keys.FLOOR_DETECTION_OVERRIDES)
        preferences[Keys.SOURCE_BAROMETER] = value.floorSources.barometer
        preferences[Keys.SOURCE_WIFI] = value.floorSources.wifi
        preferences[Keys.SOURCE_STEP_CUES] = value.floorSources.stepCues
        preferences[Keys.SOURCE_LIFT_MOTION] = value.floorSources.liftMotion
        preferences[Keys.MAGNETIC_CORRECTIONS] = value.magneticCorrectionsEnabled
        preferences[Keys.SURVEY_SCAN_TARGET] = value.surveyScanTarget
        preferences[Keys.ALLOW_OUTSIDE_BUILDING] = value.allowTrackingOutsideBuilding
        preferences[Keys.SHOW_AR_MAPPER] = value.showArMapper
        preferences[Keys.TESTER_TOOLS] = value.testerTools
        preferences[Keys.MIRROR_OVERRIDES] = com.turn.fieldtest.core.MirroredFrame.encode(value.mirrorOverrides)
        preferences[Keys.MAP_NORTH_OFFSETS] = com.turn.fieldtest.core.MapNorth.encode(value.mapNorthOffsets)
    }

    private object Keys {
        val DATA_MODE = stringPreferencesKey("data_mode")
        val ACTIVE_VENUE = stringPreferencesKey("active_venue_id")
        val ACTIVE_FLOOR = stringPreferencesKey("active_floor_id")
        val WIFI_K = intPreferencesKey("wifi_k")
        val MISSING_RSSI_DBM = intPreferencesKey("missing_rssi_dbm")
        val NORMALIZE_DEVICE_OFFSET = booleanPreferencesKey("normalize_device_offset")
        val DEFAULT_STRIDE_METRES = doublePreferencesKey("default_stride_metres")
        val PARTICLE_COUNT = intPreferencesKey("particle_count")
        val ACCELEROMETER_FALLBACK = booleanPreferencesKey("accelerometer_fallback")
        val ABSOLUTE_ROTATION_VECTOR = booleanPreferencesKey("absolute_rotation_vector")
        val BLE_FEATURE_ENABLED = booleanPreferencesKey("ble_feature_enabled")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val FLOOR_TRACKING = booleanPreferencesKey("floor_tracking_enabled")
        val UNCHECKED_FLOOR_LINKS = booleanPreferencesKey("use_unchecked_floor_links")
        val STEP_FREE_ROUTING = booleanPreferencesKey("step_free_routing")
        val FLOOR_DETECTION_OVERRIDES = stringPreferencesKey("floor_detection_overrides")
        val SOURCE_BAROMETER = booleanPreferencesKey("floor_source_barometer")
        val SOURCE_WIFI = booleanPreferencesKey("floor_source_wifi")
        val SOURCE_STEP_CUES = booleanPreferencesKey("floor_source_step_cues")
        val SOURCE_LIFT_MOTION = booleanPreferencesKey("floor_source_lift_motion")
        val MAGNETIC_CORRECTIONS = booleanPreferencesKey("magnetic_corrections")
        val SURVEY_SCAN_TARGET = intPreferencesKey("survey_scan_target")
        val ALLOW_OUTSIDE_BUILDING = booleanPreferencesKey("allow_tracking_outside_building")
        val SHOW_AR_MAPPER = booleanPreferencesKey("show_ar_mapper")
        val TESTER_TOOLS = booleanPreferencesKey("tester_tools")
        val MIRROR_OVERRIDES = stringSetPreferencesKey("mirror_overrides")
        val MAP_NORTH_OFFSETS = stringSetPreferencesKey("map_north_offsets")
    }
}
}
