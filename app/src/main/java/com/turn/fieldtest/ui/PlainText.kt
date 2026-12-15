package com.turn.fieldtest.ui

import com.turn.fieldtest.platform.wifi.WifiScanIssue
import kotlin.math.roundToInt

/** What the live screens say about Wi-Fi trouble, in plain words (Diagnostics keeps the technical text). */
internal enum class WifiNoticeAction { NONE, TURN_ON_WIFI, OPEN_LOCATION_SETTINGS, OPEN_APP_SETTINGS }

internal data class WifiNotice(val title: String, val text: String, val action: WifiNoticeAction = WifiNoticeAction.NONE)

/** The plain notice for a scan problem, or null when it is not worth showing the user (nothing for them to do). */
internal fun wifiNotice(issue: WifiScanIssue?): WifiNotice? = when (issue) {
    null -> null
    WifiScanIssue.WIFI_DISABLED -> WifiNotice("Wi-Fi is off", "TURN needs Wi-Fi switched on to find where you are. You don't have to join a network.",
        WifiNoticeAction.TURN_ON_WIFI)
    WifiScanIssue.LOCATION_SERVICES_DISABLED -> WifiNotice("Location is off", "Android only lets apps scan Wi-Fi while Location is on.",
        WifiNoticeAction.OPEN_LOCATION_SETTINGS)
    WifiScanIssue.PERMISSION_DENIED, WifiScanIssue.SECURITY_EXCEPTION -> WifiNotice("Permission needed",
        "TURN isn't allowed to look for Wi-Fi networks. Allow Location for TURN in the app settings.", WifiNoticeAction.OPEN_APP_SETTINGS)
    WifiScanIssue.REQUEST_REJECTED_OR_THROTTLED, WifiScanIssue.CLIENT_RATE_LIMITED -> WifiNotice("Waiting for the next Wi-Fi scan",
        "Android only allows a few scans a minute. Keep walking; your position updates when the next scan arrives.")
    WifiScanIssue.SCANNER_NOT_STARTED -> WifiNotice("Wi-Fi isn't ready yet", "Bring TURN to the front and try again in a moment.")
    WifiScanIssue.HARDWARE_OR_API_FAILURE -> WifiNotice("Wi-Fi scan failed", "Your phone couldn't scan for Wi-Fi just now. Try again in a moment.")
    WifiScanIssue.NO_ACCESS_POINTS -> WifiNotice("No Wi-Fi networks found", "Your phone found no Wi-Fi networks here. Move a little and it will try again.")
}

/** How sure the live position is, as a level the screens turn into advice (never matched on message text). */
internal enum class NavigationConfidence { STOPPED, POSITION_UNAVAILABLE, HEADING_UNAVAILABLE, HEADING_STALE, ESTIMATE_OLD, TRACKING, LOW }

/** The short status line (also used by the research view and tests). */
internal fun NavigationConfidence.technicalText(ageSeconds: Long?): String = when (this) {
    NavigationConfidence.STOPPED -> "Stopped"
    NavigationConfidence.POSITION_UNAVAILABLE -> "Position unavailable"
    NavigationConfidence.HEADING_UNAVAILABLE -> "Heading unavailable · movement paused"
    NavigationConfidence.HEADING_STALE -> "Heading stale · movement paused"
    NavigationConfidence.ESTIMATE_OLD -> "Last estimate ${ageSeconds ?: 0}s ago"
    NavigationConfidence.TRACKING -> "Tracking"
    NavigationConfidence.LOW -> "Low confidence"
}

/** Friendly advice for the banner, full screen and sheet. */
internal fun NavigationConfidence.advice(): String = when (this) {
    NavigationConfidence.STOPPED -> "Navigation stopped"
    NavigationConfidence.POSITION_UNAVAILABLE -> "Finding where you are…"
    NavigationConfidence.HEADING_UNAVAILABLE, NavigationConfidence.HEADING_STALE -> "Hold the phone still for a moment"
    NavigationConfidence.ESTIMATE_OLD -> "Lost your position. Walk a few steps or tap Find me again"
    NavigationConfidence.TRACKING -> "Tracking well"
    NavigationConfidence.LOW -> "Walk a few steps to improve your position"
}

/** Spoken summary of the map for screen readers: "You are near C-307, 12 m to Stairs 1". */
internal fun mapStateDescription(nearName: String?, destinationName: String?, remainingMetres: Double?): String? {
    val parts = listOfNotNull(
        nearName?.let { "You are near $it" },
        if (destinationName != null && remainingMetres != null) "${remainingMetres.coerceAtLeast(0.0).roundToInt()} m to $destinationName"
        else destinationName?.let { "Going to $it" },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
}
