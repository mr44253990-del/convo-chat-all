package com.ebchat

import android.app.Application
import com.ebchat.call.CallFloatingBubble
import com.ebchat.ui.AdminAccess
import com.google.firebase.auth.FirebaseAuth

/** Process entry point: installs the app-wide visibility tracker used by the floating call bubble. */
class ConvoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CallFloatingBubble.install(this)
        // Keep the cached `admin` Custom Claim fresh: it gates admin-only UI.
        // The server (rules / Worker) re-checks the claim on every request.
        FirebaseAuth.getInstance().addAuthStateListener { auth -> AdminAccess.refresh(auth.currentUser) }
    }
}
