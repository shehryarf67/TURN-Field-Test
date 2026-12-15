package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import com.turn.fieldtest.core.BarometerHealth
import com.turn.fieldtest.core.FloorState
import kotlin.math.roundToInt

/** Shown when a multi-floor session starts on a phone without a (switched-on) barometer. */
const val NO_BAROMETER_NOTICE = "No barometer: floors change by Wi-Fi (and stairs/lift cues)"

/** One floor of a multi-floor session, for the checkpoint floor chips and their coordinate bounds. */
data class SessionFloorUi(val id: String, val name: String, val level: Int, val widthMetres: Double, val heightMetres: Double)

/**
 * The confirmed floor of a multi-floor session as the screens show it (plan Step 9). Null in single-floor sessions,
 * so every screen then renders exactly as before.
 */
data class LiveFloorUi(
    val floorId: String,
    val floorName: String,
    val level: Int,
    val confidence: Double,
    val state: FloorState,
    val barometer: BarometerHealth,
    val announcedAtEpochMillis: Long?,
    val sessionFloors: List<SessionFloorUi>,
    val startFloorId: String,
    /** What caused the last floor change ("Barometer", "Wi-Fi", …), for testing each floor source; null before any change. */
    val detectedBy: String? = null,
)

/** The destination chosen during a live session, kept by id and floor so a floor swap does not lose its name. */
data class LiveDestination(val id: String, val floorId: String, val name: String)

/** The fused trail and Wi-Fi fixes of one floor, in that floor's frame. */
data class FloorTrails(val fused: List<Offset> = emptyList(), val wifi: List<Offset> = emptyList())

/** Headline while turn instructions wait for a fresh estimate on a confirmed floor; the destination stays selected. */
const val FINDING_POSITION_TEXT = "Finding your position…"
/** An estimate older than this (seconds) gives no turn instructions (the pill already says "Signal lost"). */
const val GUIDANCE_FRESH_SECONDS = 20L

/**
 * Turn instructions only from a fresh estimate ([ageSeconds]) on a confirmed floor, never from a last-known position
 * kept while the confirmed floor has no estimate of its own.
 */
fun guidanceReady(initialized: Boolean, ageSeconds: Long?, floor: LiveFloorUi?, lastKnown: Boolean): Boolean =
    initialized && !lastKnown && ageSeconds != null && ageSeconds <= GUIDANCE_FRESH_SECONDS &&
        (floor == null || floor.state == FloorState.CONFIRMED)

/** The position shown for the confirmed floor: its own estimate, else the last known one (marked), else lost. */
sealed interface ConfirmedFloorEstimate {
    data class OnFloor(val summary: com.turn.fieldtest.core.ParticleSummary) : ConfirmedFloorEstimate
    /** The cloud is elsewhere: keep the last position on this floor, marked as last known. Never another floor's. */
    data object LastKnown : ConfirmedFloorEstimate
    data object Lost : ConfirmedFloorEstimate
}

fun confirmedFloorEstimate(filter: com.turn.fieldtest.core.ParticleFilter, floorId: String): ConfirmedFloorEstimate =
    filter.summary(floorId)?.let { ConfirmedFloorEstimate.OnFloor(it) }
        ?: if (filter.summary() != null) ConfirmedFloorEstimate.LastKnown else ConfirmedFloorEstimate.Lost

const val FLOOR_BANNER_MILLIS = 6_000L
private const val ANNOUNCE_VOTE = 0.8

private fun percent(value: Double) = (value.coerceIn(0.0, 1.0) * 100).roundToInt()

/** Chip text: "Floor 4 · 92%", "Changing floor…" or "Floor uncertain". */
/** [testerTools] off: plain floor name, no vote percentage. */
fun floorChipText(floor: LiveFloorUi, testerTools: Boolean = true): String = when (floor.state) {
    FloorState.CHANGING -> "Changing floor…"
    FloorState.UNCERTAIN -> "Floor uncertain"
    FloorState.CONFIRMED -> if (testerTools) "${floor.floorName} · ${percent(floor.confidence)}%" else floor.floorName
}

/** Banner text after a change or while uncertain (the Relocalize action is a separate button). */
fun floorBannerText(floor: LiveFloorUi, testerTools: Boolean = true): String = when {
    floor.state == FloorState.UNCERTAIN -> "Not sure which floor"
    floor.confidence >= ANNOUNCE_VOTE -> "You're on ${floor.floorName}" + (floor.detectedBy?.takeIf { testerTools }?.let { " · detected by $it" } ?: "")
    else -> "Probably on ${floor.floorName} · Not right?"
}

/** Whether the banner offers Relocalize: when the floor is uncertain or only probable. */
fun floorBannerOffersRelocalize(floor: LiveFloorUi): Boolean =
    floor.state == FloorState.UNCERTAIN || floor.confidence < ANNOUNCE_VOTE

/** The banner shows for [FLOOR_BANNER_MILLIS] after a change, and stays up while the floor is uncertain. */
fun floorBannerVisible(floor: LiveFloorUi?, nowEpochMillis: Long): Boolean {
    if (floor == null) return false
    if (floor.state == FloorState.UNCERTAIN) return true
    val at = floor.announcedAtEpochMillis ?: return false
    return nowEpochMillis - at in 0 until FLOOR_BANNER_MILLIS
}

/** Full-screen header suffix: " · floor 92%". */
fun fullscreenFloorSuffix(floor: LiveFloorUi?, testerTools: Boolean = true): String = floor?.takeIf { testerTools }?.let { " · floor ${percent(it.confidence)}%" } ?: ""

