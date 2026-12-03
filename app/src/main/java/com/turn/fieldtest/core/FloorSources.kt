package com.turn.fieldtest.core

/**
 * Which floor-detection sources a multi-floor session may use, so each can be tested on its own. Snapshotted at Live
 * locate start (never changed mid-session) and written into the session's CONFIG floor event when not the default. The
 * default (everything on except the experimental, untuned lift motion) is today's behaviour.
 *
 * - [barometer]: air-pressure height events. Off makes the session behave as a phone without a barometer.
 * - [wifi]: Wi-Fi may move you to another floor (cross-floor relocalisation and reweighting). Off keeps Wi-Fi
 *   correcting your position within the current floor only.
 * - [stepCues]: stairs and lift dwell cues (step and pause patterns in a link), used whenever the barometer is
 *   missing, unhealthy or switched off.
 * - [liftMotion]: accelerometer lift rides; a low-confidence cue without the barometer, a logged check with it. Off by
 *   default (experimental): turn it on for the per-source test runs.
 */
data class FloorSources(
    val barometer: Boolean = true,
    val wifi: Boolean = true,
    val stepCues: Boolean = true,
    val liftMotion: Boolean = false,
) {
    /** True when no source can change the floor: floors then change only by manual relocalisation. */
    val noneOn: Boolean get() = !barometer && !wifi && !stepCues && !liftMotion

    /** "barometer=on, wifi=off, cues=on, lift=on" for the CONFIG event and recordings. */
    fun describe(): String = listOf("barometer" to barometer, "wifi" to wifi, "cues" to stepCues, "lift" to liftMotion)
        .joinToString(", ") { (k, v) -> "$k=${if (v) "on" else "off"}" }

    companion object {
        /** Today's behaviour: barometer, Wi-Fi and cues on, lift motion off. */
        val DEFAULT = FloorSources()
    }
}

/** What moved the floor, for the "Now on F3 · detected by Barometer" banner and the floor-change log. */
enum class FloorChangeSource(val label: String) {
    BAROMETER("Barometer"),
    /** A confident barometric storey change taken through the nearest link because no particle was in one. */
    BAROMETER_NEAREST_LINK("Barometer (nearest link)"),
    /** No barometer: two fresh Wi-Fi scans clearly on another floor, taken through the nearest link. */
    WIFI_NEAREST_LINK("Wi-Fi (nearest link)"),
    /** No barometer: a stairs or lift cue plus one agreeing Wi-Fi scan, through the nearest link. */
    WIFI_CUE_NEAREST_LINK("Stairs/lift cue + Wi-Fi (nearest link)"),
    WIFI_ROUTE_NEAREST_LINK("Route + Wi-Fi (nearest link)"),
    /** "I'm on <floor>" picked by the user while navigating. */
    MANUAL("Manual"),
    MANUAL_PROMPT("Manual (prompt)"),
    MANUAL_FLOOR_POSITION("Manual floor + position"),
    WIFI("Wi-Fi"),
    STEP_CUES("Step cues"),
    LIFT_MOTION("Lift motion"),
    RELOCALIZE("Relocalise"),
}
