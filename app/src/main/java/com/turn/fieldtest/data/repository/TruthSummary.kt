package com.turn.fieldtest.data.repository

import com.turn.fieldtest.data.local.TestSampleEntity

/** The "Mark true position" results of one session: how many, the mean error of the fused position, and floor hits. */
data class TruthSummary(val count: Int, val meanErrorMetres: Double?, val floorMatchShare: Double?) {
    companion object {
        fun of(samples: List<TestSampleEntity>): TruthSummary {
            val errors = samples.mapNotNull { it.fusedHorizontalErrorMetres?.takeIf(Double::isFinite) }
            val floors = samples.mapNotNull { it.fusedFloorCorrect }
            return TruthSummary(samples.size, errors.takeIf { it.isNotEmpty() }?.average(),
                floors.takeIf { it.isNotEmpty() }?.let { list -> list.count { it }.toDouble() / list.size })
        }
    }
}
