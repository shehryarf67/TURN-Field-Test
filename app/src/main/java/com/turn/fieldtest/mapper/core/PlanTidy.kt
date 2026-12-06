package com.turn.fieldtest.mapper.core

import kotlin.math.*

/**
 * Plan clean-up after capture:
 *  - [tidy] turns the whole plan so its walls run straight across and up the screen, squares each room
 *    (walls within [AXIS_TOLERANCE_DEGREES] of straight become exactly straight) and joins the walls of
 *    neighbouring rooms that are less than [JOIN_METRES] apart into one shared wall, so doorways can link them;
 *  - [applyTapeLengths] sets squared walls to the lengths measured with a tape;
 *  - [attachDoor] / [reattachDoors] keep doorways on the outline edge they were marked on.
 */
internal object PlanTidy {
    const val AXIS_TOLERANCE_DEGREES = 15.0
    const val JOIN_METRES = 0.35
    const val DOOR_SNAP_METRES = 0.4
    /** A doorway linked to a room lies on its outline to within this distance. */
    const val DOOR_ON_OUTLINE_METRES = 0.03
    private const val SAME = 0.01

    data class TidyResult(val doc: ScanDocument, val squaredRooms: Int, val joinedWalls: Int, val turnedDegrees: Double)
    data class LengthResult(val doc: ScanDocument, val applied: Int, val skipped: Int)

    private enum class Axis { H, V, D }
    private class Line(val room: Int, val axis: Axis, val edges: List<Int>, var coord: Double,
        val low: Double, val high: Double, val length: Double)

    private fun shapedRooms(doc: ScanDocument) = doc.rooms.filter { it.corners.size >= 3 }

    /** Length-weighted dominant wall direction, folded into [-45°, 45°). */
    fun dominantRadians(doc: ScanDocument): Double {
        var c = 0.0; var s = 0.0
        shapedRooms(doc).forEach { r -> r.corners.indices.forEach { i ->
            val a = r.corners[i].p; val b = r.corners[(i + 1) % r.corners.size].p
            val len = a.distance(b); val phi = atan2(b.y - a.y, b.x - a.x)
            c += len * cos(4 * phi); s += len * sin(4 * phi)
        } }
        return if (c == 0.0 && s == 0.0) 0.0 else atan2(s, c) / 4
    }

    private fun axisOf(a: P2, b: P2): Axis {
        if (a.distance(b) < 1e-6) return Axis.D
        val deg = Math.toDegrees(atan2(abs(b.y - a.y), abs(b.x - a.x)))
        return when {
            deg <= AXIS_TOLERANCE_DEGREES -> Axis.H
            deg >= 90 - AXIS_TOLERANCE_DEGREES -> Axis.V
            else -> Axis.D
        }
    }

    /** Groups consecutive straight edges of one room into lines (a straight wall marked with extra corners is one line). */
    private fun lines(roomIndex: Int, r: ScanRoom): List<Line> {
        val n = r.corners.size
        val axes = List(n) { axisOf(r.corners[it].p, r.corners[(it + 1) % n].p) }
        if (axes.all { it == axes[0] } && axes[0] != Axis.D) return emptyList() // degenerate: every edge "straight" one way
        val start = (0 until n).firstOrNull { axes[it] != axes[(it - 1 + n) % n] } ?: 0
        val result = mutableListOf<Line>()
        var i = 0
        while (i < n) {
            val axis = axes[(start + i) % n]
            val run = mutableListOf((start + i) % n)
            while (i + 1 < n && axis != Axis.D && axes[(start + i + 1) % n] == axis) { i++; run += (start + i) % n }
            i++
            if (axis == Axis.D) continue
            var weight = 0.0; var sum = 0.0; var low = Double.MAX_VALUE; var high = -Double.MAX_VALUE
            run.forEach { e ->
                val a = r.corners[e].p; val b = r.corners[(e + 1) % n].p; val len = a.distance(b)
                weight += len; sum += len * if (axis == Axis.H) (a.y + b.y) / 2 else (a.x + b.x) / 2
                listOf(a, b).forEach { p -> val along = if (axis == Axis.H) p.x else p.y; low = min(low, along); high = max(high, along) }
            }
            result += Line(roomIndex, axis, run, if (weight > 0) sum / weight else 0.0, low, high, weight)
        }
        return result
    }

    private fun rebuild(r: ScanRoom, lines: List<Line>): ScanRoom {
        val n = r.corners.size
        val byEdge = HashMap<Int, Line>(); lines.forEach { l -> l.edges.forEach { byEdge[it] = l } }
        return r.copy(corners = r.corners.mapIndexed { i, c ->
            val adjacent = listOfNotNull(byEdge[(i - 1 + n) % n], byEdge[i])
            val x = adjacent.firstOrNull { it.axis == Axis.V }?.coord ?: c.p.x
            val y = adjacent.firstOrNull { it.axis == Axis.H }?.coord ?: c.p.y
            if (abs(x - c.p.x) < 1e-9 && abs(y - c.p.y) < 1e-9) c else c.copy(p = P2(x, y), adjusted = true)
        })
    }

