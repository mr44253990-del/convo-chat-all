package com.ebchat.ui

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser

/**
 * Admin access is granted server-side with the Firebase Auth Custom Claim
 * `admin: true` (set with the Admin SDK / a Worker). Never check an admin by
 * e-mail address: an e-mail can change, and a compromised account would keep
 * admin rights. See docs/SETUP-SECRETS.md.
 *
 * The claim lives on the ID token, so the app reads it once per sign-in and
 * caches it in memory; [refresh] is called from the auth-state listener in
 * [com.ebchat.ConvoApp]. The cached value only gates UI — Firestore rules,
 * RTDB rules and the Worker re-check the claim on every request, so a stale
 * cache can never grant real access.
 */
object AdminAccess {

    @Volatile
    private var cachedIsAdmin: Boolean = false

    /** Last fetched value of the `admin` Custom Claim (false until [refresh] runs). */
    fun isAdmin(): Boolean = cachedIsAdmin

    /** Same as [isAdmin] for the currently signed-in user; other users are never admin here. */
    fun isAdmin(user: FirebaseUser?): Boolean {
        if (user == null) return false
        if (user.uid != FirebaseAuth.getInstance().currentUser?.uid) return false
        return cachedIsAdmin
    }

    /** Refresh the cached claim from the user's ID token. Safe to call often. */
    fun refresh(user: FirebaseUser? = FirebaseAuth.getInstance().currentUser) {
        if (user == null) {
            cachedIsAdmin = false
            return
        }
        user.getIdToken(false)
            .addOnSuccessListener { result -> cachedIsAdmin = result.claims["admin"] == true }
            .addOnFailureListener { cachedIsAdmin = false }
    }

    /** Suspended, always-fresh check of the `admin` Custom Claim (also updates the cache). */
    suspend fun isAdminFresh(user: FirebaseUser? = FirebaseAuth.getInstance().currentUser): Boolean {
        if (user == null) return false
        val fresh = runCatching { user.getIdToken(false).awaitTask().claims["admin"] == true }.getOrDefault(false)
        cachedIsAdmin = fresh
        return fresh
    }
}
