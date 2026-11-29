package com.ebchat

import android.app.Application
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.ebchat.call.CallFloatingBubble
import com.ebchat.ui.AdminAccess
import com.ebchat.ui.CrashGuard
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
    companion object {
        private val _firebaseConfigured = MutableStateFlow(true)
        /** False when Firebase could not be initialised (e.g. no google-services.json): the app
         * keeps running in offline mode instead of crashing at launch (see F1). */
        val firebaseConfigured: StateFlow<Boolean> = _firebaseConfigured
    }

    override fun onCreate() {
        super.onCreate()
        // CrashGuard FIRST: any later init failure (including Firebase) must be recorded,
        // otherwise an Application-level crash leaves no report behind (see F2).
        CrashGuard.install(this)
        StartupTimer.markAppCreated()
        CallFloatingBubble.install(this)
        // Keep the cached `admin` Custom Claim fresh: it gates admin-only UI.
        // The server (rules / Worker) re-checks the claim on every request.
        // F1: FirebaseAuth.getInstance() throws IllegalStateException when FirebaseApp was
        // never initialised (no google-services.json in the APK). Guard it so the app opens
        // in offline mode with a "Firebase Unconfigured" banner instead of crashing.
        // On failure the app runs in offline mode (firebaseConfigured=false) instead of dying.
        runCatching {
            FirebaseAuth.getInstance().addAuthStateListener { auth -> AdminAccess.refresh(auth.currentUser) }
        }.onFailure { e ->
            _firebaseConfigured.value = false
            Log.w("ConvoApp", "Firebase not configured, running in offline mode: ${e.javaClass.simpleName}")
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
