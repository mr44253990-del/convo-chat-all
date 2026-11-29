package com.ebchat.data

/**
 * Pure (UI-free, testable) rules for the WhatsApp-style smart messaging features
 * added in v7.0.0. Nothing here touches Android, Firebase or the network — the
 * caller (ChatViewModel / ChatScreen) checks a rule, then persists the returned
 * [Message] copy through the existing send/update path.
 *
 * Limits (WhatsApp-compatible):
 * - Edit: sender only, within [EDIT_WINDOW_MS] (5 minutes) of [Message.timestamp].
 * - Delete for everyone: sender only, within [DELETE_WINDOW_MS] (1 hour).
 * - Delete for me: any message, any time — it only removes it from the local list.
 * - View-once: may be opened exactly once; after opening the media is treated as
 *   opened and its content must stay hidden (see [markViewOnceOpened]).
 */
object MessageActions {

    /** 5 minutes, in milliseconds. */
    const val EDIT_WINDOW_MS: Long = 5L * 60L * 1000L

    /** 1 hour, in milliseconds. */
    const val DELETE_WINDOW_MS: Long = 60L * 60L * 1000L

    /** A message counts as deleted when the sender removed it for everyone. */
    fun isDeleted(message: Message): Boolean = message.deletedForEveryone

    /** True when a disappearing message has passed its [Message.expiresAt] (0 = persistent). */
    fun isExpired(message: Message, nowMs: Long): Boolean =
        message.expiresAt > 0L && nowMs >= message.expiresAt

    /** True when a view-once message has been opened and its content must stay hidden. */
    fun isViewOnceExpired(message: Message): Boolean =
        message.viewOnce && message.viewOnceOpened

    /**
     * What the bubble should show instead of the real body: a deleted placeholder,
     * a view-once placeholder, or the real [Message.text].
     */
    fun visibleText(message: Message): String = when {
        message.deletedForEveryone -> "This message was deleted"
        message.viewOnce && message.viewOnceOpened -> "Photo expired"
        else -> message.text
    }

    /** Sender + within 5 minutes + not deleted + not expired. */
    fun canEdit(message: Message, currentUserId: String, nowMs: Long): Boolean {
        if (message.senderId != currentUserId) return false
        if (message.deletedForEveryone) return false
        if (isExpired(message, nowMs)) return false
        if (message.timestamp <= 0L || nowMs < message.timestamp) return false
        return nowMs - message.timestamp <= EDIT_WINDOW_MS
    }

    /** Human-readable reason [canEdit] is false, or null when editing is allowed. */
    fun editBlockedReason(message: Message, currentUserId: String, nowMs: Long): String? = when {
        message.senderId != currentUserId -> "Only the sender can edit this message"
        message.deletedForEveryone -> "This message was deleted"
        isExpired(message, nowMs) -> "This message has expired"
        message.timestamp <= 0L || nowMs < message.timestamp -> "This message cannot be edited yet"
        nowMs - message.timestamp > EDIT_WINDOW_MS -> "Messages can only be edited within 5 minutes of sending"
        else -> null
    }

    /** Sender + within 1 hour + not already deleted. */
    fun canDeleteForEveryone(message: Message, currentUserId: String, nowMs: Long): Boolean {
        if (message.senderId != currentUserId) return false
        if (message.deletedForEveryone) return false
        if (message.timestamp <= 0L || nowMs < message.timestamp) return false
        return nowMs - message.timestamp <= DELETE_WINDOW_MS
    }

    /** Human-readable reason [canDeleteForEveryone] is false, or null when allowed. */
    fun deleteForEveryoneBlockedReason(message: Message, currentUserId: String, nowMs: Long): String? = when {
        message.senderId != currentUserId -> "Only the sender can delete this message for everyone"
        message.deletedForEveryone -> "This message was already deleted for everyone"
        message.timestamp <= 0L || nowMs < message.timestamp -> "This message cannot be deleted yet"
        nowMs - message.timestamp > DELETE_WINDOW_MS -> "Messages can only be deleted for everyone within 1 hour of sending"
        else -> null
    }

    /**
     * Returns the edited copy, or null when the edit is not allowed
     * ([canEdit] is false) or the new text is blank / unchanged.
     * The previous body is kept in [Message.editHistory] for audit; the
     * [Message.edited] flag and [Message.editedAt]/[Message.editedText] are set.
     */
    fun applyEdit(message: Message, newText: String, nowMs: Long, currentUserId: String): Message? {
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || trimmed == message.text) return null
        if (!canEdit(message, currentUserId, nowMs)) return null
        val record = MessageEditRecord(text = message.text, editedAt = nowMs, editedBy = currentUserId)
        return message.copy(
            text = trimmed,
            editedText = trimmed,
            edited = true,
            editedAt = nowMs,
            editHistory = message.editHistory + record
        )
    }

    /**
     * Returns the deleted-for-everyone copy, or null when not allowed
     * ([canDeleteForEveryone] is false). The body and every media/file URL are
     * cleared so the content cannot be re-fetched; ids, timestamps and the edit
     * history are kept for audit. The UI shows [visibleText] ("This message was
     * deleted") instead of the body.
     */
    fun applyDeleteForEveryone(message: Message, nowMs: Long, currentUserId: String): Message? {
        if (!canDeleteForEveryone(message, currentUserId, nowMs)) return null
        return message.copy(
            deletedForEveryone = true,
            deletedAt = nowMs,
            text = "",
            editedText = null,
            imageUrl = null,
            voiceUrl = null,
            remoteVoiceUrl = null,
            fileUrl = null,
            remoteFileUrl = null,
            fileName = null
        )
    }

    /** Local-only delete: returns the list without [messageId]. The server copy is untouched. */
    fun deleteForMe(messages: List<Message>, messageId: String): List<Message> =
        messages.filterNot { it.messageId == messageId }

    /**
     * View-once rule: a view-once message may be opened once, by any recipient,
     * while it is not deleted/expired and has not been opened before.
     */
    fun canOpenViewOnce(message: Message, nowMs: Long): Boolean {
        if (!message.viewOnce) return false
        if (message.viewOnceOpened) return false
        if (message.deletedForEveryone) return false
        if (isExpired(message, nowMs)) return false
        return message.imageUrl != null || message.voiceUrl != null || message.fileUrl != null ||
            message.remoteVoiceUrl != null || message.remoteFileUrl != null
    }

    /**
     * Marks a view-once message as opened and strips its media URLs so the
     * content cannot be shown again, screenshotted from a cached copy, or
     * re-downloaded. Returns the updated copy, or null when it cannot be opened
     * ([canOpenViewOnce] is false). The caller must persist the returned copy
     * immediately — before showing the media — so a second open is impossible
     * even if the app is killed while viewing.
     */
    fun markViewOnceOpened(message: Message, nowMs: Long): Message? {
        if (!canOpenViewOnce(message, nowMs)) return null
        return message.copy(
            viewOnceOpened = true,
            imageUrl = null,
            voiceUrl = null,
            remoteVoiceUrl = null,
            fileUrl = null,
            remoteFileUrl = null
        )
    }

    /** Returns the copy with [languageCode] -> [translatedText] added to the cache. */
    fun withTranslation(message: Message, languageCode: String, translatedText: String): Message {
        val trimmed = translatedText.trim()
        if (trimmed.isEmpty()) return message
        return message.copy(translationCache = message.translationCache + (languageCode to trimmed))
    }

    /** Cached translation for [languageCode], or null when it has not been translated yet. */
    fun cachedTranslation(message: Message, languageCode: String): String? =
        message.translationCache[languageCode]
}
