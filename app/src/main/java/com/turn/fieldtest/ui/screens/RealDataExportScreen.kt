package com.turn.fieldtest.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.data.export.ResearchDataset
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.components.AdvancedSection

@Composable
fun RealDataExportScreen(
    state: TurnAppState,
    compact: Boolean,
    onExport: (Uri, ResearchDataset) -> Unit,
    onRestorePicked: (Uri) -> Unit = {},
    onRestoreConfirmed: () -> Unit = {},
    onRestoreCancelled: () -> Unit = {},
) {
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) onExport(it, ResearchDataset.BACKUP)
        else state.lastDataAction = "Export cancelled; stored records unchanged"
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) onRestorePicked(it) else state.lastDataAction = "Restore cancelled. Nothing was changed."
    }
    state.pendingRestore?.let { pending ->
        AlertDialog(
            onDismissRequest = onRestoreCancelled,
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pending.summary.describe())
                    Text("Nothing on this phone is deleted. Floor plan pictures are not part of a backup.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = onRestoreConfirmed, enabled = !state.restoreBusy) { Text("Restore") } },
            dismissButton = { TextButton(onClick = onRestoreCancelled) { Text("Cancel") } },
        )
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageHeader("Export & backup", "Export & backup",
            "Save a copy of your maps, Wi-Fi recordings and sessions to your files.", compact)
        Text(state.lastDataAction, style = MaterialTheme.typography.bodyMedium)
        if (state.surveyRunning || state.liveRunning) Text("Stop recording Wi-Fi and navigation before exporting.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        SectionCard("Back up everything", "One file with all your data — save one after each mapping or testing session") {
            Text("Includes every map, Wi-Fi recording, session and position estimate. Floor plan pictures aren't included in the backup; copy them separately if you need them.",
                style = MaterialTheme.typography.bodySmall)
            Button(shape=MaterialTheme.shapes.small,
                onClick = { backup.launch("turn-database-${System.currentTimeMillis()}.json") },
                enabled = !state.realExportBusy && !state.surveyRunning && !state.liveRunning,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save complete database JSON") }
        }
        SectionCard("Restore a saved backup", "Bring a backup file back onto this phone") {
            Text("Restore adds to and updates what is on this phone. It doesn't delete anything. Floor plan pictures are not in backups, so copy those over separately.",
                style = MaterialTheme.typography.bodySmall)
            val restoreBlocked = state.surveyRunning || state.liveRunning
            if (restoreBlocked) Text("Stop recording Wi-Fi and navigation before restoring.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            OutlinedButton(shape=MaterialTheme.shapes.small,
                onClick = { restorePicker.launch(arrayOf("application/json", "*/*")) },
                enabled = !state.restoreBusy && !state.realExportBusy && !restoreBlocked,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Restore from a backup") }
        }
        AdvancedSection(title = "Spreadsheet files (CSV)", subtitle = "Individual tables for analysis; every field and ID is included") {
            ResearchDataset.entries.filter { it != ResearchDataset.BACKUP }.forEach { dataset ->
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
                    if (it != null) onExport(it, dataset)
                    else state.lastDataAction = "Export cancelled; stored records unchanged"
                }
                OutlinedButton(shape=MaterialTheme.shapes.small,
                    onClick = { picker.launch("turn-${dataset.name.lowercase()}-${System.currentTimeMillis()}.csv") },
                    enabled = !state.realExportBusy && !state.surveyRunning && !state.liveRunning,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(dataset.label) }
            }
        }
        Text("An empty table gives a file with just the column headings. Files link to each other through session and survey-point IDs. " +
                "The complete backup above is the full record.", style = MaterialTheme.typography.bodySmall)
    }
}
