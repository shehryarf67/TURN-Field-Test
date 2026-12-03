package com.turn.fieldtest.platform.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

enum class TurnCapability {
    WIFI_SCAN,
    PDR_MOTION,
    QR_CAMERA,
    BLE_SCAN,
}

/**
 * Central, version-aware runtime-permission contract. BLE returns no permissions while it is
 * disabled or has no registered beacon, so normal TURN workflows never prompt for Bluetooth.
 */
object TurnPermissionPolicy {
    fun requiredPermissions(
        capability: TurnCapability,
        sdkInt: Int = Build.VERSION.SDK_INT,
        bleFeatureEnabled: Boolean = false,
        registeredBeaconCount: Int = 0,
    ): Set<String> = when (capability) {
        TurnCapability.WIFI_SCAN -> buildSet {
            // Wi-Fi fingerprints are used to derive physical location. Fine location remains an
            // intentional requirement and neverForLocation must not be declared.
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
        }

        TurnCapability.PDR_MOTION -> if (sdkInt >= Build.VERSION_CODES.Q) {
            setOf(Manifest.permission.ACTIVITY_RECOGNITION)
        } else emptySet()

        TurnCapability.QR_CAMERA -> setOf(Manifest.permission.CAMERA)

        TurnCapability.BLE_SCAN -> when {
            !bleFeatureEnabled || registeredBeaconCount <= 0 -> emptySet()
            sdkInt >= Build.VERSION_CODES.S -> setOf(Manifest.permission.BLUETOOTH_SCAN)
            else -> setOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        }
    }
}

/** Which card asked for a permission, so its denial is explained on that card. */
enum class PermissionSource { NAVIGATION, SURVEY, DIAGNOSTICS, SETTINGS }

/**
 * A denied permission (or Location turned off) explained on the card the user tapped. [openSettings] offers "Open app
 * settings" (Android no longer asks); [turnOnLocation] offers "Turn on Location".
 */
data class PermissionNotice(val source: PermissionSource, val text: String, val openSettings: Boolean = false, val turnOnLocation: Boolean = false)

/** One row of Settings → Permissions: what it is for and its real status now. */
data class PermissionStatusRow(val label: String, val detail: String, val ok: Boolean)

/** Plain explanations of permission problems; pure so they can be tested. */
object PermissionText {
    private const val BLOCKED = " Android won't ask again: tap Open app settings → Permissions."

    /** Why Wi-Fi scanning cannot start with [missing] permissions; [blocked] when Android will not show the dialog again. */
    fun wifiDenied(missing: Set<String>, blocked: Boolean): String {
        val fine = Manifest.permission.ACCESS_FINE_LOCATION in missing
        val coarse = Manifest.permission.ACCESS_COARSE_LOCATION in missing
        val nearby = Manifest.permission.NEARBY_WIFI_DEVICES in missing
        val text = when {
            fine && !coarse -> "TURN only got Approximate location. Wi-Fi scans need Precise location: allow Location again and choose Precise."
            fine || coarse -> "Allow Location and choose Precise: Android treats Wi-Fi scans as location, so TURN cannot scan without it."
            nearby -> "Allow Nearby devices so TURN can scan Wi-Fi."
            else -> "Wi-Fi permissions were not granted."
        }
        val settingsHint = if (fine && !coarse) " Android won't ask again: tap Open app settings → Permissions → Location and turn on Use precise location."
            else BLOCKED
        return text + if (blocked) settingsHint else ""
    }

    fun motionDenied(blocked: Boolean): String =
        "Allow Physical activity so TURN can count your steps." + if (blocked) BLOCKED else ""

    const val LOCATION_OFF = "Location is turned off on this phone. Android only gives apps Wi-Fi scans while Location is on."

    /** Settings → Permissions rows from what is [granted] now, on [sdkInt], with Location services [locationOn]. */
    fun rows(granted: (String) -> Boolean, sdkInt: Int, locationOn: Boolean): List<PermissionStatusRow> = buildList {
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(PermissionStatusRow("Location", when {
            fine -> "Precise · allowed"
            coarse -> "Approximate only · choose Precise for Wi-Fi scans"
            else -> "Not allowed · needed to read Wi-Fi scans"
        }, fine))
        add(PermissionStatusRow("Location services", if (locationOn) "On" else "Off · Wi-Fi scans need it on", locationOn))
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val nearby = granted(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(PermissionStatusRow("Nearby Wi-Fi", if (nearby) "Allowed" else "Not allowed · needed to scan Wi-Fi", nearby))
        }
        if (sdkInt >= Build.VERSION_CODES.Q) {
            val activity = granted(Manifest.permission.ACTIVITY_RECOGNITION)
            add(PermissionStatusRow("Physical activity", if (activity) "Allowed" else "Not allowed · needed to count steps", activity))
        }
        val camera = granted(Manifest.permission.CAMERA)
        add(PermissionStatusRow("Camera", if (camera) "Allowed" else "Asked when you map with the camera or scan a QR code", camera))
        add(PermissionStatusRow("Bluetooth scan", "Not asked · Bluetooth beacons are off", false))
    }
}

class TurnPermissionChecker(private val context: Context) {
    fun missingPermissions(
        capability: TurnCapability,
        bleFeatureEnabled: Boolean = false,
        registeredBeaconCount: Int = 0,
    ): Set<String> = TurnPermissionPolicy.requiredPermissions(
        capability = capability,
        bleFeatureEnabled = bleFeatureEnabled,
        registeredBeaconCount = registeredBeaconCount,
    ).filterTo(linkedSetOf()) { permission ->
        ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
    }

    fun isGranted(
        capability: TurnCapability,
        bleFeatureEnabled: Boolean = false,
        registeredBeaconCount: Int = 0,
    ): Boolean = missingPermissions(capability, bleFeatureEnabled, registeredBeaconCount).isEmpty()
}
