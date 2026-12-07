package com.turn.fieldtest.core

/**
 * While the cloud is healthy, a Wi-Fi match that would move it far away (another floor, across a mapped wall, or beyond
 * [jumpMetres]) is allowed to relocalise only when [needed] consecutive scans agree on where it points (same floor,
 * within [agreeMetres]). One odd scan in a long corridor then reweights instead of teleporting the dot. A cloud that
 * is already unsure ([healthyUncertaintyMetres]), a lost filter, or a relocalisation the user asked for is never held.
 */
class WifiRelocalizationGate(
    private val needed: Int = 2,
    private val agreeMetres: Double = 6.0,
    private val jumpMetres: Double = 6.0,
    private val healthyUncertaintyMetres: Double = 8.0,
    /** Below this match confidence a far scan never counts toward re-centring (and breaks the streak). */
    private val minimumConfidence: Double = 0.4,
) {
    private var lastFloor: String? = null
    private var lastPoint: MetricPoint? = null
    private var agreeing = 0
    private var previousConfident: Pair<String, MetricPoint>? = null

    /**
     * What a fresh Wi-Fi [match] may do to the cloud summarised by [cloud]:
     * - [WifiGateDecision.CORRECT]: the usual correction (reweight plus injection; relocalises a lost or unsure cloud).
     * - [WifiGateDecision.HOLD]: far from a healthy cloud and not yet confirmed; reweight only (one bad scan never jumps).
     * - [WifiGateDecision.RECENTRE]: [needed] confident scans in a row agree on a spot more than [jumpMetres] away on the
     *   cloud's floor; re-centre most of the cloud there ([ParticleFilter.recentreOnWifi]). On another floor this is
     *   CORRECT (the floor coordinator gates that jump).
     * - [WifiGateDecision.IGNORE]: [stationary] and the fix is not confident and consistent with the previous one, so the
     *   dot of someone standing still is not nudged around by scan noise.
     */
    fun decide(
        match: WifiMatchResult, cloud: ParticleSummary?, userRequested: Boolean = false,
        stationary: Boolean = false, geometry: MapFloor? = null,
    ): WifiGateDecision {
        val floor = match.estimatedFloorId
        val point = match.estimatedPosition
        val map = geometry?.takeIf { it.id == floor }
        fun agrees(a: MetricPoint, b: MetricPoint) =
            a.distanceTo(b) <= agreeMetres && map?.crossesWall(a, b) != true
        val confident = match.confidence >= minimumConfidence && !match.unlikeDatabase
        val consistent = confident && floor != null && point != null &&
            previousConfident?.let { (f, p) -> f == floor && agrees(p, point) } == true
        previousConfident = if (confident && floor != null && point != null) floor to point else null
        if (userRequested || cloud == null || floor == null || point == null) { reset(); return WifiGateDecision.CORRECT }
        if (stationary && !consistent) return WifiGateDecision.IGNORE
        val jump = cloud.floorId != floor || cloud.position.distanceTo(point) > jumpMetres ||
            map?.crossesWall(cloud.position, point) == true
        if (!jump) { resetStreak(); return WifiGateDecision.CORRECT }
        if (!confident) { resetStreak(); return WifiGateDecision.HOLD }
        if (cloud.uncertaintyRadiusMetres > healthyUncertaintyMetres) {
            resetStreak(); return if (cloud.floorId == floor) WifiGateDecision.RECENTRE else WifiGateDecision.CORRECT
        }
        val continuesStreak = lastFloor == floor && lastPoint?.let { agrees(it, point) } == true
        agreeing = if (continuesStreak) agreeing + 1 else 1
        lastFloor = floor
        lastPoint = point
        if (agreeing >= needed) {
            resetStreak()
            return if (cloud.floorId == floor) WifiGateDecision.RECENTRE else WifiGateDecision.CORRECT
        }
        return WifiGateDecision.HOLD
    }

    /** True when [match] may relocalise the cloud summarised by [cloud] now (anything but HOLD or IGNORE). */
    fun allow(match: WifiMatchResult, cloud: ParticleSummary?, userRequested: Boolean = false): Boolean =
        decide(match, cloud, userRequested).let { it == WifiGateDecision.CORRECT || it == WifiGateDecision.RECENTRE }

    private fun resetStreak() {
        lastFloor = null
        lastPoint = null
        agreeing = 0
    }

    fun reset() {
        resetStreak()
        previousConfident = null
    }
}

