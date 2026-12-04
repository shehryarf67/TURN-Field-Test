package com.turn.fieldtest.ui.screens

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NavigationCameraProjectionTest {
    @Test
    fun eastFacingFollowTurnsTheRouteUp() {
        val centre = Offset(200f, 300f)
        val projection = NavigationCameraProjection(centre, rotationDegrees = -90f, depthScale = 1f)
        val ahead = projection.project(centre + Offset(50f, 0f))
        assertEquals(centre.x, ahead.x, 0.001f)
        assertEquals(centre.y - 50f, ahead.y, 0.001f)
    }

    @Test
    fun tiltedAndRotatedMapTapsRoundTrip() {
        val projection = NavigationCameraProjection(Offset(208f, 327f), rotationDegrees = 137f, depthScale = 0.68f)
        val point = Offset(89f, 216f)
        val recovered = projection.unproject(projection.project(point))
        assertEquals(point.x, recovered.x, 0.001f)
        assertEquals(point.y, recovered.y, 0.001f)
    }

    @Test
    fun bearingWrapTakesTheShortTurnInEitherDirection() {
        assertEquals(361f, shortestRotationTarget(359f, 1f), 0.001f)
        assertEquals(-1f, shortestRotationTarget(1f, 359f), 0.001f)
    }
}
