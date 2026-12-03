package com.turn.fieldtest.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * "Quick floor survey": a handful of well-spread Wi-Fi spots per floor, enough to tell which floor you are on (not for
 * accurate position within the floor). One spot near each staircase or lift (about [landingOffsetMetres] into the
 * corridor, not on the landing itself), then spread points across the walkable interior, keeping every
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
        count: Int = 15,
        minSpacingMetres: Double = 4.0,
        landingOffsetMetres: Double = 2.0,
        /** Move new candidates onto the corridor centreline (existing spots never move). */
        centreline: Boolean = true,
        // The map editor stores proposed coordinates as floats until Save map.
        representPosition: (MetricPoint) -> MetricPoint = { it },
    ): List<SuggestedSurveyPoint> {
        require(count in 1..50 && minSpacingMetres >= 1.0 && landingOffsetMetres >= 0.0)
        val obstacles = obstacles(floor)
        if (obstacles.isEmpty()) return emptyList()
        val candidates = candidatePositions(floor, nodes, edges).asSequence()
            .map { if (centreline) snapToCentreline(floor, obstacles, it) else it }
            .map(representPosition).distinct()
            .filter { point -> floor.isWalkable(point) && landings.none { it.distanceTo(point) < 1.0 } }
            .map { point -> Candidate(point, obstacles.minOf { MetricGeometry.project(point, it).distanceMetres }) }
            .filter { it.clearance >= 0.25 }
            .toList()
        if (candidates.isEmpty()) return emptyList()
        val preferredClearance = minOf(0.85, candidates.maxOf { it.clearance } * 0.8)
        val taken = existing.toMutableList()
        val result = mutableListOf<SuggestedSurveyPoint>()
        fun free(candidate: Candidate) = taken.none { it.distanceTo(candidate.point) < minSpacingMetres }
        fun add(candidate: Candidate, reason: SurveyPointReason) {
            taken += candidate.point
            result += SuggestedSurveyPoint(candidate.point, reason)
        }

        // Get near each connector while leaving a usable place to stand clear of its threshold.
        landings.forEach { landing ->
            if (result.size >= count || taken.any { it.distanceTo(landing) < minSpacingMetres }) return@forEach
            val nearby = candidates.filter { it.point.distanceTo(landing) <= 8.0 && free(it) }
            val usable = nearby.filter { it.clearance >= preferredClearance }.ifEmpty { nearby }
            val spot = usable.minByOrNull {
                abs(it.point.distanceTo(landing) - landingOffsetMetres) - it.clearance.coerceAtMost(1.5)
            } ?: return@forEach
            add(spot, SurveyPointReason.JUNCTION)
        }
        while (result.size < count) {
            val available = candidates.filter(::free)
            val usable = available.filter { it.clearance >= preferredClearance }.ifEmpty { available }
            val next = usable.maxByOrNull { candidate ->
                val separation = taken.minOfOrNull { it.distanceTo(candidate.point) } ?: 0.0
                separation + 2.0 * candidate.clearance.coerceAtMost(1.5)
            } ?: break
            add(next, SurveyPointReason.CORRIDOR)
        }
        return result
    }

    private data class Candidate(val point: MetricPoint, val clearance: Double)

    /** Cross-sections wider than this keep [WIDE_CLEARANCE_METRES] from the walls instead of moving to the middle. */
    const val CENTRELINE_MAX_WIDTH_METRES = 6.0
    const val WIDE_CLEARANCE_METRES = 1.5
    private const val RAY_LIMIT_METRES = 60.0

    /** Walls plus the exposed walkable edges: what a quick-survey spot keeps clear of. */
    internal fun obstacles(floor: MapFloor): List<MetricSegment> = exposedBoundary(floor) + floor.walls.map { it.segment }

    /**
     * Moves a new candidate onto the corridor centreline: along each axis, cast both ways to the nearest wall or edge.
     * The narrower axis is the corridor's cross-section: move to its midpoint (over [CENTRELINE_MAX_WIDTH_METRES]
     * wide, only keep [WIDE_CLEARANCE_METRES] from each side). Along the other axis the spot only keeps that clearance
     * in wide spaces, so spots still spread along the corridor. The move is kept only when the result is walkable and
     * no closer to a wall than before. Existing spots never pass through here.
     */
    internal fun snapToCentreline(floor: MapFloor, obstacles: List<MetricSegment>, point: MetricPoint): MetricPoint {
        if (obstacles.isEmpty() || !floor.isWalkable(point)) return point
        fun shift(negative: Double?, positive: Double?, crossSection: Boolean): Double {
            if (negative == null || positive == null) return 0.0
            val width = negative + positive
            return when {
                width <= CENTRELINE_MAX_WIDTH_METRES -> if (crossSection) (positive - negative) / 2.0 else 0.0
                negative < WIDE_CLEARANCE_METRES -> WIDE_CLEARANCE_METRES - negative
                positive < WIDE_CLEARANCE_METRES -> positive - WIDE_CLEARANCE_METRES
                else -> 0.0
            }
        }
        val left = ray(point, -1.0, 0.0, obstacles); val right = ray(point, 1.0, 0.0, obstacles)
        val down = ray(point, 0.0, -1.0, obstacles); val up = ray(point, 0.0, 1.0, obstacles)
        val widthX = if (left == null || right == null) Double.MAX_VALUE else left + right
        val widthY = if (down == null || up == null) Double.MAX_VALUE else down + up
        val dx = shift(left, right, crossSection = widthX <= widthY)
        val dy = shift(down, up, crossSection = widthY < widthX)
        if (dx == 0.0 && dy == 0.0) return point
        fun clearance(p: MetricPoint) = obstacles.minOf { MetricGeometry.project(p, it).distanceMetres }
        val before = clearance(point)
        // Both axes, else one axis alone (at an L corner the combined move can cut through a wall).
        return listOf(MetricPoint(point.x + dx, point.y + dy), MetricPoint(point.x, point.y + dy), MetricPoint(point.x + dx, point.y))
            .filter { it != point && floor.isWalkable(it) }
            .map { it to clearance(it) }
            .filter { (_, c) -> c >= before - 1e-9 && c >= 0.25 }
            .maxByOrNull { it.second }?.first ?: point
    }

    /** Distance from [origin] along the unit axis ([ux], [uy]) to the nearest obstacle, or null beyond the limit. */
    private fun ray(origin: MetricPoint, ux: Double, uy: Double, obstacles: List<MetricSegment>): Double? {
        var best: Double? = null
        for (s in obstacles) {
            val ex = s.end.x - s.start.x
            val ey = s.end.y - s.start.y
            val denominator = ux * ey - uy * ex
            if (abs(denominator) < 1e-12) continue
            val wx = s.start.x - origin.x
            val wy = s.start.y - origin.y
            val t = (wx * ey - wy * ex) / denominator
            val u = (wx * uy - wy * ux) / denominator
            if (t > 1e-6 && t <= RAY_LIMIT_METRES && u >= -1e-9 && u <= 1 + 1e-9 && (best == null || t < best)) best = t
        }
        return best
    }

    /** A seam between two walkable polygons is usable space. Measure distance only to exposed pieces. */
    private fun exposedBoundary(floor: MapFloor): List<MetricSegment> {
        val regions = floor.walkableRegions
        if (regions.size == 1) return regions.single().edges
        return regions.flatMap { polygon ->
            polygon.edges.flatMap edges@ { edge ->
                val delta = edge.end - edge.start
                val length = delta.length
                if (length <= 1e-6) return@edges emptyList()
                fun at(t: Double) = MetricPoint(edge.start.x + t * delta.dx, edge.start.y + t * delta.dy)
                val normal = MetricVector(-delta.dy / length * 1e-5, delta.dx / length * 1e-5)
                val splits = regions.filter { it !== polygon }
                    .flatMap { MetricGeometry.segmentBoundaryParameters(edge, it) }
                    .plus(listOf(0.0, 1.0)).distinct().sorted()
                splits.zipWithNext().mapNotNull { (from, to) ->
                    val middle = at((from + to) / 2)
                    val opposite = MetricVector(-normal.dx, -normal.dy)
                    MetricSegment(at(from), at(to)).takeIf {
                        floor.isWalkable(middle + normal) != floor.isWalkable(middle + opposite)
                    }
                }
            }
        }
    }

    /** Sample the walkable geometry even when the graph is sparse or has nodes along door thresholds. */
    private fun candidatePositions(
        floor: MapFloor,
        nodes: List<NavigationNode>,
        edges: List<NavigationEdge>,
    ): List<MetricPoint> = buildList {
        fun sampleLine(from: MetricPoint, to: MetricPoint) {
            val steps = ceil(from.distanceTo(to)).toInt().coerceIn(1, 1_000)
            for (i in 0..steps) {
                val t = i.toDouble() / steps
                add(MetricPoint(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t))
            }
        }
        floor.walkableRegions.forEach { region ->
            val vertices = region.vertices
            val left = vertices.minOf { it.x }
            val bottom = vertices.minOf { it.y }
            val width = vertices.maxOf { it.x } - left
            val height = vertices.maxOf { it.y } - bottom
            val step = maxOf(0.6, sqrt(width * height / 6_000.0))
            val columns = ceil(width / step).toInt().coerceIn(1, 1_000)
            val rows = ceil(height / step).toInt().coerceIn(1, 1_000)
            add(region.centroid())
            if (floor.walkableRegions.size > 1) region.edges.forEach { sampleLine(it.start, it.end) }
            for (row in 0 until rows) for (column in 0 until columns) {
                val point = MetricPoint(left + (column + 0.5) * width / columns, bottom + (row + 0.5) * height / rows)
                if (region.contains(point)) add(point)
            }
        }

        val byId = nodes.filter { it.floorId == floor.id }.associateBy { it.id }
        val neighbours = edges.filter { it.walkable && it.from in byId && it.to in byId }.sortedBy { it.id }
        neighbours.forEach { edge -> sampleLine(byId.getValue(edge.from).point, byId.getValue(edge.to).point) }
    }
}
