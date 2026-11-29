package com.ebchat

import android.app.Application
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.ebchat.call.CallFloatingBubble
import com.ebchat.ui.AdminAccess
import com.ebchat.ui.CrashGuard
import com.google.firebase.auth.FirebaseAuth

/**
 * Process entry point.
 *
 * Phase F (§8.1 prerequisite, plan §1.1/§1.2): the crash guard is installed
 * FIRST, before any Firebase call, and FirebaseAuth is only touched inside
 * runCatching. Without google-services.json FirebaseApp is never initialised,
 * so an unguarded getInstance() used to throw IllegalStateException in
 * Application.onCreate — the app died before any screen (or the
 * "Firebase Unconfigured" banner) could appear. Now a missing config means
 * offline mode, not a crash.
 */
class ConvoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this)
        StartupTimer.markAppCreated()
        CallFloatingBubble.install(this)
        // Keep the cached `admin` Custom Claim fresh: it gates admin-only UI.
        // The server (rules / Worker) re-checks the claim on every request.
        runCatching { FirebaseAuth.getInstance() }.onSuccess { auth ->
            auth.addAuthStateListener { a -> AdminAccess.refresh(a.currentUser) }
        }.onFailure {
            Log.w("CONVO_APP", "Firebase not configured — running offline (no FirebaseAuth): ${it.message}")
        }
    }
}

/**
 * Cold-start timing (§8.3 — measure, don't claim). [processStartMs] is the
 * kernel-reported process start; MainActivity logs the elapsed time to
 * setContent and to the first Home/Auth composition under the `STARTUP` tag,
 * so a real device run can report real numbers from logcat.
 */
object StartupTimer {
    val processStartMs: Long = runCatching { Process.getStartElapsedRealtime() }.getOrDefault(0L)
    private var appCreatedMs: Long = 0L

    fun markAppCreated() {
        appCreatedMs = SystemClock.elapsedRealtime()
    }

    /** Milliseconds from process start until now (0 when the start time is unknown). */
    fun elapsedSinceProcessStart(): Long {
        val now = SystemClock.elapsedRealtime()
        return if (processStartMs > 0L) (now - processStartMs).coerceAtLeast(0L) else 0L
    }

    fun log(label: String) {
        val total = elapsedSinceProcessStart()
        val sinceApp = if (appCreatedMs > 0L) (SystemClock.elapsedRealtime() - appCreatedMs).coerceAtLeast(0L) else -1L
        Log.i("STARTUP", "$label: ${total}ms since process start" + if (sinceApp >= 0) " (${sinceApp}ms since Application.onCreate)" else "")
    }
}
