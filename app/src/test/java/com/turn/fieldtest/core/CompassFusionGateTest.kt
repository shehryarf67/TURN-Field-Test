package com.turn.fieldtest.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompassFusionGateTest {
    private val s = 1_000_000_000L
    private val config = CompassGateConfig()

    private fun gateWith(vararg fieldMicroTesla: Double, startSeconds: Double = 0.0): CompassFusionGate = CompassFusionGate(config).apply {
        fieldMicroTesla.forEachIndexed { i, m -> onMagneticField(((startSeconds + i * 0.1) * s).toLong(), m, 0.0, 0.0) }
    }

    private fun steady(n: Int = 30, value: Double = config.expectedMicroTesla) = DoubleArray(n) { value }

    @Test fun aSteadyEarthLikeFieldWithGoodAccuracyOpensTheGate() {
        val g = gateWith(*steady())
        assertNull(g.rejection(3 * s, 3)); assertTrue(g.open(3 * s, 3))
    }

    @Test fun lowAccuracyOrNoRecentReadingsClosesIt() {
        val g = gateWith(*steady())
        assertEquals("compass accuracy low", g.rejection(3 * s, 0))
        assertEquals("no recent magnetometer readings", g.rejection(300 * s, 3), "readings older than the window do not count")
        assertEquals("no recent magnetometer readings", CompassFusionGate(config).rejection(s, 3))
    }

    @Test fun aFieldThatIsNotEarthsOrIsUnsteadyClosesIt() {
        val strong = gateWith(*steady(value = config.expectedMicroTesla + config.toleranceMicroTesla + 20.0))
        assertNotNull(strong.rejection(3 * s, 3)); assertTrue(strong.rejection(3 * s, 3)!!.contains("not Earth's"))
        val jumpy = gateWith(*DoubleArray(30) { if (it % 2 == 0) config.expectedMicroTesla - 15.0 else config.expectedMicroTesla + 15.0 })
        assertEquals("field unsteady", jumpy.rejection(3 * s, 3))
    }

    @Test fun resetForgetsTheReadings() {
        val g = gateWith(*steady()); g.reset()
        assertEquals("no recent magnetometer readings", g.rejection(3 * s, 3))
    }
}
