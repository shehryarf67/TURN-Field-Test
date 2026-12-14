package com.turn.fieldtest.platform.sensors

import kotlin.test.Test
import kotlin.test.assertEquals

class BatteryMarkerTest {
    @Test fun levelTemperatureAndChargingAreWrittenInPlainUnits() {
        assertEquals("BATTERY level=87 temp_c=31.5 charging=false", BatteryMarker.text(87, 100, 315, 0))
        assertEquals("BATTERY level=50 temp_c=30.0 charging=true", BatteryMarker.text(127, 255, 300, 2))
    }

    @Test fun unknownValuesAreSaidSo() {
        assertEquals("BATTERY level=unknown temp_c=unknown charging=false", BatteryMarker.text(-1, -1, Int.MIN_VALUE, 0))
    }
}
