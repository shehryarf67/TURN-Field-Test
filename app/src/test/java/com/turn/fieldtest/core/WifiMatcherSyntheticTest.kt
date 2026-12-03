package com.turn.fieldtest.core

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The live Wi-Fi matcher on a synthetic two-floor building: 60 × 20 m floors 3.8 m apart, 16 access points per floor,
 * log-distance path loss (n = 3), 10 dB per floor crossed, 4 dB Gaussian noise, nothing heard below -95 dBm.
 */
class WifiMatcherSyntheticTest {
    private data class Ap(val bssid: String, val floor: Int, val x: Double, val y: Double)

    private val floors = listOf("F3", "F4")
    private val aps = Random(7).let { r ->
        floors.indices.flatMap { f -> (0 until 16).map { i ->
            Ap("aa:bb:%02x:%02x:00:01".format(f, i), f, 2.0 + r.nextDouble() * 56.0, 1.0 + r.nextDouble() * 18.0)
        } }
    }

    private fun Random.gaussian(): Double {
        var u = 0.0; while (u == 0.0) u = nextDouble()
        return sqrt(-2.0 * kotlin.math.ln(u)) * kotlin.math.cos(2 * Math.PI * nextDouble())
    }

    private fun scan(floor: Int, p: MetricPoint, r: Random): Map<String, Int> = aps.mapNotNull { ap ->
        val dz = 3.8 * abs(ap.floor - floor)
        val d = max(1.0, sqrt((ap.x - p.x) * (ap.x - p.x) + (ap.y - p.y) * (ap.y - p.y) + dz * dz))
        val rssi = -40.0 - 30.0 * log10(d) - 10.0 * abs(ap.floor - floor) + 4.0 * r.gaussian()
        if (rssi < -95.0) null else ap.bssid.uppercase() to rssi.roundToInt().coerceIn(-127, 0)
    }.toMap()

    private fun grid(columns: Int, rows: Int): List<MetricPoint> = (0 until rows).flatMap { row ->
        (0 until columns).map { c -> MetricPoint(60.0 * (c + 0.5) / columns, 20.0 * (row + 0.5) / rows) }
    }

    private fun spots(points: List<MetricPoint>, scans: Int, r: Random): List<WifiSelfTestSpot> = floors.indices.flatMap { f ->
        points.mapIndexed { i, p ->
            WifiSelfTestSpot("${floors[f]}-$i", "${floors[f]} RP-%02d".format(i + 1), floors[f], p,
                (0 until scans).map { WifiSelfTestScan("s-${floors[f]}-$i", scan(f, p, r)) })
        }
    }

    private data class Score(val floorAccuracy: Double, val medianError: Double)

    private fun evaluate(points: List<MetricPoint>): Score {
        val r = Random(11)
        val fingerprints = spots(points, 6, r).mapNotNull { WifiSelfTest.fingerprint(it) }
        val matcher = WeightedKnnWifiMatcher(WifiSelfTest.liveConfig())
        var right = 0; val errors = mutableListOf<Double>(); var total = 0
        repeat(200) { i ->
            val f = i % 2
            // Queries anywhere on the floor (a fresh scan, never one of the survey's): at-spot queries would flatter sparse surveys.
            val p = MetricPoint(1.0 + r.nextDouble() * 58.0, 1.0 + r.nextDouble() * 18.0)
            val match = matcher.match(scan(f, p, r).mapValues { it.value.toDouble() }, fingerprints)
            total++
            if (match.estimatedFloorId == floors[f]) { right++; errors += match.estimatedPosition!!.distanceTo(p) }
        }
        return Score(right.toDouble() / total, errors.sorted()[errors.size / 2])
    }

    @Test
    fun fifteenSpotsPerFloorTellTheFloorAndPlaceYouWithinAboutFourMetres() {
        val score = evaluate(grid(5, 3))
        println("15 spots: $score")
        assertTrue(score.floorAccuracy >= 0.9, score.toString())
        assertTrue(score.medianError <= 4.0, score.toString())
    }

    @Test
    fun fiveSpotsPerFloorStillTellTheFloorButPlaceYouWorse() {
        val five = evaluate(grid(5, 1))
        val fifteen = evaluate(grid(5, 3))
        println("5 spots: $five")
        assertTrue(five.floorAccuracy >= 0.9, five.toString())
        assertTrue(five.medianError > fifteen.medianError, "$five vs $fifteen")
    }

    @Test
    fun selfTestOnSyntheticSurveyReportsGoodFloorIdAndPosition() {
        val report = WifiSelfTest.run(spots(grid(5, 3), 8, Random(3)), mapOf("F3" to "C-F3", "F4" to "C-F4"))
        println(report.text())
        assertEquals(2 * 15 * 8, report.trials)
        assertEquals(listOf("C-F3", "C-F4"), report.floors.map { it.floorName })
        assertTrue(report.floorIdGood, report.text())
        assertTrue(report.verdict().startsWith("Floor ID good (≥90%"), report.verdict())
        assertTrue(report.floors.all { it.nearestSpotHitRate >= 0.7 }, report.text())
        assertTrue((report.medianErrorMetres ?: 99.0) <= 4.0, report.text())
    }

    @Test
    fun selfTestFlagsSpotsThatLookAlikeAndSkipsThinOnes() {
        val r = Random(5)
        val p = MetricPoint(30.0, 10.0)
        // Two spots 1 m apart cannot be told apart; a spot with two scans is skipped.
        val spots = listOf(
            WifiSelfTestSpot("a", "RP-03", "F3", p, (0 until 6).map { WifiSelfTestScan("sa", scan(0, p, r)) }),
            WifiSelfTestSpot("b", "RP-07", "F3", MetricPoint(31.0, 10.0), (0 until 6).map { WifiSelfTestScan("sb", scan(0, MetricPoint(31.0, 10.0), r)) }),
            WifiSelfTestSpot("c", "RP-09", "F3", MetricPoint(5.0, 5.0), (0 until 2).map { WifiSelfTestScan("sc", scan(0, MetricPoint(5.0, 5.0), r)) }),
        )
        val report = WifiSelfTest.run(spots)
        assertEquals(12, report.trials)
        assertEquals(1, report.skippedSpots)
        assertEquals("RP-03 ↔ RP-07", report.confusions.first().let { "${it.a} ↔ ${it.b}" })
        assertTrue(report.lines().any { it.startsWith("RP-03 ↔ RP-07 look alike") }, report.text())
    }

    @Test
    fun selfTestWithTooLittleDataSaysSo() {
        assertEquals("Not enough data: record at least 3 scans at 2 or more spots", WifiSelfTest.run(emptyList()).verdict())
    }
}
