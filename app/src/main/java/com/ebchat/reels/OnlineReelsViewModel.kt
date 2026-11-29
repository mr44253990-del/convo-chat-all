package com.ebchat.reels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ebchat.data.AppDatabase
import com.ebchat.video.VideoPlayerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Random

/**
 * v7.1 Phase C — Online Reels feed state.
 *
 * - Endless feed: random topic + random page per batch, client-side shuffle,
 *   `seenIds` kept 7 days so a video is not shown twice.
 * - Like: local only (Room). No like count is ever shown or sent anywhere —
 *   the UI shows only whether *you* liked it.
 * - Share: the provider's page URL (attribution terms), never the raw MP4.
 * - Seen videos are evicted from the Media3 cache immediately once swiped
 *   past (only the current + preloaded next 1–2 stay cached).
 */
class OnlineReelsViewModel(application: Application) : AndroidViewModel(application) {

    data class UiState(
        val items: List<OnlineReel> = emptyList(),
        val loading: Boolean = false,
        val loadingMore: Boolean = false,
        val error: String? = null,
        /** Last Worker attempt report, so the UI can say which provider/key is missing. */
        val attempted: List<ReelsRepository.ProviderAttempt> = emptyList(),
        val likedKeys: Set<String> = emptySet(),
        val currentIndex: Int = 0
    )

    private val dao = AppDatabase.getDatabase(application).cacheDao()
    private val _state = MutableStateFlow(UiState(loading = true))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var config: OnlineReelsConfig = OnlineReelsConfig.defaults()
    private var workerUrl: String = ""
    private var repository: ReelsRepository? = null
    private var startedFor: String? = null
    private var seenKeys: Set<String> = emptySet()
    private val random = Random()
    private var loadInFlight = false

    /** (Re)starts the feed when the admin config or worker URL changes. */
    fun start(config: OnlineReelsConfig, workerBaseUrl: String) {
        val key = config.toJson() + "|" + workerBaseUrl
        if (key == startedFor) return
        startedFor = key
        this.config = config
        this.workerUrl = workerBaseUrl
        this.repository = ReelsRepository(workerBaseUrl)
        _state.value = UiState(loading = true)
        viewModelScope.launch(Dispatchers.IO) {
            pruneSeen()
            seenKeys = dao.getRecentSeen(System.currentTimeMillis() - ReelsFeedPlanner.SEEN_TTL_MS)
                .map { "${it.provider}:${it.videoId}" }.toSet()
            val liked = dao.getReelLikes().map { "${it.provider}:${it.videoId}" }.toSet()
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(likedKeys = liked)
            }
            loadBatch(first = true)
        }
    }

    fun retry() {
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch(Dispatchers.IO) { loadBatch(first = true) }
    }

    fun loadMore() {
        if (loadInFlight) return
        viewModelScope.launch(Dispatchers.IO) { loadBatch(first = false) }
    }

    private suspend fun loadBatch(first: Boolean) {
        if (loadInFlight) return
        loadInFlight = true
        try {
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(
                    loading = first && _state.value.items.isEmpty(),
                    loadingMore = !first
                )
            }
            val repo = repository ?: return
            val providers = config.enabledProviders
            if (providers.isEmpty()) {
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        loading = false, loadingMore = false,
                        error = "Online Reels is on, but no provider is enabled. Ask the admin to enable one."
                    )
                }
                return
            }
            val ordered = ReelsFeedPlanner.weightedOrder(providers, random)
            val provider = ordered.firstOrNull() ?: providers.first()
            val topic = ReelsFeedPlanner.pickTopic(provider, random)
            val page = ReelsFeedPlanner.pickPage(random)
            // Ask the Worker for the weighted pick first; it falls back in
            // fallbackOrder on 429/5xx, so one call can still serve a batch.
            val wanted = (listOf(provider) + providers.filter { it.key != provider.key })
                .distinctBy { it.key }
            val result = withContext(Dispatchers.IO) { repo.fetchPage(wanted, topic, page) }
            val alreadyHave = _state.value.items.map { it.key }.toSet()
            val fresh = ReelsFeedPlanner.filterFeed(
                ReelsFeedPlanner.shuffleFeed(result.items, random),
                seenKeys, alreadyHave, provider.maxDurationSec
            )
            withContext(Dispatchers.Main) {
                val current = _state.value
                val merged = if (first) fresh else current.items + fresh
                _state.value = current.copy(
                    items = merged,
                    loading = false,
                    loadingMore = false,
                    attempted = result.attempted,
                    error = when {
                        merged.isNotEmpty() -> null
                        result.error != null -> result.error
                        else -> "No reels videos right now."
                    }
                )
            }
        } finally {
            loadInFlight = false
        }
    }

    /** Called when the pager settles on [index]: marks it seen, evicts the video just left. */
    fun onPageChanged(index: Int, previousKey: String?) {
        val items = _state.value.items
        if (index !in items.indices) return
        val reel = items[index]
        _state.value = _state.value.copy(currentIndex = index)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                dao.insertReelSeen(
                    com.ebchat.data.ReelSeen(reel.provider, reel.id, System.currentTimeMillis())
                )
            } catch (_: Exception) { }
            seenKeys = seenKeys + reel.key
        }
        // The video just swiped past leaves the cache immediately; only the
        // current + preloaded next videos stay cached (plan §4.2).
        if (previousKey != null && previousKey != reel.key && config.deleteSeenVideos) {
            VideoPlayerManager.evictCacheKey(previousKey)
        }
        // Preload the next 1–2 videos (cache key = provider:id, never the URL —
        // Coverr's signed URLs expire, Pexels/Pixabay URLs can change).
        val next = (1..config.preloadNext.coerceIn(0, 2)).mapNotNull { offset ->
            items.getOrNull(index + offset)
        }
        if (next.isNotEmpty()) {
            VideoPlayerManager.preloadWithKeys(
                getApplication(),
                next.map { it.videoUrl to it.key }
            )
        }
        if (ReelsFeedPlanner.shouldLoadMore(index, items.size)) loadMore()
    }

    /** Local-only like. No count is shown anywhere and nothing is uploaded. */
    fun toggleLike(reel: OnlineReel) {
        val key = reel.key
        val liked = key in _state.value.likedKeys
        _state.value = _state.value.copy(
            likedKeys = if (liked) _state.value.likedKeys - key else _state.value.likedKeys + key
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (liked) dao.deleteReelLike(reel.provider, reel.id)
                else dao.insertReelLike(
                    com.ebchat.data.ReelLike(reel.provider, reel.id, System.currentTimeMillis(), reel.pageUrl, reel.title)
                )
            } catch (_: Exception) {
                // Roll the UI flag back if the local write failed.
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        likedKeys = if (liked) _state.value.likedKeys + key else _state.value.likedKeys - key
                    )
                }
            }
        }
    }

    fun shareText(reel: OnlineReel): String {
        val credit = reel.attributionText.ifBlank { "Video" }
        return "${reel.title.ifBlank { credit }}\n${reel.shareUrl}\n$credit (${reel.attributionUrl})"
    }

    private suspend fun pruneSeen() {
        try {
            dao.pruneReelSeenOlderThan(System.currentTimeMillis() - ReelsFeedPlanner.SEEN_TTL_MS)
        } catch (_: Exception) { }
    }

    override fun onCleared() {
        VideoPlayerManager.release()
        super.onCleared()
    }
}
