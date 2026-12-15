package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.data.repository.TruthSummary
import com.turn.fieldtest.ui.TurnAppState
import java.util.Locale

/** Counters for failures that used to be silent, so a field tester can see them. */
@Composable
internal fun SystemHealthCard(state: TurnAppState) {
    SectionCard("Health", "Things that went wrong quietly during this session; zero is good") {
        Column {
            LabelValue("Wi-Fi scan batches dropped", state.wifiDroppedBatches.toString())
            LabelValue("Sensors that failed to start", state.sensorRegistrationFailures.toString())
            LabelValue("Floor events not saved", state.floorEventSaveFailures.toString())
        }
    }
}

/** How well the running walk is being fed: scans, matches, steps and delay, plus the "Mark true position" results. */
@Composable
internal fun WalkHealthCard(state: TurnAppState) {
    val health = state.liveHealth
    val truth = TruthSummary.of(state.realTestSamples.toList())
    SectionCard("Walk health", if (state.liveRunning) "The last minute of the walk that is running now" else "Start navigation to see how the walk is going") {
        Column {
            if (health == null) {
                Text("Nothing yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LabelValue("Wi-Fi scans per minute", (health.scansPerMinute?.let { "%.1f".format(Locale.ROOT, it) } ?: "measuring…") + " (${health.freshScans} fresh, ${health.staleScans} old)")
                LabelValue("Wi-Fi networks matched", health.meanMatchedAccessPoints?.let { "%.1f on average".format(Locale.ROOT, it) } ?: "-")
                LabelValue("How well Wi-Fi matches (lower is better)", health.meanMatchDistanceDb?.let { "%.1f dB".format(Locale.ROOT, it) } ?: "-")
                LabelValue("Steps that moved you (last minute)", health.stepAcceptance?.let { "${(it * 100).toInt()}% of ${health.stepsSeen}" } ?: "-")
                LabelValue("Direction sensor", state.realLiveHeadingSource)
                LabelValue("Delay before a reading is used", health.processingDelayMillis?.let { "$it ms" } ?: "-")
                LabelValue("Readings waiting", state.sensorQueueDepth.toString())
            }
            LabelValue("True-position checks", if (truth.count == 0) "none yet" else
                "${truth.count} · mean error ${truth.meanErrorMetres?.let { "%.1f m".format(Locale.ROOT, it) } ?: "-"} · right floor ${truth.floorMatchShare?.let { "${(it * 100).toInt()}%" } ?: "-"}")
        }
    }
}

/** Share the last session as one zip, and the status of a replay (the Replay buttons are on each recording). */
@Composable
internal fun SessionToolsCard(state: TurnAppState, onShare: () -> Unit, onStopReplay: () -> Unit) {
    SectionCard("Share or replay a session", "For sending a walk to the developers, or running a saved recording through navigation again") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.sessionShareStatus, style = MaterialTheme.typography.bodySmall)
            Button(onClick = onShare, enabled = !state.sessionSharing && !state.replayRunning, modifier = Modifier.fillMaxWidth()) { Text("Share this session…") }
            Text(state.replayStatus, style = MaterialTheme.typography.bodySmall)
            if (state.replayRunning) OutlinedButton(onClick = onStopReplay, modifier = Modifier.fillMaxWidth()) { Text("Stop replay") }
        }
    }
}