/** "Barometer: ready / not on this phone / no recent readings". */
fun barometerStatusText(health: BarometerHealth): String = "Barometer: " + when (health) {
    BarometerHealth.OK -> "ready"
    BarometerHealth.UNAVAILABLE -> "not on this phone"
    BarometerHealth.STALE -> "no recent readings"
}

/** Wi-Fi status while a match for another floor waits for confirmation. */
fun wifiSuggestsFloorText(floorName: String) = "Wi-Fi suggests $floorName · waiting for more evidence"

/**
 * Which floor the display should show after a decision: always the confirmed floor (invariant I3). Returns null
 * when the display already shows it, so nothing is reloaded.
 */
fun floorToFollow(displayedFloorId: String?, confirmedFloorId: String): String? =
    confirmedFloorId.takeIf { it != displayedFloorId }

/** Whether the live position dot belongs on the displayed floor (single-floor sessions always draw it). */
fun positionOnDisplayedFloor(tracking: LiveFloorUi?, liveFloorId: String?, displayedFloorId: String?): Boolean =
    tracking == null || liveFloorId == null || liveFloorId == displayedFloorId

/**
 * Default floor for the next checkpoint: the previous checkpoint's floor if it is in the session, else the
 * session's start floor; never the displayed floor (so floor accuracy cannot confirm itself).
 */
fun defaultCheckpointFloor(previousCheckpointFloorId: String?, sessionFloorIds: Collection<String>, startFloorId: String): String =
    previousCheckpointFloorId?.takeIf { it in sessionFloorIds } ?: startFloorId

/** Appends [point] unless it repeats the last one, keeping at most [max] points. */
fun appendTrailPoint(trail: List<Offset>, point: Offset, max: Int): List<Offset> =
    if (trail.lastOrNull() == point) trail else (trail + point).takeLast(max)

/** First ~10 s of a live session: check that the arrow follows the phone's turns. */
const val HEADING_CHECK_HINT = "Turn on the spot: the arrow should turn the same way. If not, use Mirror left/right."
const val HEADING_CHECK_SECONDS = 10L
fun headingCheckHintVisible(startedAtEpochMillis: Long?, nowEpochMillis: Long): Boolean =
    startedAtEpochMillis != null && nowEpochMillis - startedAtEpochMillis in 0 until HEADING_CHECK_SECONDS * 1000

/** Guidance headline while a stairs/lift cue waits for Wi-Fi to confirm the floor (no barometer). */
const val CLIMBING_STAIRS_TEXT = "Climbing stairs… confirming floor by Wi-Fi"
/** Guidance headline while the floor-change hold keeps the dot at the stairs or lift. */
const val AT_STAIRS_TEXT = "At the stairs · checking floor…"

/** One "Did you change floors?" button: "Up to C-F4" and the floor it picks. */
data class FloorPromptOption(val label: String, val floorId: String)
data class FloorPromptUi(val options: List<FloorPromptOption>)

/**
 * The prompt's buttons: only the floors the link connects, "Up to …" above the current level and "Down to …" below,
 * in the cue direction ([preferUp] false puts Down first; null or true puts Up first).
 */
fun floorPromptOptions(targets: List<String>, currentLevel: Int, levels: Map<String, Int>, name: (String) -> String,
    preferUp: Boolean?): FloorPromptUi {
    val up = targets.filter { (levels[it] ?: currentLevel) > currentLevel }.minByOrNull { levels.getValue(it) }
    val down = targets.filter { (levels[it] ?: currentLevel) < currentLevel }.maxByOrNull { levels.getValue(it) }
    val options = listOfNotNull(up?.let { FloorPromptOption("Up to ${name(it)}", it) }, down?.let { FloorPromptOption("Down to ${name(it)}", it) })
    return FloorPromptUi(if (preferUp == false) options.reversed() else options)
}

/** The latest fresh Wi-Fi match: where it puts the user, on the floor Wi-Fi voted for. */
data class WifiGhost(val floorId: String, val position: Offset, val atEpochMillis: Long)
/** The Wi-Fi marker fades after this long without a fresh scan. */
const val WIFI_GHOST_MILLIS = 20_000L
/** Drawn only on the displayed floor, while fresh, with "Show Wi-Fi estimate" on. */
fun wifiGhostVisible(ghost: WifiGhost?, displayedFloorId: String?, nowEpochMillis: Long, show: Boolean): Boolean =
    show && ghost != null && ghost.floorId == displayedFloorId && nowEpochMillis - ghost.atEpochMillis in 0 until WIFI_GHOST_MILLIS
/** "Wi-Fi thinks you're on F4" when the fresh Wi-Fi floor differs from the displayed floor. */
fun wifiThinksText(ghost: WifiGhost?, displayedFloorId: String?, nowEpochMillis: Long, name: (String) -> String): String? =
    ghost?.takeIf { it.floorId != displayedFloorId && nowEpochMillis - it.atEpochMillis in 0 until WIFI_GHOST_MILLIS }
        ?.let { "Wi-Fi thinks you're on ${name(it.floorId)}" }

/** "Viewing F4 · tracking says F3. Tap the map to set your position here." */
fun viewingFloorBannerText(viewingName: String, trackedName: String) =
    "Viewing $viewingName · tracking says $trackedName. Tap the map to set your position here."

/**
 * Which floor the display should load during a multi-floor session: the tracked (confirmed) floor, unless the user is
 * deliberately [viewingFloorId] another one. Null when the display already shows the right floor.
 */
fun liveFloorToShow(displayedFloorId: String?, confirmedFloorId: String, viewingFloorId: String?): String? =
    (viewingFloorId ?: confirmedFloorId).takeIf { it != displayedFloorId }