enum class WifiGateDecision { CORRECT, HOLD, RECENTRE, IGNORE }

/** Why a link is off, as people read it. */
fun ExclusionReason.offText(): String = when (this) {
    ExclusionReason.DISABLED -> "switched off"
    ExclusionReason.UNVERIFIED -> "not checked on site"
    ExclusionReason.FLOOR_MISSING -> "its floor could not be loaded"
    ExclusionReason.ENDPOINT_NOT_WALKABLE -> "an end is outside the walkable map"
    ExclusionReason.RULES -> "fails the link checks"
}

/** "East stairs C-F2–C-F3": the link's name without its bracketed note, and the floors it joins. */
fun linkDisplayName(label: String, fromFloorId: String?, toFloorId: String?, names: Map<String, String>): String {
    val name = label.substringBefore(" (").trim().ifBlank { "Unnamed link" }
    val a = fromFloorId?.let { names[it] }
    val b = toFloorId?.let { names[it] }
    return if (a != null && b != null) "$name $a–$b" else name
}

/**
 * "2 links off: East stairs C-F2–C-F3 (not checked on site), Lift C-B1–C-GF (switched off)" for the links a session
 * left out, at most [max] named; null when every link is in use.
 */
fun linksOffSummary(excluded: List<ExcludedLink>, links: List<FloorLinkInput>, names: Map<String, String>, max: Int = 3): String? {
    if (excluded.isEmpty()) return null
    val byId = links.associateBy { it.id }
    val shown = excluded.take(max).joinToString(", ") { e ->
        val link = byId[e.linkId]
        "${linkDisplayName(e.label, link?.fromFloorId, link?.toFloorId, names)} (${e.reason.offText()})"
    }
    val more = excluded.size - max
    return "${excluded.size} link${if (excluded.size == 1) "" else "s"} off: $shown${if (more > 0) " +$more more" else ""}"
}

/**
 * Says which link to look at when a floor change was rejected near [position] on [floorId]: the nearest link that is
 * off (within [nearMetres]), else the nearest working link and how far away it was, else that no link is near.
 */
fun rejectedLinkHint(
    floorId: String, position: MetricPoint?, links: List<FloorLinkInput>, excluded: List<ExcludedLink>,
    names: Map<String, String>, nearMetres: Double = 10.0,
): String {
    val floor = names[floorId] ?: "this floor"
    if (position == null) return "Floor change not followed · no position on $floor"
    data class End(val link: FloorLinkInput, val distance: Double)
    val ends = links.mapNotNull { l ->
        when (floorId) {
            l.fromFloorId -> End(l, l.from.distanceTo(position))
            l.toFloorId -> End(l, l.to.distanceTo(position))
            else -> null
        }
    }.sortedBy { it.distance }
    val reasons = excluded.associate { it.linkId to it.reason }
    fun nameOf(l: FloorLinkInput) = linkDisplayName(l.label, l.fromFloorId, l.toFloorId, names)
    ends.firstOrNull { it.link.id in reasons && it.distance <= nearMetres }?.let { (l, d) ->
        return String.format(java.util.Locale.ROOT, "Floor change not followed · %s is off (%s), %.0f m from you",
            nameOf(l), reasons.getValue(l.id).offText(), d)
    }
    val working = ends.firstOrNull { it.link.id !in reasons }
        ?: return "Floor change not followed · no working floor link near you on $floor"
    return if (working.distance <= working.link.radiusMetres + 1.0) "Floor change not followed · you were at ${nameOf(working.link)}; check its other end on Floor links"
        else String.format(java.util.Locale.ROOT, "Floor change not followed · nearest link %s is %.0f m away; check where it is on Floor links",
            nameOf(working.link), working.distance)
}
