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
