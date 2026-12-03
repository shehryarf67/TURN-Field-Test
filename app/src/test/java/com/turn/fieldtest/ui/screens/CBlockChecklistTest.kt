package com.turn.fieldtest.ui.screens

import com.turn.fieldtest.core.CBlockLinks
import com.turn.fieldtest.core.ConnectorKind
import com.turn.fieldtest.data.local.VerticalTransitionEntity
import com.turn.fieldtest.data.repository.FloorConnector
import com.turn.fieldtest.ui.FloorSurveyProgress
import kotlin.test.Test
import kotlin.test.assertEquals

class CBlockChecklistTest {
    private fun link(label: String, verified: Boolean) = FloorConnector(VerticalTransitionEntity(id = label + verified, fromFloorId = "a", toFloorId = "b",
        kind = "STAIRS", fromXMetres = 1.0, fromYMetres = 1.0, toXMetres = 1.0, toYMetres = 1.0, label = label, travelTimeSeconds = 15.0,
        accessible = false, verifiedOnSite = verified), ConnectorKind.STAIRS, "a", 0, "b", 1)

    @Test fun stepsTickAsTheBlockIsSetUp() {
        assertEquals(listOf(false, false, false, false, false), cBlockChecklist(2, emptyList(), emptyList()).map { it.second })
        // Two floors: east + west stairs and one lift = 3 links.
        val links = listOf(link("East stairs", true), link("West stairs" + CBlockLinks.ESTIMATED_SUFFIX, false), link("Lift", true))
        val survey = listOf(FloorSurveyProgress("a", "C-F3", 3, 5, 5), FloorSurveyProgress("b", "C-F4", 4, 5, 5))
        assertEquals(listOf(false, true, true, false, false), cBlockChecklist(2, links, survey).map { it.second })
        // Saved checked, the estimated link still waits for Confirm position, which drops its note.
        assertEquals(listOf(false, true, true, false, false),
            cBlockChecklist(2, links.map { it.copy(entity = it.entity.copy(verifiedOnSite = true)) }, survey).map { it.second })
        val checked = links.map { it.copy(entity = it.entity.copy(verifiedOnSite = true, label = CBlockLinks.confirmedLabel(it.entity.label))) }
        assertEquals(listOf(false, true, true, true, false), cBlockChecklist(2, checked, survey).map { it.second })
        assertEquals("Import all 7 floors (7 of 7)", cBlockChecklist(7, emptyList(), emptyList()).first().first)
        assertEquals(true, cBlockChecklist(7, emptyList(), emptyList()).first().second)
    }
}
