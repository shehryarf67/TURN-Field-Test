package com.turn.fieldtest.ui.components

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.theme.Elevation
import com.turn.fieldtest.ui.theme.LocalTurnColors
import com.turn.fieldtest.ui.theme.Radii
import com.turn.fieldtest.ui.theme.Spacing
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnTheme

/*
 * Premium building blocks for TURN's clean iOS-style look. Every piece is visual only: it never adds
 * text, and clickable pieces keep the same click/role semantics as the Material components they replace.
 */

// ---------------------------------------------------------------- motion & haptics

/** True when the system "Remove animations" setting (animator duration scale 0) is on. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
    }
}

/** Light haptics that follow the system touch-feedback setting. */
@Stable
class Haptics internal constructor(private val view: View) {
    /** A light tick, for selection changes and presses. */
    fun tick() { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** A firmer confirmation, for completed actions such as marking a corner. */
    fun confirm() {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        )
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}

/** Shrinks the element slightly while pressed (a spring, so it settles instantly with animations off). */
fun Modifier.pressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.97f): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, spring(stiffness = 900f, dampingRatio = 0.8f), label = "press")
    Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Soft, low-opacity shadow (instead of Material's tonal elevation). */
fun Modifier.softShadow(shape: Shape, elevation: Dp = Elevation.card): Modifier = composed {
    val c = LocalTurnColors.current
    val alpha = if (c.dark) 0.5f else 0.10f
    Modifier.shadow(elevation, shape, clip = false, ambientColor = c.shadow.copy(alpha = alpha), spotColor = c.shadow.copy(alpha = alpha))
}

// ---------------------------------------------------------------- frosted glass

/**
 * Captures what is drawn under a frosted surface. Attach [backdropSource] to the content behind
 * (for example the map), and pass the same [Backdrop] to [FrostedSurface] on top of it.
 * On Android 12+ the surface draws a blurred copy of that content; older phones get a solid translucent fill.
 */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

private val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Records this content so frosted surfaces above it can blur it. Draws the content unchanged. */
fun Modifier.backdropSource(backdrop: Backdrop?): Modifier = if (backdrop == null || !blurSupported) this else this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * A translucent "frosted" panel. With a [backdrop] on Android 12+ it blurs the content behind it
 * (RenderEffect via a graphics layer); otherwise it is a semi-opaque solid fill.
 */
@Composable
fun FrostedSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radii.sheet),
    backdrop: Backdrop? = null,
    tint: Color = TurnColors.current.frost,
    shadow: Dp = Elevation.sheet,
    border: Boolean = true,
    content: @Composable () -> Unit,
) {
    val blur = backdrop != null && blurSupported
    val c = TurnColors.current
    val density = LocalDensity.current
    val blurPx = remember(density) { with(density) { 28.dp.toPx() } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .then(if (shadow > 0.dp) Modifier.softShadow(shape, shadow) else Modifier)
            .clip(shape)
            .onGloballyPositioned { origin = it.positionInRoot() }
            // Swallow touches so taps on the panel never fall through to the map underneath.
            .pointerInput(Unit) {}
            .semantics { isTraversalGroup = true }
    ) {
        if (blur) Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { renderEffect = BlurEffect(blurPx, blurPx, TileMode.Clamp); clip = true }
                .drawBehind {
                    val source = backdrop!!
                    translate(source.origin.x - origin.x, source.origin.y - origin.y) { drawLayer(source.layer) }
                }
        )
        Box(
            Modifier
                .matchParentSize()
                .background(tint.copy(alpha = if (blur) (if (c.dark) 0.72f else 0.70f) else (if (c.dark) 0.94f else 0.95f)))
                .then(if (border) Modifier.border(0.5.dp, if (c.dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.6f), shape) else Modifier)
        )
        content()
    }
}

// ---------------------------------------------------------------- cards

/** White rounded card with a soft shadow; with [onClick] it scales slightly while pressed. */
@Composable
fun PremiumCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(Radii.card),
    color: Color = TurnColors.current.card,
    contentPadding: PaddingValues = PaddingValues(Spacing.md),
    elevation: Dp = Elevation.card,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inner: @Composable () -> Unit = { Column(Modifier.padding(contentPadding), content = content) }
    if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        Surface(
            onClick = onClick, enabled = enabled, shape = shape, color = color,
            interactionSource = interaction,
            modifier = modifier.pressScale(interaction).softShadow(shape, elevation),
            content = inner,
        )
    } else {
        Surface(modifier = modifier.softShadow(shape, elevation), shape = shape, color = color, content = inner)
    }
}

