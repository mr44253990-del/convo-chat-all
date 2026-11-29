package com.ebchat.data

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** One playable item from the audio library (a song preview, a full track or a radio station). */
data class AudioTrack(
    val id: String = "",
    val title: String = "",
    val artist: String = "",
    val url: String = "",
    val artwork: String = "",
    /** "audius" | "itunes" | "radio" | "deezer" | "openverse" | "jamendo" | "freesound" | "fma" */
    val source: String = "",
    val durationSec: Int = 0
)

/** Outcome of querying one provider. `error` is null on success; `skipped` means the
 * provider was not queried at all (key/client-id not configured by the admin). */
data class ProviderResult(
    val source: String,
    val tracks: List<AudioTrack> = emptyList(),
    val error: String? = null,
    val skipped: Boolean = false
) {
    val ok: Boolean get() = error == null && !skipped
}

/**
 * Audio library (v7.0). Free catalogues, in two groups:
 *
 * No key needed:
 *  - Audius        — full tracks from independent artists (needs only an app name)
 *  - iTunes Search — 30-second previews of commercial songs
 *  - Deezer        — 30-second previews of a very large commercial catalogue
 *  - Radio Browser — live radio stations from around the world
 *  - Openverse     — openly licensed music and sounds (Freesound, Jamendo, Wikimedia…)
 *  - Free Music Archive (FMA) — free / Creative Commons tracks, reached through the
 *    public archive.org mirror of the FMA collection (no key). FMA's own API needs a
 *    key, so the library never calls it directly.
 *
 * Free key / client id, entered by the admin in config only (never hardcoded, never in git):
 *  - Jamendo   — full indie tracks; needs the free client id from devportal.jamendo.com
 *  - Freesound — sound effects, loops and clips; needs the free API key from freesound.org
 *
 * Nothing is uploaded: a post or story only stores the stream address and the track details.
 * Search behaviour: [searchAll] queries every enabled provider in parallel, merges the
 * results, dedupes by (title, artist) ignoring case/whitespace, and never lets one
 * provider's failure fail the whole search — see [searchAllDetailed] for per-provider
 * errors. Results are cached in memory per (sources, query) for 5 minutes.
 */
