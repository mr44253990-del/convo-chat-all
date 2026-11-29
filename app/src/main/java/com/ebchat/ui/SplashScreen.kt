package com.ebchat.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** True when the device has no usable network (no Wi-Fi / cellular transport). */
private fun isDeviceOffline(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return false
    val network = manager.activeNetwork ?: return true
    val capabilities = manager.getNetworkCapabilities(network) ?: return true
    return !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/**
 * Launch screen (Convo Glass v7) — simplified to ONE animation, max ~1.2s.
 *
 * A single [Animatable] drives the logo fade/scale-in and the progress bar, so
 * there is one motion to follow and nothing loops forever. The optional [work]
 * (session / 2FA check) still runs when the device is online, because the MFA
 * gate in MainActivity needs its result before navigating; when the device is
 * offline the network check cannot succeed, so it is skipped and the splash
 * shows "Offline — opening with saved chats" instead of hanging on a spinner.
 */
@Composable
fun SplashScreen(work: (suspend () -> Unit)? = null, onFinished: () -> Unit) {
    val context = LocalContext.current
    val offline = remember { isDeviceOffline(context) }
    var workDone by remember { mutableStateOf(work == null || offline) }
    val reveal = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        val job = if (work != null && !offline) {
            launch { runCatching { work() }; workDone = true }
        } else {
            workDone = true
            null
        }
        // One animation, ~1s: logo settles in and the bar fills.
        reveal.animateTo(1f, tween(1000, easing = FastOutSlowInEasing))
        job?.join()
        onFinished()
    }

    val status = when {
        offline -> "Offline — opening with saved chats"
        !workDone -> "Checking secure sign-in…"
        else -> "Ready"
    }

    Box(Modifier.fillMaxSize().background(LiquidInk), contentAlignment = Alignment.Center) {
        LiquidGlassBackground()
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.scale(0.85f + 0.15f * reveal.value).alpha(reveal.value)) {
                LiquidLogoTile(size = 150.dp)
            }
            Spacer(Modifier.height(6.dp))
            LiquidWordmark(fontSize = 42, modifier = Modifier.alpha(reveal.value))
            Spacer(Modifier.height(6.dp))
            LiquidWaveform(Modifier.alpha(reveal.value))
            Spacer(Modifier.height(4.dp))
            Text(
                "CHAT   •   CONNECT   •   MORE", color = Color.White.copy(alpha = .55f * reveal.value),
                fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 3.sp
            )
            Spacer(Modifier.height(34.dp))

            // One wide glowing progress bar, filled by the single animation.
            Box(
                Modifier.fillMaxWidth(.82f).height(9.dp).clip(CircleShape)
                    .background(Color.White.copy(alpha = .06f)).border(1.dp, Color.White.copy(alpha = .16f), CircleShape)
            ) {
                Box(
                    Modifier.fillMaxWidth(reveal.value.coerceIn(0.03f, 1f)).height(9.dp).clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(LiquidViolet, LiquidBlue, LiquidCyan, Color.White, LiquidCyan)
                            )
                        )
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                status,
                color = Color.White.copy(alpha = .8f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }
        Text(
            "—  v" + com.ebchat.BuildConfig.VERSION_NAME + "  —", color = Color.White.copy(alpha = .45f), fontSize = 12.sp, letterSpacing = 1.sp,
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 20.dp)
        )
    }
}