/** Coloured rounded-square icon, as in iOS Settings. */
@Composable
fun IconChip(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    color: Color = TurnColors.current.accent,
    size: Dp = 30.dp,
    filled: Boolean = true,
    contentDescription: String? = null,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(if (filled) color else color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, Modifier.size(size * 0.6f), tint = if (filled) Color.White else color)
    }
}

// ---------------------------------------------------------------- buttons

/** Full-width pill in the accent colour, with a light haptic on press. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = { haptics.tick(); onClick() }, enabled = enabled, shape = CircleShape,
        interactionSource = interaction,
        colors = if (destructive) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        modifier = modifier.heightIn(min = 52.dp).pressScale(interaction),
        content = content,
    )
}

/** Tinted pill: accent text on a light accent fill. */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = { haptics.tick(); onClick() }, enabled = enabled, shape = CircleShape,
        interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            contentColor = MaterialTheme.colorScheme.primary,
        ),
        elevation = null,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        modifier = modifier.heightIn(min = 52.dp).pressScale(interaction),
        content = content,
    )
}

// ---------------------------------------------------------------- grouped lists

/** Small grey header above a grouped list (the text is shown as written). */
@Composable
fun GroupHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(start = Spacing.md, end = Spacing.md, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** iOS-style inset grouped list: an optional header, then rows in one rounded card. */
@Composable
fun GroupedList(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        if (header != null) GroupHeader(header)
        PremiumCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp), elevation = 4.dp, content = content)
        if (footer != null) Text(
            footer, Modifier.padding(start = Spacing.md, end = Spacing.md, top = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Hairline between rows of a [GroupedList], inset past the icon column. */
@Composable
fun ListDivider(inset: Dp = 58.dp) {
    HorizontalDivider(Modifier.padding(start = inset), thickness = 0.5.dp, color = TurnColors.current.separator)
}

/**
 * One row of a grouped list: icon chip, title, subtitle, then a trailing value, switch or chevron.
 * A switch stays its own toggleable node (tests and TalkBack find it as before); a clickable row
 * is one clickable node holding its texts, like the Material card rows it replaces.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = TurnColors.current.accent,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    chevron: Boolean = onClick != null,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val rowContent: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Spacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (icon != null) IconChip(icon, color = if (enabled) iconColor else MaterialTheme.colorScheme.outline)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            trailing?.invoke()
            // A switch row is one big toggle (the row itself is the touch target), not a tiny switch only.
            if (checked != null) Switch(checked = checked, onCheckedChange = if (onClick == null && onCheckedChange != null) null else onCheckedChange,
                enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
            if (chevron) Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
    if (onClick != null) Surface(onClick = onClick, enabled = enabled, color = Color.Transparent, modifier = modifier.fillMaxWidth(), content = rowContent)
    else if (checked != null && onCheckedChange != null) Box(modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled,
        role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onCheckedChange)) { rowContent() }
    else Box(modifier.fillMaxWidth()) { rowContent() }
}

// ---------------------------------------------------------------- progress

/** Dots for a step-by-step flow: done dots in the accent, the current one wider. */
@Composable
fun ProgressDots(current: Int, total: Int, modifier: Modifier = Modifier, color: Color = TurnColors.current.accent) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..total) {
            val width by animateFloatAsState(if (i == current) 22f else 8f, label = "dot")
            Box(
                Modifier.height(8.dp).width(width.dp).clip(CircleShape)
                    .background(if (i <= current) color else color.copy(alpha = 0.22f))
            )
        }
    }
}

/** A row of rounded segments, one per setup step, filled when done. */
@Composable
fun SegmentedProgress(done: List<Boolean>, modifier: Modifier = Modifier, color: Color = TurnColors.current.accent) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        done.forEach { d -> Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (d) color else color.copy(alpha = 0.18f))) }
    }
}

// ---------------------------------------------------------------- collapsing large title

/** Collapse state of a large title: 0 = expanded, 1 = collapsed into the bar. */
@Stable
class CollapsingTitleState(internal val rangePx: Float) {
    var offsetPx by mutableFloatStateOf(0f)
        internal set
    val fraction: Float get() = if (rangePx <= 0f) 1f else (-offsetPx / rangePx).coerceIn(0f, 1f)

