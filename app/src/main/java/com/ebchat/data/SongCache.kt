package com.ebchat.data

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Offline song cache (v7.2). Songs that have been played — or explicitly saved — are kept
 * on the phone in a Media3 [SimpleCache] (same pattern as the reels cache in
 * VideoPlayerManager, but a separate directory and database so the two never share
 * state), and play back from it without re-downloading, even offline.
 *
 * - Directory: <cacheDir>/media3_song_cache. The cache index lives in the shared
 *   default Media3 database (same as the reels cache); only this directory is ever deleted.
 *   cacheDir survives app restarts; Android may purge it under storage pressure and the
 *   admin panel can clear it — either way the UI never claims a track is cached unless
 *   [isCached] really finds the whole file in the cache right now.
 * - Cap: 200 MB total, least-recently-used eviction; a single track larger than 150 MB
 *   is never downloaded. Live radio is never downloaded either: it has no finite
 *   length, so the HEAD / ranged-GET probe in [download] refuses it.
 * - A track counts as cached only when the cache holds at least as many bytes as the
 *   track's known content length — a half-played preview is honestly "not saved yet".
 *   Playing a track to the end also fills the cache (ExoPlayer caches what it plays),
 *   so [isCached] turns true after a full listen even without an explicit download.
 */
@UnstableApi
object SongCache {
    private const val CACHE_DIR_NAME = "media3_song_cache"
    private const val PREFS_NAME = "song_cache_lengths"
    // NOTE: Media3 1.5.1 StandaloneDatabaseProvider takes only a Context, so the song
    // cache shares the default "exoplayer.db" index with the reels cache (different
    // cache dirs and different URL keys, so the two never collide). clearAll() therefore
    // deletes only this cache's directory and never the shared database file.
    private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L
    private const val MAX_SINGLE_FILE_BYTES = 150L * 1024L * 1024L
    private const val USER_AGENT = "ConvoChat/7.0 (Android)"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloading = Collections.synchronizedSet(mutableSetOf<String>())
    private val _downloadingUrls = MutableStateFlow(emptySet<String>())
    /** URLs with a full download in flight right now — the UI shows "Saving…" for these. */
    val downloadingUrls: StateFlow<Set<String>> = _downloadingUrls

    private var cache: SimpleCache? = null
    private var factory: CacheDataSource.Factory? = null

