package com.turn.fieldtest.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Floor counts for a barometric height change of [floors] storeys (unsigned): null when it is below
 * [VerticalMotionConfig.minimumFloorFraction] of a storey, otherwise the nearest whole count, or both neighbours
 * (never 0) when the residual exceeds [VerticalMotionConfig.integerTolerance]. This is the rule
 * [VerticalMotionDetector] has always applied to `|Δh| / floorHeightMetres`.
 */
fun floorCountCandidates(floors: Double, config: VerticalMotionConfig): Set<Int>? {
    val x = abs(floors)
    if (!x.isFinite() || x < config.minimumFloorFraction) return null
    val nearest = x.roundToInt()
    return if (abs(x - nearest) > config.integerTolerance) {
        (setOf(floor(x).toInt(), ceil(x).toInt()) - 0).ifEmpty { null }
    } else {
        setOf(maxOf(1, nearest))
    }
}

/**
 * Real floor elevations of one building (metres above any common datum, e.g. ground floor = 0), so a vertical event is
 * judged against the actual height between the floors involved instead of the nominal storey
 * ([VerticalMotionConfig.floorHeightMetres]). A 2.7 m house storey is then one floor, not 0.77 of a 3.5 m one.
 *
 * Built only by [of], which returns null unless every floor has a finite elevation and elevations rise with level by
 * a plausible storey ([MIN_STOREY_METRES]..[MAX_STOREY_METRES] per level). Null means "nominal storey height", which is
 * exactly the behaviour before elevations existed (parity).
 */
