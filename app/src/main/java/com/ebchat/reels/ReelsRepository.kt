package com.ebchat.reels

import com.ebchat.data.WorkerRouter
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches the online Reels feed through the Cloudflare Worker proxy
 * (GET /reels/feed). The app never calls Pexels/Pixabay/Coverr/Archive
 * directly and never holds an API key — the Worker adds keys from its
 * secrets and reports only `keySet` booleans.
 *
 * Fallback: the client sends only admin-enabled providers in fallback order;
 * the Worker tries them in that order and reports every attempt. A provider
 * that answers 429 is cooled down client-side for 10 minutes (per the
 * research doc) before it is tried again.
 */
class ReelsRepository(
    private val workerBaseUrl: String,
    private val http: OkHttpClient = defaultClient()
) {
    data class ProviderAttempt(
        val provider: String,
        val status: Int,
        val keySet: Boolean,
        val error: String?,
        val items: Int
    )

    data class ReelsPage(
        val provider: String?,
        val items: List<OnlineReel>,
        val attempted: List<ProviderAttempt>,
        val error: String?
    )

    companion object {
        const val PROVIDER_COOLDOWN_MS = 10L * 60L * 1000L
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .callTimeout(25, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /** provider key -> epoch millis until which the provider is skipped (429 cooldown). */
    private val cooledDownUntil = mutableMapOf<String, Long>()

    fun cooledDownProviders(now: Long = System.currentTimeMillis()): Set<String> =
        cooledDownUntil.filterValues { it > now }.keys.toSet()

    /**
     * One feed batch. [providers] must already be admin-enabled and in
     * fallback order; cooled-down providers are dropped before the call.
     * Returns success=false (items empty) when every provider failed — the
     * caller shows the first useful error instead of inventing videos.
     */
    fun fetchPage(
        providers: List<ReelProviderConfig>,
        topic: String,
        page: Int,
        perPage: Int = 15
    ): ReelsPage {
        val now = System.currentTimeMillis()
        val usable = providers.filter { (cooledDownUntil[it.key] ?: 0L) <= now }
        if (usable.isEmpty()) {
            return ReelsPage(null, emptyList(), emptyList(),
                "All reels providers are cooling down after rate limits. Try again shortly.")
        }
        val primary = workerBaseUrl.trim().trimEnd('/')
        if (primary.isBlank() || !primary.startsWith("https://")) {
            return ReelsPage(null, emptyList(), emptyList(), "Reels server is not configured.")
        }
        val query = "providers=" + usable.joinToString(",") { it.key } +
            "&topic=" + java.net.URLEncoder.encode(topic, "UTF-8") +
            "&page=$page&per_page=$perPage" +
            "&maxDuration=" + (usable.maxOfOrNull { it.maxDurationSec } ?: 60)
        return try {
            val response = WorkerRouter.execute("reels", http, primary) { base ->
                Request.Builder().url("$base/reels/feed?$query").get().build()
            }
            response.use { res ->
                val body = res.body?.string().orEmpty()
                parseFeedResponse(res.code, body, usable, now)
            }
        } catch (e: Exception) {
            ReelsPage(null, emptyList(), emptyList(), "Could not reach the Reels server (${e.message ?: "network error"}).")
        }
    }

    internal fun parseFeedResponse(
        httpCode: Int,
        body: String,
        requested: List<ReelProviderConfig>,
        now: Long
    ): ReelsPage {
        if (body.isBlank()) return ReelsPage(null, emptyList(), emptyList(), "Empty response from the Reels server (HTTP $httpCode).")
        return try {
            val root = JSONObject(body)
            val attempted = mutableListOf<ProviderAttempt>()
            val attArr = root.optJSONArray("attempted")
            if (attArr != null) {
                for (i in 0 until attArr.length()) {
                    val o = attArr.optJSONObject(i) ?: continue
                    val attempt = ProviderAttempt(
                        provider = o.optString("provider"),
                        status = o.optInt("status"),
                        keySet = o.optBoolean("keySet"),
                        error = o.optString("error").takeIf { it.isNotBlank() },
                        items = o.optInt("items")
                    )
                    attempted += attempt
                    if (attempt.status == 429) {
                        cooledDownUntil[attempt.provider] = now + PROVIDER_COOLDOWN_MS
                    }
                }
            }
            val items = mutableListOf<OnlineReel>()
            val arr = root.optJSONArray("items")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val videoUrl = o.optString("videoUrl")
                    val pageUrl = o.optString("pageUrl")
                    if (videoUrl.isBlank() || pageUrl.isBlank()) continue
                    items += OnlineReel(
                        provider = o.optString("provider"),
                        id = o.optString("id"),
                        title = o.optString("title"),
                        videoUrl = videoUrl,
                        pageUrl = pageUrl,
                        posterUrl = o.optString("posterUrl"),
                        authorName = o.optString("authorName"),
                        durationSec = o.optInt("durationSec"),
                        width = o.optInt("width"),
                        height = o.optInt("height"),
                        attributionText = o.optString("attributionText"),
                        attributionUrl = o.optString("attributionUrl")
                    )
                }
            }
            val error = when {
                root.optBoolean("success", httpCode in 200..299) && items.isNotEmpty() -> null
                else -> root.optString("error").takeIf { it.isNotBlank() }
                    ?: attempted.firstOrNull { it.error != null }?.error
                    ?: "No reels videos right now."
            }
            // A 429 anywhere in the attempts cools that provider down even if
            // another provider served this batch.
            ReelsPage(root.optString("provider").takeIf { it.isNotBlank() }, items, attempted, error)
        } catch (_: Exception) {
            ReelsPage(null, emptyList(), emptyList(), "Could not read the Reels server response (HTTP $httpCode).")
        }
    }
}