    private val headHttp by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }

    @Synchronized
    private fun getCache(context: Context): SimpleCache? {
        cache?.let { return it }
        val app = context.applicationContext
        val dir = File(app.cacheDir, CACHE_DIR_NAME)
        val built = runCatching {
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), StandaloneDatabaseProvider(app))
        }.getOrNull() ?: runCatching {
            // A corrupt cache index must not disable caching forever: drop it and retry once.
            dir.deleteRecursively()
            SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), StandaloneDatabaseProvider(app))
        }.getOrNull()
        cache = built
        return built
    }

    /** Cache-backed data source factory for ExoPlayer (same shape as VideoPlayerManager). */
    @Synchronized
    fun cacheDataSourceFactory(context: Context): CacheDataSource.Factory? {
        factory?.let { return it }
        val simpleCache = getCache(context) ?: return null
        val upstream = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(25_000)
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { it.uri.toString() }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { factory = it }
    }

    /** True only when the whole track is in the cache right now (never a stale claim). */
    fun isCached(context: Context, url: String): Boolean {
        if (!url.startsWith("http")) return false
        val simpleCache = getCache(context) ?: return false
        // The length is the one recorded when the track was probed/downloaded (see
        // knownLength): without a known total, "fully cached" cannot be claimed honestly.
        val length = recordedLength(context, url) ?: return false
        val cached = runCatching { simpleCache.getCachedSpans(url).sumOf { it.length } }.getOrNull() ?: return false
        return cached >= length
    }

    /** Bytes the song cache currently occupies on the device (0 when it never started). */
    fun usedBytes(context: Context): Long =
        runCatching { getCache(context)?.cacheSpace ?: 0L }.getOrDefault(0L)

    /**
     * Download the whole track into the cache (no-op when it is already fully cached).
     * Returns true only when the full file is in the cache afterwards. Refuses live
     * streams (no finite length), tracks over [MAX_SINGLE_FILE_BYTES], and non-HTTP URLs.
     */
    suspend fun download(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
        if (!url.startsWith("http")) return@withContext false
        val app = context.applicationContext
        if (isCached(app, url)) return@withContext true
        if (!downloading.add(url)) return@withContext false // a download is already running
        markDownloading(url, true)
        try {
            val length = knownLength(app, url) ?: return@withContext false
            if (length > MAX_SINGLE_FILE_BYTES) return@withContext false
            val dataSourceFactory = cacheDataSourceFactory(app) ?: return@withContext false
            val spec = DataSpec.Builder().setUri(url).setPosition(0).setLength(length).build()
            CacheWriter(dataSourceFactory.createDataSource(), spec, null, null).cache()
            isCached(app, url)
        } catch (_: Exception) {
            false
        } finally {
            downloading.remove(url)
            markDownloading(url, false)
        }
    }

    /** Fire-and-forget [download] for playback-time auto-caching. */
    fun downloadAsync(context: Context, url: String) {
        if (!url.startsWith("http")) return
        scope.launch { download(context, url) }
    }

    /** Forget one track (its bytes are freed for other songs). */
    fun evict(context: Context, url: String): Boolean {
        val c = getCache(context) ?: return false
        // removeResource returns Unit in Media3 1.5.1: true means "no error", not "was present".
        return runCatching { c.removeResource(url); true }.getOrDefault(false)
    }

    /** Drop every cached song and the cache index. Playback rebuilds the cache lazily. */
    @Synchronized
    fun clearAll(context: Context) {
        runCatching { cache?.release() }
        cache = null
        factory = null
        val app = context.applicationContext
        // Only this cache's directory: the index database is shared with the reels
        // cache (same default StandaloneDatabaseProvider), so it must NOT be deleted.
        runCatching { File(app.cacheDir, CACHE_DIR_NAME).deleteRecursively() }
        // The recorded lengths belong to the deleted bytes: drop them too, so a
        // re-downloaded track is measured honestly from scratch.
        runCatching {
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    private fun markDownloading(url: String, on: Boolean) {
        _downloadingUrls.value = if (on) _downloadingUrls.value + url else _downloadingUrls.value - url
    }

    /** Length the cache already knows (e.g. after a full play), else a cheap HEAD probe. */
    private fun knownLength(context: Context, url: String): Long? {
        recordedLength(context, url)?.let { return it }
        return probeLength(url)?.also { recordLength(context, url, it) }
    }

    /**
     * Known total lengths, kept in SharedPreferences (url -> bytes). Media3's content
     * metadata API is not used for this: the length recorded at probe/download time is
     * the only total the app can honestly compare cached bytes against.
     */
    private fun recordedLength(context: Context, url: String): Long? {
        val v = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(url, -1L)
        return if (v > 0) v else null
    }

    private fun recordLength(context: Context, url: String, length: Long) {
        if (length <= 0) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong(url, length).apply()
    }

    /**
     * Finite length of a remote file, or null when it cannot be known (live stream,
     * chunked response, HTML error page). HEAD first; a ranged GET fallback for hosts
     * that reject HEAD. Never reads a body, so this costs one tiny request.
     */
    private fun probeLength(url: String): Long? {
        runCatching {
            headHttp.newCall(Request.Builder().url(url).head().header("User-Agent", USER_AGENT).build())
                .execute().use { response ->
                    if (response.isSuccessful && !isHtml(response.header("Content-Type"))) {
                        response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }?.let { return it }
                    }
                }
        }
        return runCatching {
            headHttp.newCall(
                Request.Builder().url(url).header("Range", "bytes=0-0").header("User-Agent", USER_AGENT).build()
            ).execute().use { response ->
                if (!response.isSuccessful || isHtml(response.header("Content-Type"))) return null
                response.header("Content-Range")?.substringAfter("/", "")?.toLongOrNull()?.takeIf { it > 0 }
                    ?: response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            }
        }.getOrNull()
    }

    private fun isHtml(contentType: String?): Boolean =
        contentType?.lowercase()?.startsWith("text/html") == true
}
