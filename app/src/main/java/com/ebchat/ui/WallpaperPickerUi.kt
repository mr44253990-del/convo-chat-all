package com.ebchat.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * v7.3 — dynamic gradient / wallpaper picker (Settings → Backgrounds).
 *
 * The home background ([warmBackgroundBrush]) already reads the same key, so
 * picking here changes the app background: Auto follows the time of day,
 * Dawn / Day / Dusk / Night pin one gradient. Each option shows a live
 * preview swatch rendered from the real gradient stops ([warmGradientStops]),
 * never a stock photo — what the swatch shows is what the background becomes.
 *
 * Stored via [WarmWallpaper.write] in "convo_prefs" under "convo_wallpaper".
 * The home screen reads the key when it composes, so the new wallpaper
 * applies the next time the home screen is shown (e.g. after leaving
 * Settings) — the picker itself updates immediately.
 */
private data class WallpaperOption(val value: String, val name: String, val description: String)

private fun wallpaperOptions(): List<WallpaperOption> = listOf(
    WallpaperOption(WarmWallpaper.AUTO, "Auto", "Follows the time of day"),
    WallpaperOption(WarmWallpaper.DAWN, "Dawn", "Soft peach morning light"),
    WallpaperOption(WarmWallpaper.DAY, "Day", "Bright warm daylight"),
    WallpaperOption(WarmWallpaper.DUSK, "Dusk", "Deep coral and violet evening"),
    WallpaperOption(WarmWallpaper.NIGHT, "Night", "Dark plum with a pink glow")
)

/** The gradient bucket an option previews with (Auto previews the current time of day). */
private fun previewBucket(value: String): WarmTimeOfDay = when (value) {
    WarmWallpaper.DAWN -> WarmTimeOfDay.DAWN
    WarmWallpaper.DAY -> WarmTimeOfDay.DAY
    WarmWallpaper.DUSK -> WarmTimeOfDay.DUSK
    WarmWallpaper.NIGHT -> WarmTimeOfDay.NIGHT
    else -> warmTimeOfDay()
}

/** Live preview swatch: the option's real gradient stops. */
@Composable
private fun WallpaperSwatch(value: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(warmGradientStops(previewBucket(value))))
            .border(1.dp, Color.White.copy(alpha = .65f), RoundedCornerShape(16.dp))
    )
}

/** One wallpaper row: live swatch, name, description and a warm check when selected. */
@Composable
private fun WallpaperOptionRow(
    option: WallpaperOption,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(WarmGlassTokens.CornerTile))
            .background(if (selected) WarmGlassTokens.Peach.copy(alpha = .55f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) WarmGlassTokens.Coral.copy(alpha = .55f) else WarmGlassTokens.GlassBorder,
                RoundedCornerShape(WarmGlassTokens.CornerTile)
            )
            .clickable(onClick = onSelect)
            .padding(10.dp)
    ) {
        WallpaperSwatch(option.value, Modifier.size(52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(option.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(option.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(warmAccentBrush),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, tr("Selected wallpaper"), tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/**
 * The picker as a warm-glass card, ready to drop into the Settings
 * "backgrounds" page. [onWallpaperChanged] fires with the stored value
 * ("auto" / "dawn" / "day" / "dusk" / "night") after every pick.
 */
@Composable
fun WallpaperPickerCard(
    modifier: Modifier = Modifier,
    onWallpaperChanged: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(WarmWallpaper.read(context)) }
    WarmGlassCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(13.dp))
                        .background(WarmGlassTokens.Peach),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Wallpaper, null, tint = WarmGlassTokens.CoralDeep, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("App wallpaper"), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Text(
                        tr("The warm background for Home and chats"),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            wallpaperOptions().forEach { option ->
                WallpaperOptionRow(
                    option = option,
                    selected = selected == option.value,
                    onSelect = {
                        WarmWallpaper.write(context, option.value)
                        selected = option.value
                        onWallpaperChanged(option.value)
                    }
                )
            }
            Text(
                tr("Auto changes with the time of day. A fixed choice stays until you change it."),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The same picker in a dialog, for callers that open it from a settings row. */
@Composable
fun WallpaperPickerDialog(
    onWallpaperChanged: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column {
            WallpaperPickerCard(
                modifier = Modifier.fillMaxWidth(),
                onWallpaperChanged = onWallpaperChanged
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier.clip(RoundedCornerShape(WarmGlassTokens.CornerPill))
                        .background(WarmGlassTokens.GlassSurfaceStrong)
                        .border(1.dp, WarmGlassTokens.GlassBorder, RoundedCornerShape(WarmGlassTokens.CornerPill))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(tr("Done"), color = WarmGlassTokens.CoralDeep, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Convenience for callers that only need the current stored value. */
fun currentWallpaper(context: Context): String = WarmWallpaper.read(context)
