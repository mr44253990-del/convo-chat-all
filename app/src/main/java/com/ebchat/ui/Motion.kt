package com.ebchat.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * v7.1 Phase F — reduced-motion support (login / home / premium).
 *
 * Reads the system animator scale: when the user turned animations off in
 * Developer options / Accessibility ("Remove animations"), ANIMATOR_DURATION_SCALE
 * is 0. Callers skip or snap their entrance/ambient animations in that case.
 * Entrance animations stay <= 1s even when motion is on.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}
