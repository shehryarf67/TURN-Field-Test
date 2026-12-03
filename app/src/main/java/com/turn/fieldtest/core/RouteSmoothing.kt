package com.turn.fieldtest.core

import kotlin.math.min

/**
 * Line-of-sight string pulling for a routed polyline (C block round 3, item 9). Imported floors put path nodes at the
 * doors on both corridor walls, so the A* route zigzags across the corridor and the guidance invents left/right turns.
 * After routing (cost, choice and step-free logic unchanged), intermediate points are dropped greedily while the
 * straight segment between the kept neighbours stays inside the walkable area, crosses no wall and keeps
 * [clearanceMetres] from walls and the outline (or no less than the original path had there, e.g. through a doorway).
 * The first and last points (start, destination, link ends: every walk leg's ends) are never dropped.
 */
object RouteSmoothing {
    const val CLEARANCE_METRES = 0.5

    fun smooth(floor: MapFloor?, points: List<MetricPoint>, avoid: List<MetricSegment> = emptyList(),
               clearanceMetres: Double = CLEARANCE_METRES): List<MetricPoint> {
        if (floor == null || points.size < 3) return points
        val obstacles = obstacles(floor)
        fun clearance(a: MetricPoint, b: MetricPoint): Double {
            // Ends are kept points (a door, the start): only the stretch away from them must clear the walls.
            val length = a.distanceTo(b)
            if (length <= 2 * clearanceMetres) return Double.POSITIVE_INFINITY
            val t = clearanceMetres / length
            val p = MetricPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            val q = MetricPoint(b.x + (a.x - b.x) * t, b.y + (a.y - b.y) * t)
            return obstacles.minOfOrNull { segmentDistance(p, q, it.start, it.end) } ?: Double.POSITIVE_INFINITY
        }
        // Step-free routes: a shortcut must not run over (or along) a path with steps the route chose to avoid.
        fun nearAvoided(a: MetricPoint, b: MetricPoint): Boolean {
            val length = a.distanceTo(b)
            if (avoid.isEmpty() || length <= 2 * clearanceMetres) return false
            val t = clearanceMetres / length
            val p = MetricPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            val q = MetricPoint(b.x + (a.x - b.x) * t, b.y + (a.y - b.y) * t)
            return avoid.any { segmentDistance(p, q, it.start, it.end) < clearanceMetres }
        }
        val legClearance = points.zipWithNext().map { (a, b) -> clearance(a, b) }
        val kept = mutableListOf(points.first())
        var i = 0
        while (i < points.lastIndex) {
            var next = i + 1
            var j = points.lastIndex
            while (j > i + 1) {
                val original = (i until j).minOf { legClearance[it] }
                val a = points[i]; val c = points[j]
                if (floor.isPathInsideWalkableSpace(a, c) && !floor.crossesWall(a, c) &&
                    clearance(a, c) >= min(clearanceMetres, original) && !nearAvoided(a, c)) { next = j; break }
                j--
            }
            kept += points[next]
            i = next
        }
        return kept
    }

    fun length(points: List<MetricPoint>): Double = points.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }

    /** Smooths a same-floor route; the node ids (the graph's choice) are kept. */
    fun smooth(floor: MapFloor?, route: NavigationRoute, avoid: List<MetricSegment> = emptyList()): NavigationRoute {
        val points = smooth(floor, route.points, avoid)
        return if (points.size == route.points.size) route else route.copy(points = points, distanceMetres = length(points))
    }

    /** Smooths every walk leg on its own floor; rides and leg ends (link endpoints) are unchanged. */
    fun smooth(floors: (String) -> MapFloor?, route: MultiFloorRoute, avoid: (String) -> List<MetricSegment> = { emptyList() }): MultiFloorRoute {
        var saved = 0.0
        val legs = route.legs.map { leg ->
            if (leg !is WalkLeg) leg else {
                val points = smooth(floors(leg.floorId), leg.points, avoid(leg.floorId))
                if (points.size == leg.points.size) leg else {
                    val metres = length(points)
                    saved += leg.distanceMetres - metres
                    leg.copy(points = points, distanceMetres = metres, seconds = metres / MultiFloorRouter.WALKING_SPEED_MPS)
                }
            }
        }
        if (saved == 0.0) return route
        return route.copy(legs = legs, walkMetres = route.walkMetres - saved,
            seconds = route.seconds - saved / MultiFloorRouter.WALKING_SPEED_MPS,
            singleFloor = route.singleFloor?.let { s -> (legs.first() as WalkLeg).floorId.let { smooth(floors(it), s, avoid(it)) } })
    }

    /** Walls plus the outline's outer edges (an edge two regions share, such as a room's doorway side, is open). */
    private fun obstacles(floor: MapFloor): List<MetricSegment> = floor.walls.map { it.segment } +
        floor.walkableRegions.flatMap { it.edges }.filter { e ->
            val mx = (e.start.x + e.end.x) / 2; val my = (e.start.y + e.end.y) / 2
            val len = e.length.takeIf { it > 1e-9 } ?: return@filter false
            val nx = -(e.end.y - e.start.y) / len * 0.05; val ny = (e.end.x - e.start.x) / len * 0.05
            !(floor.isWalkable(MetricPoint(mx + nx, my + ny)) && floor.isWalkable(MetricPoint(mx - nx, my - ny)))
        }

    private fun segmentDistance(a: MetricPoint, b: MetricPoint, c: MetricPoint, d: MetricPoint): Double {
        if (MetricGeometry.intersection(MetricSegment(a, b), MetricSegment(c, d)) != SegmentIntersection.NONE) return 0.0
        return minOf(a.distanceTo(projectOnSegment(a, c, d)), b.distanceTo(projectOnSegment(b, c, d)),
            c.distanceTo(projectOnSegment(c, a, b)), d.distanceTo(projectOnSegment(d, a, b)))
    }
}

/** The paths with steps on [graph], which a step-free route's shortcuts must keep away from. */
fun stepEdges(graph: NavigationGraph?): List<MetricSegment> {
    if (graph == null) return emptyList()
    val byId = graph.nodes.associateBy { it.id }
    return graph.edges.filter { !it.accessible }.mapNotNull { e ->
        val a = byId[e.from] ?: return@mapNotNull null; val b = byId[e.to] ?: return@mapNotNull null
        MetricSegment(a.point, b.point)
    }
}
