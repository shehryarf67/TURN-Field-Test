package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Batch B: wall hits refill instead of resampling, and one stray particle at the stairs does not change the floor. */
class ParticleFilterBatchBTest {
    private fun rectangle(left: Double, bottom: Double, right: Double, top: Double) = MetricPolygon(listOf(
        MetricPoint(left, bottom), MetricPoint(right, bottom), MetricPoint(right, top), MetricPoint(left, top)))

    private val f1 = MapFloor("F1", listOf(rectangle(0.0, 0.0, 10.0, 10.0)),
        walls = listOf(WallSegment("w1", MetricPoint(3.0, 0.0), MetricPoint(3.0, 4.0))))
    private val f2 = MapFloor("F2", listOf(rectangle(8.0, 4.0, 28.0, 14.0)))
    private val map = MetricMap(listOf(f1, f2).associateBy { it.id })
    private val stairs = FloorLinkInput("stairs", ConnectorKind.STAIRS, "F1", MetricPoint(2.0, 2.0), "F2", MetricPoint(15.0, 8.0),
        2.0, true, true, true, 15.0, "stairs")
    private val topology = FloorTopologyBuilder.build("F1", map.floors, mapOf("F1" to 0, "F2" to 1), listOf(stairs), false).topology
    private val config = ParticleFilterConfig(particleCount = 200)

    // ----- 10. Wall hits -----

    @Test fun aWallHitRefillsRejectedParticlesWithoutResamplingEverything() {
        val pf = ParticleFilter(map, config, 11L).apply {
            initialize(AbsoluteFix(MetricPoint(2.8, 1.0), "F1", AbsoluteFixSource.MANUAL), 0.2)
        }
        val result = pf.predictStep(0.6, 0.0) // east, through the wall at x = 3 for most of the cloud
        assertTrue(result.accepted)
        assertTrue(result.rejectedParticleCount > 0, "some particles hit the wall")
        assertEquals(config.particleCount, pf.particles.size)
        assertEquals(1.0, pf.particles.sumOf { it.weight }, 1e-9)
        val survivors = config.particleCount - result.rejectedParticleCount
        val distinct = pf.particles.map { it.position }.distinct().size
        assertTrue(distinct > survivors, "refilled particles carry fresh noise ($distinct distinct vs $survivors survivors)")
        assertTrue(pf.particles.all { f1.isWalkable(it.position) })
        assertNotNull(pf.summary())
    }

    // ----- 12. Eligible weight threshold -----

    /** A filter whose share of weight inside the stairs link is in [low, high], found by moving the cloud sideways. */
    private fun cloudWithShare(low: Double, high: Double): ParticleFilter {
        for (offset in 0..60) {
            val x = 2.0 + offset * 0.1
            val pf = ParticleFilter(map, config, 7L, topology).apply {
                initialize(AbsoluteFix(MetricPoint(x, 2.0), "F1", AbsoluteFixSource.MANUAL), 0.6)
            }
            val share = pf.portalWeights()[0] ?: 0.0
            if (share in low..high) return pf
        }
        error("no cloud with a link share in $low..$high")
    }

    private fun up() = VerticalEvidence(VerticalDirection.UP, setOf(1), VerticalKindHint.STAIRS, 0.85, 0.15, 0.5)

    @Test fun lessThanAFifthOfTheWeightInTheLinkIsRejected() {
        val pf = cloudWithShare(0.05, 0.18)
        val before = pf.particles
        assertFalse(pf.applyVerticalEvidence(up()).accepted)
        assertEquals(before, pf.particles)
    }

    @Test fun aFifthOrMoreOfTheWeightInTheLinkIsAccepted() {
        val pf = cloudWithShare(0.22, 0.6)
        assertTrue(pf.applyVerticalEvidence(up()).accepted)
    }

    @Test fun theNearestLinkStillMovesTheCloudWhenTheLinkShareIsTooSmall() {
        val pf = cloudWithShare(0.05, 0.18)
        val near = assertNotNull(pf.summary())
        val moved = pf.moveThroughNearestLink(up(), near.floorId, near.position)
        assertTrue(moved.accepted)
        assertEquals("F2", assertNotNull(pf.summary()).floorId)
    }
}
