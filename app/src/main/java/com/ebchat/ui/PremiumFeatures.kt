package com.ebchat.ui

import android.content.Context
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ebchat.data.User

/** v7.1 Phase F — one place that decides whether a user really has Premium right now. */
fun User.isPremiumActive(): Boolean =
    isPremium && (premiumPlan == "lifetime" || premiumUntil > System.currentTimeMillis())

/**
 * v7.1 Phase F — Premium promo throttle (§8.4: a promo shows at most once per 3 days).
 *
 * Previously the upsell dialog had a "Skip forever" button backed by a permanent
 * `dismissed_<uid>` flag. Now both dismissing and opening the Premium page record
 * the show time, and the dialog only reappears after 3 days. The old flag is
 * ignored (users who dismissed forever before this change see the promo again
 * at most once per 3 days).
 */
object PremiumUpsell {
    private const val FILE = "convo_premium_upsell"
    private const val THREE_DAYS_MS = 3L * 24 * 60 * 60 * 1000

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun shouldShow(ctx: Context, uid: String, upsellEnabled: Boolean, isPremium: Boolean): Boolean {
        if (!upsellEnabled || isPremium || uid.isBlank()) return false
        val lastShown = prefs(ctx).getLong("last_shown_$uid", 0L)
        return System.currentTimeMillis() - lastShown >= THREE_DAYS_MS
    }

    /** Call when the promo is shown, dismissed, or opened — all three count as "shown". */
    fun markShown(ctx: Context, uid: String) {
        if (uid.isBlank()) return
        prefs(ctx).edit().putLong("last_shown_$uid", System.currentTimeMillis()).apply()
    }
}

/**
 * v7.1 Phase F — animated Premium profile ring for chat-row avatars.
 *
 * A slow gold/pink/violet gradient border around the avatar of a Premium-active
 * user (story rings still win when the user has an unseen story). Static gold
 * gradient when reduced motion is on; no border at all for non-Premium users.
 */
@Composable
fun premiumRingBorder(isPremiumActive: Boolean, reducedMotion: Boolean): Modifier {
    val transition = rememberInfiniteTransition(label = "premium_ring")
    val c1 by transition.animateColor(
        initialValue = Color(0xFFFFC233),
        targetValue = Color(0xFFE64DAB),
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring_c1"
    )
    val c2 by transition.animateColor(
        initialValue = Color(0xFF7C4DFF),
        targetValue = Color(0xFF00E5FF),
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring_c2"
    )
    if (!isPremiumActive) return Modifier
    val brush = if (reducedMotion) {
        Brush.linearGradient(listOf(Color(0xFFFFC233), Color(0xFFE64DAB), Color(0xFF7C4DFF)))
    } else {
        Brush.linearGradient(listOf(c1, c2, Color(0xFFFFC233)))
    }
    return Modifier.border(2.5.dp, brush, CircleShape)
}
