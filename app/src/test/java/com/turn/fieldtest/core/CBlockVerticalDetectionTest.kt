package com.turn.fieldtest.core

import com.turn.fieldtest.core.replay.SyntheticPressure
import com.turn.fieldtest.core.replay.replayPressure
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A realistic C block storey (25 steps x 6 in = 3.81 m) with phone-grade barometer jitter (about 0.1 hPa peak, Gaussian
 * sigma 0.04 hPa) at 5, 10 and 25 Hz: one
 * storey of stairs over 20-40 s and of lift over 8-15 s must each give exactly one event; walking on the level none.
 */
class CBlockVerticalDetectionTest {
    private val storey = 3.81
    private val config = FloorDetectionConfig()
    private val seeds = 1L..12L
    private val rates = listOf(5.0, 10.0, 25.0)

    private fun events(trace: com.turn.fieldtest.core.replay.PressureTrace) = replayPressure(trace, config).events

    @Test
    fun oneStoreyOfStairsOverTwentyToFortySecondsGivesOneStairsEvent() {
        for (hz in rates) for (seconds in listOf(20.0, 30.0, 40.0)) for (seed in seeds) for (up in listOf(true, false)) {
            val sign = if (up) 1.0 else -1.0
            val trace = SyntheticPressure(seed, sampleHz = hz, noiseHpa = 0.04)
                .walk(15.0).climb(sign * storey, seconds, stepHz = 1.2).walk(25.0).build()
            val found = events(trace)
            val label = "$hz Hz, $seconds s, ${if (up) "up" else "down"}, seed $seed"
            assertEquals(1, found.size, "$label: $found")
            val event = found.single()
            assertEquals(setOf(1), event.floorCandidates, label)
            assertEquals(if (up) VerticalDirection.UP else VerticalDirection.DOWN, event.direction, label)
            assertEquals(VerticalKindHint.STAIRS, event.kind, label)
        }
    }

    @Test
    fun oneStoreyOfLiftOverEightToFifteenSecondsGivesOneStepFreeEvent() {
        for (hz in rates) for (seconds in listOf(8.0, 12.0, 15.0)) for (seed in seeds) for (up in listOf(true, false)) {
            val sign = if (up) 1.0 else -1.0
            val trace = SyntheticPressure(seed, sampleHz = hz, noiseHpa = 0.04)
                .walk(10.0).stand(6.0).climb(sign * storey, seconds, stepHz = 0.0).stand(8.0).walk(15.0).build()
            val found = events(trace)
            val label = "$hz Hz, $seconds s, ${if (up) "up" else "down"}, seed $seed"
            assertEquals(1, found.size, "$label: $found")
            val event = found.single()
            assertEquals(setOf(1), event.floorCandidates, label)
            // A slow lift is not fast enough to be called LIFT; it is never STAIRS (no steps during the ride).
            kotlin.test.assertNotEquals(VerticalKindHint.STAIRS, event.kind, label)
        }
    }

    @Test
    fun walkingOnTheLevelWithPhoneNoiseGivesNoEvent() {
        for (hz in rates) for (seed in seeds) {
            val trace = SyntheticPressure(seed, sampleHz = hz, noiseHpa = 0.04).walk(300.0).stand(60.0).walk(300.0).build()
            assertEquals(emptyList(), events(trace), "$hz Hz, seed $seed")
        }
    }
}
