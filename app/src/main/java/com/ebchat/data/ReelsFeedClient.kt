package com.ebchat.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * v7.2 — online stock-video reels from the Cloudflare Worker (`GET /reels/feed`,
 * Worker API 56; see docs/reels-providers-v72.md).
 *
 * The Worker tries free stock-video providers in priority order (Pexels →
 * Pixabay → Coverr → Internet Archive → Wikimedia Commons) and normalizes the
 * first provider that returns videos into `videos[]`. This client only fetches
 * and maps that response onto [Post] — the Reels UI already knows how to play a
 * Post through the shared Media3 cache, so no player change is needed.
 *
 * Provider switches: the admin panel owns them ([ReelsProviders]); the caller
 * passes [ReelsProviders.enabledIds] as [providers] and the Worker filters its
 * chain on `provider=a,b`. An empty [providers] list means "no restriction" to
 * the Worker, so callers must NOT pass an empty list to mean "none" — they must
 * not call [fetchPage] at all when nothing is enabled.
 *
 * No auth and no API keys: the feed is public stock footage and the keys live
 * only in Worker secrets. Any failure (Worker down, HTTP error, bad JSON)
 * throws, and the caller falls back to the user's own reels.
 */
object ReelsFeedClient {
    /** Videos requested per Worker page. */
    const val PAGE_SIZE = 20

    /** WorkerRouter service key: "Uploads, deletes, reels media". */
    private const val SERVICE = "storage"

    data class Page(val posts: List<Post>, val hasMore: Boolean)

    // The Worker gives each upstream provider an 8s timeout and tries up to 5
    // in sequence, so a cold (uncached) feed can legitimately take ~40s.
    private val http by lazy {
        OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()
    }

    /**
     * Fetches one feed page. [page] is 1-based. Throws on any Worker/network
     * failure or on a `success: false` answer — the caller treats that as
     * "show the user reels only".
     */
    suspend fun fetchPage(
        query: String = "",
        page: Int = 1,
        limit: Int = PAGE_SIZE,
        providers: List<String> = emptyList()
    ): Page = withContext(Dispatchers.IO) {
        val fallback = WorkerRouter.primary.value.ifBlank { WorkerRouter.CANONICAL_PRIMARY }
        val safeLimit = limit.coerceIn(1, 50)
        val response = WorkerRouter.execute(SERVICE, http, fallback) { base ->
            val url = StringBuilder("$base/reels/feed?page=${page.coerceAtLeast(1)}&limit=$safeLimit")
            if (query.isNotBlank()) url.append("&q=").append(URLEncoder.encode(query, "UTF-8"))
            if (providers.isNotEmpty()) {
                url.append("&provider=").append(providers.joinToString(",") { URLEncoder.encode(it, "UTF-8") })
            }
            Request.Builder().url(url.toString()).get().build()
        }
        response.use { r ->
            val body = r.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
            WorkerHealth.normalize(r.code, json)
            if (!r.isSuccessful) error(WorkerHealth.friendly(json.optString("error")).ifBlank { "Reels feed HTTP ${r.code}" })
            if (!json.optBoolean("success", false)) error(WorkerHealth.friendly(json.optString("error")).ifBlank { "Reels feed failed" })
            val videos = json.optJSONArray("videos")
            val posts = (0 until (videos?.length() ?: 0)).mapNotNull { i ->
                videos?.optJSONObject(i)?.let { toPost(it) }
            }
            Page(posts, posts.size >= safeLimit)
        }
    }

    /**
     * Maps one normalized Worker video onto a [Post] the Reels UI can play.
     * Returns null for items without a usable id or video URL. The id is
     * namespaced (`online:pexels:123`) so it can never collide with a
     * Firestore post id — like/comment writes for such ids are safe no-ops
     * ([com.ebchat.ui.ChatViewModel.reactToPost] checks `doc.exists()` first).
     * `timestamp` stays 0: online reels keep Worker (popularity) order and are
     * appended after the user's own reels instead of joining the date sort.
     */
    fun toPost(v: JSONObject): Post? {
        val id = v.optString("id").trim()
        val videoUrl = v.optString("videoUrl").trim()
        if (id.isEmpty() || videoUrl.isEmpty()) return null
        val tagsJson = v.optJSONArray("tags")
        return Post(
            id = "online:$id",
            senderName = v.optString("author").trim(),
            title = v.optString("title").trim(),
            videoUrl = videoUrl,
            thumbnailUrl = v.optString("thumbnailUrl").trim(),
            sourceUrl = v.optString("sourceUrl").trim(),
            providerName = v.optString("providerName").trim().ifBlank { v.optString("provider").trim() },
            tags = (0 until (tagsJson?.length() ?: 0)).mapNotNull { tagsJson?.optString(it)?.trim()?.takeIf { it.isNotEmpty() } },
            isReel = true
        )
    }
}
