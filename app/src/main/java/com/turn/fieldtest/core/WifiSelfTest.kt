package com.turn.fieldtest.core

import kotlin.math.ceil
import kotlin.math.roundToInt

/** One recorded fresh scan at a spot: BSSID -> RSSI (dBm), and the survey session it belongs to. */
data class WifiSelfTestScan(val sessionId: String, val rssiByBssid: Map<String, Int>)

/** A recorded Wi-Fi spot with its raw fresh scans, as saved by Record Wi-Fi. */
data class WifiSelfTestSpot(
    val id: String,
    val label: String,
    val floorId: String,
    val position: MetricPoint,
    val scans: List<WifiSelfTestScan>,
    /** BSSIDs switched off for matching at this spot (excludedFromMatching), left out exactly as live does. */
    val excludedBssids: Set<String> = emptySet(),
)

data class WifiSelfTestFloorResult(
    val floorId: String,
    val floorName: String,
    val trials: Int,
    /** Held-out scans matched to the right floor. */
    val floorAccuracy: Double,
    /** Held-out scans whose best neighbour was their own spot. */
    val nearestSpotHitRate: Double,
    /** Position error (m) of the scans matched to the right floor; null when none were. */
    val medianErrorMetres: Double?,
    val p90ErrorMetres: Double?,
)

data class WifiSelfTestConfusion(val a: String, val b: String, val count: Int) {
    fun text() = "$a ↔ $b look alike ($count×)"
}

data class WifiSelfTestReport(
    val floors: List<WifiSelfTestFloorResult>,
    val confusions: List<WifiSelfTestConfusion>,
    val trials: Int,
    val floorAccuracy: Double,
    val medianErrorMetres: Double?,
    /** Spots skipped for having fewer than [WifiSelfTest.MIN_SCANS] scans. */
    val skippedSpots: Int,
) {
    val floorIdGood: Boolean get() = floorAccuracy >= WifiSelfTest.GOOD_FLOOR_ACCURACY

    /** "Floor ID good (≥90%) · Position ~3.2 m". */
    fun verdict(): String {
        if (trials == 0) return "Not enough data: record at least ${WifiSelfTest.MIN_SCANS} scans at 2 or more spots"
        val floor = if (floorIdGood) "Floor ID good (≥90%, ${pct(floorAccuracy)}%)" else "Floor ID weak (${pct(floorAccuracy)}%)"
        val position = medianErrorMetres?.let { "Position ~%.1f m".format(it) } ?: "Position unknown"
        return "$floor · $position"
    }

    /** Display lines: verdict, one line per floor, then the most confused spot pairs. */
    fun lines(): List<String> = buildList {
        add(verdict())
        floors.forEach { f ->
            add("${f.floorName}: floor ${pct(f.floorAccuracy)}% · own spot ${pct(f.nearestSpotHitRate)}% · error " +
                (f.medianErrorMetres?.let { "median %.1f m, 90%% %.1f m".format(it, f.p90ErrorMetres ?: it) } ?: "n/a") +
                " (${f.trials} scans)")
        }
        confusions.forEach { add(it.text()) }
        if (skippedSpots > 0) add("$skippedSpots spots skipped (fewer than ${WifiSelfTest.MIN_SCANS} scans)")
    }

    fun text(): String = lines().joinToString("\n")

    private fun pct(value: Double) = (value * 100).roundToInt()
}

/**
 * Wi-Fi self-test: leave-one-scan-out over the recorded survey. Each scan of a spot with at least [MIN_SCANS] scans is
 * held out in turn; that spot's fingerprint is rebuilt from its other scans exactly as live builds it (per-session
 * per-BSSID median, then the median of the session medians), and the live matcher places the held-out scan against
 * every spot's fingerprint. Pure and fast: no Android, no database.
 */
object WifiSelfTest {
    const val MIN_SCANS = 3
    const val GOOD_FLOOR_ACCURACY = 0.9
    private const val MAX_CONFUSIONS = 5

    /** The live matcher settings (TurnRuntimeViewModel live Wi-Fi match). */
    fun liveConfig(k: Int = 4, missingRssiDbm: Double = -100.0, deviceOffset: Boolean = false) = WifiMatcherConfig(
        k = k, minimumSharedBssids = 3, ignoreUnknownLiveBssids = true, missingRssiDbm = missingRssiDbm,
        normalization = if (deviceOffset) WifiNormalization.DEVICE_OFFSET else WifiNormalization.RAW,
    )

