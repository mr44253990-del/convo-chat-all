package com.ebchat.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * v7.2 — interactive story stickers: Poll, Question and Countdown.
 *
 * A sticker is part of the story itself, so it travels with the story document
 * in Firestore (the owner creates the doc, signed-in users read it — the same
 * path as the story text, music and highlight flag). Responses are NOT in the
 * story document: see [com.ebchat.data.CachedStickerResponse] — Firestore rules
 * only let a non-owner update `views` / `viewers` / `reactions` / `comments`
 * on someone else's story, so a vote written into the story doc would be
 * rejected. Votes and answers are therefore stored locally in Room only, and
 * every count the UI shows is a real count of rows in that local table — never
 * a placeholder or a guessed total.
 *
 * The model keeps `type` as a plain String (not a Kotlin enum) so Firestore's
 * POJO mapping round-trips it exactly like the existing `StoryComment` list
 * does; [StoryStickerType] is the typed view over that string.
 */
object StoryStickerType {
    const val POLL = "poll"
    const val QUESTION = "question"
    const val COUNTDOWN = "countdown"

    val ALL = listOf(POLL, QUESTION, COUNTDOWN)
}

data class StorySticker(
    val id: String = "",
    val type: String = StoryStickerType.POLL,
    /** Poll / question prompt, or the countdown title ("What are you counting down to?"). */
    val question: String = "",
    /** Poll options only. 2–4 non-blank options; empty for Question / Countdown. */
    val options: List<String> = emptyList(),
    /** Countdown only: epoch millis the countdown ends at. 0 for Poll / Question. */
    val targetEpochMs: Long = 0L
) {
    val isPoll: Boolean get() = type == StoryStickerType.POLL
    val isQuestion: Boolean get() = type == StoryStickerType.QUESTION
    val isCountdown: Boolean get() = type == StoryStickerType.COUNTDOWN

    /** A sticker the composer may publish: known type, a prompt, and valid payload. */
    fun isValid(): Boolean {
        if (type !in StoryStickerType.ALL || question.isBlank()) return false
        return when (type) {
            StoryStickerType.POLL -> {
                val clean = options.map { it.trim() }.filter { it.isNotBlank() }
                clean.size in MIN_POLL_OPTIONS..MAX_POLL_OPTIONS && clean.size == clean.distinct().size
            }
            StoryStickerType.COUNTDOWN -> targetEpochMs > System.currentTimeMillis()
            else -> true // Question needs only the prompt.
        }
    }

    /** Cleaned copy the composer publishes: trimmed text, blank poll options dropped. */
    fun cleaned(): StorySticker = copy(
        question = question.trim().take(MAX_QUESTION_CHARS),
        options = if (isPoll) options.map { it.trim().take(MAX_OPTION_CHARS) }.filter { it.isNotBlank() } else emptyList(),
        targetEpochMs = if (isCountdown) targetEpochMs else 0L
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("question", question)
        put("options", JSONArray(options))
        put("targetEpochMs", targetEpochMs)
    }

    companion object {
        const val MIN_POLL_OPTIONS = 2
        const val MAX_POLL_OPTIONS = 4
        const val MAX_QUESTION_CHARS = 140
        const val MAX_OPTION_CHARS = 60
        /** Longest answer a viewer may send to a Question sticker. */
        const val MAX_ANSWER_CHARS = 300

        fun fromJson(obj: JSONObject): StorySticker = StorySticker(
            id = obj.optString("id"),
            type = obj.optString("type", StoryStickerType.POLL),
            question = obj.optString("question"),
            options = obj.optJSONArray("options")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } } } ?: emptyList(),
            targetEpochMs = obj.optLong("targetEpochMs")
        )

        /** A sticker as Firestore returns it: a Map inside the story doc's `stickers` list. */
        fun fromMap(map: Map<*, *>): StorySticker = StorySticker(
            id = map["id"] as? String ?: "",
            type = map["type"] as? String ?: StoryStickerType.POLL,
            question = map["question"] as? String ?: "",
            options = (map["options"] as? List<*>)?.mapNotNull { it as? String }?.filter { it.isNotBlank() } ?: emptyList(),
            targetEpochMs = (map["targetEpochMs"] as? Number)?.toLong() ?: 0L
        )

        /** Parse the `stickers` field of a Firestore story doc (a list of maps). */
        fun fromDocList(raw: Any?): List<StorySticker> =
            (raw as? List<*>)?.mapNotNull { it as? Map<*, *> }?.map { fromMap(it) }
                ?.filter { it.id.isNotBlank() && it.type in StoryStickerType.ALL }
                ?: emptyList()

        /** Encode a sticker list for the Room `stickersJson` column on [CachedStory]. */
        fun encodeList(stickers: List<StorySticker>): String =
            JSONArray().apply { stickers.forEach { put(it.toJson()) } }.toString()

        /** Decode the Room `stickersJson` column. Corrupt JSON yields no stickers, never a crash. */
        fun decodeList(json: String): List<StorySticker> = try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { runCatching { fromJson(arr.getJSONObject(it)) }.getOrNull() }
                .filter { it.id.isNotBlank() && it.type in StoryStickerType.ALL }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * v7.2 — honest countdown label, computed from the real target and the real
 * clock at render time. Pure, so it is unit-testable without an emulator.
 * "2d 3h left" / "5h 12m left" / "42m left" / "38s left" / "Ended".
 */
fun countdownLabel(targetEpochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val left = targetEpochMs - nowMs
    if (left <= 0L) return "Ended"
    val days = left / 86_400_000L
    val hours = (left % 86_400_000L) / 3_600_000L
    val minutes = (left % 3_600_000L) / 60_000L
    val seconds = (left % 60_000L) / 1_000L
    return when {
        days > 0 -> "${days}d ${hours}h left"
        hours > 0 -> "${hours}h ${minutes}m left"
        minutes > 0 -> "${minutes}m left"
        else -> "${seconds}s left"
    }
}

/** Whole-percent share of [votes] out of [total] — 0 when there are no votes yet. */
fun pollPercent(votes: Int, total: Int): Int =
    if (total <= 0) 0 else ((votes * 100) / total).coerceIn(0, 100)
