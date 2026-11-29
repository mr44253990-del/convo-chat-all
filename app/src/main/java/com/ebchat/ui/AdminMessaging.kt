package com.ebchat.ui

import com.ebchat.data.User

/**
 * Phase B (v7.1) — admin messaging gate.
 *
 * Rules (plan §3):
 * - Admin → anyone: no message request needed.
 * - Anyone → admin: no message request needed.
 * - Non-admin → non-admin stranger: the old request flow is unchanged.
 *
 * The admin is recognised only by the Firebase Auth Custom Claim `admin: true`
 * (see [AdminAccess]) for the signed-in user, and by the admin-controlled
 * `users/{uid}.role == "admin"` field for other users. The Firestore rules only
 * let the admin write `role`, so a non-admin can never mark themselves admin.
 * Never identify the admin by e-mail address.
 *
 * The gate is pure logic on purpose: the three cases are covered by unit tests
 * ([com.ebchat.PhaseBTest]) and the server side re-checks the claim in
 * Firestore/RTDB rules — a stale client cache can never grant real access.
 */
object AdminMessagingGate {

    /** True when the message-request flow must be skipped because one side is the admin. */
    fun shouldBypassRequest(isSenderAdmin: Boolean, isRecipientAdmin: Boolean): Boolean =
        isSenderAdmin || isRecipientAdmin

    /** True when this user doc carries the admin role mirror set by the admin. */
    fun isAdminRole(user: User?): Boolean = user?.role == "admin"

    /** True when the signed-in user is the admin (Custom Claim) or the other side is. */
    fun bypassFor(isSenderAdminClaim: Boolean, recipient: User?): Boolean =
        shouldBypassRequest(isSenderAdminClaim, isAdminRole(recipient))
}

/**
 * Sliding-window guard for admin → stranger first messages.
 *
 * The admin may message anyone without a request, but never in bulk — broadcast
 * is a separate feature (Admin Copilot / announcements). The limiter lives in
 * memory per app launch and only counts first messages to strangers, never
 * replies inside an established conversation.
 */
class AdminMessageRateLimiter(
    private val maxSends: Int = MAX_ADMIN_STRANGER_MESSAGES_PER_MINUTE,
    private val windowMs: Long = WINDOW_MS
) {
    private val sentAt = ArrayDeque<Long>()

    /** True when this send is allowed (and counted); false when the window is full. */
    fun trySend(nowMs: Long): Boolean {
        while (sentAt.isNotEmpty() && nowMs - sentAt.first() >= windowMs) sentAt.removeFirst()
        if (sentAt.size >= maxSends) return false
        sentAt.addLast(nowMs)
        return true
    }

    companion object {
        /** At most this many admin → stranger first messages per minute. */
        const val MAX_ADMIN_STRANGER_MESSAGES_PER_MINUTE = 10
        const val WINDOW_MS = 60_000L
    }
}
