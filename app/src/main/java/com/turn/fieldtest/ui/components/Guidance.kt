package com.turn.fieldtest.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.theme.Radii
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnTheme

/*
 * Small shared building blocks that keep every screen's guidance consistent:
 * a numbered step header, a "?" help toggle, a collapsed "Advanced" section,
 * a friendly empty state and a confirm dialog for destructive actions.
 */

/** "Step N of M: title", one sentence of what to do, one of why, and an optional "?" with more detail. */
@Composable
fun StepHeader(
    step: Int,
    total: Int,
    title: String,
    what: String,
    why: String? = null,
    help: String? = null,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProgressDots(step.coerceIn(0, total), total)
                    Text("Step $step of $total", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (help != null) HelpButton(open) { open = !open }
        }
        Text(what, style = MaterialTheme.typography.bodyLarge)
        if (why != null) Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (help != null) AnimatedVisibility(open) { HelpText(help) }
    }
}

/** A short line of guidance with a "?" that expands a longer explanation. */
@Composable
fun HelpTip(summary: String, details: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable(summary) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            HelpButton(open) { open = !open }
        }
        AnimatedVisibility(open) { HelpText(details) }
    }
}

@Composable
private fun HelpButton(open: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = if (open) "Hide help" else "Show help" }) {
        Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun HelpText(text: String) {
    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = if (TurnColors.current.dark) 0.16f else 0.08f),
        shape = RoundedCornerShape(Radii.row), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(14.dp))
    }
}

/** Rarely-used or technical options, collapsed by default. */
@Composable
fun AdvancedSection(
    modifier: Modifier = Modifier,
    title: String = "Advanced",
    subtitle: String? = null,
    initiallyOpen: Boolean = false,
    content: @Composable () -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    PremiumCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp), elevation = 4.dp) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { open = !open }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ExpandMore, if (open) "Collapse" else "Expand", Modifier.rotate(turn),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }
}

/** What to show when a list is empty: what is missing and the next thing to do. */
@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(TurnColors.current.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Inbox, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/** Confirmation for actions that cannot be undone or that remove data: an iOS-style alert with stacked actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "Cancel",
) {
    val haptics = rememberHaptics()
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(Radii.sheet), color = TurnColors.current.raised, tonalElevation = 0.dp,
            shadowElevation = 12.dp) {
            Column(Modifier.padding(top = 24.dp, start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp))
                TextButton(onClick = { haptics.confirm(); onDismiss(); onConfirm() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(confirmLabel, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(dismissLabel, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Normal))
                }
            }
        }
    }
}

@Composable
private fun GuidanceSampler() {
    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepHeader(2, 4, "Mark the corners", "Tap each corner of the room.", "So the floor plan has the right shape.", help = "More detail")
        HelpTip("Wi-Fi is recorded at each point.", "Longer explanation")
        AdvancedSection(title = "Advanced", subtitle = "Only change these if you know why.", initiallyOpen = true) {
            Text("Advanced content")
        }
        PremiumCard(Modifier.fillMaxWidth()) { EmptyState("No buildings yet", "Tap Add a building to start.") }
    }
}

@Preview(name = "Guidance · light", widthDp = 380)
@Composable
private fun GuidanceLightPreview() { TurnTheme(darkTheme = false) { GuidanceSampler() } }

@Preview(name = "Guidance · dark", widthDp = 380)
@Composable
private fun GuidanceDarkPreview() { TurnTheme(darkTheme = true) { GuidanceSampler() } }