class FloorElevations private constructor(
    val elevationMetres: Map<String, Double>,
    val levels: Map<String, Int>,
    /**
     * Schema 9: the uncertainty (1 σ, metres) of each floor's elevation, or null when any floor has none. With it a
     * vertical event is judged with a Gaussian likelihood per candidate floor ([candidates]); without it, by the
     * nominal-storey rounding rule exactly as before (parity).
     */
    val sigmaMetres: Map<String, Double>? = null,
) {
    /** (elevation, level) of every floor, lowest first: the piecewise-linear "level at height" curve. */
    private val curve: List<Pair<Double, Double>> = levels.keys.sortedBy { levels.getValue(it) }
        .map { elevationMetres.getValue(it) to levels.getValue(it).toDouble() }

    /**
     * The per-storey σ behind [sigmaMetres] (they grow as √n · σ_storey from the floor nearest 0 m): the largest
     * σ_floor / √n. The height between two floors n storeys apart is uncertain by √n · σ_storey, not by the two floors'
     * σ combined, which would count the shared storeys twice.
     */
    val storeySigmaMetres: Double? = sigmaMetres?.let { s ->
        val ref = levels.keys.minBy { abs(elevationMetres.getValue(it)) }.let { levels.getValue(it) }
        levels.entries.filter { it.value != ref }.maxOfOrNull { s.getValue(it.key) / sqrt(abs(it.value - ref).toDouble()) } ?: 0.0
    }

    /** The lowest per-level storey height of the building (the most sensitive one for "is this a floor at all"). */
    val smallestStoreyMetres: Double = curve.zipWithNext { a, b -> (b.first - a.first) / (b.second - a.second) }.min()

    /** Height from [fromFloorId] up to [toFloorId] (negative going down). */
    fun expectedHeight(fromFloorId: String, toFloorId: String): Double =
        elevationMetres.getValue(toFloorId) - elevationMetres.getValue(fromFloorId)

    /** Average per-level storey between two floors; the smallest storey for the same floor. */
    fun storeyMetres(a: String, b: String): Double {
        val levelGap = abs(levels.getValue(b) - levels.getValue(a))
        return if (levelGap == 0) smallestStoreyMetres else abs(expectedHeight(a, b)) / levelGap
    }

    /**
     * Signed fractional number of levels covered by [heightDeltaMetres] starting on [fromFloorId]: the level at the
     * reached height on the elevation curve (extrapolated with the end storeys beyond the top and bottom floors),
     * minus the start level. With every storey 3.5 m this is `heightDelta / 3.5`.
     */
    fun floorsFor(fromFloorId: String, heightDeltaMetres: Double): Double {
        val start = elevationMetres.getValue(fromFloorId)
        return levelAt(start + heightDeltaMetres) - levels.getValue(fromFloorId)
    }

    /**
     * Floor-count candidates for a height change that started on any of [fromFloorIds] (floors not in this building
     * are ignored): the union of [floorCountCandidates] per start floor, or null when no start floor sees a floor-sized
     * change.
     */
    fun candidates(fromFloorIds: Collection<String>, heightDeltaMetres: Double, config: VerticalMotionConfig): Set<Int>? {
        val rounded = fromFloorIds.filter { it in elevationMetres }.distinct()
            .mapNotNull { floorCountCandidates(floorsFor(it, heightDeltaMetres), config) }
            .flatten().toSortedSet().ifEmpty { null }
        if (sigmaMetres == null || rounded == null) return rounded
        return gaussianCandidates(fromFloorIds, heightDeltaMetres, config) ?: rounded
    }

    /**
     * Floor counts by likelihood when every floor has a σ: for each start floor s and each floor ℓ in the direction
     * of travel, N(Δh; elev(ℓ) − elev(s), √(σ_baro² + σ_storey² · |ℓ − s|)). Candidates within [VerticalMotionConfig.
     * candidateRelativeLikelihood] of the best are kept, so a close call stays two candidates for the particle filter,
     * links and Wi-Fi to settle. Null when no floor lies in that direction (the rounding rule then applies).
     */
    fun gaussianCandidates(fromFloorIds: Collection<String>, heightDeltaMetres: Double, config: VerticalMotionConfig): Set<Int>? {
        val storeySigma = storeySigmaMetres ?: return null
        if (!heightDeltaMetres.isFinite() || heightDeltaMetres == 0.0) return null
        val scored = fromFloorIds.filter { it in elevationMetres }.distinct().flatMap { start ->
            levels.keys.filter { it != start && expectedHeight(start, it) * heightDeltaMetres > 0.0 }.map { target ->
                val storeys = abs(levels.getValue(target) - levels.getValue(start))
                val sd = sqrt(config.heightSigmaMetres * config.heightSigmaMetres + storeySigma * storeySigma * storeys)
                val z = (heightDeltaMetres - expectedHeight(start, target)) / sd
                abs(levels.getValue(target) - levels.getValue(start)) to exp(-0.5 * z * z) / sd
            }
        }
        val best = scored.maxOfOrNull { it.second } ?: return null
        if (best <= 0.0) return null
        return scored.filter { it.second >= config.candidateRelativeLikelihood * best }.map { it.first }.toSortedSet().ifEmpty { null }
    }

    /** "F0=0.00, F1=2.70" (lowest first), for the CONFIG event; "F1=2.70±0.15" once floors carry an uncertainty. */
    fun describe(): String = levels.keys.sortedBy { levels.getValue(it) }
        .joinToString(", ") { id ->
            String.format(Locale.ROOT, "%s=%.2f", id, elevationMetres.getValue(id)) +
                (sigmaMetres?.let { String.format(Locale.ROOT, "±%.2f", it.getValue(id)) } ?: "")
        }

    private fun levelAt(elevation: Double): Double {
        val i = when {
            elevation <= curve.first().first -> 0
            elevation >= curve.last().first -> curve.size - 2
            else -> curve.indexOfLast { it.first <= elevation }.coerceAtMost(curve.size - 2)
        }
        val (e0, l0) = curve[i]
        val (e1, l1) = curve[i + 1]
        return l0 + (elevation - e0) * (l1 - l0) / (e1 - e0)
    }

    override fun equals(other: Any?): Boolean =
        other is FloorElevations && other.elevationMetres == elevationMetres && other.levels == levels && other.sigmaMetres == sigmaMetres

    override fun hashCode(): Int = 31 * (31 * elevationMetres.hashCode() + levels.hashCode()) + sigmaMetres.hashCode()

    override fun toString(): String = "FloorElevations(${describe()})"

    companion object {
        const val MIN_STOREY_METRES = 1.5
        const val MAX_STOREY_METRES = 10.0
        const val MAX_ABS_ELEVATION_METRES = 1000.0

        /**
         * Elevations for the floors in [levels], or null (nominal storey height) when there are fewer than two floors
         * or [validationError] finds a problem: a missing elevation on any floor, for example, keeps today's behaviour.
         */
        fun of(levels: Map<String, Int>, elevations: Map<String, Double?>, sigmas: Map<String, Double?> = emptyMap()): FloorElevations? {
            if (levels.size < 2 || validationError(levels, elevations) != null) return null
            // Uncertainties count only when every floor has a valid one; otherwise the rounding rule applies as before.
            val s = levels.keys.associateWith { sigmas[it] }.takeIf { m -> m.values.all { it != null && sigmaError(it) == null } }
                ?.mapValues { it.value!! }
            return FloorElevations(levels.keys.associateWith { elevations.getValue(it)!! }, levels.toMap(), s)
        }

        const val MAX_SIGMA_METRES = 3.0

        /** Why [sigma] cannot be a floor-height uncertainty, or null: 0-3 m. */
        fun sigmaError(sigma: Double): String? =
            if (!sigma.isFinite() || sigma < 0.0 || sigma > MAX_SIGMA_METRES) "Uncertainty must be 0-3 m" else null

        /**
         * Per-floor uncertainties from a per-storey σ: it accumulates over the storeys from the reference floor (the
         * one nearest elevation 0, e.g. the ground floor), σₙ = √n · σ_storey.
         */
        fun sigmasFromStorey(levels: Map<String, Int>, elevations: Map<String, Double?>, storeySigmaMetres: Double): Map<String, Double> {
            require(sigmaError(storeySigmaMetres) == null) { "Uncertainty must be 0-3 m" }
            val ref = levels.keys.minByOrNull { abs(elevations[it] ?: Double.MAX_VALUE) }?.let { levels.getValue(it) } ?: 0
            return levels.mapValues { (_, level) -> sqrt(abs(level - ref).toDouble()) * storeySigmaMetres }
        }

        /**
         * Why these elevations cannot be used, or null. Every floor needs a finite elevation within ±1000 m, levels must
         * be distinct, and each step up in level must rise by 1.5-10 m per level.
         */
        fun validationError(levels: Map<String, Int>, elevations: Map<String, Double?>, names: Map<String, String> = emptyMap()): String? {
            fun name(id: String) = names[id] ?: id
            val missing = levels.keys.filter { elevations[it] == null }
            if (missing.isNotEmpty()) return "Set a height for every floor (missing: ${missing.joinToString { name(it) }})"
            levels.keys.firstOrNull { val e = elevations.getValue(it)!!; !e.isFinite() || abs(e) > MAX_ABS_ELEVATION_METRES }
                ?.let { return "${name(it)}: height must be a number within ±1000 m" }
            if (levels.values.toSet().size != levels.size) return "Two floors share a level"
            val sorted = levels.keys.sortedBy { levels.getValue(it) }
            sorted.zipWithNext().forEach { (a, b) ->
                val storey = (elevations.getValue(b)!! - elevations.getValue(a)!!) / (levels.getValue(b) - levels.getValue(a))
                if (storey < MIN_STOREY_METRES || storey > MAX_STOREY_METRES) {
                    return String.format(Locale.ROOT, "%s is %.2f m above %s: each level must be %.1f-%.0f m higher than the one below",
                        name(b), elevations.getValue(b)!! - elevations.getValue(a)!!, name(a), MIN_STOREY_METRES, MAX_STOREY_METRES)
                }
            }
            return null
        }

        /** Elevations for a uniform [storeyMetres]: level × storey (ground floor at 0, basements below). */
        fun fromStoreyHeight(levels: Map<String, Int>, storeyMetres: Double): Map<String, Double> {
            require(storeyMetres.isFinite() && storeyMetres in MIN_STOREY_METRES..MAX_STOREY_METRES) {
                "Storey height must be ${MIN_STOREY_METRES}-${MAX_STOREY_METRES.toInt()} m"
            }
            return levels.mapValues { (_, level) -> level * storeyMetres }
        }
    }
}
