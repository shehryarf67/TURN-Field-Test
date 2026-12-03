package com.turn.fieldtest.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.sqrt

/** Which C block connector a landing belongs to. */
enum class CBlockConnector(val key: String, val label: String, val kind: ConnectorKind) {
    EAST_STAIRS("east", "East stairs", ConnectorKind.STAIRS),
    WEST_STAIRS("west", "West stairs", ConnectorKind.STAIRS),
    LIFT("lift", "Lift", ConnectorKind.LIFT);

    companion object { fun parse(key: String) = entries.first { it.key == key } }
}

/** One landing of a C block connector on one floor, in that floor's own metres. */
data class CBlockLanding(val connector: CBlockConnector, val point: MetricPoint, val estimated: Boolean, val basis: String)

/** The bundled landing table (assets/mapper/C-links.json): floor name ("C-F3") -> level and landings. */
data class CBlockLinkTable(
    val storeyMetres: Double,
    val storeySigmaMetres: Double,
    val levels: Map<String, Int>,
    val landings: Map<String, List<CBlockLanding>>,
) {
    fun landing(floorName: String, connector: CBlockConnector): CBlockLanding? = landings[floorName]?.firstOrNull { it.connector == connector }

    companion object {
        fun parse(text: String): CBlockLinkTable {
            val d = Json.parseToJsonElement(text).jsonObject
            require(d.getValue("schemaVersion").jsonPrimitive.int == 1) { "Unknown C block link table" }
            val levels = mutableMapOf<String, Int>(); val landings = mutableMapOf<String, List<CBlockLanding>>()
            d.getValue("floors").jsonArray.forEach { f ->
                val o = f.jsonObject; val name = o.getValue("floor").jsonPrimitive.content
                levels[name] = o.getValue("level").jsonPrimitive.int
                landings[name] = o.getValue("landings").jsonArray.map { l -> l.jsonObject.let {
                    CBlockLanding(CBlockConnector.parse(it.getValue("connector").jsonPrimitive.content),
                        MetricPoint(it.getValue("x").jsonPrimitive.double, it.getValue("y").jsonPrimitive.double),
                        it.getValue("estimated").jsonPrimitive.boolean, it["basis"]?.jsonPrimitive?.content.orEmpty())
                } }
            }
            return CBlockLinkTable(d.getValue("storeyMetres").jsonPrimitive.double, d.getValue("storeySigmaMetres").jsonPrimitive.double, levels, landings)
        }
    }
}

/** A floor of the open building as the C block linker sees it. */
data class CBlockFloor(val floorId: String, val name: String, val level: Int, val mapperVenueId: String? = null)

/** A link the C block linker wants saved. */
data class CBlockPlannedLink(val draft: ConnectorDraft, val accessible: Boolean, val verifiedOnSite: Boolean, val estimated: Boolean)

/**
 * Links the bundled C block floors (FAST-NUCES Islamabad, C-B1 .. C-F5): east and west stairs between adjacent levels,
 * and the lift between every pair of floors (riders can skip floors). Landing numbers are not the same staircase on
 * every floor, so this uses the explicit table in assets/mapper/C-links.json instead of [StairLandingMatcher].
 */
object CBlockLinks {
    const val ASSET = "mapper/C-links.json"
    const val ESTIMATED_SUFFIX = " (estimated position — check on site)"
    const val STAIR_RADIUS_METRES = 2.0
    /** Area radius at an estimated landing: wide enough to catch someone using the real staircase a few metres off. */
    const val ESTIMATED_RADIUS_METRES = 4.0
    private val floorName = Regex("""^C-(B1|GF|F[1-5])$""", RegexOption.IGNORE_CASE)

    /** True for a floor imported from a bundled C block package (by its package venue id or its floor name). */
    fun isCBlockFloor(name: String, mapperVenueId: String?): Boolean =
        mapperVenueId?.startsWith("fast-isb-C-") == true || floorName.matches(name.trim())

