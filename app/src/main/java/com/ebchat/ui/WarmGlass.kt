package com.ebchat.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import java.util.Calendar

/**
 * Warm Glass (v7.3) — the Nuvie-inspired warm design language for Convo Chat.
 *
 * Soft warm gradients (peach / coral blending into Convo pink), liquid-glass
 * cards, big circular progress rings, rounded 2x2 stat tiles, pill buttons and
 * warm soft shadows. Every screen adopts it through [WarmGlassCard],
 * [warmBackgroundBrush] and the shared [WarmGlassTokens] colours.
 *
 * The background gradient is dynamic: it shifts with the time of day, unless
 * the user picked a fixed wallpaper in Settings (see [WarmWallpaper]).
 */
object WarmGlassTokens {
    // Warm palette (from the Nuvie reference: peach/coral -> pink).
    val Peach: Color = Color(0xFFFFD9C0)
    val PeachLight: Color = Color(0xFFFFEDE2)
    val Coral: Color = Color(0xFFFF8A6B)
    val CoralDeep: Color = Color(0xFFF96D4A)
    val Pink: Color = Color(0xFFFF2E88)
    val PinkSoft: Color = Color(0xFFFF5CA8)
    val PinkPale: Color = Color(0xFFFFD3E6)
    val Violet: Color = Color(0xFFB388FF)
    val VioletDeep: Color = Color(0xFF7C4DFF)
    val Cream: Color = Color(0xFFFFF6F0)
    val Ink: Color = Color(0xFF2B1A1E)
    val InkSoft: Color = Color(0xFF6B4A52)

    // Glass surfaces over the warm gradient.
    val GlassSurface: Color = Color.White.copy(alpha = 0.55f)
    val GlassSurfaceStrong: Color = Color.White.copy(alpha = 0.72f)
    val GlassBorder: Color = Color.White.copy(alpha = 0.65f)

    // Ring / tile accent tints.
    val TilePink: Color = Color(0xFFFFC7E0)
    val TilePeach: Color = Color(0xFFFFDCC8)
    val TileViolet: Color = Color(0xFFE3D4FF)
    val TileBlue: Color = Color(0xFFCFE8FF)

    val CornerCard: androidx.compose.ui.unit.Dp = 28.dp
    val CornerTile: androidx.compose.ui.unit.Dp = 24.dp
    val CornerPill: androidx.compose.ui.unit.Dp = 999.dp
}

/** Wallpaper choice, stored in SharedPreferences (see [WarmWallpaper]). */
object WarmWallpaper {
    const val PREFS_NAME: String = "convo_prefs"
    const val KEY: String = "convo_wallpaper"
    const val AUTO: String = "auto"
    const val DAWN: String = "dawn"
    const val DAY: String = "day"
    const val DUSK: String = "dusk"
    const val NIGHT: String = "night"

    fun read(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY, AUTO) ?: AUTO

    fun write(context: Context, value: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY, value).apply()
    }
}

/** Time-of-day bucket driving the dynamic gradient. */
enum class WarmTimeOfDay { DAWN, DAY, DUSK, NIGHT }

fun warmTimeOfDay(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): WarmTimeOfDay =
    when (hour) {
        in 5..10 -> WarmTimeOfDay.DAWN
        in 11..16 -> WarmTimeOfDay.DAY
        in 17..20 -> WarmTimeOfDay.DUSK
        else -> WarmTimeOfDay.NIGHT
    }

/** Gradient stops for a time of day (top -> bottom). */
fun warmGradientStops(timeOfDay: WarmTimeOfDay): List<Color> = when (timeOfDay) {
    WarmTimeOfDay.DAWN -> listOf(
        Color(0xFFFFE3C8), Color(0xFFFFC9B0), Color(0xFFFF9EBB), Color(0xFFFFD3E6)
    )
    WarmTimeOfDay.DAY -> listOf(
        Color(0xFFFFF1E6), Color(0xFFFFD9C0), Color(0xFFFFB3C8), Color(0xFFFF8FB8)
    )
    WarmTimeOfDay.DUSK -> listOf(
        Color(0xFFFFC4A3), Color(0xFFFF8A9B), Color(0xFFD77EFF), Color(0xFF5B2A6E)
    )
    WarmTimeOfDay.NIGHT -> listOf(
        Color(0xFF2B1526), Color(0xFF4A1E3C), Color(0xFF7A2E5E), Color(0xFFFF2E88)
    )
}

/** The dynamic background brush: wallpaper choice wins, otherwise time of day. */
@Composable
fun warmBackgroundBrush(context: Context): Brush {
    val choice = WarmWallpaper.read(context)
    val bucket = when (choice) {
        WarmWallpaper.DAWN -> WarmTimeOfDay.DAWN
        WarmWallpaper.DAY -> WarmTimeOfDay.DAY
        WarmWallpaper.DUSK -> WarmTimeOfDay.DUSK
        WarmWallpaper.NIGHT -> WarmTimeOfDay.NIGHT
        else -> warmTimeOfDay()
    }
    return Brush.verticalGradient(warmGradientStops(bucket))
}

/** Pink -> coral accent brush for rings, pills and progress bars. */
val warmAccentBrush: Brush
    get() = Brush.horizontalGradient(
        listOf(WarmGlassTokens.Coral, WarmGlassTokens.Pink, WarmGlassTokens.Violet)
    )

/**
 * Warm glass card: translucent white over the warm gradient, bright rim,
 * 28dp corners. Pass [onClick] to make it tappable.
 */
@Composable
fun WarmGlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(WarmGlassTokens.CornerCard)
    Box(
        modifier = modifier
            .clip(shape)
            .background(WarmGlassTokens.GlassSurface, shape)
            .border(1.dp, WarmGlassTokens.GlassBorder, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp)
    ) { content() }
}

/** Text colour that stays readable on the warm gradient in both themes. */
@Composable
fun warmOnBackground(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color.White
    else WarmGlassTokens.Ink
