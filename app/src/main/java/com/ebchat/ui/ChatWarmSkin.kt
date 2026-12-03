package com.ebchat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Chat Warm Skin (v7.3) — shared styling helpers for the warm-glass chat +
 * call skin, built on the Nuvie reference (soft peach/coral blending into
 * pink, liquid-glass cards, 24–28dp corners, pill buttons, warm soft shadows).
 *
 * Everything here reuses [WarmGlassTokens], [warmBackgroundBrush] and
 * [warmAccentBrush] from WarmGlass.kt; nothing is redefined. Chat bubbles
 * (ChatStyle.kt), the composer (ChatScreen.kt) and the v7 call screens
 * (com.ebchat.call.CallScreenV7.kt) all draw from these helpers so the warm
 * language stays consistent across chat and calls.
 *
 * Restyle only: no behaviour lives here — every helper is pure styling.
 */

/** Outgoing-bubble gradient stops: coral -> pink -> soft pink. */
val warmSentGradientStops: List<Color>
    get() = listOf(
        WarmGlassTokens.Coral,
        WarmGlassTokens.Pink,
        WarmGlassTokens.PinkSoft
    )

/** Diagonal warm gradient for outgoing bubbles and warm pills. */
fun warmSentBrush(): Brush = Brush.linearGradient(warmSentGradientStops)

/**
 * Send-button brush: the warm accent gradient for the default skin; a
 * user-picked theme accent (or photo-background primary) still wins and gets
 * its own two-stop gradient instead.
 */
fun warmSendBrush(hasCustomAccent: Boolean, accent: Color): Brush =
    if (hasCustomAccent) Brush.linearGradient(listOf(accent, accent.copy(alpha = .78f)))
    else warmAccentBrush

/** Warm glass fill for incoming bubbles over the warm gradient. */
fun warmIncomingFill(isDark: Boolean): Color =
    if (isDark) Color.White.copy(alpha = .13f)
    else Color.White.copy(alpha = .72f)

/** Warm glass rim for incoming bubbles. */
fun warmIncomingBorder(isDark: Boolean): Color =
    if (isDark) Color.White.copy(alpha = .14f)
    else Color.White.copy(alpha = .80f)

/** Composer slab: warm plum glass in dark mode, warm white glass in light. */
fun warmComposerBackground(isDark: Boolean): Color =
    if (isDark) Color(0xFF2B1526).copy(alpha = .85f)
    else Color.White.copy(alpha = .78f)

/** Composer slab rim: warm pink, stronger while the composer is focused. */
fun warmComposerBorder(focused: Boolean): Color =
    WarmGlassTokens.Pink.copy(alpha = if (focused) .55f else .32f)

/** Composer text-field glass: warm white in light, faint warm white in dark. */
fun warmComposerFieldContainer(isDark: Boolean, focused: Boolean): Color =
    if (isDark) Color.White.copy(alpha = if (focused) .12f else .08f)
    else Color.White.copy(alpha = if (focused) .75f else .62f)

// ---------------------------------------------------------------------------
// Call skin (used by com.ebchat.call.CallScreenV7 / GroupCallScreenV7Host)
// ---------------------------------------------------------------------------

/** End-call red — kept red on purpose: the colour means "hang up". */
val WarmEndRed: Color = Color(0xFFE53935)

/** Warm pill for End: coral-deep -> end red, so it reads warm, still red. */
val warmEndCallBrush: Brush
    get() = Brush.horizontalGradient(
        listOf(WarmGlassTokens.CoralDeep, WarmEndRed)
    )

/**
 * Near-warm call background: deep warm plum with a soft coral-rose wash at
 * the top, dark enough that white text, video scrims and glass controls stay
 * readable. (The v7.2 near-black base is gone; the warmth comes from the
 * plum/coral, not from brightness.)
 */
fun warmCallBackgroundBrush(): Brush = Brush.verticalGradient(
    listOf(Color(0xFF5A2A35), Color(0xFF2A1220), Color(0xFF140910))
)

/** Warm dark-plum tile behind participant video / avatars. */
val WarmCallTileColor: Color = Color(0xFF2E1826)

/** Soft coral -> pink radial glow: avatar halos and the active-speaker halo. */
fun warmSpeakerHaloBrush(): Brush = Brush.radialGradient(
    listOf(
        WarmGlassTokens.Coral.copy(alpha = .38f),
        WarmGlassTokens.Pink.copy(alpha = .18f),
        Color.Transparent
    )
)

/**
 * Press-state scale for warm glass buttons (call controls, incoming-call
 * actions). The caller owns the [interactionSource] and passes the same one
 * to `clickable`, so the scale tracks the real press. Returns 1f at rest,
 * [pressedScale] while pressed, with a soft spring back.
 */
@Composable
fun warmPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.90f
): Float {
    val pressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = .65f, stiffness = 480f),
        label = "warm_press"
    ).value
}