    /** A spot's fingerprint from [scans], aggregated like live: per session per-BSSID median, then median across sessions. */
    fun fingerprint(spot: WifiSelfTestSpot, scans: List<WifiSelfTestScan> = spot.scans): WifiFingerprint? {
        if (scans.isEmpty()) return null
        val sessionMedians = scans.groupBy { it.sessionId }.values.flatMap { sessionScans ->
            sessionScans.flatMap { scan -> scan.rssiByBssid.entries.map { it.key.trim().lowercase() to it.value } }
                .groupBy({ it.first }, { it.second })
                .map { (bssid, values) -> bssid to median(values.map(Int::toDouble)) }
        }
        val excluded = spot.excludedBssids.mapTo(hashSetOf()) { it.trim().lowercase() }
        val vector = sessionMedians.filter { it.first !in excluded }.groupBy({ it.first }, { it.second })
            .mapValues { (_, values) -> median(values) }
        if (vector.isEmpty()) return null
        return WifiFingerprint(spot.id, spot.floorId, spot.position, vector)
    }

    fun run(
        spots: List<WifiSelfTestSpot>,
        floorNames: Map<String, String> = emptyMap(),
        config: WifiMatcherConfig = liveConfig(),
    ): WifiSelfTestReport {
        val matcher = WeightedKnnWifiMatcher(config)
        val full = spots.associate { it.id to fingerprint(it) }
        val labels = spots.associate { it.id to it.label }
        data class Trial(val floorId: String, val floorOk: Boolean, val ownSpot: Boolean, val error: Double?)
        val trials = mutableListOf<Trial>()
        val confusions = mutableMapOf<Pair<String, String>, Int>()
        var skipped = 0
        spots.forEach { spot ->
            if (spot.scans.size < MIN_SCANS) { skipped++; return@forEach }
            val others = spots.filter { it.id != spot.id }.mapNotNull { full[it.id] }
            spot.scans.indices.forEach { held ->
                val rest = spot.scans.filterIndexed { i, _ -> i != held }
                val own = fingerprint(spot, rest)
                val query = spot.scans[held].rssiByBssid.mapValues { it.value.toDouble() }
                val match = matcher.match(query, others + listOfNotNull(own))
                val estimatedFloor = match.estimatedFloorId
                val best = match.neighbours.minByOrNull { it.distance }?.referencePointId
                val floorOk = estimatedFloor == spot.floorId
                val error = match.estimatedPosition?.takeIf { floorOk }?.distanceTo(spot.position)
                trials += Trial(spot.floorId, floorOk, best == spot.id, error)
                if (best != null && best != spot.id) {
                    val a = labels.getValue(spot.id); val b = labels[best] ?: best
                    val key = if (a <= b) a to b else b to a
                    confusions[key] = (confusions[key] ?: 0) + 1
                }
            }
        }
        val floors = trials.groupBy { it.floorId }.map { (floorId, rows) ->
            val errors = rows.mapNotNull { it.error }.sorted()
            WifiSelfTestFloorResult(
                floorId = floorId, floorName = floorNames[floorId] ?: floorId, trials = rows.size,
                floorAccuracy = rows.count { it.floorOk }.toDouble() / rows.size,
                nearestSpotHitRate = rows.count { it.ownSpot }.toDouble() / rows.size,
                medianErrorMetres = errors.takeIf { it.isNotEmpty() }?.let(::median),
                p90ErrorMetres = errors.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.9) },
            )
        }.sortedBy { it.floorName }
        val allErrors = trials.mapNotNull { it.error }.sorted()
        return WifiSelfTestReport(
            floors = floors,
            confusions = confusions.entries.sortedWith(compareByDescending<Map.Entry<Pair<String, String>, Int>> { it.value }
                .thenBy { it.key.first }).take(MAX_CONFUSIONS).map { WifiSelfTestConfusion(it.key.first, it.key.second, it.value) },
            trials = trials.size,
            floorAccuracy = if (trials.isEmpty()) 0.0 else trials.count { it.floorOk }.toDouble() / trials.size,
            medianErrorMetres = allErrors.takeIf { it.isNotEmpty() }?.let(::median),
            skippedSpots = skipped,
        )
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2.0
    }

    private fun percentile(sorted: List<Double>, p: Double): Double =
        sorted[(ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]
}
