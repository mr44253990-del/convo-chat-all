package com.ebchat.reels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * v7.1 Phase C — pure feed-planning logic + Worker response parsing.
 * No Android APIs here, so these run on the JVM.
 */
class ReelsFeedPlannerTest {

    private fun providers() = OnlineReelsConfig.defaultProviders()

    @Test
    fun weightedOrder_returnsEveryEnabledProvider() {
        val ordered = ReelsFeedPlanner.weightedOrder(providers(), Random(42))
        assertEquals(listOf("pexels", "pixabay", "coverr", "archive"), ordered.map { it.key }.sorted())
        assertEquals(4, ordered.size)
    }

    @Test
    fun weightedOrder_isDeterministicForSameSeed() {
        val a = ReelsFeedPlanner.weightedOrder(providers(), Random(7)).map { it.key }
        val b = ReelsFeedPlanner.weightedOrder(providers(), Random(7)).map { it.key }
        assertEquals(a, b)
    }

    @Test
    fun pickTopic_and_pickPage_stayInBounds() {
        val random = Random(1)
        val provider = providers().first()
        repeat(50) {
            assertTrue(provider.topics.contains(ReelsFeedPlanner.pickTopic(provider, random)))
            val page = ReelsFeedPlanner.pickPage(random)
            assertTrue(page in 1..ReelsFeedPlanner.MAX_PAGE)
        }
    }

    @Test
    fun filterFeed_dropsSeenDuplicatesAndTooLong() {
        val items = listOf(
            OnlineReel("pexels", "1", videoUrl = "https://x/1.mp4", pageUrl = "https://x/1", durationSec = 30),
            OnlineReel("pexels", "1", videoUrl = "https://x/1.mp4", pageUrl = "https://x/1", durationSec = 30),
            OnlineReel("pixabay", "2", videoUrl = "https://x/2.mp4", pageUrl = "https://x/2", durationSec = 30),
            OnlineReel("coverr", "3", videoUrl = "https://x/3.mp4", pageUrl = "https://x/3", durationSec = 500),
            OnlineReel("archive", "4", videoUrl = "", pageUrl = "https://x/4", durationSec = 30),
            OnlineReel("archive", "5", videoUrl = "https://x/5.mp4", pageUrl = "", durationSec = 30)
        )
        val kept = ReelsFeedPlanner.filterFeed(items, seenKeys = setOf("pixabay:2"), alreadyHave = emptySet(), maxDurationSec = 60)
        assertEquals(listOf("pexels:1"), kept.map { it.key })
    }

    @Test
    fun isSeenFresh_sevenDayWindow() {
        val now = 1_800_000_000_000L
        assertTrue(ReelsFeedPlanner.isSeenFresh(now - 6 * 24 * 60 * 60 * 1000L, now))
        assertFalse(ReelsFeedPlanner.isSeenFresh(now - 8 * 24 * 60 * 60 * 1000L, now))
        assertFalse(ReelsFeedPlanner.isSeenFresh(0L, now))
    }

    @Test
    fun shouldLoadMore_triggersNearEnd() {
        assertTrue(ReelsFeedPlanner.shouldLoadMore(0, 0))
        assertTrue(ReelsFeedPlanner.shouldLoadMore(15, 20))
        assertFalse(ReelsFeedPlanner.shouldLoadMore(5, 20))
    }

    @Test
    fun configJson_roundTripKeepsProviderSwitches() {
        val config = OnlineReelsConfig(
            enabled = true,
            providers = OnlineReelsConfig.defaultProviders().map {
                if (it.key == "coverr") it.copy(enabled = false) else it
            }
        )
        val parsed = OnlineReelsConfig.fromJson(config.toJson(), enabled = true)
        assertTrue(parsed.enabled)
        assertEquals(4, parsed.providers.size)
        assertFalse(parsed.providers.first { it.key == "coverr" }.enabled)
        assertTrue(parsed.providers.first { it.key == "pexels" }.enabled)
        assertEquals(listOf("pexels", "pixabay", "archive"), parsed.enabledProviders.map { it.key })
    }

    @Test
    fun configJson_badInputFallsBackToDefaults() {
        val parsed = OnlineReelsConfig.fromJson("not json at all", enabled = false)
        assertFalse(parsed.enabled)
        assertEquals(4, parsed.providers.size)
    }

    @Test
    fun parseFeedResponse_readsItemsAndAttempts() {
        val repo = ReelsRepository("https://worker.test")
        val body = """
            {"success":true,"provider":"pexels","topic":"nature","page":1,
             "items":[{"provider":"pexels","id":"123","title":"Test","videoUrl":"https://v/1.mp4","pageUrl":"https://p/1","posterUrl":"","authorName":"A","durationSec":12,"width":720,"height":1280,"attributionText":"Videos provided by Pexels","attributionUrl":"https://www.pexels.com"}],
             "attempted":[{"provider":"pexels","status":200,"keySet":true,"error":null,"items":1}]}
        """.trimIndent()
        val page = repo.parseFeedResponse(200, body, providers(), now = 1000L)
        assertEquals("pexels", page.provider)
        assertEquals(1, page.items.size)
        assertEquals("pexels:123", page.items[0].key)
        assertEquals("https://p/1", page.items[0].shareUrl)
        assertEquals(null, page.error)
        assertEquals(1, page.attempted.size)
        assertTrue(page.attempted[0].keySet)
    }

    @Test
    fun parseFeedResponse_429CoolsProviderDown() {
        val repo = ReelsRepository("https://worker.test")
        val body = """
            {"success":false,"provider":null,"topic":"nature","page":1,"items":[],
             "error":"All reels providers failed",
             "attempted":[{"provider":"pexels","status":429,"keySet":true,"error":"rate limit","items":0}]}
        """.trimIndent()
        val page = repo.parseFeedResponse(502, body, providers(), now = 1000L)
        assertTrue(page.items.isEmpty())
        assertTrue(repo.cooledDownProviders(now = 2000L).contains("pexels"))
        assertFalse(repo.cooledDownProviders(now = 1000L + ReelsRepository.PROVIDER_COOLDOWN_MS + 1).contains("pexels"))
    }

    @Test
    fun parseFeedResponse_emptyOrBrokenBodyIsAnHonestError() {
        val repo = ReelsRepository("https://worker.test")
        assertTrue(repo.parseFeedResponse(502, "", providers(), 0L).error != null)
        assertTrue(repo.parseFeedResponse(200, "{broken", providers(), 0L).error != null)
    }
}
