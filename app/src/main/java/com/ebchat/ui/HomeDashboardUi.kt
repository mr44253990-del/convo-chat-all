package com.ebchat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * v7.3 Home dashboard (Nuvie style) — the top of the home feed.
 *
 * Greeting ("Hey Rakibul" + an encouraging line picked from the real score
 * and streak — never from invented activity), one big Chat activity ring,
 * a "Today" glass card with a progress bar toward the [DAILY_GOAL]
 * interactions goal, a 2x2 grid of glass stat tiles, and the activity
 * breakdown list with bars. Tapping the Today card opens the detail screen
 * ([TodayActivityScreen]). Every number comes from [TodayStats]; see
 * `ActivityStats.kt` for the sources.
 */

/** Encouraging subtitle for the greeting, derived only from the real score / streak. */
fun activityEncouragement(stats: TodayStats): String = when {
    stats.streakDays >= 7 -> "A full week strong — keep the streak alive."
    stats.score >= 80 -> "Keep going, you're doing great."
    stats.streakDays >= 3 -> "Your ${stats.streakDays}-day streak is alive. Keep it going."
    stats.score >= 50 -> "Nice momentum — keep the chats flowing."
    stats.todayTotal == 0 -> "A fresh day — say hello to someone."
    else -> "Good to see you back — keep going."
}

/** Greeting first name: the signed-in user's real display name, else "Rakibul". */
fun dashboardFirstName(displayName: String): String =
    displayName.substringBefore(' ').trim().ifBlank { "Rakibul" }

@Composable
fun HomeDashboardSection(
    stats: TodayStats,
    displayName: String,
    unreadCount: Int,
    onOpenToday: () -> Unit,
    modifier: Modifier = Modifier
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enterAlpha by animateFloatAsState(if (entered) 1f else 0f, tween(500), label = "dashAlpha")
    val enterOffset by animateFloatAsState(
        if (entered) 0f else 24f, tween(550, easing = FastOutSlowInEasing), label = "dashOffset"
    )
    val onBg = warmOnBackground()

    Column(
        modifier = modifier.graphicsLayer { alpha = enterAlpha; translationY = enterOffset },
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Greeting row.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Hey ${dashboardFirstName(displayName)},",
                    color = onBg, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold
                )
                Text(
                    activityEncouragement(stats),
                    color = onBg.copy(alpha = 0.75f), fontSize = 13.sp
                )
            }
            if (stats.streakDays > 0) {
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.55f))
                        .border(1.dp, WarmGlassTokens.GlassBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Whatshot, null, tint = WarmGlassTokens.CoralDeep, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${stats.streakDays} day streak", color = WarmGlassTokens.Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Big ring: Chat activity score.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ActivityRing(
                progress = stats.score / 100f,
                size = 196.dp,
                strokeWidth = 15.dp
            ) {
                val animatedScore by animateIntAsState(stats.score, tween(900), label = "score")
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$animatedScore", color = onBg, fontSize = 52.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Chat activity", color = onBg.copy(alpha = 0.75f), fontSize = 13.sp)
                    stats.deltaVsYesterday?.let { delta ->
                        Text(
                            when {
                                delta > 0 -> "+$delta vs yesterday"
                                delta < 0 -> "${-delta} fewer than yesterday"
                                else -> "Same as yesterday"
                            },
                            color = onBg.copy(alpha = 0.6f), fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // "Today" glass card with the daily-goal progress bar.
        WarmGlassCard(onClick = onOpenToday, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Today's activity", color = WarmGlassTokens.InkSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${(stats.goalProgress * 100).toInt()}% of goal",
                        color = WarmGlassTokens.InkSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold
                    )
                    Icon(Icons.Default.ChevronRight, "See today's activity", tint = WarmGlassTokens.InkSoft, modifier = Modifier.size(16.dp))
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    val animatedTotal by animateIntAsState(stats.todayTotal, tween(700), label = "todayTotal")
                    Text(String.format("%,d", animatedTotal), color = WarmGlassTokens.Ink, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
                    Text(" / $DAILY_GOAL interactions", color = WarmGlassTokens.InkSoft, fontSize = 13.sp, modifier = Modifier.padding(bottom = 5.dp))
                }
                GoalProgressBar(progress = stats.goalProgress)
                Text(
                    "${stats.messagesSentToday} sent · ${stats.messagesReceivedToday} received · ${stats.callsToday} calls",
                    color = WarmGlassTokens.InkSoft, fontSize = 11.sp
                )
            }
        }

        // 2x2 glass stat tiles — all real counts.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    icon = Icons.Default.ChatBubbleOutline,
                    tint = WarmGlassTokens.TilePink,
                    iconTint = WarmGlassTokens.Pink,
                    label = "Messages today",
                    value = stats.messagesToday,
                    sub = "${stats.messagesSentToday} sent · ${stats.messagesReceivedToday} received",
                    onClick = onOpenToday,
                    modifier = Modifier.weight(1f)
                )
                StatTile(
                    icon = Icons.Default.Call,
                    tint = WarmGlassTokens.TilePeach,
                    iconTint = WarmGlassTokens.CoralDeep,
                    label = "Calls today",
                    value = stats.callsToday,
                    sub = if (stats.callsToday > 0) formatCallDuration(stats.callsDurationSecToday) else "No calls yet today",
                    onClick = onOpenToday,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(
                    icon = Icons.Default.MarkChatUnread,
                    tint = WarmGlassTokens.TileViolet,
                    iconTint = WarmGlassTokens.VioletDeep,
                    label = "Unread chats",
                    value = unreadCount,
                    sub = if (unreadCount > 0) "Waiting for a reply" else "All caught up",
                    onClick = onOpenToday,
                    modifier = Modifier.weight(1f)
                )
                StatTile(
                    icon = Icons.Default.Whatshot,
                    tint = WarmGlassTokens.TileBlue,
                    iconTint = WarmGlassTokens.CoralDeep,
                    label = "Day streak",
                    value = stats.streakDays,
                    sub = if (stats.streakDays > 0) "Days chatting in a row" else "Send a message to start",
                    onClick = onOpenToday,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Activity breakdown list with bars.
        ActivityBreakdownList(
            stats = stats,
            titleColor = onBg,
            textColor = onBg.copy(alpha = 0.8f),
            barTrackColor = Color.White.copy(alpha = 0.45f)
        )
    }
}

