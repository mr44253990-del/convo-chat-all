package com.ebchat.ui.theme

import androidx.compose.ui.graphics.Color

// Convo Chat Aurora — shared flagship palette
val AuroraViolet = Color(0xFF7C5CFC)
val AuroraBlue = Color(0xFF3D8BFF)
val AuroraCyan = Color(0xFF35D6C7)
val AuroraPink = Color(0xFFFF6FAE)
val AuroraAmber = Color(0xFFFFC857)
val SuccessGreen = Color(0xFF45D483)

val Ink950 = Color(0xFF06070B)
val Ink900 = Color(0xFF0C0E15)
val Ink800 = Color(0xFF171A24)
val Mist50 = Color(0xFFF8F9FF)
val Mist100 = Color(0xFFF0F2FA)
val Mist700 = Color(0xFF555C70)

// Kept for source compatibility with earlier UI code.
val Purple80 = Color(0xFFD8CEFF)
val PurpleGrey80 = Color(0xFFC9C4D8)
val Pink80 = Color(0xFFFFC1D9)
val Purple40 = AuroraViolet
val PurpleGrey40 = Color(0xFF625B71)
val Pink40 = Color(0xFF9B405F)
val ChocolateDark = Color(0xFF261C18)
val ChocolateMedium = Color(0xFF382A24)
val ChocolateLight = Color(0xFF4E3B33)
val GoldAccent = Color(0xFFDFBBA3)
val WhiteText = Color(0xFFF9F6F0)
val GrayText = Color(0xFFBCAAA4)

// ---------------------------------------------------------------------------
// Convo Glass (v7) — the 6 curated themes. Every other theme in Theme.kt is
// legacy: still working, hidden from the picker.
// ---------------------------------------------------------------------------
//
// WCAG AA contrast (measured, normal text needs 4.5:1, large text 3:1):
// - Light body  #171823 on #F8F9FF ............ 16.78:1  PASS
// - Dark body   #F2F1FA on #0C0E15 ............ 17.20:1  PASS
// - AMOLED body #F2F1FA on #090A0F ............ 17.65:1  PASS
// - Light secondary text Mist700 #555C70 on white ... 6.66:1  PASS
//   (5.96:1 on Mist100 #F0F2FA — still PASS)
// - Dark secondary text #C8C9D5 on #141720 ... 10.89:1  PASS
// - Aurora primary buttons: white on #6A45F5 .. 5.55:1  PASS
//
// ADJUSTED — Aurora violet could not meet AA as a text/button colour:
// - #7C5CFC (AuroraViolet) with white text is 4.38:1 — FAILS AA for normal text
//   (passes only the 3:1 large-text bar), and #765BFF is 4.46:1 — also FAILS.
//   AuroraViolet is therefore kept ONLY for large text, icons and decorative
//   gradients. Buttons and normal-size primary text on light backgrounds use
//   AuroraPrimaryLight (#6A45F5, 5.55:1) and AuroraVioletText (#5A32E8, 6.87:1).
// - Dark-theme primaries are all pale-on-dark and pass comfortably:
//   #BEADFF/#281060 7.96:1, Sakura #FF9EC4/#111218 9.74:1,
//   Ocean #83E6F2/#111218 12.96:1, Forest #A7E3AE/#111218 12.68:1,
//   Midnight #E3B9FF/#111218 11.26:1.

/** AA-safe primary for light themes (white text 5.55:1). Replaces #7C5CFC/#765BFF. */
val AuroraPrimaryLight = Color(0xFF6A45F5)

/** AA-safe Aurora violet for normal-size text on light surfaces (6.87:1 on white). */
val AuroraVioletText = Color(0xFF5A32E8)

/** Aurora (curated, light): violet primary, blue secondary, pink tertiary. */
val AuroraPrimary = AuroraPrimaryLight
val AuroraSecondary = AuroraBlue
val AuroraTertiary = AuroraPink

/** Midnight (curated, dark): deep violet on near-black. Primary #E3B9FF (11.26:1). */
val MidnightPrimary = Color(0xFFE3B9FF)
val MidnightSecondary = Color(0xFFB996FF)
val MidnightBackground = Color(0xFF07030D)
val MidnightSurface = Color(0xFF190D28)

/** AMOLED Black (curated, dark): pure-black background so OLED pixels stay off. */
val AmoledBackground = Color.Black
val AmoledSurface = Color(0xFF090A0F)
val AmoledSurfaceVariant = Color(0xFF11131B)

/** Sakura (curated, dark): soft pink on plum-black. Primary #FF9EC4 (9.74:1). */
val SakuraPrimary = Color(0xFFFF9EC4)
val SakuraSecondary = Color(0xFFC3A6FF)
val SakuraBackground = Color(0xFF120A16)
val SakuraSurface = Color(0xFF261729)

/** Ocean (curated, dark): bright cyan on deep sea. Primary #83E6F2 (12.96:1). */
val OceanPrimary = Color(0xFF83E6F2)
val OceanSecondary = Color(0xFF68D6C9)
val OceanBackground = Color(0xFF001017)
val OceanSurface = Color(0xFF062532)

/** Forest (curated, dark): fresh green on deep moss. Primary #A7E3AE (12.68:1). */
val ForestPrimary = Color(0xFFA7E3AE)
val ForestSecondary = Color(0xFF75D59A)
val ForestBackground = Color(0xFF050D08)
val ForestSurface = Color(0xFF102319)

// Convo Glass surfaces (see ui/ConvoGlass.kt ConvoGlassTokens for the same values
// as composable tokens). Kept here so non-composable code can reference them.
val GlassSurfaceLight = Color.White.copy(alpha = 0.72f)
val GlassSurfaceDark = Color(0xFF151824).copy(alpha = 0.78f)
val GlassSurfaceAmoled = Color(0xFF090A0F).copy(alpha = 0.82f)
