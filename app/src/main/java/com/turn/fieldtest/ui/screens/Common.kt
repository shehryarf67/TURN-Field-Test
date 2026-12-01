package com.turn.fieldtest.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.components.PremiumCard
import com.turn.fieldtest.ui.model.EventSeverity
import com.turn.fieldtest.ui.theme.MonoFamily
import com.turn.fieldtest.ui.theme.TurnAmber
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnMint
import com.turn.fieldtest.ui.theme.TurnRed
import com.turn.fieldtest.ui.theme.TurnTheme

/**
 * Title shown in the app shell's large-title bar, if any. [PageHeader] skips repeating it,
 * so a page never shows its title twice; screens shown outside the shell (tests, previews) still show it.
 */
internal val LocalShellTitle = compositionLocalOf<String?> { null }

/** When true, [LabelValue] values use the monospace face (dense diagnostic pages). */
internal val LocalMonoValues = compositionLocalOf { false }

/** Research state colours need readable text on light surfaces too. */
@Composable
private fun readableAccent(color: Color): Color {
    val c = TurnColors.current
    return when (color) {
        TurnMint -> c.success
        TurnAmber -> c.warning
        TurnRed -> c.danger
        else -> color
    }
}

@Composable
internal fun PageHeader(
    eyebrow: String,
    title: String,
    description: String,
    compact: Boolean,
    action: (@Composable () -> Unit)? = null
) {
    if (compact || action == null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HeaderCopy(eyebrow, title, description)
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                action()
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { HeaderCopy(eyebrow, title, description) }
            action()
        }
    }
}

@Composable
private fun HeaderCopy(eyebrow: String, title: String, description: String) {
    val shellTitle = LocalShellTitle.current
    val label = eyebrow.substringAfter(" · ")
    // Only text that exactly repeats the shell bar title is hidden; outside the shell (shellTitle null) everything shows as before.
    if (label != shellTitle) Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
    if (title != shellTitle) Text(
        title,
        style = if (shellTitle == null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
    )
    Text(
        description,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun SectionCard(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    PremiumCard(modifier) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
internal fun AdaptiveColumns(
    modifier: Modifier = Modifier,
    breakpoint: Dp = 690.dp,
    primaryWeight: Float = 1f,
    secondaryWeight: Float = 1f,
    gap: Dp = 16.dp,
    primary: @Composable () -> Unit,
    secondary: @Composable () -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= breakpoint) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(Modifier.weight(primaryWeight)) { primary() }
                Box(Modifier.weight(secondaryWeight)) { secondary() }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                primary()
                secondary()
            }
        }
    }
}

@Composable
internal fun MetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    accent: Color = MaterialTheme.colorScheme.primary
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(value, style = MaterialTheme.typography.titleLarge, color = readableAccent(accent), fontWeight = FontWeight.Bold)
        if (supporting != null) {
            Text(
                supporting,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun StatusPill(
    text: String,
    severity: EventSeverity = EventSeverity.INFO,
    modifier: Modifier = Modifier
) {
    val c = TurnColors.current
    val color = when (severity) {
        EventSeverity.INFO -> MaterialTheme.colorScheme.primary
        EventSeverity.GOOD -> c.success
        EventSeverity.WARNING -> c.warning
        EventSeverity.ERROR -> MaterialTheme.colorScheme.error
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = if (c.dark) 0.20f else 0.12f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
internal fun LabelValue(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            value,
            style = if (LocalMonoValues.current) MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFamily)
                else MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = readableAccent(valueColor),
            modifier = Modifier.weight(1.35f)
        )
    }
}

@Composable
internal fun TableShell(
    headers: List<Pair<String, Dp>>,
    rows: @Composable () -> Unit
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .horizontalScroll(scroll)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            headers.forEach { (text, width) ->
                Text(
                    text.uppercase(),
                    modifier = Modifier.width(width),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        rows()
    }
}

@Composable
internal fun DataRow(
    cells: List<Pair<String, Dp>>,
    tint: Color? = null
) {
    HorizontalDivider(thickness = 0.5.dp, color = TurnColors.current.separator)
    Row(
        Modifier
            .background(tint?.copy(alpha = 0.08f) ?: Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        cells.forEachIndexed { index, (text, width) ->
            Text(
                text,
                modifier = Modifier.width(width),
                style = MaterialTheme.typography.bodySmall,
                color = if (index == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (index == 0) FontWeight.Medium else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun BleDisabledBanner(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text("BLE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text("BLE not configured — Wi-Fi + PDR active", style = MaterialTheme.typography.labelLarge)
            Text(
                "No BLE permissions requested and no scans started.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal val PagePadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)

@Composable
private fun CommonSampler() {
    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeader("Settings", "Settings", "Appearance and how TURN works.", compact = true)
        SectionCard("Wi-Fi positioning", "How a Wi-Fi reading is matched") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("Accuracy", "±1.8 m", Modifier.weight(1f), "Last fix")
                MetricCard("Steps", "42", Modifier.weight(1f), accent = TurnMint)
            }
            LabelValue("Exact-match safeguard", "On")
            StatusPill("Using real sensors", EventSeverity.GOOD)
        }
        BleDisabledBanner()
    }
}

@Preview(name = "Common · light", widthDp = 380)
@Composable
private fun CommonLightPreview() { TurnTheme(darkTheme = false) { CommonSampler() } }

@Preview(name = "Common · dark", widthDp = 380)
@Composable
private fun CommonDarkPreview() { TurnTheme(darkTheme = true) { CommonSampler() } }
