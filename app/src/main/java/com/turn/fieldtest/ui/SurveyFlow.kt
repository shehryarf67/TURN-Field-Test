package com.turn.fieldtest.ui

/** Spots recorded on one floor of the open building, for "C-F3: 5/5 spots recorded" and the building summary. */
data class FloorSurveyProgress(val floorId: String, val floorName: String, val level: Int, val recorded: Int, val spots: Int,
    /** Optional spots (landings, mapper anchors) recorded as well; they never count towards [spots]. */
    val optionalRecorded: Int = 0) {
    val done: Boolean get() = spots > 0 && recorded >= spots
    /** "C-F3: 5/5 spots recorded (+2 optional)". */
    fun text(): String = "$floorName: $recorded/$spots spots recorded" + if (optionalRecorded > 0) " (+$optionalRecorded optional)" else ""
}

/**
 * Progress over required spots only, from the floor's spots ([name] and [notes] of each) and which are [recorded].
 */
fun <T> floorSurveyProgress(floorId: String, floorName: String, level: Int, spots: List<T>, recorded: (T) -> Boolean,
    name: (T) -> String, notes: (T) -> String? = { null }): FloorSurveyProgress {
    val (optional, required) = spots.partition { isOptionalSpot(name(it), notes(it)) }
    return FloorSurveyProgress(floorId, floorName, level, required.count(recorded), required.size, optional.count(recorded))
}

/** "4 of 7 floors fully recorded · 23/35 spots", or null with no spots anywhere. */
fun buildingSurveySummary(floors: List<FloorSurveyProgress>): String? {
    if (floors.none { it.spots > 0 }) return null
    val done = floors.count { it.done }
    val all = done == floors.size
    return if (all) "Every floor recorded · ${floors.sumOf { it.recorded }} spots on ${floors.size} floors"
        else "$done of ${floors.size} floors fully recorded · ${floors.sumOf { it.recorded }}/${floors.sumOf { it.spots }} spots"
}

/**
 * What the Wi-Fi survey shows while it waits for the next scan: between scans, turn a quarter turn (your body blocks
 * signals); a long wait means Android's 4-scans-per-2-minutes budget is used up.
 */
fun surveyWaitText(seconds: Long, done: Int, target: Int): String = when {
    done <= 0 -> "Hold the phone normally · first scan in ${seconds}s"
    // People walk the corridor both ways: the second half of the scans faces the other way.
    target > 1 && done == surveyTurnAroundAt(target) -> "Turn around to face the other way · next scan in ${seconds}s ($done of $target done)"
    seconds > 20 -> "Android allows 4 scans every 2 minutes · next scan in ${seconds}s ($done of $target done)"
    else -> "Turn a quarter turn · next scan in ${seconds}s ($done of $target done)"
}

/**
 * The session Begin collection resumes for [point]: its latest real-device session when that one is partly recorded
 * (PARTIAL, or COLLECTING left over from an interrupted run), recorded on this phone model, and the spot has not moved
 * since. Null starts a new one (a different phone never mixes its scans into another phone's session).
 */
fun surveySessionToResume(sessions: List<com.turn.fieldtest.data.local.SurveySessionEntity>,
    point: com.turn.fieldtest.data.local.ReferencePointEntity, manufacturer: String, model: String): com.turn.fieldtest.data.local.SurveySessionEntity? =
    sessions.filter { it.referencePointId == point.id && it.floorId == point.floorId && it.dataMode == "REAL_DEVICE" }
        .maxByOrNull { it.startedAtEpochMillis }
        ?.takeIf { it.completionStatus in setOf("PARTIAL", "COLLECTING") && it.knownXMetres == point.xMetres && it.knownYMetres == point.yMetres &&
            it.deviceManufacturer == manufacturer && it.deviceModel == model }

/** Scans after which the survey asks you to turn around: half the target, rounded up (8 -> after 4, 6 -> after 3). */
fun surveyTurnAroundAt(target: Int): Int = (target + 1) / 2

/** Median RSSI at or above this marks a strong access point in a spot's quality line. */
const val STRONG_AP_DBM = -75.0