object AudioLibraryApi {
    private val http by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() }
    private val radioHosts = listOf("https://de1.api.radio-browser.info", "https://nl1.api.radio-browser.info", "https://at1.api.radio-browser.info")

    /** All provider ids the library knows about. */
    val allSources: List<String> = listOf("audius", "itunes", "deezer", "radio", "openverse", "fma", "jamendo", "freesound")

    /** Providers that work with no key at all. */
    val noKeySources: List<String> = listOf("audius", "itunes", "deezer", "radio", "openverse", "fma")

    /** Providers that need a free key / client id from the admin config before they answer. */
    val keyedSources: List<String> = listOf("jamendo", "freesound")

    fun providerLabel(source: String): String = when (source) {
        "audius" -> "Audius"; "itunes" -> "iTunes"; "deezer" -> "Deezer"; "radio" -> "Radio Browser"
        "openverse" -> "Openverse"; "fma" -> "Free Music Archive"; "jamendo" -> "Jamendo"; "freesound" -> "Freesound"
        else -> source.replaceFirstChar { it.uppercase() }
    }

    /** True when [source] needs a free key/client id configured before it can answer. */
    fun isKeyedProvider(source: String): Boolean = source in keyedSources

    // ---- In-memory cache: (sorted sources + normalised query) -> (fetchedAtMillis, tracks) ----
    // 5-minute TTL; capped at 20 entries (oldest evicted first). In-memory only, so nothing
    // stale survives an app restart and no search history is ever written to disk by this cache.
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private const val CACHE_MAX_ENTRIES = 20
    private val cache = object : LinkedHashMap<String, Pair<Long, List<AudioTrack>>>(CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<AudioTrack>>>): Boolean = size > CACHE_MAX_ENTRIES
    }
    private fun cacheKey(sources: List<String>, query: String): String =
        sources.sorted().joinToString(",") + "|" + query.trim().lowercase()

    private fun cached(sources: List<String>, query: String): List<AudioTrack>? = synchronized(cache) {
        val entry = cache[cacheKey(sources, query)] ?: return null
        if (System.currentTimeMillis() - entry.first > CACHE_TTL_MS) { cache.remove(cacheKey(sources, query)); null } else entry.second
    }

    private fun storeInCache(sources: List<String>, query: String, tracks: List<AudioTrack>) = synchronized(cache) {
        cache[cacheKey(sources, query)] = System.currentTimeMillis() to tracks
    }

    /** For tests / manual refresh: drop every cached search result. */
    fun clearCache() = synchronized(cache) { cache.clear() }

    private fun get(url: String): String? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", "ConvoChat/7.0 (Android)").header("Accept", "application/json").build()).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }.getOrNull()

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    suspend fun search(source: String, query: String, config: FlagshipConfig): List<AudioTrack> = withContext(Dispatchers.IO) {
        when (source) {
            "audius" -> audius(query.trim(), config)
            "itunes" -> itunes(query.trim(), config)
            "radio" -> radio(query.trim())
            "deezer" -> deezer(query.trim())
            "openverse" -> openverse(query.trim())
            "fma" -> fma(query.trim())
            "jamendo" -> jamendo(query.trim(), config)
            "freesound" -> freesound(query.trim(), config)
            else -> emptyList()
        }
    }

    /**
     * Query every provider in [sources] in parallel and return one result per provider.
     * A provider that throws, times out or returns nothing usable reports its error in
     * [ProviderResult.error] instead of failing the whole search; a keyed provider with
     * no key configured reports [ProviderResult.skipped] = true. Callers that only need
     * tracks should use [searchAll].
     */
    suspend fun searchAllDetailed(sources: List<String>, query: String, config: FlagshipConfig): List<ProviderResult> = coroutineScope {
        sources.distinct().map { source ->
            async {
                when {
                    source == "jamendo" && config.audioJamendoClientId.isBlank() ->
                        ProviderResult(source, skipped = true, error = "Jamendo client id not configured")
                    source == "freesound" && config.audioFreesoundKey.isBlank() ->
                        ProviderResult(source, skipped = true, error = "Freesound API key not configured")
                    else -> runCatching { ProviderResult(source, tracks = search(source, query, config).take(12)) }
                        .getOrElse { ProviderResult(source, error = it.message?.take(120) ?: "Request failed") }
                }
            }
        }.map { it.await() }
    }

    /**
     * Every enabled catalogue at once: all providers in parallel, merged, deduped by
     * (title, artist) ignoring case and surrounding whitespace, interleaved so each
     * service gets its share of the list. One provider failing never empties the result
     * — its tracks are simply missing. Results are cached in memory for 5 minutes.
     */
    suspend fun searchAll(sources: List<String>, query: String, config: FlagshipConfig): List<AudioTrack> {
        cached(sources, query)?.let { return it }
        val perProvider = searchAllDetailed(sources, query, config)
        val lists = perProvider.map { it.tracks }
        val out = ArrayList<AudioTrack>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) lists.forEach { list -> list.getOrNull(i)?.let(out::add) }
        val deduped = out.distinctBy { it.title.trim().lowercase() to it.artist.trim().lowercase() }
        storeInCache(sources, query, deduped)
        return deduped
    }

    /** Deezer: 30-second previews of a very large commercial catalogue (no key). */
    private fun deezer(query: String): List<AudioTrack> {
        val url = if (query.isBlank()) "https://api.deezer.com/chart/0/tracks?limit=30" else "https://api.deezer.com/search?q=${enc(query)}&limit=30"
        val data = get(url)?.let { runCatching { JSONObject(it).optJSONArray("data") }.getOrNull() } ?: return emptyList()
        return List(data.length()) { i ->
            val t = data.getJSONObject(i)
            AudioTrack(
                id = "deezer_" + t.optLong("id"), title = t.optString("title"), artist = t.optJSONObject("artist")?.optString("name").orEmpty(),
                url = t.optString("preview"), artwork = t.optJSONObject("album")?.optString("cover_medium").orEmpty(), source = "deezer", durationSec = 30
            )
        }.filter { it.url.startsWith("http") && it.title.isNotBlank() }
    }

    /** Openverse: openly licensed music and sounds (Freesound, Jamendo, Wikimedia…), no key. */
    private fun openverse(query: String): List<AudioTrack> {
        val results = get("https://api.openverse.org/v1/audio/?q=${enc(query.ifBlank { "music" })}&page_size=20")
            ?.let { runCatching { JSONObject(it).optJSONArray("results") }.getOrNull() } ?: return emptyList()
        return List(results.length()) { i ->
            val t = results.getJSONObject(i)
            AudioTrack(
                id = "openverse_" + t.optString("id"), title = t.optString("title"), artist = t.optString("creator"),
                url = t.optString("url"), artwork = t.optString("thumbnail").takeIf { it.startsWith("http") }.orEmpty(), source = "openverse",
                durationSec = (t.optLong("duration") / 1000L).toInt()
            )
        }.filter { it.url.startsWith("https://") && it.title.isNotBlank() }
    }

    /**
     * Free Music Archive, no key: the FMA collection mirrored on archive.org.
     * Step 1 — archive.org advanced search over collection:freemusicarchive (title/creator).
     * Step 2 — metadata for the first few identifiers, in parallel, to find a playable
     * MP3 file (stream URL: https://archive.org/download/<id>/<file>). Returns empty
     * when archive.org is unreachable or no MP3 is listed — never throws.
     */
    private suspend fun fma(query: String): List<AudioTrack> = withContext(Dispatchers.IO) {
        val q = query.ifBlank { "music" }
        val searchUrl = "https://archive.org/advancedsearch.php?q=" +
            enc("collection:(freemusicarchive) AND (title:($q) OR creator:($q))") +
            "&fl[]=identifier&fl[]=title&fl[]=creator&rows=10&page=1&output=json"
        val docs = get(searchUrl)?.let { runCatching { JSONObject(it).optJSONObject("response")?.optJSONArray("docs") }.getOrNull() }
            ?: return@withContext emptyList()
        val ids = List(docs.length()) { i -> docs.getJSONObject(i).optString("identifier") }.filter { it.isNotBlank() }
        if (ids.isEmpty()) return@withContext emptyList()
        coroutineScope {
            ids.map { id ->
                async(Dispatchers.IO) {
                    val meta = get("https://archive.org/metadata/${enc(id)}") ?: return@async null
                    val root = runCatching { JSONObject(meta) }.getOrNull() ?: return@async null
                    val metadata = root.optJSONObject("metadata")
                    val files = root.optJSONArray("files") ?: return@async null
                    var mp3: String? = null
                    for (j in 0 until files.length()) {
                        val f = files.getJSONObject(j)
                        val name = f.optString("name")
                        if (name.endsWith(".mp3", ignoreCase = true) && (f.optString("format").contains("MP3", ignoreCase = true) || mp3 == null)) {
                            if (mp3 == null) mp3 = name
                            if (f.optString("format").contains("MP3", ignoreCase = true)) { mp3 = name; break }
                        }
                    }
                    val file = mp3 ?: return@async null
                    val title = metadata?.optString("title").orEmpty().ifBlank { id }
                    AudioTrack(
                        id = "fma_$id", title = title, artist = metadata?.optString("creator").orEmpty(),
                        url = "https://archive.org/download/${enc(id)}/${enc(file)}",
                        artwork = "", source = "fma", durationSec = 0 // archive.org metadata has no single duration field here
                    )
                }
            }.mapNotNull { runCatching { it.await() }.getOrNull() }
                .filter { it.url.startsWith("https://") && it.title.isNotBlank() }
        }
    }

    /** Freesound: sound effects, loops and music clips. Needs the free API key the admin enters. */
    private fun freesound(query: String, config: FlagshipConfig): List<AudioTrack> {
        val key = config.audioFreesoundKey.trim()
        if (key.isBlank()) return emptyList()
        val results = get("https://freesound.org/apiv2/search/text/?query=${enc(query.ifBlank { "music loop" })}&fields=id,name,username,previews,duration,images&page_size=25&token=${enc(key)}")
            ?.let { runCatching { JSONObject(it).optJSONArray("results") }.getOrNull() } ?: return emptyList()
        return List(results.length()) { i ->
            val t = results.getJSONObject(i)
            AudioTrack(
                id = "freesound_" + t.optLong("id"), title = t.optString("name"), artist = t.optString("username"),
                url = t.optJSONObject("previews")?.optString("preview-hq-mp3").orEmpty(),
                artwork = t.optJSONObject("images")?.optString("waveform_m").orEmpty(), source = "freesound", durationSec = t.optDouble("duration", 0.0).toInt()
            )
        }.filter { it.url.startsWith("http") && it.title.isNotBlank() }
    }

    /** Jamendo: full tracks by independent artists. Needs the free client id the admin enters. */
    private fun jamendo(query: String, config: FlagshipConfig): List<AudioTrack> {
        val id = config.audioJamendoClientId.trim()
        if (id.isBlank()) return emptyList()
        val search = if (query.isBlank()) "&order=popularity_week" else "&search=${enc(query)}"
        val results = get("https://api.jamendo.com/v3.0/tracks/?client_id=${enc(id)}&format=json&limit=30&audioformat=mp32$search")
            ?.let { runCatching { JSONObject(it).optJSONArray("results") }.getOrNull() } ?: return emptyList()
        return List(results.length()) { i ->
            val t = results.getJSONObject(i)
            AudioTrack(
                id = "jamendo_" + t.optString("id"), title = t.optString("name"), artist = t.optString("artist_name"),
                url = t.optString("audio"), artwork = t.optString("image"), source = "jamendo", durationSec = t.optInt("duration")
            )
        }.filter { it.url.startsWith("http") && it.title.isNotBlank() }
    }

    private fun audius(query: String, config: FlagshipConfig): List<AudioTrack> {
        val host = config.audioAudiusHost.trim().trimEnd('/').ifBlank { "https://discoveryprovider.audius.co" }
        val app = enc(config.audioAudiusAppName.ifBlank { "ConvoChat" })
        val url = if (query.isBlank()) "$host/v1/tracks/trending?app_name=$app&limit=30" else "$host/v1/tracks/search?query=${enc(query)}&app_name=$app&limit=30"
        val data = get(url)?.let { runCatching { JSONObject(it).optJSONArray("data") }.getOrNull() } ?: return emptyList()
        return List(data.length()) { i ->
            val t = data.getJSONObject(i)
            val id = t.optString("id")
            AudioTrack(
                id = "audius_$id", title = t.optString("title"), artist = t.optJSONObject("user")?.optString("name").orEmpty(),
                url = "$host/v1/tracks/$id/stream?app_name=$app",
                artwork = t.optJSONObject("artwork")?.let { a -> a.optString("150x150").ifBlank { a.optString("480x480") } }.orEmpty(),
                source = "audius", durationSec = t.optInt("duration")
            )
        }.filter { it.title.isNotBlank() && it.id != "audius_" }
    }

    private fun itunes(query: String, config: FlagshipConfig): List<AudioTrack> {
        val country = config.audioItunesCountry.trim().uppercase().takeIf { it.length == 2 } ?: "US"
        val term = enc(query.ifBlank { "top hits" })
        val results = get("https://itunes.apple.com/search?term=$term&media=music&entity=song&limit=30&country=$country")
            ?.let { runCatching { JSONObject(it).optJSONArray("results") }.getOrNull() } ?: return emptyList()
        return List(results.length()) { i ->
            val t = results.getJSONObject(i)
            AudioTrack(
                id = "itunes_" + t.optLong("trackId"), title = t.optString("trackName"), artist = t.optString("artistName"),
                url = t.optString("previewUrl"), artwork = t.optString("artworkUrl100"), source = "itunes", durationSec = 30
            )
        }.filter { it.url.startsWith("http") && it.title.isNotBlank() }
    }

    private fun radio(query: String): List<AudioTrack> {
        val path = if (query.isBlank()) "/json/stations/search?limit=30&hidebroken=true&order=clickcount&reverse=true&countrycode=BD"
        else "/json/stations/search?name=${enc(query)}&limit=30&hidebroken=true&order=clickcount&reverse=true"
        for (host in radioHosts) {
            val body = get(host + path) ?: continue
            val array = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val list = List(array.length()) { i ->
                val s = array.getJSONObject(i)
                AudioTrack(
                    id = "radio_" + s.optString("stationuuid"), title = s.optString("name").trim(),
                    artist = listOf(s.optString("country"), s.optString("tags").split(',').take(2).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · "),
                    url = s.optString("url_resolved").ifBlank { s.optString("url") }, artwork = s.optString("favicon"), source = "radio"
                )
            }.filter { it.url.startsWith("https://") && it.title.isNotBlank() }
            if (list.isNotEmpty() || query.isNotBlank()) return list
        }
        return emptyList()
    }

    /** Quick health check for the admin page: number of results per catalogue. */
    suspend fun test(config: FlagshipConfig): Map<String, Int> = withContext(Dispatchers.IO) {
        buildMap {
            put("Audius", audius("love", config).size); put("iTunes", itunes("love", config).size); put("Radio Browser", radio("bbc").size)
            put("Deezer", deezer("love").size); put("Openverse", openverse("piano").size); put("Free Music Archive", fma("piano").size)
            if (config.audioJamendoClientId.isNotBlank()) put("Jamendo", jamendo("love", config).size)
            if (config.audioFreesoundKey.isNotBlank()) put("Freesound", freesound("piano", config).size)
        }
    }
}

