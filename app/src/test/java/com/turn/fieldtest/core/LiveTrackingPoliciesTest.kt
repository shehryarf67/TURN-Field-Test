package com.turn.fieldtest.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LiveTrackingPoliciesTest {
    private fun match(floor: String, x: Double, y: Double = 0.0) = WifiMatchResult(MetricPoint(x, y), floor, emptyList(), 0.9, 2.0, 1.0, 3.0,
        WifiScanFreshness.FRESH, unlikeDatabase = false)
    private fun cloud(floor: String, x: Double, uncertainty: Double = 2.0) = ParticleSummary(MetricPoint(x, 0.0), floor, 1.0, 0.8, uncertainty, uncertainty / 2.146, 100)

    @Test fun aHealthyCloudNeedsTwoAgreeingScansBeforeItJumps() {
        val gate = WifiRelocalizationGate()
        val here = cloud("F1", 0.0)
        assertTrue(gate.allow(match("F1", 3.0), here), "a nearby match is ordinary evidence")
        assertFalse(gate.allow(match("F1", 30.0), here), "one distant scan is held")
        assertFalse(gate.allow(match("F1", 60.0), here), "a second scan elsewhere does not agree")
        assertTrue(gate.allow(match("F1", 62.0), here), "two agreeing scans relocalise")
        assertFalse(gate.allow(match("F2", 0.0), here), "another floor is a jump too")
        assertTrue(gate.allow(match("F2", 1.0), here))
    }

    @Test fun nearbyFixAcrossAWallNeedsTwoScansOnTheSameSide() {
        val room = MetricPolygon(listOf(MetricPoint(-1.0, -2.0), MetricPoint(7.0, -2.0),
            MetricPoint(7.0, 2.0), MetricPoint(-1.0, 2.0)))
        val map = MapFloor("F1", listOf(room), listOf(
            WallSegment("first-wall", MetricPoint(1.0, -2.0), MetricPoint(1.0, 2.0)),
            WallSegment("second-wall", MetricPoint(3.0, -2.0), MetricPoint(3.0, 2.0)),
        ))
        val gate = WifiRelocalizationGate()
        val here = cloud("F1", 0.0)
        assertEquals(WifiGateDecision.HOLD, gate.decide(match("F1", 2.0), here, geometry = map))
        assertEquals(WifiGateDecision.HOLD, gate.decide(match("F1", 4.0), here, geometry = map))
        assertEquals(WifiGateDecision.RECENTRE, gate.decide(match("F1", 4.2), here, geometry = map))
    }

    @Test fun standingStillOnlyAConfidentScanThatAgreesWithThePreviousOneCorrects() {
        val gate = WifiRelocalizationGate()
        val here = cloud("F1", 0.0)
        assertEquals(WifiGateDecision.IGNORE, gate.decide(match("F1", 2.0), here, stationary = true), "first scan: nothing to agree with")
        assertEquals(WifiGateDecision.CORRECT, gate.decide(match("F1", 3.0), here, stationary = true), "agrees with the previous scan")
        assertEquals(WifiGateDecision.IGNORE, gate.decide(match("F1", 12.0), here, stationary = true), "jumped 9 m")
        assertEquals(WifiGateDecision.CORRECT, gate.decide(match("F1", 2.0), here, stationary = false), "walking: as usual")
    }

    @Test fun anUnsureOrLostCloudOrTheUserIsNeverHeld() {
        val gate = WifiRelocalizationGate()
        assertTrue(gate.allow(match("F1", 30.0), cloud("F1", 0.0, uncertainty = 12.0)))
        assertTrue(gate.allow(match("F1", 30.0), null))
        assertTrue(gate.allow(match("F1", 30.0), cloud("F1", 0.0), userRequested = true))
    }

    private fun link(id: String, label: String, from: String, fx: Double, to: String, verified: Boolean = true) = FloorLinkInput(id,
        ConnectorKind.STAIRS, from, MetricPoint(fx, 0.0), to, MetricPoint(fx, 0.0), 2.0, true, true, verified, 20.0, label)
    private val names = mapOf("a" to "C-F2", "b" to "C-F3")

    @Test fun linksOffNameTheLinkItsFloorsAndWhy() {
        val links = listOf(link("e", "East stairs (estimated position — check on site)", "a", 0.0, "b"), link("w", "West stairs", "a", 40.0, "b"))
        val off = listOf(ExcludedLink("e", links[0].label, ExclusionReason.UNVERIFIED))
        assertEquals("1 link off: East stairs C-F2–C-F3 (not checked on site)", linksOffSummary(off, links, names))
        assertNull(linksOffSummary(emptyList(), links, names))
        val many = (1..5).map { ExcludedLink("x$it", "Lift", ExclusionReason.DISABLED) }
        assertEquals("5 links off: Lift (switched off), Lift (switched off), Lift (switched off) +2 more", linksOffSummary(many, links, names))
    }

    @Test fun aRejectedFloorChangeSaysWhichLinkToCheck() {
        val links = listOf(link("e", "East stairs", "a", 0.0, "b"), link("w", "West stairs", "a", 40.0, "b"))
        val off = listOf(ExcludedLink("e", "East stairs", ExclusionReason.UNVERIFIED))
        assertEquals("Floor change not followed · East stairs C-F2–C-F3 is off (not checked on site), 3 m from you",
            rejectedLinkHint("a", MetricPoint(3.0, 0.0), links, off, names))
        assertEquals("Floor change not followed · nearest link West stairs C-F2–C-F3 is 37 m away; check where it is on Floor links",
            rejectedLinkHint("a", MetricPoint(3.0, 0.0), links.drop(1), emptyList(), names))
        assertEquals("Floor change not followed · you were at West stairs C-F2–C-F3; check its other end on Floor links",
            rejectedLinkHint("b", MetricPoint(41.0, 0.0), links, off, names))
    }
}
