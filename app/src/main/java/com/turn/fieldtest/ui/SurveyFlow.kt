package com.turn.fieldtest.ui

/** Spots recorded on one floor of the open building, for "C-F3: 5/5 spots recorded" and the building summary. */
data class FloorSurveyProgress(val floorId: String, val floorName: String, val level: Int, val recorded: Int, val spots: Int) {
    val done: Boolean get() = spots > 0 && recorded >= spots
    fun text(): String = "$floorName: $recorded/$spots spots recorded"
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

/** Spots per floor of the quick floor survey. */
const val QUICK_SURVEY_SPOTS = 5

/** Automatic mapper landing spots ("Stairs landing, C-F3 (1)", "Lift landing, …"): landings, not survey spots. */
fun isLandingName(name: String): Boolean = name.trim().let { it.startsWith("Stairs landing", true) || it.startsWith("Lift landing", true) }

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

/** The nearest spot not recorded yet, so the walk between spots stays short; null when every spot is recorded. */
fun <T> nextSurveySpot(spots: List<T>, recorded: Set<T>, from: T?, distance: (T, T) -> Float): T? =
    spots.filter { it !in recorded && it != from }.minByOrNull { p -> from?.let { distance(it, p) } ?: 0f }
