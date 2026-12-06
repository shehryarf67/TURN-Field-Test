package com.turn.fieldtest.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class StairwellMatcherTest {
    private fun floor(id: String, level: Int, vararg s: Pair<String, MetricPoint>) = FloorStairs(id, level, s.toList())

    @Test fun pairsStairwellsInNameOrderBetweenAdjacentLevels() {
        val ground = floor("g", 0, "Stairs B" to MetricPoint(9.0, 1.0), "Stairs A" to MetricPoint(2.0, 2.0))
        val upper = floor("u", 1, "Stairs A" to MetricPoint(3.0, 3.0), "Stairs B" to MetricPoint(8.0, 8.0))
        val result = StairwellMatcher.suggest(listOf(upper, ground), emptyList())
        assertEquals(2, result.size)
        assertTrue(result.all { it.kind == ConnectorKind.STAIRS && it.label == "Stairs" && it.fromFloorId == "g" && it.toFloorId == "u" })
        assertEquals(MetricPoint(2.0, 2.0), result[0].from); assertEquals(MetricPoint(3.0, 3.0), result[0].to)
    }
    @Test fun differingCountsPairOnlyTheFirstOfEach() {
        val result = StairwellMatcher.suggest(listOf(
            floor("g", 0, "A" to MetricPoint(1.0, 1.0), "B" to MetricPoint(9.0, 9.0)), floor("u", 1, "A" to MetricPoint(2.0, 2.0))), emptyList())
        assertEquals(1, result.size)
    }
    @Test fun skipsNonAdjacentFloorsAndLinksThatAlreadyExist() {
        val g = floor("g", 0, "A" to MetricPoint(1.0, 1.0)); val u = floor("u", 1, "A" to MetricPoint(2.0, 2.0)); val top = floor("t", 3, "A" to MetricPoint(1.0, 1.0))
        assertTrue(StairwellMatcher.suggest(listOf(g, top), emptyList()).isEmpty())
        val existing = StairwellMatcher.suggest(listOf(g, u), emptyList())
        assertTrue(StairwellMatcher.suggest(listOf(g, u), existing).isEmpty())
    }
}