    /** The package venue id ("fast-isb-C-F3") recorded in a floor's saved mapper JSON, or null. */
    fun mapperVenueId(mapperSourceJson: String?): String? = mapperSourceJson?.let {
        Regex(""""venueId"\s*:\s*"([^"]+)"""").find(it.take(4000))?.groupValues?.get(1)
    }

    /** Table floor name for [f]: the package floor ("C-F3") when it is in the table and its level matches, else null. */
    fun tableName(f: CBlockFloor, table: CBlockLinkTable): String? {
        val candidates = listOfNotNull(f.mapperVenueId?.removePrefix("fast-isb-"), f.name.trim().uppercase())
        return candidates.map { it.uppercase() }.firstOrNull { table.levels[it] == f.level }
    }

    /** The C block floors of a building (those with a matching table entry), keyed by table floor name. */
    fun cBlockFloors(floors: List<CBlockFloor>, table: CBlockLinkTable): Map<String, CBlockFloor> =
        floors.filter { isCBlockFloor(it.name, it.mapperVenueId) }.mapNotNull { f -> tableName(f, table)?.let { it to f } }
            .distinctBy { it.first }.toMap()

    /** True when the building holds every floor of the table, i.e. the last C block floor has just been added. */
    fun complete(floors: List<CBlockFloor>, table: CBlockLinkTable) = cBlockFloors(floors, table).keys == table.levels.keys

    /**
     * Every C block link for [floors] that [existing] does not already hold (same kind and the same ends within 2 m either
     * way round, or the same kind, floors and name), so running it twice never duplicates a link, even one moved on site. Every
     * link is saved as checked, so tracking uses it straight away; links touching an estimated landing are labelled
     * [ESTIMATED_SUFFIX] and get the wider [ESTIMATED_RADIUS_METRES] area until someone confirms them on site.
     */
    fun plan(floors: List<CBlockFloor>, table: CBlockLinkTable, existing: List<ConnectorDraft>): List<CBlockPlannedLink> {
        val byLevel = cBlockFloors(floors, table).entries.sortedBy { it.value.level }
        fun link(connector: CBlockConnector, a: Map.Entry<String, CBlockFloor>, b: Map.Entry<String, CBlockFloor>): CBlockPlannedLink? {
            val from = table.landing(a.key, connector) ?: return null
            val to = table.landing(b.key, connector) ?: return null
            val estimated = from.estimated || to.estimated
            val draft = ConnectorDraft(connector.kind, a.value.floorId, from.point, b.value.floorId, to.point,
                connector.label + if (estimated) ESTIMATED_SUFFIX else "",
                ConnectorRules.defaultTravelSeconds(connector.kind, a.value.level, b.value.level),
                if (estimated) ESTIMATED_RADIUS_METRES else STAIR_RADIUS_METRES)
            // Saved as checked so tracking uses them at once; an estimated landing keeps its label and a wider area until confirmed.
            return CBlockPlannedLink(draft, connector.kind.stepFree, verifiedOnSite = true, estimated = estimated)
        }
        val stairs = byLevel.zipWithNext().filter { (a, b) -> b.value.level - a.value.level == 1 }.flatMap { (a, b) ->
            listOfNotNull(link(CBlockConnector.EAST_STAIRS, a, b), link(CBlockConnector.WEST_STAIRS, a, b))
        }
        val lift = byLevel.indices.flatMap { i -> (i + 1 until byLevel.size).mapNotNull { j -> link(CBlockConnector.LIFT, byLevel[i], byLevel[j]) } }
        return (stairs + lift).filter { p -> existing.none { e -> sameLink(e, p.draft) } }
    }

    /**
     * True when [e] already is [d]: same kind and the same ends (within 2 m, either way round), or same kind, the same
     * two floors and the same name before any bracket ("East stairs" whose ends the user moved on site).
     */
    private fun sameLink(e: ConnectorDraft, d: ConnectorDraft): Boolean {
        if (e.kind != d.kind) return false
        if (e.sameEndsAs(d)) return true
        fun prefix(label: String) = label.substringBefore(" (").trim().lowercase()
        return setOf(e.fromFloorId, e.toFloorId) == setOf(d.fromFloorId, d.toFloorId) && prefix(e.label) == prefix(d.label)
    }

    /** True for a link the C block linker saved at an estimated landing that nobody has confirmed yet. */
    fun isEstimated(label: String): Boolean = label.endsWith(ESTIMATED_SUFFIX)

    /** The label once the position is confirmed on site: without [ESTIMATED_SUFFIX]. */
    fun confirmedLabel(label: String): String = label.removeSuffix(ESTIMATED_SUFFIX)

    /**
     * For a link the C block linker saved before its links were saved as checked: the checked flag and area radius it
     * should have now, or null when [label] is not one of the linker's names or nothing needs changing. Matched by the
     * linker's exact label ("East stairs", "Lift (estimated position — check on site)"), so links people named
     * themselves are never touched.
     */
    fun upgrade(label: String, kind: ConnectorKind, verifiedOnSite: Boolean, radiusMetres: Double): Pair<Boolean, Double>? {
        CBlockConnector.entries.firstOrNull { it.kind == kind && (label == it.label || label == it.label + ESTIMATED_SUFFIX) } ?: return null
        val radius = if (isEstimated(label)) maxOf(radiusMetres, ESTIMATED_RADIUS_METRES) else radiusMetres
        return if (verifiedOnSite && radius == radiusMetres) null else true to radius
    }

    /**
     * Heights for the C block floors of [floors] that have none yet ([current] holds every floor's saved height), with
     * the floors that already have one kept as they are; null when no C block floor is missing a height.
     */
    fun missingHeights(floors: List<CBlockFloor>, table: CBlockLinkTable, current: Map<String, Double?>): Map<String, Double?>? {
        val fill = elevations(floors, table).filterKeys { current[it] == null }
        if (fill.isEmpty() || cBlockFloors(floors, table).size < 2) return null
        return current + fill
    }

    /** Elevations (level × storey; GF = 0) of the C block floors, keyed by floor id. */
    fun elevations(floors: List<CBlockFloor>, table: CBlockLinkTable): Map<String, Double> =
        cBlockFloors(floors, table).values.associate { it.floorId to it.level * table.storeyMetres }

    /** Height uncertainty per floor: σ grows with the storeys from the ground floor, σₙ = √n · σ_storey. */
    fun elevationSigmas(floors: List<CBlockFloor>, table: CBlockLinkTable): Map<String, Double> =
        cBlockFloors(floors, table).values.associate { it.floorId to Math.round(sqrt(abs(it.level).toDouble()) * table.storeySigmaMetres * 1000.0) / 1000.0 }

    /** The seven bundled C block floors (package floor id -> level), lowest first. */
    val FLOORS: List<Pair<String, Int>> = listOf("C-B1" to -1, "C-GF" to 0, "C-F1" to 1, "C-F2" to 2, "C-F3" to 3, "C-F4" to 4, "C-F5" to 5)

    /**
     * What "Import all 7 C block floors" does with [floors] (every saved floor of every building): it fills the building
     * that already holds the most C block floors (or a new building when none does) with the C floors it lacks. A floor
     * whose level that building already uses for another floor is [CBlockImportPlan.blocked], never replaced.
     */
    fun importPlan(floors: List<ImportFloor>): CBlockImportPlan {
        val target = floors.filter { isCBlockFloor(it.floorName, null) }.groupBy { it.venueId }
            .maxByOrNull { (_, f) -> f.map { it.floorName.uppercase() }.distinct().size }?.key
        val inTarget = floors.filter { it.venueId == target }
        val missing = FLOORS.filter { (name, _) -> inTarget.none { it.floorName.equals(name, ignoreCase = true) } }
        val (blocked, free) = missing.partition { (_, level) -> inTarget.any { it.level == level } }
        return CBlockImportPlan(target, inTarget.firstOrNull()?.venueName, free.map { it.first }, blocked.map { it.first })
    }
}

/** A saved floor as "Import all 7 C block floors" sees it. */
data class ImportFloor(val venueId: String, val venueName: String, val floorName: String, val level: Int)

/** C floors to import into [venueId] (null: a new building), lowest first; [blocked] ones clash with another floor's level. */
data class CBlockImportPlan(val venueId: String?, val venueName: String?, val missing: List<String>, val blocked: List<String>)
