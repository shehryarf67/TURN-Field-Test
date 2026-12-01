package com.turn.fieldtest.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/*
 * TURN design tokens: a clean iOS-style palette.
 *
 * Light: grouped background #F2F2F7, white cards, label #1C1C1E, secondary label #6E6E73.
 * Dark: background #000000, cards #1C1C1E, raised sheets #2C2C2E.
 * The brand accent is #0A84FF. Text and filled buttons use an AA-tuned shade of it
 * (#0064D2 on light, #409CFF on dark) so labels reach 4.5:1 on every surface.
 */

/** Brand accent (iOS system blue). Used for graphics: route, position dot, chips, progress. */
val TurnAccent = Color(0xFF0A84FF)
private val AccentTextLight = Color(0xFF0064D2)
private val AccentTextDark = Color(0xFF409CFF)

// iOS system tones. Light values are the accessible (darker) variants so they pass AA as text on white.
val TurnSuccessLight = Color(0xFF1E7B34)
val TurnSuccessDark = Color(0xFF30D158)
val TurnWarningLight = Color(0xFFA05A00)
val TurnWarningDark = Color(0xFFFF9F0A)
val TurnErrorLight = Color(0xFFD70015)
val TurnErrorDark = Color(0xFFFF6961)

// Older names kept as aliases so every screen keeps compiling; they now map onto the iOS palette.
val TurnNavy = Color(0xFF000000)
val TurnNavyRaised = Color(0xFF1C1C1E)
val TurnCyan = Color(0xFF64D2FF)
val TurnBlue = TurnAccent
val TurnMint = TurnSuccessDark
val TurnAmber = TurnWarningDark
val TurnRed = TurnErrorDark
val TurnInk = Color(0xFF1C1C1E)
val TurnPaper = Color(0xFFF2F2F7)

private val LightColors = lightColorScheme(
    primary = AccentTextLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF00316B),
    secondary = Color(0xFF3A3A3C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE5F0FF),
    onSecondaryContainer = Color(0xFF0B2A52),
    tertiary = TurnSuccessLight,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDDF5E3),
    onTertiaryContainer = Color(0xFF0B3D19),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF1C1C1E),
    surface = Color.White,
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF6E6E73),
    surfaceTint = Color.Transparent,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE5E5EA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF2F2F7),
    // Dialogs (surfaceContainerHigh) and menus (surfaceContainer) are white sheets on light.
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE5E5EA),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFE0E0E5),
    inverseSurface = Color(0xFF2C2C2E),
    inverseOnSurface = Color(0xFFF2F2F7),
    inversePrimary = AccentTextDark,
    error = TurnErrorLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E4),
    onErrorContainer = Color(0xFF5C0008),
    scrim = Color.Black,
)

private val DarkColors = darkColorScheme(
    primary = AccentTextDark,
    onPrimary = Color(0xFF00163A),
    primaryContainer = Color(0xFF0A3A73),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFFD1D1D6),
    onSecondary = Color(0xFF1C1C1E),
    secondaryContainer = Color(0xFF1B3557),
    onSecondaryContainer = Color(0xFFD6E8FF),
    tertiary = TurnSuccessDark,
    onTertiary = Color(0xFF00290C),
    tertiaryContainer = Color(0xFF0F3D1D),
    onTertiaryContainer = Color(0xFFC8F5D3),
    background = Color.Black,
    onBackground = Color(0xFFF2F2F7),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFA1A1A6),
    surfaceTint = Color.Transparent,
    surfaceBright = Color(0xFF3A3A3C),
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color(0xFF0E0E10),
    surfaceContainerLow = Color(0xFF2C2C2E),
    surfaceContainer = Color(0xFF2C2C2E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF3A3A3C),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFF38383A),
    inverseSurface = Color(0xFFF2F2F7),
    inverseOnSurface = Color(0xFF1C1C1E),
    inversePrimary = AccentTextLight,
    error = TurnErrorDark,
    onError = Color(0xFF3D0004),
    errorContainer = Color(0xFF5C1216),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

/** Extra tokens that Material's colour scheme has no slot for. */
@Immutable
data class TurnExtendedColors(
    val dark: Boolean,
    /** Brand accent for graphics (route, dot, chips). */
    val accent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    /** Card fill: white on light, #1C1C1E on dark. */
    val card: Color,
    /** Raised sheets and dialogs. */
    val raised: Color,
    /** Hairline separators inside grouped lists. */
    val separator: Color,
    /** Soft shadow colour for cards. */
    val shadow: Color,
    /** Translucent fill for frosted sheets and bars. */
    val frost: Color,
    /** Map floor fill, wall and room label colours. */
    val mapFloor: Color,
    val mapWall: Color,
    val mapLabel: Color,
)

private val LightExtended = TurnExtendedColors(
    dark = false, accent = TurnAccent, success = TurnSuccessLight, warning = TurnWarningLight, danger = TurnErrorLight,
    card = Color.White, raised = Color.White, separator = Color(0xFFD8D8DD), shadow = Color(0xFF1C1C1E),
    frost = Color(0xFFF9F9FB), mapFloor = Color(0xFFFFFFFF), mapWall = Color(0xFF8E8E93), mapLabel = Color(0xFF3A3A3C),
)

private val DarkExtended = TurnExtendedColors(
    dark = true, accent = TurnAccent, success = TurnSuccessDark, warning = TurnWarningDark, danger = TurnErrorDark,
    card = Color(0xFF1C1C1E), raised = Color(0xFF2C2C2E), separator = Color(0xFF38383A), shadow = Color.Black,
    frost = Color(0xFF1C1C1E), mapFloor = Color(0xFF1C1C1E), mapWall = Color(0xFF8E8E93), mapLabel = Color(0xFFD1D1D6),
)

val LocalTurnColors = staticCompositionLocalOf { LightExtended }

/** Shortcut for the extended tokens: `TurnColors.current.accent`. */
object TurnColors {
    val current: TurnExtendedColors
        @Composable get() = LocalTurnColors.current
}

/** Cards 20 dp, sheets 28 dp; buttons use [androidx.compose.foundation.shape.CircleShape] (fully rounded). */
internal val TurnShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun TurnTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalTurnColors provides if (darkTheme) DarkExtended else LightExtended) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = TurnTypography,
            shapes = TurnShapes,
            content = content
        )
    }
}
