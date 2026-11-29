package com.ebchat.reels

import org.json.JSONArray
import org.json.JSONObject

/**
 * v7.1 Phase C — Online Reels from free video providers via the Worker proxy.
 *
 * Provider order (plan §4): Pexels (#1, portrait filter) -> Pixabay (#2) ->
 * Coverr (#3, is_vertical) -> Internet Archive (#4, keyless fallback).
 * Mixkit / Videvo / Openverse / Mazwai have no usable live video API and are
 * deliberately excluded.
 *
 * SECURITY: API keys are NEVER in this file, in the APK, or in Firestore/RTDB.
 * Keys live only as Cloudflare Worker secrets (PEXELS_API_KEY, PIXABAY_API_KEY,
 * COVERR_API_KEY). The admin config below carries only `apiKeySet`-style
 * status (reported by the Worker), never a key value.
 */

/** One video in the online feed. `key` ("provider:id") is the cache key. */
data class OnlineReel(
    val provider: String,
    val id: String,
    val title: String = "",
    val videoUrl: String,
    val pageUrl: String,
    val posterUrl: String = "",
    val authorName: String = "",
    val durationSec: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val attributionText: String = "",
    val attributionUrl: String = ""
) {
    val key: String get() = "$provider:$id"
    /** Share target: the provider's page URL, never the raw MP4 (attribution terms). */
    val shareUrl: String get() = pageUrl
}

/** Per-provider admin config. No API key value anywhere — only a status flag. */
data class ReelProviderConfig(
    val key: String,
    val enabled: Boolean = true,
    /** Reported by the Worker health/feed response, not stored by the admin. */
    val apiKeySet: Boolean = false,
    val weight: Int = 10,
    val fallbackOrder: Int = 99,
    val topics: List<String> = emptyList(),
    val maxDurationSec: Int = 60,
    val attributionText: String = "",
    val attributionUrl: String = "",
    val rateLimitPerHour: Int = 0
)

data class OnlineReelsConfig(
    val enabled: Boolean = false,
    val providers: List<ReelProviderConfig> = defaultProviders(),
    val cacheMaxMb: Int = 250,
    val preloadNext: Int = 2,
    val deleteSeenVideos: Boolean = true,
    val maxVideoSizeMb: Int = 25
) {
    val enabledProviders: List<ReelProviderConfig>
        get() = providers.filter { it.enabled }.sortedBy { it.fallbackOrder }

    fun toJson(): String = JSONObject().apply {
        put("enabled", enabled)
        put("cacheMaxMb", cacheMaxMb)
        put("preloadNext", preloadNext)
        put("deleteSeenVideos", deleteSeenVideos)
        put("maxVideoSizeMb", maxVideoSizeMb)
        put("providers", JSONArray(providers.map { p ->
            JSONObject().apply {
                put("key", p.key); put("enabled", p.enabled); put("weight", p.weight)
                put("fallbackOrder", p.fallbackOrder)
                put("topics", JSONArray(p.topics))
                put("maxDurationSec", p.maxDurationSec)
                put("attributionText", p.attributionText); put("attributionUrl", p.attributionUrl)
                put("rateLimitPerHour", p.rateLimitPerHour)
            }
        }))
    }.toString()

    companion object {
        fun defaultProviders(): List<ReelProviderConfig> = listOf(
            ReelProviderConfig("pexels", enabled = true, weight = 50, fallbackOrder = 1,
                topics = listOf("nature", "city", "food", "travel", "animals"),
                maxDurationSec = 60, attributionText = "Videos provided by Pexels",
                attributionUrl = "https://www.pexels.com", rateLimitPerHour = 200),
            ReelProviderConfig("pixabay", enabled = true, weight = 30, fallbackOrder = 2,
                topics = listOf("nature", "city", "food", "travel"),
                maxDurationSec = 60, attributionText = "Videos from Pixabay",
                attributionUrl = "https://pixabay.com", rateLimitPerHour = 6000),
            ReelProviderConfig("coverr", enabled = true, weight = 15, fallbackOrder = 3,
                topics = listOf("city", "nature", "people"),
                maxDurationSec = 60, attributionText = "Videos by Coverr",
                attributionUrl = "https://coverr.co", rateLimitPerHour = 50),
            ReelProviderConfig("archive", enabled = true, weight = 5, fallbackOrder = 4,
                topics = listOf("nature", "city", "travel"),
                maxDurationSec = 60, attributionText = "Prelinger Archives / Internet Archive",
                attributionUrl = "https://archive.org", rateLimitPerHour = 60)
        )

        fun defaults(): OnlineReelsConfig = OnlineReelsConfig()

        /** Parses the JSON stored in FlagshipConfig.onlineReelsProvidersJson. Empty/bad JSON = defaults. */
        fun fromJson(raw: String?, enabled: Boolean): OnlineReelsConfig {
            if (raw.isNullOrBlank()) return OnlineReelsConfig(enabled = enabled)
            return try {
                val root = JSONObject(raw)
                val base = defaultProviders().associateBy { it.key }
                val parsed = mutableListOf<ReelProviderConfig>()
                val arr = root.optJSONArray("providers")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val key = o.optString("key").takeIf { it.isNotBlank() } ?: continue
                        val d = base[key] ?: continue
                        val topics = mutableListOf<String>()
                        val tArr = o.optJSONArray("topics")
                        if (tArr != null) for (j in 0 until tArr.length()) topics += tArr.optString(j)
                        parsed += d.copy(
                            enabled = o.optBoolean("enabled", d.enabled),
                            weight = o.optInt("weight", d.weight).coerceIn(0, 100),
                            fallbackOrder = o.optInt("fallbackOrder", d.fallbackOrder),
                            topics = topics.ifEmpty { d.topics },
                            maxDurationSec = o.optInt("maxDurationSec", d.maxDurationSec).coerceIn(5, 300)
                        )
                    }
                }
                OnlineReelsConfig(
                    enabled = enabled,
                    providers = if (parsed.isEmpty()) defaultProviders() else parsed,
                    cacheMaxMb = root.optInt("cacheMaxMb", 250).coerceIn(100, 500),
                    preloadNext = root.optInt("preloadNext", 2).coerceIn(0, 2),
                    deleteSeenVideos = root.optBoolean("deleteSeenVideos", true),
                    maxVideoSizeMb = root.optInt("maxVideoSizeMb", 25).coerceIn(5, 100)
                )
            } catch (_: Exception) {
                OnlineReelsConfig(enabled = enabled)
            }
        }
    }
}

