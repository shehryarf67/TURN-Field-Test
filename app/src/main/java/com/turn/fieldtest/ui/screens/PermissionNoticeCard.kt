package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.platform.permissions.PermissionSource
import com.turn.fieldtest.ui.TurnAppState
import com.turn.fieldtest.ui.components.PremiumCard
import com.turn.fieldtest.ui.theme.TurnColors

/**
 * The permission problem of the card the user tapped ([source]): what is missing, why, and the way to fix it
 * (Open app settings when Android no longer asks, Turn on Location when Location is off). Nothing for other cards.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PermissionNoticeCard(state: TurnAppState, source: PermissionSource, onOpenAppSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit, modifier: Modifier = Modifier) {
    val notice = state.permissionNotice?.takeIf { it.source == source } ?: return
    PremiumCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (notice.turnOnLocation) "Location is off" else "Permission needed", style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, color = TurnColors.current.warning)
            Text(notice.text, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (notice.turnOnLocation) TextButton(onClick = onOpenLocationSettings) { Text("Turn on Location") }
                if (notice.openSettings) TextButton(onClick = onOpenAppSettings) { Text("Open app settings") }
                TextButton(onClick = { state.permissionNotice = null }) { Text("Dismiss") }
            }
        }
    }
}

/**
 * Wi-Fi trouble while navigating, in plain words with the fix beside it (Wi-Fi off gets "Turn on Wi-Fi").
 * Problems that come only from a code (no plain notice) fall back to the short message; nothing when all is well.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WifiProblemCard(notice: com.turn.fieldtest.ui.WifiNotice, onTurnOnWifi: () -> Unit, onOpenLocationSettings: () -> Unit,
    onOpenAppSettings: () -> Unit, modifier: Modifier = Modifier) {
    PremiumCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(notice.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = TurnColors.current.warning)
            Text(notice.text, style = MaterialTheme.typography.bodySmall)
            when (notice.action) {
                com.turn.fieldtest.ui.WifiNoticeAction.TURN_ON_WIFI -> TextButton(onClick = onTurnOnWifi) { Text("Turn on Wi-Fi") }
                com.turn.fieldtest.ui.WifiNoticeAction.OPEN_LOCATION_SETTINGS -> TextButton(onClick = onOpenLocationSettings) { Text("Turn on Location") }
                com.turn.fieldtest.ui.WifiNoticeAction.OPEN_APP_SETTINGS -> TextButton(onClick = onOpenAppSettings) { Text("Open app settings") }
                com.turn.fieldtest.ui.WifiNoticeAction.NONE -> {}
            }
        }
    }
}