/** One shared streaming player so only a single preview / post track / story song plays at a time. */
object AudioStreamPlayer {
    private var player: MediaPlayer? = null
    private val _playingUrl = MutableStateFlow("")
    /** Address of the stream that is playing or loading right now ("" = nothing). */
    val playingUrl: StateFlow<String> = _playingUrl
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    /** Tracks the user paused by hand are not auto-started again while scrolling the feed. */
    private val stoppedByUser = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    fun userStopped(url: String): Boolean = url in stoppedByUser

    fun toggle(url: String) { if (_playingUrl.value == url) stop(byUser = true) else { stoppedByUser.remove(url); play(url) } }

    fun play(url: String) {
        stop()
        if (!url.startsWith("http")) return
        _playingUrl.value = url; _loading.value = true
        runCatching {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(url)
                setOnPreparedListener { if (_playingUrl.value == url) { _loading.value = false; it.start() } }
                setOnCompletionListener { if (_playingUrl.value == url) stop() }
                setOnErrorListener { _, _, _ -> if (_playingUrl.value == url) stop(); true }
                prepareAsync()
            }
        }.onFailure { stop() }
    }

    fun stop(byUser: Boolean = false) {
        if (byUser && _playingUrl.value.isNotBlank()) stoppedByUser.add(_playingUrl.value)
        runCatching { player?.reset(); player?.release() }
        player = null; _playingUrl.value = ""; _loading.value = false
    }
}
