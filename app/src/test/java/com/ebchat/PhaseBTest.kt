package com.ebchat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.ebchat.service.NotificationDedup
import com.ebchat.ui.AdminMessageRateLimiter
import com.ebchat.ui.AdminMessagingGate
import com.ebchat.ui.StoryRing
import com.ebchat.ui.StoryRingState
import com.ebchat.ui.ZoomPan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase B (v7.1) — pure-logic tests for the admin-messaging gate, the story
 * ring, the pinch-zoom pan clamp and notification de-duplication (plan §3, §5, §9).
 *
 * These run on the JVM in CI (`:app:testDebugUnitTest`); they need no Firebase,
 * no emulator and no phone. The three admin-messaging cases from plan §3 are
 * [adminToStrangerNeedsNoRequest], [anyoneToAdminNeedsNoRequest] and
 * [strangerToStrangerStillNeedsRequest].
 */
class PhaseBTest {

    // -- Admin messaging gate (plan §3) -------------------------------------

    @Test
    fun adminToStrangerNeedsNoRequest() {
        assertTrue(AdminMessagingGate.shouldBypassRequest(isSenderAdmin = true, isRecipientAdmin = false))
    }

    @Test
    fun anyoneToAdminNeedsNoRequest() {
        assertTrue(AdminMessagingGate.shouldBypassRequest(isSenderAdmin = false, isRecipientAdmin = true))
    }

    @Test
    fun strangerToStrangerStillNeedsRequest() {
        assertFalse(AdminMessagingGate.shouldBypassRequest(isSenderAdmin = false, isRecipientAdmin = false))
    }

    @Test
    fun adminToAdminNeedsNoRequest() {
        assertTrue(AdminMessagingGate.shouldBypassRequest(isSenderAdmin = true, isRecipientAdmin = true))
    }

    @Test
    fun adminRoleComesFromUserDocRoleField() {
        assertTrue(AdminMessagingGate.isAdminRole(com.ebchat.data.User(uid = "u1", role = "admin")))
        assertFalse(AdminMessagingGate.isAdminRole(com.ebchat.data.User(uid = "u2", role = "user")))
        assertFalse(AdminMessagingGate.isAdminRole(com.ebchat.data.User(uid = "u3", role = "moderator")))
        assertFalse(AdminMessagingGate.isAdminRole(null))
    }

    @Test
    fun adminBulkGuardAllowsTenPerMinuteThenBlocks() {
        val limiter = AdminMessageRateLimiter()
        val now = 1_000_000L
        repeat(10) { assertTrue("send ${it + 1} should be allowed", limiter.trySend(now + it * 1_000L)) }
        assertFalse("11th stranger message inside a minute must be blocked", limiter.trySend(now + 10_000L))
        assertTrue("after the window slides the admin may send again", limiter.trySend(now + 61_000L))
    }

    // -- Story ring (plan §5) ------------------------------------------------

    @Test
    fun storyRingUnseenSeenMineAndExpired() {
        val now = 1_000_000_000L
        val fresh = now - 60_000L
        assertEquals(StoryRingState.UNSEEN, StoryRing.state(viewers = emptyList(), myUid = "me", senderId = "friend", timestamp = fresh, nowMs = now))
        assertEquals(StoryRingState.SEEN, StoryRing.state(viewers = listOf("me"), myUid = "me", senderId = "friend", timestamp = fresh, nowMs = now))
        assertEquals(StoryRingState.MINE, StoryRing.state(viewers = emptyList(), myUid = "me", senderId = "me", timestamp = fresh, nowMs = now))
        assertEquals(
            StoryRingState.EXPIRED,
            StoryRing.state(viewers = emptyList(), myUid = "me", senderId = "friend", timestamp = now - StoryRing.STORY_LIFE_MS - 1, nowMs = now)
        )
    }

    // -- Pinch-zoom pan (plan §9) ---------------------------------------------

    @Test
    fun panIsZeroUntilZoomedAndClampedAfterZoom() {
        val size = IntSize(1000, 800)
        assertEquals(Offset.Zero, ZoomPan.clampOffset(Offset(500f, 400f), 1f, size))
        // 2x zoom: at most half the extra size on each axis.
        assertEquals(Offset(500f, 400f), ZoomPan.clampOffset(Offset(500f, 400f), 2f, size))
        assertEquals(Offset(-500f, -400f), ZoomPan.clampOffset(Offset(-900f, -800f), 2f, size))
        assertEquals(Offset.Zero, ZoomPan.clampOffset(Offset(10f, 10f), 0.5f, size))
    }

    // -- Notification de-dup (plan §9) -----------------------------------------

    @Test
    fun sameEventIdDedupedButDifferentEventsShow() {
        val now = 5_000_000L
        val key = NotificationDedup.eventKey("message", "msg_1", "msg_1", now)
        assertEquals("message:evt:msg_1", key)
        assertTrue(NotificationDedup.shouldShow(key, now, emptyMap()))
        assertFalse(NotificationDedup.shouldShow(key, now + 1_000L, mapOf(key to now)))
        assertTrue("a different event still shows", NotificationDedup.shouldShow("evt:msg_2", now + 1_000L, mapOf(key to now)))
        assertTrue("after the window the same event may show again", NotificationDedup.shouldShow(key, now + NotificationDedup.WINDOW_MS, mapOf(key to now)))
    }

    @Test
    fun dedupFallsBackToTypeTargetAndTimeWithoutEventId() {
        val key = NotificationDedup.eventKey("message", "msg_9", null, 123L)
        assertEquals("message:msg_9:123", key)
    }
}