    /** False on pages with a compact bar: then the connection consumes nothing and content scrolls as before. */
    var enabled by mutableStateOf(true)

    /** Collapses as content scrolls up, expands again once content is back at its top (iOS behaviour). */
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || available.y >= 0f) return Offset.Zero
            val old = offsetPx
            offsetPx = (old + available.y).coerceIn(-rangePx, 0f)
            return Offset(0f, offsetPx - old)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || available.y <= 0f) return Offset.Zero
            val old = offsetPx
            offsetPx = (old + available.y).coerceIn(-rangePx, 0f)
            return Offset(0f, offsetPx - old)
        }
    }

    fun reset() { offsetPx = 0f }
}

/** Height a large title adds below the 56 dp bar. */
val LargeTitleExtra = 52.dp

@Composable
fun rememberCollapsingTitleState(): CollapsingTitleState {
    val density = LocalDensity.current
    return remember(density) { CollapsingTitleState(with(density) { LargeTitleExtra.toPx() }) }
}

/**
 * Bar with an iOS large title. The single title text shrinks into the bar as content scrolls
 * (a draw-phase scale, so no relayout per frame); there is never a second copy of the title.
 */
@Composable
fun LargeTitleTopBar(
    title: String,
    state: CollapsingTitleState,
    modifier: Modifier = Modifier,
    large: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    background: Color = MaterialTheme.colorScheme.background,
) {
    val f = if (large) state.fraction else 1f
    val density = LocalDensity.current
    val extraPx = with(density) { LargeTitleExtra.toPx() }
    val navPx = with(density) { (if (navigationIcon != null) 44.dp else 0.dp).toPx() }
    val heightDp = 56.dp + if (large) LargeTitleExtra * (1f - f) else 0.dp
    val c = TurnColors.current
    Box(
        modifier.fillMaxWidth().background(background.copy(alpha = if (f > 0.98f) 0.96f else 1f))
            .height(heightDp)
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (navigationIcon != null) navigationIcon()
            Spacer(Modifier.weight(1f))
            actions()
        }
        // Expanded: 34 sp bold, start-aligned under the bar. Collapsed: scaled to 17/34 inside the bar.
        val collapsedScale = 0.56f
        Text(
            title,
            style = MaterialTheme.typography.displaySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = Spacing.md, end = if (f > 0.5f) 96.dp else Spacing.md, bottom = 6.dp)
                .graphicsLayer {
                    val s = 1f + (collapsedScale - 1f) * f
                    scaleX = s; scaleY = s
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
                    translationX = navPx * f
                    translationY = -f * (extraPx * 0.12f + 2f)
                }
                .semantics { heading() },
        )
        if (f > 0.98f) HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 0.5.dp, color = c.separator)
    }
}

// ---------------------------------------------------------------- previews

@Composable
private fun PremiumSampler() {
    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        LargeTitleTopBar("Settings", rememberCollapsingTitleState())
        PremiumCard(Modifier.fillMaxWidth(), onClick = {}) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconChip(Icons.Outlined.NearMe, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text("Home · Ground floor", style = MaterialTheme.typography.titleMedium)
                    Text("Ready to navigate", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            SegmentedProgress(listOf(true, true, false))
        }
        GroupedList(header = "Appearance") {
            ListRow("Dark mode", subtitle = "Follow the switch", icon = Icons.Outlined.Settings, checked = true, onCheckedChange = {})
            ListDivider()
            ListRow("Wi-Fi", icon = Icons.Outlined.Wifi, iconColor = TurnColors.current.success, value = "On", onClick = {})
        }
        ProgressDots(2, 4)
        PrimaryButton(onClick = {}, Modifier.fillMaxWidth()) { Text("Start navigation") }
        SecondaryButton(onClick = {}, Modifier.fillMaxWidth()) { Text("Adjust direction") }
        FrostedSurface(Modifier.fillMaxWidth().height(80.dp)) {
            Text("Frosted surface", Modifier.padding(16.dp))
        }
    }
}

@Preview(name = "Premium components · light", widthDp = 380, heightDp = 900)
@Composable
private fun PremiumLightPreview() { TurnTheme(darkTheme = false) { PremiumSampler() } }

@Preview(name = "Premium components · dark", widthDp = 380, heightDp = 900)
@Composable
private fun PremiumDarkPreview() { TurnTheme(darkTheme = true) { PremiumSampler() } }
