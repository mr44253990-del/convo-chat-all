package com.ebchat.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.ebchat.data.AudioLibraryApi
import com.ebchat.data.AudioStreamPlayer
import com.ebchat.data.AudioTrack
import com.ebchat.data.FlagshipConfig
import com.ebchat.data.SongCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun sourceLabel(source: String) = when (source) {
    "all" -> "All"; "audius" -> "Audius"; "itunes" -> "iTunes"; "radio" -> "Radio"; "deezer" -> "Deezer"; "openverse" -> "Open music"; "jamendo" -> "Jamendo"; "freesound" -> "Freesound"; "fma" -> "Free Music Archive"; "ccmixter" -> "ccMixter"; "wikimedia" -> "Wikimedia"; "archive" -> "Archive.org"; else -> "Audio"
}
private fun sourceColors(source: String) = when (source) {
    "audius" -> listOf(Color(0xFFCC0FE0), Color(0xFF7E1BCC))
    "itunes" -> listOf(Color(0xFFFF5E62), Color(0xFFFF2D55))
    "radio" -> listOf(Color(0xFF00B4DB), Color(0xFF0083B0))
    "deezer" -> listOf(Color(0xFFA238FF), Color(0xFF6A11CB))
    "openverse" -> listOf(Color(0xFFFFB03A), Color(0xFFFF6F3C))
    "jamendo" -> listOf(Color(0xFF19C37D), Color(0xFF0E8F5A))
    "freesound" -> listOf(Color(0xFF3AA0FF), Color(0xFF1463E6))
    "fma" -> listOf(Color(0xFFFFC53D), Color(0xFFB7791F))
    "ccmixter" -> listOf(Color(0xFFF76707), Color(0xFFD9480F))
    "wikimedia" -> listOf(Color(0xFF3399CC), Color(0xFF006699))
    "archive" -> listOf(Color(0xFF8A6D3B), Color(0xFF5D4037))
    else -> listOf(Color(0xFF8B7BFF), Color(0xFF36D8E6))
}

/** Catalogues the admin has switched on (empty when the audio library is off). */
fun enabledAudioSources(config: FlagshipConfig): List<String> = if (!config.audioLibraryEnabled) emptyList() else buildList {
    if (config.audioAudiusEnabled) add("audius")
    if (config.audioItunesEnabled) add("itunes")
    if (config.audioDeezerEnabled) add("deezer")
    if (config.audioRadioEnabled) add("radio")
    if (config.audioOpenverseEnabled) add("openverse")
    // Free Music Archive has no admin switch: it is on whenever the library is,
    // served from the public archive.org mirror (FMA's own API is shut down — see
    // AudioLibraryApi). ccMixter, Wikimedia Commons and Internet Archive audio each
    // have an admin switch (all default ON); a switched-off provider is not queried.
    add("fma")
    if (config.audioCcmixterEnabled) add("ccmixter")
    if (config.audioWikimediaEnabled) add("wikimedia")
    if (config.audioArchiveEnabled) add("archive")
    if (config.audioJamendoEnabled && config.audioJamendoClientId.isNotBlank()) add("jamendo")
    if (config.audioFreesoundEnabled && config.audioFreesoundKey.isNotBlank()) add("freesound")
}

/** Animated equaliser bars shown while a track is playing. */
@Composable
fun EqualizerBars(color: Color, playing: Boolean, modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "eq")
    Row(modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(520, 380, 640, 450).forEach { duration ->
            val h by motion.animateFloat(.25f, 1f, infiniteRepeatable(tween(duration, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bar")
            Box(Modifier.width(3.dp).fillMaxHeight(if (playing) h else .3f).clip(RoundedCornerShape(2.dp)).background(color))
        }
    }
}

/** Pulsing placeholder rows shown while a search is running, so the list never looks dead. */
@Composable
private fun AudioSearchSkeleton() {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(6) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .12f * pulse)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(.7f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .12f * pulse)))
                    Box(Modifier.fillMaxWidth(.45f).height(11.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .10f * pulse)))
                }
            }
        }
    }
}

/**
 * Audio library picker: one tab per catalogue the admin enabled, search with trending results
 * when the box is empty, tap a row to preview it and "Use" to attach it.
 */
