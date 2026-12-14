package com.turn.fieldtest.platform.sensors

import java.util.Locale

/** The "BATTERY level=87 temp_c=31.5 charging=false" note written into a recording every minute (heat and drain over a walk). */
object BatteryMarker {
    const val INTERVAL_MILLIS = 60_000L

    /** [tempTenthsC] is Android's temperature in tenths of a degree; an unknown value is written as "unknown". */
    fun text(level: Int, scale: Int, tempTenthsC: Int, plugged: Int): String {
        val percent = if (level >= 0 && scale > 0) (level * 100 + scale / 2) / scale else null
        val temp = if (tempTenthsC != Int.MIN_VALUE) String.format(Locale.ROOT, "%.1f", tempTenthsC / 10.0) else "unknown"
        return "BATTERY level=${percent ?: "unknown"} temp_c=$temp charging=${plugged > 0}"
    }
}
