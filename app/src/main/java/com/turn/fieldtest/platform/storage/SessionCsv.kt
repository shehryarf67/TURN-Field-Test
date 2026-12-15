package com.turn.fieldtest.platform.storage

import com.turn.fieldtest.core.EvaluationEstimate
import com.turn.fieldtest.data.local.PositionEstimateEntity
import com.turn.fieldtest.data.local.TestSampleEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The CSV files "Share this session" writes. Pure text building, so it is testable without a phone. */
object SessionCsv {
    private val json = Json { ignoreUnknownKeys = true }

    /** One CSV field: quoted when it holds a comma, quote or line break; null becomes empty. Any language is kept as is. */
    fun field(value: Any?): String {
        val text = when (value) {
            null -> ""
            is Double -> if (value.isFinite()) value.toString() else ""
            else -> value.toString()
        }
        return if (text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + text.replace("\"", "\"\"") + "\"" else text
    }

    private fun row(vararg values: Any?) = values.joinToString(",") { field(it) }

    private fun estimate(jsonText: String?): EvaluationEstimate? =
        jsonText?.let { runCatching { json.decodeFromString(EvaluationEstimate.serializer(), it) }.getOrNull() }

    private fun headingDegrees(detailsJson: String?, key: String = "headingDegrees"): Double? = detailsJson?.let {
        runCatching { (json.parseToJsonElement(it) as JsonObject)[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()
    }

    /** The old columns first (so older tooling still reads them), then the estimated points, heading and uncertainty. */
    fun truePositions(samples: List<TestSampleEntity>): String = buildString {
        appendLine("time_epoch_ms,true_floor,true_x,true_y,fused_error_m,fused_floor_correct,wifi_error_m,raw_pdr_error_m,steps," +
            "est_floor,est_x,est_y,wifi_floor,wifi_x,wifi_y,raw_floor,raw_x,raw_y,corrected_heading_deg,sensor_heading_deg,uncertainty_m")
        samples.forEach { s ->
            val fused = estimate(s.fusedEstimateJson); val wifi = estimate(s.wifiOnlyEstimateJson); val raw = estimate(s.rawPdrEstimateJson)
            appendLine(row(s.timestampEpochMillis, s.trueFloorId, s.trueXMetres, s.trueYMetres, s.fusedHorizontalErrorMetres,
                s.fusedFloorCorrect, s.wifiOnlyHorizontalErrorMetres, s.rawPdrHorizontalErrorMetres, s.stepCount,
                fused?.floor, fused?.x, fused?.y, wifi?.floor, wifi?.x, wifi?.y, raw?.floor, raw?.x, raw?.y,
                headingDegrees(s.nearestFingerprintDetailsJson), headingDegrees(s.nearestFingerprintDetailsJson, "sensorHeadingDegrees"),
                s.confidenceRadiusMetres ?: fused?.confidenceRadius))
        }
    }

    /** Every saved position estimate of the last session, in time order. Its heading is the sensor heading on the map (before the learned bias; the arrow adds that), so it is named sensor_heading_deg. */
    fun track(estimates: List<PositionEstimateEntity>): String = buildString {
        appendLine("sequence,time_epoch_ms,method,floor,x,y,sensor_heading_deg,uncertainty_m,confidence,floor_confidence,spread_m,wifi_age_ms,steps,status")
        estimates.sortedWith(compareBy({ it.timestampEpochMillis }, { it.sequence }, { it.method })).forEach { e ->
            appendLine(row(e.sequence, e.timestampEpochMillis, e.method, e.floorId, e.xMetres, e.yMetres,
                e.headingRadians?.let { Math.toDegrees(it) }, e.confidenceRadiusMetres, e.confidenceScore, e.floorConfidence,
                e.particleSpreadMetres, e.wifiResultAgeMillis, e.stepCount, e.status))
        }
    }
}
