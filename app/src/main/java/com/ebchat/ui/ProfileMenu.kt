package com.ebchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * Phase B (v7.1) — the one profile/account menu used everywhere (v4.8.0 checklist).
 *
 * The old menus bled the chat list through (transparent container), had no
 * width cap and could not be scrolled to the bottom items on small screens:
 * - Opaque: the menu surface is the theme surface, clipped to a rounded shape,
 *   so nothing behind it shows through.
 * - 260dp wide, height capped by the system, so it never takes the full screen.
 * - Isolated vertical scroll: the menu owns its [scrollState]; scrolling it
 *   never moves the list behind it.
 * - Safe area: the navigation-bar inset is applied inside the menu, so the
 *   last item (Sign out) is never cut off by the gesture bar.
 */
@Composable
fun OpaqueDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .widthIn(min = 200.dp, max = 260.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .windowInsetsPadding(WindowInsets.navigationBars),
        scrollState = rememberScrollState(),
        content = content
    )
}
