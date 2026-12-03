package com.ebchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v7.3 "Today's activity" detail screen — the Nuvie reference's screen 3,
 * adapted to chat activity.
 *
 * Big ring (goal %), today's total against the [DAILY_GOAL] goal, an hourly
 * bar chart (today's real message + call events per hour; hours with no
 * events show 0), the activity breakdown list, and the day streak. Every
 * number comes from [TodayStats]; see `ActivityStats.kt` for the sources.
 * Shown as a full-screen overlay from the home dashboard (no new
 * navigation route — it lives in `HomeScreen.kt` state).
 */
@Composable
fun TodayActivityScreen(
    stats: TodayStats,
    displayName: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val onBg = warmOnBackground()
    val todayLabel = remember {
        SimpleDateFormat("d MMMM, yyyy", Locale.getDefault()).format(Date(System.currentTimeMillis()))
    }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val chartEnter by animateFloatAsState(
        if (entered) 1f else 0f, tween(700, easing = FastOutSlowInEasing), label = "chartEnter"
    )

    BackHandler(onBack = onBack)
    Box(
        Modifier.fillMaxSize().background(warmBackgroundBrush(context))
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top bar: back + title + date.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = WarmGlassTokens.Ink)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Today's activity", color = onBg, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                    Text(todayLabel, color = onBg.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }

            Text(
                if (stats.deltaVsYesterday != null && stats.deltaVsYesterday > 0) {
                    "You're more active than yesterday, ${dashboardFirstName(displayName)}. Keep it going."
                } else {
                    activityEncouragement(stats)
                },
                color = onBg.copy(alpha = 0.85f), fontSize = 14.sp
            )

            // Big ring card: today's total vs the daily goal.
            WarmGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Interactions", color = WarmGlassTokens.InkSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                String.format("%,d", stats.todayTotal),
                                color = WarmGlassTokens.Ink, fontSize = 44.sp, fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                " / $DAILY_GOAL",
                                color = WarmGlassTokens.InkSoft, fontSize = 14.sp,
                                modifier = Modifier.padding(bottom = 7.dp)
                            )
                        }
                        Text(
                            "${stats.messagesToday} messages · ${stats.callsToday} calls",
                            color = WarmGlassTokens.InkSoft, fontSize = 12.sp
                        )
                    }
                    ActivityRing(
                        progress = stats.goalProgress,
                        size = 112.dp,
                        strokeWidth = 11.dp
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "${(stats.goalProgress * 100).toInt()}%",
                                color = WarmGlassTokens.Ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold
                            )
                            Text("of goal", color = WarmGlassTokens.InkSoft, fontSize = 10.sp)
                        }
                    }
                }
            }

            // Hourly bar chart.
            WarmGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Activity by hour", color = WarmGlassTokens.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        val peakHour = stats.hourly.indices.maxByOrNull { stats.hourly[it] } ?: 0
                        val peakCount = stats.hourly.maxOrNull() ?: 0
                        Text(
                            if (peakCount > 0) "Most active at ${activityHourLabel(peakHour)}" else "No activity yet today",
                            color = WarmGlassTokens.InkSoft, fontSize = 11.sp
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(120.dp)) {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            val max = (stats.hourly.maxOrNull() ?: 0).coerceAtLeast(1)
                            stats.hourly.forEach { count ->
                                val fraction = (count / max.toFloat()).coerceIn(0f, 1f)
                                Box(
                                    Modifier.weight(1f)
                                        .fillMaxHeight((fraction * chartEnter).coerceAtLeast(if (count > 0) 0.04f else 0.02f))
                                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                        .background(
                                            if (count == max && count > 0) WarmGlassTokens.CoralDeep
                                            else WarmGlassTokens.Pink.copy(alpha = 0.75f)
                                        )
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("12am", "6am", "12pm", "6pm", "11pm").forEach { label ->
                            Text(label, color = WarmGlassTokens.InkSoft, fontSize = 10.sp)
                        }
                    }
                }
            }

            // Breakdown.
            WarmGlassCard(modifier = Modifier.fillMaxWidth()) {
                ActivityBreakdownList(
                    stats = stats,
                    titleColor = WarmGlassTokens.Ink,
                    textColor = WarmGlassTokens.InkSoft,
                    barTrackColor = WarmGlassTokens.Ink.copy(alpha = 0.1f)
                )
            }

            // Streak.
            WarmGlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(WarmGlassTokens.TilePeach),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Whatshot, null, tint = WarmGlassTokens.CoralDeep, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Day streak", color = WarmGlassTokens.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (stats.streakDays > 0) {
                                "${stats.streakDays} day${if (stats.streakDays == 1) "" else "s"} in a row with a message you sent"
                            } else {
                                "No streak yet — send a message to start one"
                            },
                            color = WarmGlassTokens.InkSoft, fontSize = 12.sp
                        )
                        Text(
                            "Counted from messages saved on this device.",
                            color = WarmGlassTokens.InkSoft, fontSize = 11.sp
                        )
                    }
                }
            }

            // Honest footnote about what is not tracked.
            Text(
                "Counts come from messages and calls saved on this device. " +
                    "Reels watched and music played aren't tracked on this device yet, so they aren't counted here.",
                color = onBg.copy(alpha = 0.65f), fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** "9am" / "12pm" / "11pm" for an hour of day (0..23). */
fun activityHourLabel(hour: Int): String {
    val h12 = when (hour) {
        0 -> 12
        in 1..12 -> hour
        else -> hour - 12
    }
    return "$h12${if (hour < 12) "am" else "pm"}"
}