/**
 * Pure feed-planning logic (no Android APIs) so it is unit-testable on the JVM.
 * No provider has a true-random endpoint: randomness comes from a random
 * topic + random page + client-side shuffle.
 */
object ReelsFeedPlanner {
    const val SEEN_TTL_DAYS = 7L
    const val SEEN_TTL_MS = SEEN_TTL_DAYS * 24L * 60L * 60L * 1000L
    const val MAX_PAGE = 20
    const val LOAD_MORE_THRESHOLD = 5

    /** Weighted-random provider order (Efraimidis–Spirakis); higher weight = earlier, usually. */
    fun weightedOrder(providers: List<ReelProviderConfig>, random: java.util.Random): List<ReelProviderConfig> {
        if (providers.isEmpty()) return emptyList()
        return providers
            .map { it to Math.pow(random.nextDouble(), 1.0 / it.weight.coerceAtLeast(1).toDouble()) }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    fun pickTopic(provider: ReelProviderConfig, random: java.util.Random): String {
        val topics = provider.topics.ifEmpty { listOf("nature") }
        return topics[random.nextInt(topics.size)]
    }

    fun pickPage(random: java.util.Random): Int = 1 + random.nextInt(MAX_PAGE)

    /** Dedupe by provider:id, drop seen items and clips longer than the cap. */
    fun filterFeed(
        items: List<OnlineReel>,
        seenKeys: Set<String>,
        alreadyHave: Set<String>,
        maxDurationSec: Int
    ): List<OnlineReel> {
        val seen = HashSet<String>()
        return items.filter { reel ->
            reel.videoUrl.isNotBlank() && reel.pageUrl.isNotBlank()
                && reel.key !in seenKeys && reel.key !in alreadyHave
                && (reel.durationSec <= 0 || reel.durationSec <= maxDurationSec)
                && seen.add(reel.key)
        }
    }

    fun shuffleFeed(items: List<OnlineReel>, random: java.util.Random): List<OnlineReel> =
        items.shuffled(random)

    fun isSeenFresh(seenAt: Long, now: Long): Boolean =
        seenAt > 0 && now - seenAt < SEEN_TTL_MS

    /** True when the pager is close enough to the end to fetch the next batch. */
    fun shouldLoadMore(currentIndex: Int, total: Int): Boolean =
        total == 0 || currentIndex >= total - LOAD_MORE_THRESHOLD
}
