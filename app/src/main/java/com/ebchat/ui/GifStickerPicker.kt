package com.ebchat.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * GIF + sticker picker, v7.0.0.
 *
 * GIFs come from the Tenor v2 API (free key from console.cloud.google.com —
 * Tenor API). No key is ever hard-coded or shipped in BuildConfig: the key is
 * read at runtime from the `tenor_api_key` string resource, which the admin
 * adds (see [TenorConfig] and docs/SMART-FEATURES-V7.md). Until the admin adds
 * it, the picker honestly shows "GIF search is not set up yet — ask the admin
 * to add a free Tenor API key" instead of fake results.
 * The response parser also understands GIPHY search responses
 * ([parseGiphyResponse]), so the same result type can be fed from either
 * provider later without changing the UI.
 */

// ---------------------------------------------------------------------------
// Data + cache (in-memory only; nothing is persisted)
// ---------------------------------------------------------------------------

data class TenorGif(
    val id: String,
    val title: String,
    val previewUrl: String,
    val gifUrl: String
)

/** In-memory cache of the last searches (max 10 queries), so going back is instant. */
object GifSearchCache {
    private val cache = LinkedHashMap<String, List<TenorGif>>(10, 0.75f, true)
    fun get(query: String): List<TenorGif>? = cache[query.trim().lowercase()]
    fun put(query: String, results: List<TenorGif>) {
        val key = query.trim().lowercase()
        if (key.isEmpty()) return
        cache[key] = results
        while (cache.size > 10) cache.remove(cache.keys.first())
    }
    fun clear() = cache.clear()
}

// ---------------------------------------------------------------------------
// Tenor API key — app resources only, never hard-coded, never BuildConfig
// ---------------------------------------------------------------------------

object TenorConfig {
    /**
     * Reads the free Tenor API key from the `tenor_api_key` string resource
     * (res/values/strings.xml, added by the admin — see
     * docs/SMART-FEATURES-V7.md). Returns null when the resource is missing,
     * blank, or still holds the placeholder value, which the UI reports as
     * "not set up yet". Uses getIdentifier so the app still compiles — and
     * runs — before the admin adds the resource.
     */
    fun apiKey(context: Context): String? {
        val resId = context.resources.getIdentifier("tenor_api_key", "string", context.packageName)
        if (resId == 0) return null
        return context.getString(resId).trim().takeIf { it.isNotEmpty() && it != "YOUR_TENOR_API_KEY" }
    }
}

// ---------------------------------------------------------------------------
// Tenor / GIPHY clients (OkHttp + JSONObject; no new dependencies)
// ---------------------------------------------------------------------------

sealed interface GifSearchResult {
    data class Success(val gifs: List<TenorGif>) : GifSearchResult
    data class Failure(val message: String) : GifSearchResult
    data object NotConfigured : GifSearchResult
}

object TenorClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /**
     * Tenor v2 search. Returns [GifSearchResult.NotConfigured] when no key is
     * set up, [GifSearchResult.Failure] with a plain-language reason on any
     * network / HTTP / parse error, and [GifSearchResult.Success] otherwise
     * (an empty list is a real "no results" answer, not an error).
     */
    suspend fun search(context: Context, query: String, limit: Int = 24): GifSearchResult {
        val key = TenorConfig.apiKey(context) ?: return GifSearchResult.NotConfigured
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return GifSearchResult.Success(emptyList())
        GifSearchCache.get(trimmed)?.let { return GifSearchResult.Success(it) }
        val url = "https://tenor.googleapis.com/v2/search" +
            "?q=" + URLEncoder.encode(trimmed, "UTF-8") +
            "&key=" + URLEncoder.encode(key, "UTF-8") +
            "&client_key=convo_chat&limit=" + limit.coerceIn(1, 50) +
            "&media_filter=gif,tinygif"
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).get().build()
                http.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext GifSearchResult.Failure(
                            "Tenor returned HTTP ${response.code} — check the API key or try again"
                        )
                    }
                    val gifs = parseTenorResponse(body)
                    GifSearchCache.put(trimmed, gifs)
                    GifSearchResult.Success(gifs)
                }
            }.getOrElse { e ->
                GifSearchResult.Failure("Network error — ${e.localizedMessage ?: "could not reach Tenor"}. Check your connection and retry.")
            }
        }
    }

    /**
     * Tenor v2 response: results[].{id, title, media_formats.{gif,tinygif}.url}.
     * Unknown/missing fields are skipped, never crash the parse.
     */
    fun parseTenorResponse(json: String): List<TenorGif> {
        val out = ArrayList<TenorGif>()
        runCatching {
            val results = JSONObject(json).optJSONArray("results") ?: return out
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val formats = item.optJSONObject("media_formats") ?: continue
                val gif = formats.optJSONObject("gif")
                val tiny = formats.optJSONObject("tinygif")
                val gifUrl = gif?.optString("url").orEmpty()
                val previewUrl = tiny?.optString("url").orEmpty().ifEmpty { gifUrl }
                if (gifUrl.isBlank()) continue
                out += TenorGif(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    previewUrl = previewUrl,
                    gifUrl = gifUrl
                )
            }
        }
        return out
    }

    /**
     * GIPHY-compatible response: data[].{id, title, images.{fixed_height,
     * fixed_height_small, original}.url}. Kept so the picker can switch
     * providers later without changing the UI or [TenorGif].
     */
    fun parseGiphyResponse(json: String): List<TenorGif> {
        val out = ArrayList<TenorGif>()
        runCatching {
            val data = JSONObject(json).optJSONArray("data") ?: return out
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val images = item.optJSONObject("images") ?: continue
                val fixed = images.optJSONObject("fixed_height")
                val original = images.optJSONObject("original")
                val gifUrl = original?.optString("url").orEmpty()
                    .ifEmpty { fixed?.optString("url").orEmpty() }
                val previewUrl = fixed?.optString("url").orEmpty().ifEmpty { gifUrl }
                if (gifUrl.isBlank()) continue
                out += TenorGif(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    previewUrl = previewUrl,
                    gifUrl = gifUrl
                )
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------

private enum class PickerTab { GIFS, STICKERS }

/**
 * GIF + sticker picker bottom-sheet content.
 *
 * - GIF search debounces 400 ms after the user stops typing, then searches
 *   Tenor (or serves the in-memory cache).
 * - Empty states always explain WHY: no key ("not set up yet — ask the admin"),
 *   no results ("No results for X — try another word"), or network error with
 *   a Retry button. Results are never faked.
 * - Stickers are Convo's own built-in set ([ConvoStickers]) — no key needed —
 *   and are sent as their `:convo_*:` text token.
 */
@Composable
fun GifStickerPicker(
    onGifSelected: (TenorGif) -> Unit,
    onStickerSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(PickerTab.GIFS) }
    var query by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<GifSearchResult?>(null) }
    var searchNonce by remember { mutableStateOf(0) }

    // 400 ms debounce: only search once the user stops typing.
    LaunchedEffect(query) {
        delay(400)
        debouncedQuery = query
    }
    LaunchedEffect(debouncedQuery, searchNonce) {
        if (tab != PickerTab.GIFS) return@LaunchedEffect
        if (debouncedQuery.isBlank()) {
            result = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        result = TenorClient.search(context, debouncedQuery)
        loading = false
    }

    Column(modifier = modifier.fillMaxWidth()) {
        TabRow(selectedTabIndex = tab.ordinal) {
            Tab(selected = tab == PickerTab.GIFS, onClick = { tab = PickerTab.GIFS }, text = { Text("GIFs") })
            Tab(selected = tab == PickerTab.STICKERS, onClick = { tab = PickerTab.STICKERS }, text = { Text("Stickers") })
        }
        if (tab == PickerTab.GIFS) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                label = { Text("Search GIFs") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                debouncedQuery.isBlank() -> PickerEmptyState(
                    title = "Search for a GIF",
                    body = "Try “happy”, “thank you” or “birthday”."
                )
                result is GifSearchResult.NotConfigured -> PickerEmptyState(
                    title = "GIF search is not set up yet",
                    body = "Ask the admin to add a free Tenor API key via the Secrets panel. Stickers below still work.",
                    onRetry = null
                )
                result is GifSearchResult.Failure -> PickerEmptyState(
                    title = "Could not load GIFs",
                    body = (result as GifSearchResult.Failure).message,
                    onRetry = { searchNonce++ }
                )
                result is GifSearchResult.Success && (result as GifSearchResult.Success).gifs.isEmpty() ->
                    PickerEmptyState(
                        title = "No results for “$debouncedQuery”",
                        body = "Try another word.",
                        onRetry = null
                    )
                result is GifSearchResult.Success -> {
                    val gifs = (result as GifSearchResult.Success).gifs
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(gifs, key = { it.id.ifBlank { it.gifUrl } }) { gif ->
                            AsyncImage(
                                model = gif.previewUrl,
                                contentDescription = gif.title.ifBlank { "GIF" },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onGifSelected(gif) }
                            )
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(ConvoStickers.all, key = { it.token }) { sticker ->
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
                            .clickable { onStickerSelected(sticker.token) },
                        contentAlignment = Alignment.Center
                    ) {
                        ConvoStickerView(token = sticker.token, stickerSize = 44.dp)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Built-in Convo stickers — no key needed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PickerEmptyState(
    title: String,
    body: String,
    onRetry: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (onRetry != null) {
            Button(onClick = onRetry, modifier = Modifier.padding(top = 16.dp)) { Text("Retry") }
        }
    }
}
