package com.ebchat.video

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Shared Media3 playback + cache for reels.
 *
 * v7.1 Phase C (Online Reels):
 * - Cache is a single [SimpleCache] + LRU evictor, **250 MB** (admin default).
 * - Cache key is a stable id (`provider:id` for online reels, the URL
 *   otherwise) — never a signed/expiring URL, because Coverr's signed URLs
 *   expire and Pexels/Pixabay URLs can change. The key travels as the
 *   [MediaItem.mediaId]; [CacheDataSource] is told to use it.
 * - Player pool holds at most **2** ExoPlayers (current + next). A third
 *   owner evicts the least-recently-used player.
 * - [evictCacheKey] removes a watched video from the cache immediately, so
 *   only the current + preloaded next videos stay cached.
 */
@androidx.media3.common.util.UnstableApi
object VideoPlayerManager {
    private const val CACHE_BYTES = 250L * 1024L * 1024L
    private const val PRELOAD_BYTES = 3L * 1024L * 1024L
    private const val MAX_PLAYERS = 2
    private var cache: SimpleCache? = null
    private var cacheFactory: CacheDataSource.Factory? = null
    private val players = LinkedHashMap<String, ExoPlayer>()
    private val playerUrls = mutableMapOf<String, String>()
    private val executor = Executors.newSingleThreadExecutor()
    private val preloading = Collections.synchronizedSet(mutableSetOf<String>())

    @Synchronized
    private fun ensureCache(context: Context) {
        if (cache != null) return
        val app = context.applicationContext
        val database = StandaloneDatabaseProvider(app)
        val simpleCache = SimpleCache(File(app.cacheDir, "media3_reel_cache"), LeastRecentlyUsedCacheEvictor(CACHE_BYTES), database)
        cache = simpleCache
        val upstream = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000).setReadTimeoutMs(25_000)
        cacheFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { dataSpec -> dataSpec.key ?: dataSpec.uri.toString() }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    @Synchronized
    private fun playerFor(context: Context, ownerId: String): ExoPlayer {
        ensureCache(context)
        players[ownerId]?.let { return it }
        while (players.size >= MAX_PLAYERS) {
            val eldest = players.keys.firstOrNull { it != ownerId } ?: break
            players.remove(eldest)?.release()
            playerUrls.remove(eldest)
        }
        val app = context.applicationContext
        return ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory!!))
            .build()
            .also {
                it.repeatMode = Player.REPEAT_MODE_ONE
                players[ownerId] = it
            }
    }

    @Synchronized
    fun acquire(context: Context, ownerId: String, url: String, play: Boolean, sound: Boolean = true, cacheKey: String? = null): ExoPlayer {
        val exo = playerFor(context, ownerId)
        if (playerUrls[ownerId] != url) {
            playerUrls[ownerId] = url
            val uri = if (url.startsWith("/")) Uri.fromFile(File(url)) else Uri.parse(url)
            val item = MediaItem.Builder().setUri(uri).setMediaId(cacheKey ?: url).build()
            exo.setMediaItem(item)
            exo.prepare()
        } else if (exo.playerError != null || exo.playbackState == Player.STATE_IDLE) {
            // A previous network error leaves the player idle; retry instead of staying blank.
            exo.prepare()
        }
        exo.volume = if (sound) 1f else 0f
        exo.playWhenReady = play
        return exo
    }

    @Synchronized
    fun pause(ownerId: String? = null) {
        if (ownerId == null) players.values.forEach { it.playWhenReady = false }
        else players[ownerId]?.playWhenReady = false
    }

    @Synchronized
    fun detach(ownerId: String) {
        players[ownerId]?.playWhenReady = false
    }

    fun preload(context: Context, urls: List<String>) {
        preloadWithKeys(context, urls.map { it to null })
    }

    /**
     * Preloads the next videos through the cache (never on the UI thread).
     * Each pair is (videoUrl, cacheKey) — the cache key is the stable
     * `provider:id`, so a preloaded entry is found again at playback time
     * even if the signed URL has changed.
     */
    fun preloadWithKeys(context: Context, items: List<Pair<String, String?>>) {
        ensureCache(context)
        items.filter { it.first.startsWith("http") }.distinctBy { it.second ?: it.first }.forEach { (url, key) ->
            val dedupe = key ?: url
            if (!preloading.add(dedupe)) return@forEach
            executor.execute {
                try {
                    val dataSource = cacheFactory?.createDataSource() ?: return@execute
                    val spec = DataSpec.Builder().setUri(url).setKey(key).setPosition(0).setLength(PRELOAD_BYTES).build()
                    CacheWriter(dataSource, spec, null, null).cache()
                } catch (_: Exception) {
                } finally {
                    preloading.remove(dedupe)
                }
            }
        }
    }

    /** Removes one watched video from the cache immediately (no-op if absent). */
    fun evictCacheKey(key: String) {
        executor.execute {
            try { cache?.removeResource(key) } catch (_: Exception) { }
        }
    }

    @Synchronized
    fun release() {
        players.values.forEach { runCatching { it.release() } }
        players.clear(); playerUrls.clear()
        cache?.release(); cache = null; cacheFactory = null
    }
}
