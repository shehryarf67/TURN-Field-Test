package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Floor heights with ± uncertainty (schema 9): Gaussian judging of rides, with parity when σ is unset. */
class FloorElevationUncertaintyTest {
    private val vertical = VerticalMotionConfig()
    private val names = listOf("B1", "GF", "F1", "F2", "F3", "F4", "F5")
    private val levels = names.withIndex().associate { (i, n) -> n to i - 1 }
    private val storey = 3.81
    private val heights = levels.mapValues { (_, l) -> l * storey }
    private val sigmas = FloorElevations.sigmasFromStorey(levels, heights, 0.15)
    private val cBlock = requireNotNull(FloorElevations.of(levels, heights, sigmas))
    private val plain = requireNotNull(FloorElevations.of(levels, heights))

    @Test
    fun sigmaAccumulatesWithStoreysFromTheGroundFloor() {
        assertEquals(0.0, sigmas.getValue("GF"))
        assertEquals(0.15, sigmas.getValue("B1"), 1e-12)
        assertEquals(0.15 * kotlin.math.sqrt(5.0), sigmas.getValue("F5"), 1e-12)
        assertNotNull(cBlock.sigmaMetres); assertNull(plain.sigmaMetres)
        assertEquals(0.15, cBlock.storeySigmaMetres!!, 1e-12, "the per-storey sigma behind the per-floor values"); assertNull(plain.storeySigmaMetres)
        assertTrue(cBlock.describe().contains("F5=19.05±0.34"))
        assertEquals("B1=-3.81, GF=0.00, F1=3.81, F2=7.62, F3=11.43, F4=15.24, F5=19.05", plain.describe())
    }

    @Test
    fun withoutAnUncertaintyOnEveryFloorTheOldRuleApplies() {
        assertNull(FloorElevations.of(levels, heights, sigmas - "F3")!!.sigmaMetres, "one floor without σ keeps the rounding rule")
        assertNull(FloorElevations.of(levels, heights, sigmas + ("F3" to 9.0))!!.sigmaMetres, "an implausible σ is ignored")
        // Parity: σ unset gives exactly the rounding rule's candidates for every height change.
        var dh = -25.0
        while (dh <= 25.0) {
            val expected = listOf("GF").mapNotNull { floorCountCandidates(plain.floorsFor(it, dh), vertical) }.flatten().toSortedSet().ifEmpty { null }
            assertEquals(expected, plain.candidates(listOf("GF"), dh, vertical), "Δh=$dh")
            dh += 0.05
        }
    }

    @Test
    fun clearRidesGiveOneCandidate() {
        assertEquals(setOf(1), cBlock.candidates(listOf("GF"), 3.7, vertical))
        assertEquals(setOf(2), cBlock.candidates(listOf("F1"), 7.9, vertical))
        assertEquals(setOf(3), cBlock.candidates(listOf("F2"), -11.2, vertical))
        assertEquals(setOf(5), cBlock.candidates(listOf("GF"), 19.0, vertical))
    }

    @Test
    fun anAmbiguousHeightKeepsTwoCandidates() {
        // Halfway between one and two storeys: both stay for the links and Wi-Fi to settle.
        assertEquals(setOf(1, 2), cBlock.candidates(listOf("GF"), 1.5 * storey, vertical))
        assertEquals(setOf(3, 4), cBlock.candidates(listOf("F1"), 3.5 * storey, vertical))
    }

    @Test
    fun tooSmallAChangeIsStillNoFloorAndTheTopFloorFallsBackToRounding() {
        assertNull(cBlock.candidates(listOf("GF"), 1.0, vertical))
        // Nothing above F5: the rounding rule decides (the filter then rejects it for lack of a link).
        assertEquals(plain.candidates(listOf("F5"), 3.9, vertical), cBlock.candidates(listOf("F5"), 3.9, vertical))
    }

    @Test
    fun theLikelihoodIsSharperThanRoundingWhereTheStoreyErrorIsSmall() {
        // 5.2 m from GF: rounding sees 1.36 storeys (ambiguous with integerTolerance 0.35 → {1, 2});
        // with σ the one-storey floor is far more likely.
        assertEquals(setOf(1, 2), plain.candidates(listOf("GF"), 5.25, vertical))
        assertEquals(setOf(1), cBlock.candidates(listOf("GF"), 5.25, vertical))
    }
}
