package com.ebchat.ui

import android.app.Activity
import android.os.Looper
import android.util.Log
import android.view.WindowManager

/**
 * Phase F (§9) — the single owner of FLAG_SECURE.
 *
 * Root cause found: three places toggled the flag independently — MainActivity
 * (route-based), CallScreen (its own effect plus an unconditional clear in
 * `onDispose`) and the view-once viewer (DisposableEffect clear). Any one of
 * them could clear a flag another one had set, so protection silently dropped
 * when leaving a call or closing a view-once photo, and the flag's state
 * depended on composition order. No crash stack trace was ever captured for
 * "Screenshot on = crash" (CrashGuard had no logcat buffer before this
 * phase), so the fix is: one ref-counted owner set, main-thread-only window
 * access, and a log line on every transition — a future crash report will
 * show the last transition. All window access is wrapped in runCatching.
 */
object ScreenshotGuard {
    enum class Owner { ROUTE, VIEW_ONCE, CALL }

    /** Pure owner set (unit-tested): the flag stays on while any owner holds it. */
    class OwnerSet {
        private val set = mutableSetOf<Owner>()

        @Synchronized fun acquire(owner: Owner) = set.add(owner)
        @Synchronized fun release(owner: Owner) = set.remove(owner)
        @Synchronized fun needsSecure(): Boolean = set.isNotEmpty()
        @Synchronized fun snapshot(): Set<Owner> = set.toSet()
    }

    private val owners = OwnerSet()

    fun acquire(activity: Activity?, owner: Owner) {
        owners.acquire(owner)
        applyTo(activity)
    }

    fun release(activity: Activity?, owner: Owner) {
        owners.release(owner)
        applyTo(activity)
    }

    fun needsSecure(): Boolean = owners.needsSecure()

    private fun applyTo(activity: Activity?) {
        if (activity == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread { applyTo(activity) }
            return
        }
        runCatching {
            val window = activity.window
            if (owners.needsSecure()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            Log.d("SCREENSHOT_GUARD", "FLAG_SECURE=${owners.needsSecure()} owners=${owners.snapshot()}")
        }.onFailure { Log.w("SCREENSHOT_GUARD", "Could not apply FLAG_SECURE", it) }
    }
}
