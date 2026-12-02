package com.ebchat.ui

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser

/**
 * Admin access has two paths:
 *
 * 1. **Preferred — Firebase Auth Custom Claim `admin: true`**, set server-side
 *    with the Admin SDK / a Worker. This is the secure, server-controlled path:
 *    it survives an e-mail change and can be revoked centrally.
 * 2. **Legacy fallback — owner e-mail.** The app owner,
 *    `mr4425390@gmail.com`, is always admin. The owner asked for this path back
 *    (v7.2) so admin access never depends on a claim that was never set. The
 *    e-mail is read synchronously from [FirebaseUser.email] and compared
 *    case-insensitively.
 *
 * The claim lives on the ID token, so the app reads it once per sign-in and
 * caches it in memory; [refresh] is called from the auth-state listener in
 * [com.ebchat.ConvoApp]. The cached value only gates UI — Firestore rules,
 * RTDB rules and the Worker re-check admin on every request, so a stale cache
 * can never grant real access. After a claim is granted or revoked the user
 * must sign out and sign in again so a fresh ID token carries the new claim.
 *
 * See docs/SETUP-SECRETS.md.
 */
object AdminAccess {

    /** Owner e-mail that is always admin (legacy fallback, case-insensitive). */
    const val OWNER_EMAIL = "mr4425390@gmail.com"

    @Volatile
    private var cachedIsAdmin: Boolean = false

    /** Last fetched admin state (claim OR owner e-mail); false until [refresh] runs. */
    fun isAdmin(): Boolean = cachedIsAdmin || isOwnerEmail(FirebaseAuth.getInstance().currentUser)

    /** Same as [isAdmin] for the currently signed-in user; other users are never admin here. */
    fun isAdmin(user: FirebaseUser?): Boolean {
        if (user == null) return false
        if (user.uid != FirebaseAuth.getInstance().currentUser?.uid) return false
        return cachedIsAdmin || isOwnerEmail(user)
    }

    /** True when the user's e-mail matches the owner e-mail (case-insensitive). */
    fun isOwnerEmail(user: FirebaseUser?): Boolean =
        user?.email?.equals(OWNER_EMAIL, ignoreCase = true) == true

    /** Refresh the cached claim from the user's ID token. Safe to call often. */
    fun refresh(user: FirebaseUser? = FirebaseAuth.getInstance().currentUser) {
        if (user == null) {
            cachedIsAdmin = false
            return
        }
        // The owner-e-mail check is synchronous, so it applies even if the
        // token fetch fails.
        val ownerByEmail = isOwnerEmail(user)
        user.getIdToken(false)
            .addOnSuccessListener { result -> cachedIsAdmin = result.claims["admin"] == true || ownerByEmail }
            .addOnFailureListener { cachedIsAdmin = ownerByEmail }
    }

    /** Suspended, always-fresh check of admin (claim OR owner e-mail); also updates the cache. */
    suspend fun isAdminFresh(user: FirebaseUser? = FirebaseAuth.getInstance().currentUser): Boolean {
        if (user == null) return false
        val fresh = runCatching { user.getIdToken(false).awaitTask().claims["admin"] == true }.getOrDefault(false) ||
            isOwnerEmail(user)
        cachedIsAdmin = fresh
        return fresh
    }
}
