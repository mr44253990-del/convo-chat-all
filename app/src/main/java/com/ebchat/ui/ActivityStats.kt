package com.ebchat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.ebchat.data.AppDatabase
import com.ebchat.data.CachedGroupMessage
import com.ebchat.data.CachedMessage
import com.ebchat.data.CachedPost
import com.ebchat.data.CachedStory
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.util.Calendar

/**
 * v7.3 Home dashboard — the real-data source for every number on the home
 * dashboard and the "Today's activity" detail screen.
 *
 * ## What is counted (and from where)
 *
 * | Number | Source (all on-device, nothing invented) |
 * |---|---|---|
 * | Messages sent / received today | [com.ebchat.data.CacheDao.getAllMessages] (`cached_messages`) plus [com.ebchat.data.CacheDao.getGroupMessages] per known group (`cached_group_messages`), filtered by `timestamp` and by `senderId == myUid` for "sent". |
 * | Calls today (+ total duration) | [CallHistory.entries] — the on-device call log recorded from `CallEngine` state changes and kept in SharedPreferences (`calls_v1`, see `ProTools.kt`). Only calls made on this device since that feature shipped exist here. |
 * | Reels / stories shared today | [com.ebchat.data.CacheDao.getAllPosts] (`cached_posts`, `isReel`) and [com.ebchat.data.CacheDao.getAllStories] (`cached_stories`), filtered by `senderId == myUid` and today's date. |
 * | Day streak | Days with at least one message **sent by me** (`senderId == myUid`) in `cached_messages` / `cached_group_messages`, counted back consecutively from today (or yesterday when nothing has been sent yet today). |
 * | Hourly bars | Today's message + call events bucketed by hour of day (0-23). Hours with no events show 0. |
 *
 * ## What is NOT counted (honest gaps)
 *
 * - **Reels watched / music played**: no watch or play history is stored
 *   anywhere on the device (Room has no such table; `convo_audio_recent`
 *   only keeps recent *search queries*, with no timestamps), so these
 *   cannot be counted honestly. They are left out of the score, the goal
 *   and the breakdown, and the detail screen says so in a footnote.
 * - **Group messages** are included only for groups the home screen knows
 *   about (the `groupIds` passed in); there is no "all group messages"
 *   DAO query.
 * - **History before the local cache**: the streak and the
 *   "vs yesterday" comparison only see what is saved in the local Room
 *   cache. A fresh install, a cleared cache or a message that was never
 *   cached on this device is invisible here, so the streak can under-count.
 *   When there is no cached event before today at all, `deltaVsYesterday`
 *   is null and the UI hides the comparison instead of showing a fake one.
 *
 * ## Chat activity score (0-100)
 *
 * A simple transparent formula over today's real counts (see
 * [computeScore]): messages up to 40, calls up to 25, reels/stories
 * shared up to 20, streak up to 15. The daily goal is [DAILY_GOAL]
 * interactions (messages + calls + reels/stories shared).
 */

/** Daily goal: messages + calls + reels/stories shared. */
const val DAILY_GOAL = 100

private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

/** One row of the activity breakdown list: a label, its real count, and its share of [TodayStats.todayTotal] (0..1). */
data class ActivityBreakdownItem(val label: String, val count: Int, val share: Float)

/** Everything the home dashboard and the "Today's activity" screen show. All counts are real; see the file KDoc for the sources. */
data class TodayStats(
    val messagesSentToday: Int = 0,
    val messagesReceivedToday: Int = 0,
    val callsToday: Int = 0,
    val callsDurationSecToday: Long = 0L,
    val reelsSharedToday: Int = 0,
    val storiesSharedToday: Int = 0,
    val todayTotal: Int = 0,
    val goalProgress: Float = 0f,
    val score: Int = 0,
    val streakDays: Int = 0,
    val yesterdayTotal: Int = 0,
    /** Today minus yesterday, or null when no event exists in the cache before today (so no honest comparison is possible). */
    val deltaVsYesterday: Int? = null,
    /** Today's message + call events per hour of day (index 0..23). Hours with no events are 0. */
    val hourly: List<Int> = List(24) { 0 },
    val breakdown: List<ActivityBreakdownItem> = emptyList()
) {
    val messagesToday: Int get() = messagesSentToday + messagesReceivedToday
    val sharedToday: Int get() = reelsSharedToday + storiesSharedToday

    companion object {
        val EMPTY = TodayStats()
    }
}