/** "6 scans · 23 access points · 9 strong (≥ -75 dBm)": whether a spot's Wi-Fi data is good. */
fun surveySpotQualityText(scans: Int, accessPoints: Int, strong: Int): String =
    "$scans ${if (scans == 1) "scan" else "scans"} · $accessPoints access ${if (accessPoints == 1) "point" else "points"} · $strong strong (≥ -75 dBm)"

/** Required spots per floor of the quick floor survey (enough for position, not only the floor). */
const val QUICK_SURVEY_SPOTS = 15

/** Minimum spacing between quick-survey spots, metres. */
const val QUICK_SURVEY_SPACING_METRES = 4.0

/** Automatic mapper landing spots ("Stairs landing, C-F3 (1)", "Lift landing, …"): landings, not survey spots. */
fun isLandingName(name: String): Boolean = name.trim().let { it.startsWith("Stairs landing", true) || it.startsWith("Lift landing", true) }

private val MAPPER_ANCHOR_NAME = Regex("Anchor-\\d+")

/**
 * Spots that help but are not part of a floor's survey: automatic stair and lift landings, and mapper manual anchors
 * ("Anchor-3", notes "Mapper manual anchor; …"). They never count towards "5/5" or the quick survey's 5.
 */
fun isOptionalSpot(name: String, notes: String? = null): Boolean =
    isLandingName(name) || MAPPER_ANCHOR_NAME.matches(name.trim()) || notes?.trim()?.startsWith("Mapper manual anchor", true) == true

/** Per C block floor result of "Apply to all C block floors". */
data class QuickSurveyFloorOutcome(val floorName: String, val added: Int = 0, val alreadyHad: Int = 0, val skipped: String? = null,
    /** Spots the floor still needed; when fewer were [added], the text says "only N fit on this floor". */
    val wanted: Int = 0)

/** "Quick survey: C-F3 added 3 · C-F4 already had 5 · C-B1 skipped: no walkable map" (required spots only). */
fun quickSurveyOutcomeText(outcomes: List<QuickSurveyFloorOutcome>): String {
    if (outcomes.isEmpty()) return "No C block floors found in this building"
    val added = outcomes.sumOf { it.added }
    val parts = outcomes.joinToString(" · ") { o -> when {
        o.skipped != null -> "${o.floorName} skipped: ${o.skipped}"
        o.added > 0 -> "${o.floorName} added ${o.added}" + (if (o.alreadyHad > 0) " (had ${o.alreadyHad})" else "") +
            if (o.wanted > o.added) ", only ${o.alreadyHad + o.added} fit on this floor" else ""
        else -> "${o.floorName} already had ${o.alreadyHad}"
    } }
    return (if (added == 0) "Quick survey: nothing added · " else "Quick survey: $added spots added · ") + parts
}

/**
 * Stairs and lift positions on [floorId]: saved link ends first (stairs, then lifts), then mapper landing spots, without
 * near-duplicates.
 */
fun quickSurveyLandings(floorId: String, links: List<com.turn.fieldtest.data.repository.FloorConnector>,
    landingSpots: List<com.turn.fieldtest.core.MetricPoint>): List<com.turn.fieldtest.core.MetricPoint> {
    val ends = links.sortedBy { it.kind.ordinal }.mapNotNull { c -> when (floorId) {
        c.entity.fromFloorId -> com.turn.fieldtest.core.MetricPoint(c.entity.fromXMetres, c.entity.fromYMetres)
        c.entity.toFloorId -> com.turn.fieldtest.core.MetricPoint(c.entity.toXMetres, c.entity.toYMetres)
        else -> null
    } }
    val out = mutableListOf<com.turn.fieldtest.core.MetricPoint>()
    (ends + landingSpots).forEach { p -> if (out.none { it.distanceTo(p) < 1.0 }) out += p }
    return out
}

/**
 * The nearest spot not recorded yet, so the walk between spots stays short; required spots come before [optional]
 * ones. Null when every spot is recorded.
 */
fun <T> nextSurveySpot(spots: List<T>, recorded: Set<T>, from: T?, optional: (T) -> Boolean = { false }, distance: (T, T) -> Float): T? {
    val left = spots.filter { it !in recorded && it != from }
    val pool = left.filterNot(optional).ifEmpty { left }
    return pool.minByOrNull { p -> from?.let { distance(it, p) } ?: 0f }
}
