package com.ebchat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Warm liquid-glass card (v7.3): translucent white over the warm gradient with a
 * bright glass rim and a warm accent edge. Same signature as before — every
 * settings page that used [liquidCard] picks the warm look up unchanged. */
@Composable
fun Modifier.liquidCard(
    accent: Color = WarmGlassTokens.Coral,
    shape: Shape = RoundedCornerShape(WarmGlassTokens.CornerCard)
): Modifier {
    return this
        .clip(shape)
        .background(WarmGlassTokens.GlassSurface, shape)
        .border(
            1.dp,
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = .95f),
                    accent.copy(alpha = .45f),
                    WarmGlassTokens.PinkSoft.copy(alpha = .35f),
                    Color.White.copy(alpha = .10f)
                )
            ),
            shape
        )
}

/** Per-page colors and icon used by [SettingsPageHero] — v7.3: every page's
 * hero is a warm peach / coral / pink gradient from the Nuvie reference,
 * with a violet note where the old palette had one. */
private data class PageStyle(val colors: List<Color>, val icon: ImageVector)

private fun pageStyle(page: String): PageStyle = when (page) {
    "profile" -> PageStyle(listOf(Color(0xFFFF8A6B), Color(0xFFFF2E88), Color(0xFFB388FF)), Icons.Outlined.Person)
    "theme" -> PageStyle(listOf(Color(0xFFFFB86B), Color(0xFFFF5CA8), Color(0xFFB388FF)), Icons.Outlined.Palette)
    "call" -> PageStyle(listOf(Color(0xFFFFC27A), Color(0xFFFF8A6B), Color(0xFFFF2E88)), Icons.Outlined.Call)
    "chat" -> PageStyle(listOf(Color(0xFFFF9EBB), Color(0xFFFF5CA8), Color(0xFF7C4DFF)), Icons.Outlined.Forum)
    "bubbles" -> PageStyle(listOf(Color(0xFFFFB3C8), Color(0xFFFF5CA8), Color(0xFFB388FF)), Icons.Outlined.ChatBubbleOutline)
    "sounds" -> PageStyle(listOf(Color(0xFFFF8A5B), Color(0xFFE5674B), Color(0xFFFFB86B)), Icons.Outlined.MusicNote)
    "backgrounds" -> PageStyle(listOf(Color(0xFFB388FF), Color(0xFFFF5FAE), Color(0xFFFFC27A)), Icons.Outlined.Wallpaper)
    "privacy" -> PageStyle(listOf(Color(0xFFFF8A9B), Color(0xFFFF2E88), Color(0xFF7C4DFF)), Icons.Outlined.Security)
    "notifications" -> PageStyle(listOf(Color(0xFFFFB020), Color(0xFFFF8A5B), Color(0xFFFF6B6B)), Icons.Outlined.NotificationsActive)
    "viewers" -> PageStyle(listOf(Color(0xFFFFC233), Color(0xFFFF8A5B), Color(0xFFFF5CA8)), Icons.Outlined.Visibility)
    "devices" -> PageStyle(listOf(Color(0xFFFF8A6B), Color(0xFFFF5CA8), Color(0xFFB388FF)), Icons.Outlined.Devices)
    "blocked" -> PageStyle(listOf(Color(0xFFB07A6B), Color(0xFF6B4A52), Color(0xFFE53E3E)), Icons.Outlined.Block)
    else -> PageStyle(listOf(Color(0xFFFF8A6B), Color(0xFFFF2E88), Color(0xFFB388FF)), Icons.Outlined.Settings)
}

/** Colorful animated header shown at the top of every settings page. */
@Composable
fun SettingsPageHero(page: String, title: String, subtitle: String, onBack: () -> Unit) {
    val style = pageStyle(page)
    val transition = rememberInfiniteTransition(label = "settings_hero")
    val drift by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(5200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "hero_drift")
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(style.colors, start = Offset(0f, 0f), end = Offset(900f * (0.6f + drift * .4f), 420f)))
            .drawBehind {
                // Glass bubbles drifting inside the banner
                drawCircle(Color.White.copy(alpha = .16f), radius = size.height * .55f, center = Offset(size.width * (.86f - drift * .05f), size.height * .1f))
                drawCircle(Color.White.copy(alpha = .10f), radius = size.height * .35f, center = Offset(size.width * (.62f + drift * .06f), size.height * 1.05f))
                drawCircle(Color.White.copy(alpha = .08f), radius = size.height * .22f, center = Offset(size.width * .08f, size.height * (.2f + drift * .1f)))
            }
            .border(1.dp, Color.White.copy(alpha = .28f), RoundedCornerShape(28.dp))
            .padding(horizontal = 8.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = .20f))) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back to settings", tint = Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, color = Color.White.copy(alpha = .86f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.padding(end = 6.dp).size(48.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = .22f)).border(1.dp, Color.White.copy(alpha = .4f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) { Icon(style.icon, null, tint = Color.White, modifier = Modifier.size(26.dp)) }
        }
    }
}

/** Gradient ring used around profile photos in settings — v7.3 warm sweep:
 * coral -> pink -> peach -> violet, matching the warm story ring. */
val ProfileRingBrush: Brush = Brush.sweepGradient(listOf(WarmGlassTokens.Coral, WarmGlassTokens.Pink, WarmGlassTokens.Peach, WarmGlassTokens.Violet, WarmGlassTokens.Coral))
