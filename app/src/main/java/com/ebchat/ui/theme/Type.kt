package com.ebchat.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Bengali-first typography (Convo Glass v7).
 *
 * Bengali is the primary script: [BengaliFontFamily] is the first family in every
 * text style, with the system sans-serif as the Latin fallback. Android resolves
 * Bengali glyphs through the system Noto Sans Bengali font, so no bundled font
 * file is referenced here — there is no res/font/Noto Sans Bengali in the app
 * yet. If the font is ever bundled (see docs/DESIGN-V7.md), point
 * [BengaliFontFamily] at the bundled Font resources and keep SansSerif as the
 * fallback; do not remove the fallback.
 *
 * Bengali glyphs are tall: vowel signs (matras) rise above the headline and
 * conjuncts descend below the baseline, so line heights are generous
 * (roughly 1.4–1.5x the font size for body text, never below 1.35x anywhere).
 * [PlatformTextStyle.includeFontPadding] stays on so glyphs are not clipped
 * when the user picks a large system font scale.
 */
val BengaliFontFamily: FontFamily = FontFamily.SansSerif

/** Latin fallback for text that is entirely in the Latin script. */
val LatinFontFamily: FontFamily = FontFamily.SansSerif

private val AppFont: FontFamily = BengaliFontFamily

private fun premiumTextStyle(
    weight: FontWeight,
    size: Int,
    lineHeight: Int,
    letterSpacing: Float
) = TextStyle(
    fontFamily = AppFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = true)
)

val Typography = Typography(
    displaySmall = premiumTextStyle(FontWeight.Bold, 36, 54, -0.7f),
    headlineLarge = premiumTextStyle(FontWeight.Bold, 32, 48, -0.6f),
    headlineMedium = premiumTextStyle(FontWeight.Bold, 28, 42, -0.4f),
    headlineSmall = premiumTextStyle(FontWeight.SemiBold, 24, 36, -0.2f),
    titleLarge = premiumTextStyle(FontWeight.SemiBold, 22, 32, -0.1f),
    titleMedium = premiumTextStyle(FontWeight.SemiBold, 16, 24, 0f),
    titleSmall = premiumTextStyle(FontWeight.SemiBold, 14, 21, 0.1f),
    bodyLarge = premiumTextStyle(FontWeight.Normal, 16, 26, 0.1f),
    bodyMedium = premiumTextStyle(FontWeight.Normal, 14, 22, 0.1f),
    bodySmall = premiumTextStyle(FontWeight.Normal, 12, 19, 0.2f),
    labelLarge = premiumTextStyle(FontWeight.SemiBold, 14, 20, 0.1f),
    labelMedium = premiumTextStyle(FontWeight.SemiBold, 12, 18, 0.3f),
    labelSmall = premiumTextStyle(FontWeight.Medium, 11, 16, 0.4f)
)
