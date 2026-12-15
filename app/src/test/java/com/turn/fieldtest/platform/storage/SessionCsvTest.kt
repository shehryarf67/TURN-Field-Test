package com.turn.fieldtest.platform.storage

import com.turn.fieldtest.data.local.PositionEstimateEntity
import com.turn.fieldtest.data.local.TestSampleEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionCsvTest {
    private fun sample(fused: String?, wifi: String?, raw: String?, details: String?) = TestSampleEntity(
        id = "s", testRunId = "r", checkpointId = "c", trueFloorId = "f3", trueXMetres = 10.0, trueYMetres = 5.0,
        wifiOnlyEstimateJson = wifi, rawPdrEstimateJson = raw, fusedEstimateJson = fused,
        fusedHorizontalErrorMetres = 2.5, fusedFloorCorrect = true, wifiOnlyHorizontalErrorMetres = 4.0, rawPdrHorizontalErrorMetres = 6.0,
        confidenceRadiusMetres = 3.0, stepCount = 40, wifiAccessPointCount = 12, nearestFingerprintDetailsJson = details, timestampEpochMillis = 1_000)

    @Test fun truePositionsKeepTheOldColumnsAndAddEstimatesHeadingAndUncertainty() {
        val csv = SessionCsv.truePositions(listOf(sample(
            fused = """{"x":11.0,"y":5.5,"floor":"f3","confidenceRadius":3.0}""", wifi = """{"x":12.0,"y":6.0,"floor":"f3"}""",
            raw = """{"x":9.0,"y":4.0,"floor":"f3"}""", details = """{"headingDegrees":87.5,"sensorHeadingDegrees":80.0,"evidenceStatus":"x"}""")))
        val lines = csv.trim().lines()
        assertEquals("time_epoch_ms,true_floor,true_x,true_y,fused_error_m,fused_floor_correct,wifi_error_m,raw_pdr_error_m,steps,est_floor,est_x,est_y,wifi_floor,wifi_x,wifi_y,raw_floor,raw_x,raw_y,corrected_heading_deg,sensor_heading_deg,uncertainty_m", lines[0])
        assertEquals("1000,f3,10.0,5.0,2.5,true,4.0,6.0,40,f3,11.0,5.5,f3,12.0,6.0,f3,9.0,4.0,87.5,80.0,3.0", lines[1])
    }

    @Test fun missingEstimatesLeaveEmptyCellsAndBadJsonIsIgnored() {
        val line = SessionCsv.truePositions(listOf(sample(null, "not json", null, null))).trim().lines()[1]
        assertEquals("1000,f3,10.0,5.0,2.5,true,4.0,6.0,40,,,,,,,,,,,,3.0", line)
    }

    @Test fun emptyInputsGiveOnlyTheHeader() {
        assertEquals(1, SessionCsv.truePositions(emptyList()).trim().lines().size)
        assertEquals(1, SessionCsv.track(emptyList()).trim().lines().size)
    }

    @Test fun trackListsEstimatesInTimeOrderWithDegrees() {
        fun e(seq: Long, t: Long, method: String) = PositionEstimateEntity("e$seq$method", "p", seq, method, "f3", 1.0, 2.0, Math.PI / 2, 1.5, 0.8, 0.9, 0.7, null, 300, 12, t, null, "OK")
        val lines = SessionCsv.track(listOf(e(2, 2_000, "FUSED"), e(1, 1_000, "WIFI_ONLY"))).trim().lines()
        assertEquals("sequence,time_epoch_ms,method,floor,x,y,sensor_heading_deg,uncertainty_m,confidence,floor_confidence,spread_m,wifi_age_ms,steps,status", lines[0])
        assertEquals("1,1000,WIFI_ONLY,f3,1.0,2.0,90.0,1.5,0.8,0.9,0.7,300,12,OK", lines[1])
        assertEquals("2,2000,FUSED,f3,1.0,2.0,90.0,1.5,0.8,0.9,0.7,300,12,OK", lines[2])
    }

    @Test fun fieldsWithCommasQuotesAndNonEnglishTextAreKept() {
        assertEquals("plain", SessionCsv.field("plain"))
        assertEquals("\"a,b\"", SessionCsv.field("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", SessionCsv.field("say \"hi\""))
        assertEquals("ٹیسٹ منزل", SessionCsv.field("ٹیسٹ منزل"))
        assertEquals("\"منزل 3, کمرہ\"", SessionCsv.field("منزل 3, کمرہ"))
        assertEquals("", SessionCsv.field(null))
        assertEquals("", SessionCsv.field(Double.NaN))
    }
}
