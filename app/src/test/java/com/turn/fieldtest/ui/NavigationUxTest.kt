package com.turn.fieldtest.ui

import androidx.compose.ui.geometry.Offset
import kotlin.test.*

class NavigationUxTest {
    private val stops = sheetStopOffsets(cardHeightPx = 1000f, peekPx = 250f, halfPx = 600f) // peek 750, half 400, full 0

    @Test fun stopsAreIndexedByPeekHalfFullAndClampedToTheContent() {
        assertEquals(listOf(750f, 400f, 0f), stops)
        assertEquals(listOf(100f, 0f, 0f), sheetStopOffsets(300f, 200f, 600f))
        assertEquals(listOf(0f, 0f, 0f), sheetStopOffsets(100f, 250f, 600f))
    }

    @Test fun slowReleaseSettlesOnTheNearestStop() {
        assertEquals(400f, chooseSnapOffset(500f, 0f, stops))
        assertEquals(750f, chooseSnapOffset(700f, 100f, stops))
        assertEquals(0f, chooseSnapOffset(150f, -100f, stops))
    }

    @Test fun flingMovesOneStopInItsDirection() {
        assertEquals(750f, chooseSnapOffset(400f, 1500f, stops))
        assertEquals(0f, chooseSnapOffset(400f, -1500f, stops))
        assertEquals(400f, chooseSnapOffset(0f, 1500f, stops))
        assertEquals(750f, chooseSnapOffset(750f, 1500f, stops))
        assertEquals(0f, chooseSnapOffset(0f, -1500f, stops))
    }

    @Test fun handleTapStepsOpenAndWrapsToThePeek() {
        assertEquals(400f, nextOpenerOffset(750f, stops))
        assertEquals(0f, nextOpenerOffset(400f, stops))
        assertEquals(750f, nextOpenerOffset(0f, stops))
    }

    @Test fun zoomWindowIsTightNearEventsWideOnStraightsAndSmoothBetween() {
        assertEquals(6.0, contextZoomWindowMetres(3.0))
        assertEquals(6.0, contextZoomWindowMetres(8.0))
        assertEquals(14.0, contextZoomWindowMetres(60.0))
        assertEquals(10.0, contextZoomWindowMetres(null))
        val mid = contextZoomWindowMetres(19.0)
        assertTrue(mid > 6.0 && mid < 14.0)
        assertTrue(contextZoomWindowMetres(12.0) < contextZoomWindowMetres(20.0))
    }

    @Test fun walkedPartSplitsAtTheDotProjectedOntoTheRoute() {
        val route = listOf(Offset(0f, 0f), Offset(10f, 0f), Offset(10f, 10f))
        val split = splitRouteAtPosition(route, Offset(4f, 1f))
        assertEquals(listOf(Offset(0f, 0f), Offset(4f, 0f)), split.walked)
        assertEquals(listOf(Offset(4f, 0f), Offset(10f, 0f), Offset(10f, 10f)), split.remaining)
        val later = splitRouteAtPosition(route, Offset(11f, 6f))
        assertEquals(listOf(Offset(0f, 0f), Offset(10f, 0f), Offset(10f, 6f)), later.walked)
        assertEquals(listOf(Offset(10f, 6f), Offset(10f, 10f)), later.remaining)
    }

    @Test fun splitWithoutADotOrRouteKeepsEverythingAhead() {
        val route = listOf(Offset(0f, 0f), Offset(5f, 0f))
        assertEquals(RouteSplit(emptyList(), route), splitRouteAtPosition(route, null))
        assertEquals(RouteSplit(emptyList(), emptyList()), splitRouteAtPosition(emptyList(), Offset(1f, 1f)))
    }

    @Test fun labelsWhileLiveShowDestinationNearbyAndOnRouteRooms() {
        val route = listOf(Offset(0f, 0f), Offset(40f, 0f))
        val dot = Offset(2f, 0f)
        assertTrue(roomLabelVisibleWhileLive(Offset(100f, 50f), dot, route, isDestination = true))
        assertTrue(roomLabelVisibleWhileLive(Offset(2f, 10f), dot, route, false))   // near the dot
        assertTrue(roomLabelVisibleWhileLive(Offset(35f, 2f), dot, route, false))   // far, but on the route
        assertFalse(roomLabelVisibleWhileLive(Offset(35f, 20f), dot, route, false)) // far and off it
        assertFalse(roomLabelVisibleWhileLive(Offset(35f, 20f), null, emptyList(), false))
    }

    @Test fun remainingTextGivesDistanceAndRoundedMinutes() {
        assertEquals("120 m · about 2 min", remainingText(120.0))
        assertEquals("30 m · less than a minute", remainingText(30.0))
        assertEquals("200 m · about 3 min", remainingText(200.0))
    }

    @Test fun bannerTitleNamesTheTurnOrTheStraightRun() {
        assertEquals("In 12 m turn left", instructionTitle(12.2, true))
        assertEquals("In 5 m turn right", instructionTitle(5.0, false))
        assertEquals("Turn left", instructionTitle(1.0, true))
        assertEquals("Continue 10 m", instructionTitle(10.0, null))
        assertEquals("then stairs up to Floor 4", connectorThenText("Stairs", 1, "Floor 4"))
        assertEquals("then lift down to Ground", connectorThenText("Lift", -1, "Ground"))
    }

    @Test fun floorBadgeShortensFloorNumbers() {
        assertEquals("F3", floorBadgeLabel("Floor 3"))
        assertEquals("Ground", floorBadgeLabel(" Ground "))
    }
}
