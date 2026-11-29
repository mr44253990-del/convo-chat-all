package com.ebchat.service

import android.content.Context

/**
 * Phase B (v7.1) — notification de-duplication (plan §9).
 *
 * The same push can arrive twice: FCM redelivery, the gateway's call retry and
 * the Worker's retry all re-send the same event. Open-chat suppression, mute
 * and quiet hours already exist in [MyFirebaseMessagingService]; what was
 * missing was a server-event-ID check. Every gateway/Worker push now carries
 * `eventId` (stable across retries: the message/call id). When a sender does
 * not supply one, the key falls back to type + target + sent-at.
 *
 * Seen keys live in SharedPreferences, capped at [MAX_KEYS] entries and a
 * [WINDOW_MS] window, so a phone that was off for a week does not replay a
 * stale notification as new.
 */
object NotificationDedup {
    const val WINDOW_MS = 10L * 60 * 1000
    const val MAX_KEYS = 200
    private const val PREFS = "notification_dedup"
    private const val KEY_SEEN = "seen_event_keys"

    /**
     * Stable key for one server event. `eventId` wins; the fallback is best-effort.
     * The type is always part of the key: an incoming call and its cancellation
     * share one call id, and they must never de-dup each other.
     */
    fun eventKey(notificationType: String, targetId: String, eventId: String?, sentAt: Long): String =
        if (!eventId.isNullOrBlank()) "$notificationType:evt:$eventId" else "$notificationType:$targetId:$sentAt"

    /** Pure check: true when this key has not been shown inside the window. */
    fun shouldShow(eventKey: String, nowMs: Long, seen: Map<String, Long>): Boolean {
        val at = seen[eventKey] ?: return true
        return nowMs - at >= WINDOW_MS
    }

    /** Drop expired keys and keep only the newest [MAX_KEYS]. */
    fun pruned(seen: Map<String, Long>, nowMs: Long): Map<String, Long> =
        seen.filterValues { nowMs - it < WINDOW_MS }
            .entries.sortedByDescending { it.value }.take(MAX_KEYS)
            .associate { it.key to it.value }

    /**
     * Returns true the first time this event is seen (and records it); false for
     * a duplicate inside the window. Backed by SharedPreferences so duplicates
     * are also caught across process restarts.
     */
    fun firstTime(context: Context, eventKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = read(prefs.getStringSet(KEY_SEEN, emptySet()).orEmpty())
        if (!shouldShow(eventKey, nowMs, seen)) return false
        val updated = pruned(seen + (eventKey to nowMs), nowMs)
        prefs.edit().putStringSet(KEY_SEEN, updated.map { "${it.value}|${it.key}" }.toSet()).apply()
        return true
    }

    private fun read(raw: Set<String>): Map<String, Long> {
        val out = mutableMapOf<String, Long>()
        for (entry in raw) {
            val sep = entry.indexOf('|')
            if (sep <= 0) continue
            val at = entry.substring(0, sep).toLongOrNull() ?: continue
            out[entry.substring(sep + 1)] = at
        }
        return out
    }
}