    fun tidy(doc: ScanDocument): TidyResult {
        require(shapedRooms(doc).isNotEmpty()) { "Mark at least three corners of a room first" }
        val theta = dominantRadians(doc)
        val turned = if (abs(theta) > 1e-9) doc.transformed(Alignment(radians = -theta)) else doc
        val roomLines = turned.rooms.mapIndexed { i, r -> if (r.corners.size >= 3) lines(i, r) else emptyList() }
        val all = roomLines.flatten()
        // Union neighbouring rooms' parallel walls that overlap along their length and lie within JOIN_METRES.
        val parent = IntArray(all.size) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        var joined = 0
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i]; val b = all[j]
            if (a.room == b.room || a.axis != b.axis) continue
            val overlap = min(a.high, b.high) - max(a.low, b.low)
            if (abs(a.coord - b.coord) <= JOIN_METRES && overlap >= 0.2) {
                val ra = find(i); val rb = find(j); if (ra != rb) { parent[ra] = rb; joined++ }
            }
        }
        all.indices.groupBy(::find).values.filter { it.size > 1 }.forEach { group ->
            val weight = group.sumOf { all[it].length }
            val coord = group.sumOf { all[it].coord * all[it].length } / weight
            group.forEach { all[it].coord = coord }
        }
        var squared = 0
        val rooms = turned.rooms.mapIndexed { i, r ->
            if (roomLines[i].isEmpty()) r else rebuild(r, roomLines[i]).also { next ->
                ScanGeometry.outlineError(next.corners.map { it.p })?.let {
                    throw IllegalArgumentException("Squaring ${r.name} would bend its outline out of shape. Move its corners by hand first (Fix corners), then try again.")
                }
                if (next != r) squared++
            }
        }
        val result = reattachDoors(turned.copy(rooms = rooms))
        return TidyResult(result, squared, joined, Math.toDegrees(theta))
    }

    /** Corners that sit on the same straight wall as corner [index] across [axis] (that wall runs along the other axis). */
    private fun wallChain(r: ScanRoom, index: Int, vertical: Boolean): Set<Int> {
        val n = r.corners.size
        fun straight(e: Int): Boolean {
            val a = r.corners[e].p; val b = r.corners[(e + 1) % n].p
            return if (vertical) abs(a.x - b.x) < SAME else abs(a.y - b.y) < SAME
        }
        val chain = mutableSetOf(index)
        var i = index; while (straight(i) && chain.add((i + 1) % n)) i = (i + 1) % n
        i = index; while (straight((i - 1 + n) % n) && chain.add((i - 1 + n) % n)) i = (i - 1 + n) % n
        return chain
    }

    /**
     * Sets each tape-checked wall (two neighbouring corners of a squared room) to its measured length by moving
     * the wall at the second corner, together with the same wall of a joined neighbouring room.
     */
    fun applyTapeLengths(doc: ScanDocument): LengthResult {
        var d = doc; var applied = 0; var skipped = 0
        doc.measurements.filter { it.purpose == "VALIDATION" && it.measured.isFinite() && it.measured > 0 }.forEach { m ->
            val ri = d.rooms.indexOfFirst { r -> r.corners.any { it.id == m.pointA } && r.corners.any { it.id == m.pointB } }
            if (ri < 0) { skipped++; return@forEach }
            val r = d.rooms[ri]; val n = r.corners.size
            val ia = r.corners.indexOfFirst { it.id == m.pointA }; val ib = r.corners.indexOfFirst { it.id == m.pointB }
            if ((ia + 1) % n != ib && (ib + 1) % n != ia) { skipped++; return@forEach }
            val a = r.corners[ia].p; val b = r.corners[ib].p
            val horizontal = abs(a.y - b.y) < SAME; val vertical = abs(a.x - b.x) < SAME
            if (horizontal == vertical) { skipped++; return@forEach }
            // A horizontal wall's length is set by moving the vertical wall through B (and vice versa).
            val sign = if (horizontal) sign(b.x - a.x) else sign(b.y - a.y)
            val oldCoord = if (horizontal) b.x else b.y
            val newCoord = (if (horizontal) a.x else a.y) + sign * m.measured
            val chain = wallChain(r, ib, vertical = horizontal)
            val along = chain.map { if (horizontal) r.corners[it].p.y else r.corners[it].p.x }
            val low = along.min() - SAME; val high = along.max() + SAME
            val moves = mutableMapOf(ri to chain)
            d.rooms.forEachIndexed { oi, o ->
                if (oi == ri || o.corners.size < 3) return@forEachIndexed
                val on = o.corners.indices.filter { k ->
                    val p = o.corners[k].p
                    abs((if (horizontal) p.x else p.y) - oldCoord) < SAME && (if (horizontal) p.y else p.x) in low..high
                }
                // Only a joined wall: two of its corners on this line, with a straight edge between them.
                val shared = on.flatMap { wallChain(o, it, vertical = horizontal) }.toSet()
                if (shared.size >= 2) moves[oi] = shared
            }
            val next = d.copy(rooms = d.rooms.mapIndexed { k, room ->
                val idx = moves[k] ?: return@mapIndexed room
                room.copy(corners = room.corners.mapIndexed { c, p ->
                    if (c !in idx) p else p.copy(p = if (horizontal) p.p.copy(x = newCoord) else p.p.copy(y = newCoord), adjusted = true)
                })
            })
            if (moves.keys.any { ScanGeometry.outlineError(next.rooms[it].corners.map { c -> c.p }) != null }) { skipped++; return@forEach }
            d = next; applied++
        }
        return LengthResult(reattachDoors(d), applied, skipped)
    }

    private data class Edge(val id: String, val roomId: String?, val a: P2, val b: P2)

    private fun edges(doc: ScanDocument): List<Edge> = doc.rooms.filter { it.corners.size >= 2 }.flatMap { r ->
        val n = r.corners.size
        (0 until if (n == 2) 1 else n).map { i -> Edge("${r.id}:$i", r.id, r.corners[i].p, r.corners[(i + 1) % n].p) }
    } + doc.walls.filter { it.status == "CONFIRMED" }.map { Edge(it.id, null, it.a, it.b) }

    private fun off(p: P2, e: Edge) = p.distance(ScanGeometry.projection(p, e.a, e.b))

    private fun touchingRooms(doc: ScanDocument, a: P2, b: P2): List<String> {
        val mid = P2((a.x + b.x) / 2, (a.y + b.y) / 2)
        return doc.rooms.filter { r -> r.corners.size >= 3 }.filter { r ->
            val roomEdges = edges(doc.copy(rooms = listOf(r), walls = emptyList()))
            listOf(a, mid, b).all { p -> roomEdges.minOf { off(p, it) } <= DOOR_ON_OUTLINE_METRES }
        }.map { it.id }
    }

    /** A doorway on the nearest outline edge or added wall under both taps, linked to every room whose outline it sits on. */
    fun attachDoor(doc: ScanDocument, a: P2, b: P2, roomId: String, preferredWallId: String? = null): ScanDoor? {
        val candidates = edges(doc)
        val preferred = candidates.firstOrNull { it.id == preferredWallId }?.takeIf { max(off(a, it), off(b, it)) <= DOOR_SNAP_METRES }
        val edge = preferred ?: candidates.filter { max(off(a, it), off(b, it)) <= DOOR_SNAP_METRES }
            .minByOrNull { max(off(a, it), off(b, it)) } ?: return null
        val pa = ScanGeometry.projection(a, edge.a, edge.b); val pb = ScanGeometry.projection(b, edge.a, edge.b)
        val rooms = (listOfNotNull(edge.roomId, roomId.takeIf { id -> doc.rooms.any { it.id == id } }) + touchingRooms(doc, pa, pb)).distinct()
        return ScanDoor(wallId = edge.id, a = pa, b = pb, roomIds = rooms)
    }

    /** After corners move, keeps each doorway on its edge (re-finding the edge if corner numbering changed) and links touching rooms. */
    fun reattachDoors(doc: ScanDocument): ScanDocument {
        if (doc.doors.isEmpty()) return doc
        val candidates = edges(doc)
        return doc.copy(doors = doc.doors.map { door ->
            val own = candidates.firstOrNull { it.id == door.wallId }?.takeIf { max(off(door.a, it), off(door.b, it)) <= DOOR_SNAP_METRES / 2 }
            val edge = own ?: candidates.filter { max(off(door.a, it), off(door.b, it)) <= DOOR_SNAP_METRES }
                .minByOrNull { max(off(door.a, it), off(door.b, it)) } ?: return@map door
            val pa = ScanGeometry.projection(door.a, edge.a, edge.b); val pb = ScanGeometry.projection(door.b, edge.a, edge.b)
            val rooms = (door.roomIds.filter { id -> doc.rooms.any { it.id == id } } + listOfNotNull(edge.roomId) + touchingRooms(doc, pa, pb)).distinct()
            if (edge.id == door.wallId && pa == door.a && pb == door.b && rooms == door.roomIds) door
            else door.copy(wallId = edge.id, a = pa, b = pb, roomIds = rooms)
        })
    }
}