/** Animated progress bar (warm accent gradient) toward the daily goal. */
@Composable
fun GoalProgressBar(progress: Float, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(
        progress, tween(800, easing = FastOutSlowInEasing), label = "goalBar"
    )
    Box(
        modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.55f))
    ) {
        Box(
            Modifier
                .fillMaxWidth(animated.coerceIn(0f, 1f))
                .height(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(warmAccentBrush)
        )
    }
}

/**
 * Big circular progress ring (Nuvie style): a soft track with a rounded
 * coral/pink arc that animates in on entry. The centre is a slot so the
 * dashboard (score) and the detail screen (goal %) can share it.
 */
@Composable
fun ActivityRing(
    progress: Float,
    size: Dp = 190.dp,
    strokeWidth: Dp = 14.dp,
    centerContent: @Composable BoxScope.() -> Unit
) {
    val animated by animateFloatAsState(
        progress.coerceIn(0f, 1f), tween(900, easing = FastOutSlowInEasing), label = "ring"
    )
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = Color.White.copy(alpha = 0.4f),
                startAngle = -90f, sweepAngle = 360f, useCenter = false, style = stroke
            )
            if (animated > 0.005f) {
                drawArc(
                    color = WarmGlassTokens.Coral,
                    startAngle = -90f, sweepAngle = 360f * animated, useCenter = false, style = stroke
                )
            }
        }
        centerContent()
    }
}

/** One glass stat tile: tinted pastel background, icon, animated count, label and sub-line. Tapping it opens the detail screen. */
@Composable
private fun StatTile(
    icon: ImageVector,
    tint: Color,
    iconTint: Color,
    label: String,
    value: Int,
    sub: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedValue by animateIntAsState(value, tween(700), label = "tileValue")
    val shape = RoundedCornerShape(WarmGlassTokens.CornerTile)
    PressableBox(modifier = modifier, onClick = onClick) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tint.copy(alpha = 0.75f), shape)
                .border(1.dp, WarmGlassTokens.GlassBorder, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(19.dp)) }
            Text(String.format("%,d", animatedValue), color = WarmGlassTokens.Ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text(label, color = WarmGlassTokens.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = WarmGlassTokens.InkSoft, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Breakdown rows (Chats / Calls / Reels shared / Stories shared) with animated bars. */
@Composable
fun ActivityBreakdownList(
    stats: TodayStats,
    modifier: Modifier = Modifier,
    titleColor: Color = WarmGlassTokens.Ink,
    textColor: Color = WarmGlassTokens.InkSoft,
    barTrackColor: Color = WarmGlassTokens.Ink.copy(alpha = 0.1f)
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Activity breakdown", color = titleColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (stats.todayTotal == 0) {
            Text(
                "Nothing yet today — your chats, calls and shares will show up here.",
                color = textColor, fontSize = 12.sp
            )
        } else {
            stats.breakdown.forEachIndexed { index, row ->
                BreakdownRow(row = row, index = index, textColor = textColor, barTrackColor = barTrackColor)
            }
        }
    }
}

@Composable
private fun BreakdownRow(
    row: ActivityBreakdownItem,
    index: Int,
    textColor: Color,
    barTrackColor: Color
) {
    val animatedShare by animateFloatAsState(
        row.share, tween(700, delayMillis = index * 90, easing = FastOutSlowInEasing), label = "breakdownBar"
    )
    val barColor = when (row.label) {
        "Chats" -> WarmGlassTokens.Coral
        "Calls" -> WarmGlassTokens.Pink
        "Reels shared" -> WarmGlassTokens.Violet
        else -> WarmGlassTokens.VioletDeep
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (row.label) {
                    "Chats" -> Icons.Default.ChatBubbleOutline
                    "Calls" -> Icons.Default.Call
                    "Reels shared" -> Icons.Default.SmartDisplay
                    else -> Icons.Default.Whatshot
                },
                null, tint = barColor, modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(row.label, color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                "${row.count} · ${(row.share * 100).toInt()}%",
                color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
        }
        Box(
            Modifier.fillMaxWidth().height(8.dp)
                .clip(RoundedCornerShape(999.dp)).background(barTrackColor)
        ) {
            Box(
                Modifier.fillMaxWidth(animatedShare.coerceIn(0f, 1f)).height(8.dp)
                    .clip(RoundedCornerShape(999.dp)).background(barColor)
            )
        }
    }
}

/** Scales down slightly while pressed (spring back on release) — the press state for tiles and cards. */
@Composable
private fun PressableBox(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.96f else 1f,
        spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "pressScale"
    )
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    } else Modifier
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.then(clickableModifier)) { content() }
}

/** "3m 12s" / "45s" for a summed call duration. */
fun formatCallDuration(totalSec: Long): String {
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return if (minutes > 0) "${minutes}m ${seconds}s talked" else "${seconds}s talked"
}