@Composable
fun AudioLibrarySheet(config: FlagshipConfig, onPick: (AudioTrack) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val realSources = remember(config) { enabledAudioSources(config) }
    // "All" searches every enabled catalogue together and mixes the results.
    val sources = remember(realSources) { if (realSources.size > 1) listOf("all") + realSources else realSources }
    var source by remember(sources) { mutableStateOf(sources.firstOrNull().orEmpty()) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Per-provider outcome for the last search ("all" tab): ok / skipped / error message.
    var providerStatuses by remember { mutableStateOf<List<com.ebchat.data.ProviderResult>>(emptyList()) }
    // Bumped by Retry so the search effect below re-runs for the same query.
    var retrySeq by remember { mutableIntStateOf(0) }
    // Monotonic id: a search that finishes after a newer one started is discarded,
    // so a slow provider can never overwrite fresher results.
    var searchSeq by remember { mutableIntStateOf(0) }
    // Recent searches, kept on-device only (SharedPreferences, newest first, max 8).
    val recentPrefs = remember { context.getSharedPreferences("convo_audio_recent", android.content.Context.MODE_PRIVATE) }
    var recentSearches by remember { mutableStateOf(recentPrefs.getStringSet("queries", emptySet())?.toList().orEmpty()) }
    fun rememberQuery(q: String) {
        val clean = q.trim().take(60)
        if (clean.isBlank()) return
        val updated = (listOf(clean) + recentSearches.filter { it != clean }).take(8)
        recentSearches = updated
        recentPrefs.edit().putStringSet("queries", updated.toSet()).apply()
    }
    val playing by AudioStreamPlayer.playingUrl.collectAsState()
    val loading by AudioStreamPlayer.loading.collectAsState()
    // Which of the visible tracks are already saved on the device (offline cache).
    // Re-checked whenever the results, the playing track or an in-progress download changes.
    var cachedUrls by remember { mutableStateOf(emptySet<String>()) }
    val downloading by SongCache.downloadingUrls.collectAsState()
    LaunchedEffect(Unit) { AudioStreamPlayer.attach(context) }
    LaunchedEffect(results, playing, downloading) {
        cachedUrls = withContext(Dispatchers.IO) {
            results.map { it.url }.filter { SongCache.isCached(context, it) }.toSet()
        }
    }
    LaunchedEffect(source, submitted, retrySeq) {
        if (source.isBlank()) return@LaunchedEffect
        val mySeq = ++searchSeq
        busy = true; failed = false; providerStatuses = emptyList()
        val statuses: List<com.ebchat.data.ProviderResult> = if (source == "all") {
            runCatching { AudioLibraryApi.searchAllDetailed(realSources, submitted, config) }.getOrDefault(realSources.map { com.ebchat.data.ProviderResult(it, error = "Request failed") })
        } else {
            listOf(runCatching { com.ebchat.data.ProviderResult(source, tracks = AudioLibraryApi.search(source, submitted, config).take(12)) }
                .getOrElse { com.ebchat.data.ProviderResult(source, error = it.message?.take(120) ?: "Request failed") })
        }
        // A newer search started while this one was running: drop these stale results.
        if (mySeq != searchSeq) return@LaunchedEffect
        providerStatuses = statuses
        // Same merge as AudioLibraryApi.searchAll: interleave, then dedupe by (title, artist).
        val lists = statuses.map { it.tracks }
        val merged = ArrayList<AudioTrack>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) lists.forEach { list -> list.getOrNull(i)?.let(merged::add) }
        results = merged.distinctBy { it.title.trim().lowercase() to it.artist.trim().lowercase() }
        busy = false; failed = results.isEmpty()
    }
    // Search as you type, 400ms after the last keystroke; changing the query restarts
    // this effect, which cancels the pending search — the previous request never fires.
    LaunchedEffect(query) {
        delay(400)
        val clean = query.trim()
        if (clean != submitted) { submitted = clean; if (clean.isNotBlank()) rememberQuery(clean) }
    }
    DisposableEffect(Unit) { onDispose { AudioStreamPlayer.stop() } }
    val spin by rememberInfiniteTransition(label = "disc").animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "spin")

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.95f).fillMaxHeight(.88f), shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().background(Brush.linearGradient(sourceColors(source) + Color(0xFF1B1548))).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).graphicsLayer { rotationZ = if (playing.isNotBlank()) spin else 0f }.clip(CircleShape).background(Color.Black.copy(alpha = .35f)).border(2.dp, Color.White.copy(alpha = .6f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Album, null, tint = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Audio library", color = Color.White, fontWeight = FontWeight.Black, fontSize = 19.sp)
                            Text("Songs, independent artists and live radio", color = Color.White.copy(alpha = .85f), fontSize = 12.sp)
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
                    }
                }
                if (sources.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text("The audio library is turned off by the admin.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    return@Column
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources.forEach { s ->
                        val on = s == source
                        Row(
                            Modifier.clip(CircleShape)
                                .background(if (on) Brush.horizontalGradient(sourceColors(s)) else Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant)))
                                .clickable { if (!on) { AudioStreamPlayer.stop(); results = emptyList(); source = s } }.padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(when (s) { "all" -> Icons.Default.AllInclusive; "radio" -> Icons.Default.Radio; "itunes", "deezer" -> Icons.Default.MusicNote; "openverse" -> Icons.Default.Public; else -> Icons.Default.GraphicEq }, null, tint = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(sourceLabel(s), color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                    placeholder = { Text(when (source) { "all" -> "Search every catalogue at once"; "radio" -> "Search stations (empty = popular in Bangladesh)"; "itunes", "deezer" -> "Search songs or artists"; "openverse" -> "Search free music and sounds"; else -> "Search (empty = trending)" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotBlank()) IconButton(onClick = { query = ""; submitted = "" }) { Icon(Icons.Default.Close, "Clear") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submitted = query.trim() }),
                    shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                )
                Text(
                    when (source) {
                        "all" -> "Results from ${realSources.size} catalogues mixed together"
                        "itunes" -> "30-second previews from the iTunes catalogue"; "deezer" -> "30-second previews from the Deezer catalogue"
                        "radio" -> "Live stations from Radio Browser — they keep playing until stopped"
                        "openverse" -> "Openly licensed music and sounds (Freesound, Jamendo, Wikimedia…)"
                        "jamendo" -> "Full tracks from independent artists on Jamendo"
                        "freesound" -> "Sound effects, loops and clips from Freesound"
                        "fma" -> "Free tracks from the Free Music Archive (via archive.org)"
                        "ccmixter" -> "Creative Commons remixes and originals from ccMixter"
                        "wikimedia" -> "Freely licensed music and recordings from Wikimedia Commons"
                        "archive" -> "Full recordings, live music and old radio from the Internet Archive"
                        else -> "Full tracks from independent artists on Audius"
                    },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                // Per-provider status ("All" tab only): one provider failing never hides the others.
                if (source == "all" && providerStatuses.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        providerStatuses.forEach { status ->
                            val label = AudioLibraryApi.providerLabel(status.source) + ": " + when {
                                status.tracks.isNotEmpty() -> "ok"
                                status.skipped -> "skipped"
                                status.error != null -> "error — ${status.error}"
                                else -> "no results"
                            }
                            val tint = when { status.tracks.isNotEmpty() -> Color(0xFF2E7D32); status.skipped -> MaterialTheme.colorScheme.onSurfaceVariant; else -> Color(0xFFC62828) }
                            Text(label, fontSize = 11.sp, color = tint, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = .12f)).padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                // Recent searches (shown while the box is empty).
                if (query.isBlank() && recentSearches.isNotEmpty() && !busy) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text("Recent searches", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            recentSearches.forEach { past ->
                                AssistChip(onClick = { query = past }, label = { Text(past, fontSize = 12.sp) }, leadingIcon = { Icon(Icons.Default.History, null, Modifier.size(14.dp)) })
                            }
                        }
                    }
                }
                when {
                    busy -> AudioSearchSkeleton()
                    failed -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.SearchOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
                            Spacer(Modifier.height(8.dp))
                            // WHY it is empty matters: every provider down is a connection
                            // problem; providers answering but finding nothing is a spelling problem.
                            val allFailed = providerStatuses.isNotEmpty() && providerStatuses.none { it.tracks.isNotEmpty() }
                            Text(
                                if (allFailed) "All providers failed — check your connection and try again."
                                else if (submitted.isNotBlank()) "No results for '$submitted' on any provider — try another spelling or a different song or artist."
                                else "Nothing found here yet — try searching for a song or artist.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = { retrySeq++ }, shape = CircleShape) {
                                Icon(Icons.Default.Refresh, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Retry")
                            }
                        }
                    }
                    else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(results, key = { it.id }) { track ->
                            val isPlaying = playing == track.url
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                    .background(if (isPlaying) Brush.horizontalGradient(sourceColors(track.source).map { it.copy(alpha = .22f) }) else Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))))
                                    .clickable { AudioStreamPlayer.toggle(track.url) }.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(sourceColors(track.source))), contentAlignment = Alignment.Center) {
                                    Icon(if (track.source == "radio") Icons.Default.Radio else Icons.Default.MusicNote, null, tint = Color.White)
                                    if (track.artwork.startsWith("http")) AsyncImage(track.artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                                    if (isPlaying) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .45f)), contentAlignment = Alignment.Center) {
                                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else EqualizerBars(Color.White, true)
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(track.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        (if (source == "all") sourceLabel(track.source) + " · " else "") + track.artist.ifBlank { sourceLabel(track.source) } + if (track.durationSec > 0 && track.source in setOf("audius", "jamendo", "openverse", "ccmixter", "wikimedia", "archive")) "  ·  %d:%02d".format(track.durationSec / 60, track.durationSec % 60) else "",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    // Honest offline state: only shown when the whole file is
                                    // really in the on-device cache (see SongCache.isCached).
                                    if (track.url in cachedUrls) Text("Saved on device — plays offline", fontSize = 11.sp, color = Color(0xFF2E7D32), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                // One slot, three states: saved (green tick), saving (spinner),
                                // or not saved yet (tap to save for offline). Live radio can
                                // never be saved, so it gets no button at all.
                                when {
                                    track.url in cachedUrls -> Icon(Icons.Default.DownloadDone, "Saved on device", tint = Color(0xFF2E7D32), modifier = Modifier.size(22.dp))
                                    track.url in downloading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    track.source != "radio" -> IconButton(onClick = { SongCache.downloadAsync(context, track.url) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Download, "Save offline", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
                                }
                                IconButton(onClick = { AudioStreamPlayer.toggle(track.url) }) { Icon(if (isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle, if (isPlaying) "Stop" else "Preview", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)) }
                                Button(
                                    onClick = { AudioStreamPlayer.stop(); onPick(track); Toast.makeText(context, "Added: ${track.title}", Toast.LENGTH_SHORT).show(); onDismiss() },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), shape = CircleShape
                                ) { Text("Use", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact player card for an attached track (composer preview, feed posts, story viewer). */
@Composable
fun AudioTrackChip(title: String, artist: String, artwork: String, url: String, source: String, modifier: Modifier = Modifier, light: Boolean = false, onRemove: (() -> Unit)? = null) {
    val context = LocalContext.current
    val playing by AudioStreamPlayer.playingUrl.collectAsState()
    val loading by AudioStreamPlayer.loading.collectAsState()
    val isPlaying = playing == url
    // Offline state for this track: true only when the whole file is in the cache.
    var cached by remember(url) { mutableStateOf(false) }
    LaunchedEffect(Unit) { AudioStreamPlayer.attach(context) }
    LaunchedEffect(url, playing) {
        cached = withContext(Dispatchers.IO) { SongCache.isCached(context, url) }
    }
    val spin by rememberInfiniteTransition(label = "chip_disc").animateFloat(0f, 360f, infiniteRepeatable(tween(5000, easing = LinearEasing)), label = "spin")
    val ink = if (light) Color.White else MaterialTheme.colorScheme.onSurface
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(sourceColors(source).map { it.copy(alpha = if (light) .55f else .18f) }))
            .border(1.dp, sourceColors(source).first().copy(alpha = .5f), RoundedCornerShape(20.dp))
            .clickable { AudioStreamPlayer.toggle(url) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(46.dp).graphicsLayer { rotationZ = if (isPlaying && !loading) spin else 0f }.clip(CircleShape).background(Brush.linearGradient(sourceColors(source))), contentAlignment = Alignment.Center) {
            Icon(if (source == "radio") Icons.Default.Radio else Icons.Default.MusicNote, null, tint = Color.White)
            if (artwork.startsWith("http")) AsyncImage(artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().clip(CircleShape))
            Box(Modifier.size(10.dp).clip(CircleShape).background(Color.Black.copy(alpha = .6f)))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title.ifBlank { "Audio" }, color = ink, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(artist, sourceLabel(source)).filter { it.isNotBlank() }.joinToString("  ·  "), color = ink.copy(alpha = .7f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (cached) Text("Saved on device", color = if (light) Color.White.copy(alpha = .85f) else Color(0xFF2E7D32), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (isPlaying) { if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else EqualizerBars(sourceColors(source).first(), true); Spacer(Modifier.width(8.dp)) }
        Icon(if (isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle, if (isPlaying) "Stop" else "Play", tint = if (light) Color.White else MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
        if (onRemove != null) IconButton(onClick = { AudioStreamPlayer.stop(); onRemove() }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.Close, "Remove", tint = ink.copy(alpha = .8f), modifier = Modifier.size(18.dp)) }
    }
}

/** Admin page: master switch, catalogues, identity settings, save and a live test. */
@Composable
fun AdminAudioLibraryPanel(viewModel: ChatViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config by viewModel.flagshipConfig.collectAsState()
    var enabled by remember(config.updatedAt) { mutableStateOf(config.audioLibraryEnabled) }
    var audius by remember(config.updatedAt) { mutableStateOf(config.audioAudiusEnabled) }
    var itunes by remember(config.updatedAt) { mutableStateOf(config.audioItunesEnabled) }
    var radio by remember(config.updatedAt) { mutableStateOf(config.audioRadioEnabled) }
    var appName by remember(config.updatedAt) { mutableStateOf(config.audioAudiusAppName) }
    var host by remember(config.updatedAt) { mutableStateOf(config.audioAudiusHost) }
    var country by remember(config.updatedAt) { mutableStateOf(config.audioItunesCountry) }
    var deezer by remember(config.updatedAt) { mutableStateOf(config.audioDeezerEnabled) }
    var openverse by remember(config.updatedAt) { mutableStateOf(config.audioOpenverseEnabled) }
    var jamendo by remember(config.updatedAt) { mutableStateOf(config.audioJamendoEnabled) }
    var jamendoId by remember(config.updatedAt) { mutableStateOf(config.audioJamendoClientId) }
    var freesound by remember(config.updatedAt) { mutableStateOf(config.audioFreesoundEnabled) }
    var freesoundKey by remember(config.updatedAt) { mutableStateOf(config.audioFreesoundKey) }
    var ccmixter by remember(config.updatedAt) { mutableStateOf(config.audioCcmixterEnabled) }
    var wikimedia by remember(config.updatedAt) { mutableStateOf(config.audioWikimediaEnabled) }
    var archive by remember(config.updatedAt) { mutableStateOf(config.audioArchiveEnabled) }
    var fmaKey by remember(config.updatedAt) { mutableStateOf(config.audioFmaApiKey) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf("") }
    var showPreview by remember { mutableStateOf(false) }
    fun draft() = config.copy(
        audioLibraryEnabled = enabled, audioAudiusEnabled = audius, audioItunesEnabled = itunes, audioRadioEnabled = radio,
        audioAudiusAppName = appName.trim().ifBlank { "ConvoChat" }, audioAudiusHost = host.trim().ifBlank { "https://discoveryprovider.audius.co" },
        audioItunesCountry = country.trim().uppercase().take(2).ifBlank { "US" },
        audioDeezerEnabled = deezer, audioOpenverseEnabled = openverse, audioJamendoEnabled = jamendo, audioJamendoClientId = jamendoId.trim(),
        audioFreesoundEnabled = freesound, audioFreesoundKey = freesoundKey.trim(),
        audioCcmixterEnabled = ccmixter, audioWikimediaEnabled = wikimedia, audioArchiveEnabled = archive,
        audioFmaApiKey = fmaKey.trim()
    )
    if (showPreview) AudioLibrarySheet(draft().copy(audioLibraryEnabled = true), onPick = {}, onDismiss = { showPreview = false })
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Brush.horizontalGradient(if (enabled) listOf(Color(0xFF7E1BCC), Color(0xFFFF2D55), Color(0xFF0083B0)) else listOf(Color(0xFF475569), Color(0xFF334155))))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.LibraryMusic, null, tint = Color.White, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Audio library", color = Color.White, fontWeight = FontWeight.Black, fontSize = 17.sp)
                Text(if (enabled) "ON — music is available in posts and stories for everyone" else "OFF — hidden from every user", color = Color.White.copy(alpha = .88f), fontSize = 12.sp)
            }
            // Master switch: ON turns every catalogue on, OFF turns every catalogue off.
            Switch(checked = enabled, onCheckedChange = { on -> enabled = on; audius = on; itunes = on; radio = on; deezer = on; openverse = on; jamendo = on; freesound = on; ccmixter = on; wikimedia = on; archive = on })
        }
        Text("Catalogues (all follow the master switch)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        listOf(
            Triple("Audius", "Full tracks by independent artists · needs only an app name", "audius"),
            Triple("iTunes Search", "30-second previews of commercial songs · no key", "itunes"),
            Triple("Radio Browser", "Live radio stations worldwide · no key", "radio"),
            Triple("Deezer", "30-second previews, very large catalogue · no key", "deezer"),
            Triple("Openverse", "Free, openly licensed music and sounds · no key", "openverse"),
            Triple("Jamendo", "Full indie tracks · needs the free client id below", "jamendo"),
            Triple("Freesound", "Sound effects, loops and clips · needs the free API key below", "freesound"),
            Triple("ccMixter", "Creative Commons remixes and originals · no key", "ccmixter"),
            Triple("Wikimedia Commons", "Freely licensed music and recordings · no key", "wikimedia"),
            Triple("Internet Archive", "Full recordings, live music, podcasts, old radio · no key", "archive")
        ).forEach { (title, sub, key) ->
            val value = when (key) { "audius" -> audius; "itunes" -> itunes; "deezer" -> deezer; "openverse" -> openverse; "jamendo" -> jamendo; "freesound" -> freesound; "ccmixter" -> ccmixter; "wikimedia" -> wikimedia; "archive" -> archive; else -> radio }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Brush.linearGradient(sourceColors(key))), contentAlignment = Alignment.Center) { Icon(when (key) { "radio" -> Icons.Default.Radio; "itunes", "deezer" -> Icons.Default.MusicNote; "openverse" -> Icons.Default.Public; else -> Icons.Default.GraphicEq }, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp); Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Switch(checked = value && enabled, enabled = enabled, onCheckedChange = { when (key) { "audius" -> audius = it; "itunes" -> itunes = it; "deezer" -> deezer = it; "openverse" -> openverse = it; "jamendo" -> jamendo = it; "freesound" -> freesound = it; "ccmixter" -> ccmixter = it; "wikimedia" -> wikimedia = it; "archive" -> archive = it; else -> radio = it } })
            }
        }
        Text("API configuration", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        OutlinedTextField(appName, { appName = it.take(40) }, label = { Text("Audius app name") }, supportingText = { Text("Sent as app_name with every Audius request.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(host, { host = it.take(120) }, label = { Text("Audius API host") }, supportingText = { Text("Default: https://discoveryprovider.audius.co") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(country, { country = it.filter(Char::isLetter).take(2).uppercase() }, label = { Text("iTunes Store country (2 letters)") }, supportingText = { Text("US, GB, IN, BD … decides which songs are found.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(jamendoId, { jamendoId = it.trim().take(60) }, label = { Text("Jamendo client id (optional)") }, supportingText = { Text("Free at devportal.jamendo.com. Leave empty to hide Jamendo.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(freesoundKey, { freesoundKey = it.trim().take(80) }, label = { Text("Freesound API key (optional)") }, supportingText = { Text("Free at freesound.org/apiv2/apply. Leave empty to hide Freesound.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(fmaKey, { fmaKey = it.trim().take(80) }, label = { Text("FMA API key (optional)") }, supportingText = { Text(if (fmaKey.isBlank()) "Not set — FMA shut down its own API, so no new key can be issued. FMA tracks still come from the public archive.org mirror; the key is stored here for a future FMA API." else "Saved — stored in the app configuration like the Jamendo / Freesound keys. FMA's own API is shut down, so the key is not used yet.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val d = draft()
                viewModel.updateFlagshipFields(mapOf(
                    "audioLibraryEnabled" to d.audioLibraryEnabled, "audioAudiusEnabled" to d.audioAudiusEnabled, "audioItunesEnabled" to d.audioItunesEnabled,
                    "audioRadioEnabled" to d.audioRadioEnabled, "audioAudiusAppName" to d.audioAudiusAppName, "audioAudiusHost" to d.audioAudiusHost, "audioItunesCountry" to d.audioItunesCountry,
                    "audioDeezerEnabled" to d.audioDeezerEnabled, "audioOpenverseEnabled" to d.audioOpenverseEnabled, "audioJamendoEnabled" to d.audioJamendoEnabled, "audioJamendoClientId" to d.audioJamendoClientId,
                    "audioFreesoundEnabled" to d.audioFreesoundEnabled, "audioFreesoundKey" to d.audioFreesoundKey,
                    "audioCcmixterEnabled" to d.audioCcmixterEnabled, "audioWikimediaEnabled" to d.audioWikimediaEnabled, "audioArchiveEnabled" to d.audioArchiveEnabled,
                    "audioFmaApiKey" to d.audioFmaApiKey
                )) { ok -> Toast.makeText(context, if (ok) (if (d.audioLibraryEnabled) "Saved — audio library is ON for everyone" else "Saved — audio library is OFF for everyone") else "Could not save", Toast.LENGTH_LONG).show() }
            }, modifier = Modifier.weight(1f), shape = CircleShape) { Icon(Icons.Default.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Save") }
            OutlinedButton(enabled = !testing, onClick = {
                testing = true; testResult = ""
                scope.launch {
                    val counts = runCatching { AudioLibraryApi.test(draft()) }.getOrDefault(emptyMap())
                    testResult = if (counts.isEmpty()) "Test failed — no connection?" else counts.entries.joinToString("\n") { (name, n) -> (if (n > 0) "✅ " else "❌ ") + "$name: $n results" }
                    testing = false
                }
            }, modifier = Modifier.weight(1f), shape = CircleShape) { if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Test APIs") }
        }
        OutlinedButton(onClick = { showPreview = true }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) { Icon(Icons.Default.Headphones, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Preview the library") }
        if (testResult.isNotBlank()) Text(testResult, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(12.dp))
        // Offline song cache on THIS device: songs played or saved are kept on the phone
        // (max 200 MB) and play without re-downloading, even offline.
        var cacheSize by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(Unit) { cacheSize = withContext(Dispatchers.IO) { SongCache.usedBytes(context) } }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Offline song cache", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                Text(cacheSize?.let { "%.1f MB saved on this device".format(it / 1024f / 1024f) } ?: "Checking…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { SongCache.clearAll(context) }
                    AudioStreamPlayer.releasePlayer()
                    cacheSize = 0L
                    Toast.makeText(context, "Song cache cleared", Toast.LENGTH_SHORT).show()
                }
            }, shape = CircleShape) { Text("Clear") }
        }
        Text("Jamendo and Freesound need a free key that you paste above and save; the other services need no key. ccMixter, Wikimedia Commons and Internet Archive audio can be switched off in the catalogue list above. The Free Music Archive is included whenever the library is on, served from the public archive.org mirror of the FMA collection — FMA shut down its own API, so the FMA key field above is stored but not used yet and no new key can be issued. Keys are stored in the app configuration, which signed-in users can read — use only free, low-risk keys here. Tracks are streamed from the provider; only the track details are stored with a post or story. Songs played or saved are cached on the device (max 200 MB) and play offline until the cache is cleared.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
