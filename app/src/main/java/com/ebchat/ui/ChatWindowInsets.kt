package com.ebchat.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Phase B (v7.1) — the single WindowInsets system for every composer.
 *
 * Keyboard regression (plan §9): the AI chat used to flip the whole Activity
 * to `SOFT_INPUT_ADJUST_RESIZE` and the old mode was restored with
 * `setSoftInputMode(0)`, which Android ignores — after visiting the AI chat
 * once, every other screen's composer stayed hidden behind the keyboard.
 * That is fixed by [KeyboardModeStack] (restore through the window attributes)
 * and by this rule going forward:
 *
 * - No screen calls `setSoftInputMode` directly; [KeyboardModeStack] in
 *   AdaptiveChatImage.kt is the only owner of the window mode.
 * - Every composer bottom bar uses [composerPadding] — navigation bars union
 *   IME — instead of inventing its own insets, so the keyboard lifts the
 *   composer the same way on chat, group chat and the assistant screen.
 */
object ChatWindowInsets {
    /** Bottom padding for a composer bar: above the nav bar, and above the keyboard when open. */
    @Composable
    fun composerPadding(): Modifier =
        Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
}
