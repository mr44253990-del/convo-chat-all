package com.ebchat.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

/**
 * Phase B (v7.1) — story ring state + pinch-zoom pan math (plan §5, §9).
 *
 * Ring logic, per viewer (a story's `viewers` list holds the uids that saw it):
 * - [StoryRingState.UNSEEN]: coloured gradient ring → tap opens the story viewer.
 * - [StoryRingState.SEEN]: thin grey ring (never hidden — hiding it would make the
 *   user think there was no story) → tap opens the profile / message screen.
 * - [StoryRingState.MINE]: the signed-in user's own story → "+" / "Your story", no ring.
 * - [StoryRingState.EXPIRED]: older than 12 hours → no ring at all (the story and
 *   its media are deleted by the loader, this is only the display guard).
 *
 * The helpers are pure so the ring and the zoom clamp are unit-tested without
 * an emulator ([com.ebchat.PhaseBTest]).
 */
enum class StoryRingState { UNSEEN, SEEN, MINE, EXPIRED }

object StoryRing {
    /** Stories live 12 hours (matches the loader's expiry in ChatViewModel). */
    const val STORY_LIFE_MS = 12L * 60 * 60 * 1000

    fun state(
        viewers: List<String>,
        myUid: String?,
        senderId: String,
        timestamp: Long,
        nowMs: Long = System.currentTimeMillis()
    ): StoryRingState {
        if (nowMs - timestamp > STORY_LIFE_MS) return StoryRingState.EXPIRED
        if (myUid != null && senderId == myUid) return StoryRingState.MINE
        return if (myUid != null && myUid in viewers) StoryRingState.SEEN else StoryRingState.UNSEEN
    }

    /**
     * v7.2 — milliseconds until a story expires (0 once expired). Pure, so the
     * archive and any countdown label stay honest: they are computed from the
     * real [timestamp], never from a stored or guessed value.
     */
    fun remainingMs(timestamp: Long, nowMs: Long = System.currentTimeMillis()): Long =
        (timestamp + STORY_LIFE_MS - nowMs).coerceAtLeast(0L)

    /**
     * v7.2 — honest expiry label for a story row: "Saved" for a highlighted
     * story (Phase F: it never expires), "Expired" once past its life, otherwise
     * the real time left ("11h 5m left" / "42m left").
     */
    fun remainingLabel(timestamp: Long, highlighted: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        if (highlighted) return "Saved"
        val left = remainingMs(timestamp, nowMs)
        if (left <= 0L) return "Expired"
        val hours = left / 3_600_000L
        val minutes = (left % 3_600_000L) / 60_000L
        return if (hours > 0) "${hours}h ${minutes}m left" else "${minutes}m left"
    }
}

object ZoomPan {
    /**
     * Clamp a zoomed photo's pan offset so the photo can never be dragged
     * off-screen. The photo is centred, so the furthest it may move on each axis
     * is half of the extra size the zoom adds. At scale 1 (or below) there is no
     * pan at all — panning only starts after the user has zoomed in.
     */
    fun clampOffset(offset: Offset, scale: Float, size: IntSize): Offset {
        if (scale <= 1f || size.width <= 0 || size.height <= 0) return Offset.Zero
        val maxX = size.width * (scale - 1f) / 2f
        val maxY = size.height * (scale - 1f) / 2f
        return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
    }
}