object ActivityStats {

    /** Start of the calendar day (device timezone) containing [timestamp]. */
    fun startOfDayMillis(timestamp: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = timestamp }
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Hour of day (0..23, device timezone) for [timestamp]. */
    fun hourOf(timestamp: Long): Int =
        Calendar.getInstance().apply { timeInMillis = timestamp }.get(Calendar.HOUR_OF_DAY)

    /**
     * Chat activity score (0..100) — a simple transparent formula over
     * today's real counts:
     * - Messages (sent + received): up to 40 points — `min(messages, 50) / 50 * 40`
     * - Calls: up to 25 points — `min(calls, 5) / 5 * 25`
     * - Shared today (reels + stories): up to 20 points — `min(shared, 5) / 5 * 20`
     * - Day streak: up to 15 points — `min(streak, 7) / 7 * 15`
     *
     * Reels watched and music played are deliberately NOT part of the score:
     * no watch/play history is stored on this device, so they cannot be
     * counted honestly (see the file KDoc).
     */
    fun computeScore(messagesToday: Int, callsToday: Int, sharedToday: Int, streakDays: Int): Int {
        val messagePoints = (minOf(messagesToday, 50) / 50f) * 40f
        val callPoints = (minOf(callsToday, 5) / 5f) * 25f
        val sharedPoints = (minOf(sharedToday, 5) / 5f) * 20f
        val streakPoints = (minOf(streakDays, 7) / 7f) * 15f
        return (messagePoints + callPoints + sharedPoints + streakPoints).toInt().coerceIn(0, 100)
    }

    /**
     * Consecutive days (ending today, or yesterday when nothing was sent
     * yet today) that appear in [sentDayStarts] — the set of day-start
     * millis on which at least one message was sent. Pure and unit-testable.
     */
    fun computeStreak(sentDayStarts: Set<Long>, todayStart: Long): Int {
        var cursor = if (todayStart in sentDayStarts) todayStart else todayStart - MILLIS_PER_DAY
        var streak = 0
        while (cursor in sentDayStarts) {
            streak++
            cursor -= MILLIS_PER_DAY
        }
        return streak
    }

