package com.turn.fieldtest.ui

import com.turn.fieldtest.core.BarometerHealth
import com.turn.fieldtest.core.FloorSources
import com.turn.fieldtest.core.FloorState
import com.turn.fieldtest.ui.screens.floorSourcesSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveFloorSourceBannerTest {
    private fun floor(detectedBy: String?) = LiveFloorUi("f3", "C-F3", 3, 0.95, FloorState.CONFIRMED, BarometerHealth.OK, 1L,
        emptyList(), "f1", detectedBy)

    @Test fun theBannerSaysWhichSourceChangedTheFloor() {
        assertEquals("You're on C-F3 · detected by Barometer", floorBannerText(floor("Barometer")))
        assertEquals("You're on C-F3", floorBannerText(floor(null)), "unchanged before any detected change")
    }

    @Test fun summaryNamesTheSourcesBeingTested() {
        assertEquals("All on", floorSourcesSummary(FloorSources()))
        assertEquals("Testing: Wi-Fi + Lift motion only", floorSourcesSummary(FloorSources(barometer = false, stepCues = false)))
        assertEquals("All off · floors change only when you relocalise", floorSourcesSummary(FloorSources(false, false, false, false)))
    }
}
