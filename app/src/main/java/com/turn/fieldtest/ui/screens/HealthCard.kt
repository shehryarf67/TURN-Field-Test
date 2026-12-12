package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import com.turn.fieldtest.ui.TurnAppState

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
