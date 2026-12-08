package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure helpers behind the Explore sheet, follow camera, route drawing and turn banner (no Android types beyond Offset). */

/** The three resting heights of the Explore sheet in portrait. */
internal object SheetSnap { const val PEEK = 0; const val HALF = 1; const val FULL = 2 }

/** Walking pace used for the "about N min" text. */
internal const val WALKING_METRES_PER_SECOND = 1.2

/**
 * Downward offsets (px, 0 = fully open) of the PEEK, HALF and FULL stops for a sheet of [cardHeightPx], indexed by
 * [SheetSnap]. A stop taller than the content collapses onto the content height, so the list can hold duplicates.
 */
internal fun sheetStopOffsets(cardHeightPx: Float, peekPx: Float, halfPx: Float): List<Float> {
    val card = cardHeightPx.coerceAtLeast(0f)
    val peek = peekPx.coerceIn(0f, card)
    val half = halfPx.coerceIn(peek, card)
    return listOf(card - peek, card - half, 0f)
}

/** The stop a released drag settles on: a fast fling moves one stop in its direction, otherwise the nearest stop. */
internal fun chooseSnapOffset(current: Float, velocity: Float, stops: List<Float>, flingThreshold: Float = 600f): Float {
    val sorted = stops.distinct().sorted()
    if (sorted.isEmpty()) return 0f
    if (abs(velocity) > flingThreshold) {
        // Positive velocity is the finger moving down, which pushes the sheet to a larger offset.
        return if (velocity > 0f) sorted.firstOrNull { it > current + 1f } ?: sorted.last()
        else sorted.lastOrNull { it < current - 1f } ?: sorted.first()
    }
    return sorted.minByOrNull { abs(it - current) } ?: 0f
}

/** A tap on the handle opens one stop further, and from the fully open sheet goes back to the peek. */
internal fun nextOpenerOffset(current: Float, stops: List<Float>): Float {
    val sorted = stops.distinct().sorted()
    if (sorted.isEmpty()) return 0f
    return sorted.lastOrNull { it < current - 1f } ?: sorted.last()
}

/**
 * How many metres tall the follow camera's view is. Tight (6 m) within 8 m of the next turn, stairs, lift or the
 * destination, wide (14 m) on a long straight, and blended in between so the zoom never jumps.
 */
internal fun contextZoomWindowMetres(distanceToNextEventMetres: Double?): Double {
    val d = distanceToNextEventMetres ?: return 10.0
    return when {
        !d.isFinite() -> 10.0
        d <= 8.0 -> 6.0
        d >= 30.0 -> 14.0
        else -> 6.0 + (d - 8.0) / (30.0 - 8.0) * 8.0
    }
}

/** The route split at the point nearest [position]: what is behind the walker and what is still ahead. */
internal data class RouteSplit(val walked: List<Offset>, val remaining: List<Offset>)

internal fun splitRouteAtPosition(route: List<Offset>, position: Offset?): RouteSplit {
    if (position == null || route.size < 2) return RouteSplit(emptyList(), route)
    var bestIndex = 0
    var bestT = 0f
    var bestDistance = Float.MAX_VALUE
    var bestPoint = route.first()
    for (i in 0 until route.size - 1) {
        val a = route[i]; val b = route[i + 1]
        val ab = b - a
        val lengthSquared = ab.x * ab.x + ab.y * ab.y
        val t = if (lengthSquared < 1e-9f) 0f else (((position - a).x * ab.x + (position - a).y * ab.y) / lengthSquared).coerceIn(0f, 1f)
        val point = a + ab * t
        val distance = (position - point).getDistance()
        if (distance < bestDistance - 1e-4f) { bestDistance = distance; bestIndex = i; bestT = t; bestPoint = point }
    }
    val walked = route.subList(0, bestIndex + 1) + bestPoint
    val remaining = listOf(bestPoint) + route.subList(bestIndex + 1, route.size)
    return RouteSplit(walked, remaining)
}

/** Shortest distance from [point] to the polyline [route] (a single point counts as a route of one point). */
internal fun distanceToRoute(route: List<Offset>, point: Offset): Float {
    if (route.isEmpty()) return Float.MAX_VALUE
    if (route.size == 1) return (route.first() - point).getDistance()
    val split = splitRouteAtPosition(route, point)
    return (split.remaining.first() - point).getDistance()
}

/**
 * Whether a room's map label is drawn while navigating: the destination always, plus rooms close to the dot or on
 * the route. Rooms elsewhere stay unlabelled so the map is calm.
 */
internal fun roomLabelVisibleWhileLive(
    room: Offset, dot: Offset?, route: List<Offset>, isDestination: Boolean,
    nearMetres: Float = 15f, onRouteMetres: Float = 3f,
): Boolean {
    if (isDestination) return true
    if (dot != null && (room - dot).getDistance() <= nearMetres) return true
    return route.size >= 2 && distanceToRoute(route, room) <= onRouteMetres
}

/** "120 m · about 2 min" for the peek sheet. */
internal fun remainingText(metres: Double): String {
    val m = metres.coerceAtLeast(0.0)
    val seconds = m / WALKING_METRES_PER_SECOND
    val time = when {
        seconds < 30.0 -> "less than a minute"
        else -> "about ${((seconds + 30.0) / 60.0).toInt().coerceAtLeast(1)} min"
    }
    return "${m.roundToInt()} m · $time"
}

/** Primary banner line: "In 12 m turn left", "Turn right" when it is right here, or "Continue 10 m" with no turn ahead. */
internal fun instructionTitle(distanceMetres: Double, turnLeft: Boolean?): String {
    val metres = distanceMetres.roundToInt()
    return when {
        turnLeft == null -> "Continue %.0f m".format(distanceMetres)
        metres < 3 -> if (turnLeft) "Turn left" else "Turn right"
        else -> "In $metres m turn ${if (turnLeft) "left" else "right"}"
    }
}

/** Secondary banner line when the leg ends at stairs, a lift or similar: "then stairs up to Floor 4". */
internal fun connectorThenText(kindLabel: String, levelDelta: Int, toFloorName: String): String =
    "then ${kindLabel.lowercase()} ${if (levelDelta >= 0) "up" else "down"} to $toFloorName"

/** "Floor 3" becomes "F3"; any other floor name is kept (trimmed) as the badge text. */
internal fun floorBadgeLabel(floorName: String): String {
    val match = Regex("""^floor\s*(-?\w+)$""",RegexOption.IGNORE_CASE).matchEntire(floorName.trim())
    return if (match != null) "F" + match.groupValues[1] else floorName.trim()
}
