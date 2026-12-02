package com.turn.fieldtest.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CBlockImportPlanTest {
    private fun f(venue: String, name: String, level: Int) = ImportFloor(venue, "Building $venue", name, level)

    @Test fun noCFloorsMeansEverythingIntoANewBuilding() {
        val plan = CBlockLinks.importPlan(listOf(f("home", "Ground", 0)))
        assertNull(plan.venueId)
        assertEquals(CBlockLinks.FLOORS.map { it.first }, plan.missing)
        assertTrue(plan.blocked.isEmpty())
    }

    @Test fun fillsTheBuildingWithTheMostCFloorsAndNeverTouchesATakenLevel() {
        val plan = CBlockLinks.importPlan(listOf(f("a", "C-F4", 4), f("b", "C-F3", 3), f("b", "C-F4", 4), f("b", "Roof", 6),
            f("b", "Lobby", 0)))
        assertEquals("b", plan.venueId)
        assertEquals(listOf("C-B1", "C-F1", "C-F2", "C-F5"), plan.missing)
        assertEquals(listOf("C-GF"), plan.blocked)
    }

    @Test fun aCompleteBlockNeedsNothing() {
        val plan = CBlockLinks.importPlan(CBlockLinks.FLOORS.map { (n, l) -> f("c", n, l) })
        assertTrue(plan.missing.isEmpty() && plan.blocked.isEmpty())
    }
}
