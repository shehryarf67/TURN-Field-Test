package com.turn.fieldtest.core

import kotlin.math.abs
import kotlin.math.floor

/**
 * "Quick floor survey": a handful of well-spread Wi-Fi spots per floor, enough to tell which floor you are on (not for
 * accurate position within the floor). One spot near each staircase or lift (about [landingOffsetMetres] into the
 * corridor, not on the landing itself), then farthest-point sampling over walkable path positions for the rest, every
 * spot at least [minSpacingMetres] from the others and from [existing] spots.
 */
object QuickSurveyPlanner {
    fun plan(
        floor: MapFloor,
        nodes: List<NavigationNode>,
        edges: List<NavigationEdge>,
        /** Stairs and lift landings on this floor, most important first (e.g. east stairs, west stairs, lift). */
        landings: List<MetricPoint>,
        existing: List<MetricPoint> = emptyList(),
        count: Int = 5,
        minSpacingMetres: Double = 6.0,
        landingOffsetMetres: Double = 2.0,
        // The map editor stores proposed coordinates as floats until Save map.
        representPosition: (MetricPoint) -> MetricPoint = { it },
    ): List<SuggestedSurveyPoint> {
        require(count in 1..50 && minSpacingMetres >= 1.0 && landingOffsetMetres >= 0.0)
        // Never the landing itself: stand about [landingOffsetMetres] into the corridor.
        val candidates = candidates(floor, nodes, edges).map(representPosition)
            .filter { c -> floor.isWalkable(c) && landings.none { it.distanceTo(c) < 1.0 } }
        if (candidates.isEmpty()) return emptyList()
        val taken = existing.toMutableList()
        val result = mutableListOf<SuggestedSurveyPoint>()
        fun free(p: MetricPoint) = taken.none { it.distanceTo(p) < minSpacingMetres }
        // 1. Near each landing: the candidate whose distance from it is closest to the offset (stand in the corridor).
        landings.forEach { landing ->
            if (result.size >= count || taken.any { it.distanceTo(landing) < minSpacingMetres }) return@forEach
            val spot = candidates.filter { it.distanceTo(landing) <= 8.0 && free(it) }
                .minByOrNull { abs(it.distanceTo(landing) - landingOffsetMetres) } ?: return@forEach
            taken += spot; result += SuggestedSurveyPoint(spot, SurveyPointReason.JUNCTION)
        }
        // 2. Farthest-point sampling for the rest (deterministic: the first candidate breaks ties; seed with the
        // candidate farthest from the centre when nothing is taken yet).
        if (taken.isEmpty()) {
            val cx = candidates.map { it.x }.average(); val cy = candidates.map { it.y }.average()
            val first = candidates.maxBy { it.distanceTo(MetricPoint(cx, cy)) }
            taken += first; result += SuggestedSurveyPoint(first, SurveyPointReason.CORRIDOR)
        }
        while (result.size < count) {
            val next = candidates.filter(::free).maxByOrNull { c -> taken.minOf { it.distanceTo(c) } } ?: break
            taken += next; result += SuggestedSurveyPoint(next, SurveyPointReason.CORRIDOR)
        }
        return result
    }

    /** Walkable path positions: graph nodes and points every metre along walkable edges. */
    private fun candidates(floor: MapFloor, nodes: List<NavigationNode>, edges: List<NavigationEdge>): List<MetricPoint> {
        val byId = nodes.filter { it.floorId == floor.id }.associateBy { it.id }
        val points = byId.values.sortedBy { it.id }.map { it.point }.toMutableList()
        edges.filter { it.walkable }.sortedBy { it.id }.forEach { e ->
            val a = byId[e.from]?.point ?: return@forEach; val b = byId[e.to]?.point ?: return@forEach
            val steps = floor(a.distanceTo(b)).toInt()
            for (i in 1 until steps) { val t = i.toDouble() / steps; points += MetricPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) }
        }
        return points.filter { floor.isWalkable(it) }
    }
}