    /**
     * Builds [TodayStats] from the raw on-device rows. Pure function (no
     * Android calls except the clock default) so the counting rules can be
     * reasoned about and tested without Room.
     *
     * When [myUid] is blank (signed out) every count is 0 — without a uid
     * "sent" vs "received" cannot be told apart honestly.
     */
    fun buildTodayStats(
        myUid: String,
        messages: List<CachedMessage>,
        groupMessages: List<CachedGroupMessage>,
        posts: List<CachedPost>,
        stories: List<CachedStory>,
        calls: List<CallLogEntry>,
        now: Long = System.currentTimeMillis()
    ): TodayStats {
        if (myUid.isBlank()) return TodayStats.EMPTY
        val todayStart = startOfDayMillis(now)
        val yesterdayStart = todayStart - MILLIS_PER_DAY
        val isToday: (Long) -> Boolean = { it in todayStart..now }
        val isYesterday: (Long) -> Boolean = { it in yesterdayStart until todayStart }

        val sentToday = messages.count { it.senderId == myUid && isToday(it.timestamp) } +
            groupMessages.count { it.senderId == myUid && isToday(it.timestamp) }
        val receivedToday = messages.count { it.senderId != myUid && isToday(it.timestamp) } +
            groupMessages.count { it.senderId != myUid && isToday(it.timestamp) }
        val callsToday = calls.filter { isToday(it.at) }
        val reelsSharedToday = posts.count { it.senderId == myUid && it.isReel && isToday(it.timestamp) }
        val storiesSharedToday = stories.count { it.senderId == myUid && isToday(it.timestamp) }

        val todayTotal = sentToday + receivedToday + callsToday.size + reelsSharedToday + storiesSharedToday
        val yesterdayTotal = messages.count { isYesterday(it.timestamp) } +
            groupMessages.count { isYesterday(it.timestamp) } +
            calls.count { isYesterday(it.at) } +
            posts.count { it.senderId == myUid && it.isReel && isYesterday(it.timestamp) } +
            stories.count { it.senderId == myUid && isYesterday(it.timestamp) }
        val hasHistoryBeforeToday =
            messages.any { it.timestamp < todayStart } ||
                groupMessages.any { it.timestamp < todayStart } ||
                posts.any { it.timestamp < todayStart } ||
                stories.any { it.timestamp < todayStart } ||
                calls.any { it.at < todayStart }

        val sentDayStarts = (
            messages.filter { it.senderId == myUid }.map { startOfDayMillis(it.timestamp) } +
                groupMessages.filter { it.senderId == myUid }.map { startOfDayMillis(it.timestamp) }
            ).toSet()
        val streakDays = computeStreak(sentDayStarts, todayStart)

        val hourly = IntArray(24)
        (messages.map { it.timestamp } + groupMessages.map { it.timestamp })
            .filter { isToday(it) }.forEach { hourly[hourOf(it)]++ }
        callsToday.forEach { hourly[hourOf(it.at)]++ }

        val breakdown = listOf(
            ActivityBreakdownItem("Chats", sentToday + receivedToday, share(sentToday + receivedToday, todayTotal)),
            ActivityBreakdownItem("Calls", callsToday.size, share(callsToday.size, todayTotal)),
            ActivityBreakdownItem("Reels shared", reelsSharedToday, share(reelsSharedToday, todayTotal)),
            ActivityBreakdownItem("Stories shared", storiesSharedToday, share(storiesSharedToday, todayTotal))
        )

        return TodayStats(
            messagesSentToday = sentToday,
            messagesReceivedToday = receivedToday,
            callsToday = callsToday.size,
            callsDurationSecToday = callsToday.sumOf { it.durationSec },
            reelsSharedToday = reelsSharedToday,
            storiesSharedToday = storiesSharedToday,
            todayTotal = todayTotal,
            goalProgress = (todayTotal / DAILY_GOAL.toFloat()).coerceIn(0f, 1f),
            score = computeScore(sentToday + receivedToday, callsToday.size, reelsSharedToday + storiesSharedToday, streakDays),
            streakDays = streakDays,
            yesterdayTotal = yesterdayTotal,
            deltaVsYesterday = if (hasHistoryBeforeToday) todayTotal - yesterdayTotal else null,
            hourly = hourly.toList(),
            breakdown = breakdown
        )
    }

    private fun share(count: Int, total: Int): Float =
        if (total <= 0) 0f else (count / total.toFloat()).coerceIn(0f, 1f)

    /**
     * Collects the on-device sources and returns today's stats, recomputed
     * whenever any source changes. Reads Room directly through
     * [AppDatabase.getDatabase] (the same pattern `ProToolsUi` uses) because
     * `ChatViewModel` keeps its `cacheDao` private. Also starts
     * [CallHistory] so the call log is loaded from this device.
     */
    @Composable
    fun rememberTodayStats(myUid: String, groupIds: List<String>): TodayStats {
        val context = LocalContext.current
        val dao = remember(context) { AppDatabase.getDatabase(context).cacheDao() }
        LaunchedEffect(context) { CallHistory.ensureStarted(context) }
        val messagesFlow = remember(dao) { dao.getAllMessages() }
        val postsFlow = remember(dao) { dao.getAllPosts() }
        val storiesFlow = remember(dao) { dao.getAllStories() }
        val messages by messagesFlow.collectAsState(initial = emptyList())
        val posts by postsFlow.collectAsState(initial = emptyList())
        val stories by storiesFlow.collectAsState(initial = emptyList())
        val calls by CallHistory.entries.collectAsState()
        val groupMessagesFlow = remember(dao, groupIds) {
            if (groupIds.isEmpty()) flowOf<List<CachedGroupMessage>>(emptyList())
            else combine(groupIds.map { dao.getGroupMessages(it) }) { arrays -> arrays.flatMap { it } }
        }
        val groupMessages by groupMessagesFlow.collectAsState(initial = emptyList())
        return remember(myUid, messages, groupMessages, posts, stories, calls) {
            buildTodayStats(myUid, messages, groupMessages, posts, stories, calls)
        }
    }
}
