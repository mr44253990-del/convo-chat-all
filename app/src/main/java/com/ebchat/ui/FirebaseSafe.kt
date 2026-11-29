package com.ebchat.ui

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser

/**
 * Phase F (§8.1, plan §1.1/§1.5): null-safe FirebaseAuth access.
 *
 * Without `google-services.json` there is no default FirebaseApp, and
 * `FirebaseAuth.getInstance()` throws IllegalStateException. Every call site
 * that runs before sign-in (launch path, chat list, profile) must go through
 * here so an unconfigured build shows "Firebase Unconfigured" + offline mode
 * instead of crashing. Returns null / false when Firebase is not configured.
 */
object FirebaseAuthSafe {
    fun currentUser(): FirebaseUser? =
        runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()

    fun currentUserUid(): String? = currentUser()?.uid

    fun isSignedIn(): Boolean = currentUser() != null
}
