package com.ebchat

import android.app.Application
import android.util.Log
import com.ebchat.call.CallFloatingBubble
import com.ebchat.ui.AdminAccess
import com.ebchat.ui.CrashGuard
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Process entry point: installs the app-wide visibility tracker used by the floating call bubble. */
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
        CallFloatingBubble.install(this)
        // Keep the cached `admin` Custom Claim fresh: it gates admin-only UI.
        // The server (rules / Worker) re-checks the claim on every request.
        // F1: FirebaseAuth.getInstance() throws IllegalStateException when FirebaseApp was
        // never initialised (no google-services.json in the APK). Guard it so the app opens
        // in offline mode with a "Firebase Unconfigured" banner instead of crashing.
        runCatching {
            FirebaseAuth.getInstance().addAuthStateListener { auth -> AdminAccess.refresh(auth.currentUser) }
        }.onFailure { e ->
            _firebaseConfigured.value = false
            Log.w("ConvoApp", "Firebase not configured, running in offline mode: ${e.javaClass.simpleName}")
        }
    }
}
