package com.turn.fieldtest.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.googlefonts.Font as GoogleFontFont
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.turn.fieldtest.R

/*
 * Inter, loaded as a downloadable Google Font (nothing is bundled in the APK).
 * Each weight falls back to the device's sans-serif while Inter downloads, or for good
 * when Google Play services' font provider is missing (emulators without Play, de-Googled phones).
 */
private val fontProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

private val inter = GoogleFont("Inter")
private val systemSans = DeviceFontFamilyName("sans-serif")

private fun weight(w: FontWeight) = listOf(
    GoogleFontFont(googleFont = inter, fontProvider = fontProvider, weight = w),
    Font(familyName = systemSans, weight = w),
)

val InterFamily = FontFamily(
    weight(FontWeight.Normal) + weight(FontWeight.Medium) + weight(FontWeight.SemiBold) + weight(FontWeight.Bold) + weight(FontWeight.Black)
)

/** Monospace for dense diagnostic values. */
val MonoFamily = FontFamily.Monospace

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = InterFamily, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em,
)

/**
 * iOS-like type ramp on Material's slots: large title 34 sp bold (displaySmall), title 22 sp semibold (titleLarge),
 * headline 17 sp semibold (titleMedium), body 17 sp (bodyLarge), subhead 15 sp (bodyMedium), footnote 13 sp (bodySmall).
 */
val TurnTypography = Typography(
    displayLarge = style(52, 60, FontWeight.Bold, -0.02),
    displayMedium = style(42, 50, FontWeight.Bold, -0.02),
    displaySmall = style(34, 41, FontWeight.Bold, -0.015),
    headlineLarge = style(32, 38, FontWeight.Bold, -0.015),
    headlineMedium = style(28, 34, FontWeight.Bold, -0.01),
    headlineSmall = style(24, 30, FontWeight.Bold, -0.01),
    titleLarge = style(22, 28, FontWeight.SemiBold, -0.01),
    titleMedium = style(17, 22, FontWeight.SemiBold, -0.005),
    titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(17, 22, FontWeight.Normal, -0.005),
    bodyMedium = style(15, 20, FontWeight.Normal),
    bodySmall = style(13, 18, FontWeight.Normal),
    labelLarge = style(15, 20, FontWeight.SemiBold),
    labelMedium = style(13, 18, FontWeight.Medium),
    labelSmall = style(12, 16, FontWeight.Medium, 0.005),
)
