package com.turn.fieldtest.data.repository

import com.turn.fieldtest.core.MetricPoint
import com.turn.fieldtest.core.WifiSelfTestScan
import com.turn.fieldtest.core.WifiSelfTestSpot
import kotlinx.coroutines.flow.first

/**
 * The Wi-Fi self-test input for a building: every spot with recorded Wi-Fi in the sessions live matching uses
 * (REAL_DEVICE, COMPLETED or LEGACY), with each fresh scan's access points (fresh snapshots with updated results, fresh
 * observations only, strongest row per BSSID), and the BSSIDs switched off for matching at that spot.
 */
suspend fun loadWifiSelfTestSpots(
    surveys: SurveyRepository,
    floorPlans: FloorPlanRepository,
    venueId: String,
    floorIds: Set<String>? = null,
): List<WifiSelfTestSpot> {
    val sessions = surveys.observeSessions(venueId).first()
        .filter { it.dataMode == "REAL_DEVICE" && it.completionStatus in setOf("COMPLETED", "LEGACY") }
    return sessions.groupBy { it.referencePointId }.mapNotNull { (pointId, pointSessions) ->
        val point = floorPlans.referencePoint(pointId) ?: return@mapNotNull null
        if (floorIds != null && point.floorId !in floorIds) return@mapNotNull null
        val excluded = mutableSetOf<String>()
        val scans = pointSessions.flatMap { session ->
            surveys.aggregatesForSession(session.id).filter { it.excludedFromMatching }.forEach { excluded += it.bssid.lowercase() }
            val freshSnapshots = surveys.snapshotsForAggregation(session.id)
                .filter { it.isFresh && it.resultsUpdated && !it.isCached }.map { it.id }.toSet()
            surveys.freshObservationsForAggregation(session.id)
                .filter { it.isFresh && it.snapshotId in freshSnapshots && it.referencePointId == pointId }
                .groupBy { it.snapshotId }
                .map { (_, rows) ->
                    WifiSelfTestScan(session.id, rows.groupBy { it.bssid.lowercase() }.mapValues { (_, r) -> r.maxOf { it.rssiDbm } })
                }
        }
        if (scans.isEmpty()) null
        else WifiSelfTestSpot(pointId, point.name, point.floorId, MetricPoint(point.xMetres, point.yMetres), scans, excluded)
    }.sortedWith(compareBy({ it.floorId }, { it.label }))
}
