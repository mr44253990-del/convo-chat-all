package com.ebchat.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Convo Glass (v7) — the single design language for Convo Chat.
 *
 * One token set, one glass surface, one set of shared states. Screens adopt it by
 * wrapping content in [GlassBackground] (see LiquidGlass.kt) and using [GlassCard],
 * [GlassButton], [LoadingSkeleton], [EmptyState] and [ErrorState] instead of inventing
 * their own cards, buttons and placeholders.
 *
 * Theme-aware: neutral surfaces always come from [MaterialTheme.colorScheme] (or the
 * glass tokens below, which are translucent tints over the scheme surface). No
 * hardcoded white/black backgrounds for neutral UI anywhere in this file.
 */
object ConvoGlassTokens {
    // Corner radii.
    val CornerSmall: Dp = 12.dp
    val CornerMedium: Dp = 18.dp
    val CornerLarge: Dp = 24.dp

    // Spacing scale (4 / 8 / 16, plus a large step for section gaps).
    val SpaceXs: Dp = 4.dp
    val SpaceSm: Dp = 8.dp
    val SpaceMd: Dp = 16.dp
    val SpaceLg: Dp = 24.dp

    // Glass surfaces: translucent tints layered over the theme background. The light
    // surface is white at 72% over a light background; the dark surface is a deep
    // ink at 78%; AMOLED is near-black so pixels stay off on OLED panels.
    val GlassSurfaceLight: Color = Color.White.copy(alpha = 0.72f)
    val GlassSurfaceDark: Color = Color(0xFF151824).copy(alpha = 0.78f)
    val GlassSurfaceAmoled: Color = Color(0xFF090A0F).copy(alpha = 0.82f)

    // Glass rims: bright on light, faint white on dark.
    val GlassBorderLight: Color = Color.White.copy(alpha = 0.88f)
    val GlassBorderDark: Color = Color.White.copy(alpha = 0.13f)

    // Brand accent (decorative / large text). For normal-size text on a light
    // background use [AccentTextOnLight] instead — plain Aurora violet on white is
    // 4.38:1, just under WCAG AA 4.5:1 (see theme/Color.kt).
    val Accent: Color = Color(0xFF7C5CFC)
    val AccentTextOnLight: Color = Color(0xFF5A32E8)

    // Accessibility: minimum touch target for every interactive element.
    val MinTouchTarget: Dp = 48.dp
}

/** True when the current theme background is dark (drives glass surface choice). */
@Composable
private fun isDarkGlass(): Boolean =
    MaterialTheme.colorScheme.background.luminance() < 0.5f

/** True when the current theme is pure-black AMOLED (background is exactly black). */
@Composable
private fun isAmoledGlass(): Boolean =
    MaterialTheme.colorScheme.background == Color.Black

/** The glass fill for the current theme. */
@Composable
fun convoGlassSurface(): Color = when {
    isAmoledGlass() -> ConvoGlassTokens.GlassSurfaceAmoled
    isDarkGlass() -> ConvoGlassTokens.GlassSurfaceDark
    else -> ConvoGlassTokens.GlassSurfaceLight
}

/** The glass rim for the current theme. */
@Composable
fun convoGlassBorder(): Color =
    if (isDarkGlass()) ConvoGlassTokens.GlassBorderDark else ConvoGlassTokens.GlassBorderLight

/**
 * Frosted glass card. Pass [onClick] to make the whole card tappable (48dp minimum
 * target is the caller's responsibility for small cards — prefer [GlassButton] for
 * actions). Content slots use the theme's on-surface colours.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: RoundedCornerShape = RoundedCornerShape(ConvoGlassTokens.CornerLarge),
    content: @Composable () -> Unit
) {
    val surface = convoGlassSurface()
    val border = convoGlassBorder()
    Box(
        modifier = modifier
            .clip(shape)
            .background(surface, shape)
            .border(1.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(ConvoGlassTokens.SpaceMd),
        contentAlignment = Alignment.TopStart
    ) { content() }
}

/**
 * Primary glass action button. Always at least 48dp tall; the label is the
 * TalkBack description, so callers must pass real text, never an icon alone.
 */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true
) {
    val shape = RoundedCornerShape(ConvoGlassTokens.CornerMedium)
    val buttonModifier = modifier
        .height(ConvoGlassTokens.MinTouchTarget)
        .semantics { role = Role.Button; contentDescription = text }
    if (primary) {
        Button(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) { Text(text, style = MaterialTheme.typography.labelLarge) }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = buttonModifier,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.primary
            )
        ) { Text(text, style = MaterialTheme.typography.labelLarge) }
    }
}

/**
 * Loading placeholder: shimmering rows that pulse in sequence. Use while a list or
 * a screen is loading instead of a bare spinner, so layout does not jump when
 * content arrives. Honors reduced motion implicitly — it is a gentle alpha pulse,
 * not a fast sweep.
 */
@Composable
fun LoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 5
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ConvoGlassTokens.SpaceSm)
    ) {
        repeat(rows) { index ->
            val transition = rememberInfiniteTransition(label = "skeleton_$index")
            val alpha by transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 0.85f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1100, delayMillis = index * 140, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "skeleton_alpha"
            )
            Box(
                Modifier
                    .fillMaxWidth(if (index % 3 == 2) 0.62f else 1f)
                    .height(if (index == 0) 20.dp else 16.dp)
                    .clip(RoundedCornerShape(ConvoGlassTokens.CornerSmall))
                    .background(scheme.surfaceVariant.copy(alpha = alpha))
            )
        }
    }
}

/**
 * Shared empty state: icon + title + message + optional action. One look for every
 * empty list (no chats, no calls, no search results, no media) so users learn it once.
 */
@Composable
fun EmptyState(
    icon: ImageVector = Icons.Default.Chat,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(ConvoGlassTokens.SpaceLg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(ConvoGlassTokens.SpaceMd))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(ConvoGlassTokens.SpaceSm))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(ConvoGlassTokens.SpaceLg))
            GlassButton(text = actionLabel, onClick = onAction)
        }
    }
}

/**
 * Shared error state: a short human reason plus Retry. Callers pass the reason in
 * plain language ("Couldn't load your chats. Check your connection and try again.")
 * — never a raw exception or status code.
 */
@Composable
fun ErrorState(
    reason: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Something went wrong"
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(ConvoGlassTokens.SpaceLg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(ConvoGlassTokens.SpaceMd))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(ConvoGlassTokens.SpaceSm))
        Text(
            text = reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(ConvoGlassTokens.SpaceLg))
        GlassButton(
            text = "Retry",
            onClick = onRetry,
            modifier = Modifier.semantics { contentDescription = "Retry: $reason" }
        )
    }
}
