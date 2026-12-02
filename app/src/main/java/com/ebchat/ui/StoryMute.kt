package com.ebchat.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v7.2 — device-local story mute ("Hide stories from …").
 *
 * Long-pressing someone else's story ring hides that sender's stories from the
 * home story strip. This is purely local, in the same style as
 * [ConversationPrefs]: the sender is never told, nothing is uploaded, and the
 * stories themselves are untouched — unmuting brings them straight back.
 * The strip observes [version] so a mute/unmute recomposes the strip at once.
 */
object StoryMutePrefs {
    private const val FILE = "convo_story_mute"
    private const val KEY = "muted_sender_ids"

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Sender ids whose stories are currently hidden on this device. */
    fun mutedIds(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY, emptySet()).orEmpty()

    fun isMuted(ctx: Context, senderId: String): Boolean =
        senderId.isNotBlank() && senderId in mutedIds(ctx)

    /** Own stories can never be muted — the caller guards that, this just no-ops on blank ids. */
    fun setMuted(ctx: Context, senderId: String, muted: Boolean) {
        if (senderId.isBlank()) return
        val next = mutedIds(ctx).toMutableSet().apply {
            if (muted) add(senderId) else remove(senderId)
        }
        prefs(ctx).edit().putStringSet(KEY, next).apply()
        _version.value++
    }
}
