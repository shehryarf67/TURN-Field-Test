package com.turn.fieldtest.core

/**
 * A floor whose drawing is a mirror image of the real building (left and right swapped, forward and back correct).
 * Stored geometry is never touched: the device's turns are reflected about the declared start direction instead, so
 * the dot's turns and sideways movement match the drawing while rooms, spots and links keep their coordinates.
 */
object MirroredFrame {
    /**
     * Off for every floor (it was on for the C block floors, but reflecting about a sideways start direction swapped up
     * and down in the field). Only an explicit choice on the switch turns it on.
     */
    @Suppress("UNUSED_PARAMETER")
    fun defaultFor(name: String, mapperVenueId: String?): Boolean = false

    fun isMirrored(floorId: String, name: String, mapperVenueId: String?, overrides: Map<String, Boolean>): Boolean =
        overrides[floorId] ?: defaultFor(name, mapperVenueId)

    /**
     * Map heading for a floor: [sensorHeading] is the heading the sensors give in a normal (unmirrored) frame, started
     * at [anchor] (the declared direction). A mirrored floor reflects every turn about [anchor].
     */
    fun mapHeading(anchor: Double, sensorHeading: Double, mirrored: Boolean): Double =
        if (mirrored) normalizeRadians(2 * anchor - sensorHeading) else normalizeRadians(sensorHeading)

    /** Preferences encoding: "floorId=true". */
    fun encode(overrides: Map<String, Boolean>): Set<String> = overrides.map { (id, on) -> "$id=$on" }.toSet()
    fun decode(stored: Set<String>?): Map<String, Boolean> = stored.orEmpty().mapNotNull { entry ->
        val id = entry.substringBeforeLast('=', ""); val on = entry.substringAfterLast('=').toBooleanStrictOrNull()
        if (id.isEmpty() || on == null) null else id to on
    }.toMap()
}
