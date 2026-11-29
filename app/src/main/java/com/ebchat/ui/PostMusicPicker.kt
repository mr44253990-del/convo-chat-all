package com.ebchat.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ebchat.data.AudioLibraryApi
import com.ebchat.data.AudioStreamPlayer
import com.ebchat.data.AudioTrack
import com.ebchat.data.FlagshipConfig
import com.ebchat.data.PostMusic
import com.ebchat.data.ProviderResult
import kotlinx.coroutines.delay

/**
 * Bottom-sheet music picker for the post composer (v7.0).
 *
 * Search reuses [AudioLibraryApi.searchAllDetailed]: every enabled provider is queried
 * in parallel, one provider failing never empties the list, and the status row says
 * which provider answered and which did not. Tap a row (or its play button) to hear
 * the preview — 30 seconds for iTunes/Deezer previews, the full track where the
 * provider streams it — then "Add to post" attaches it to the draft. The currently
 * attached track is shown at the top with Remove.
 *
 * @param initialTrack track already attached to the draft, if any.
 * @param onAttach called with the chosen track (already validated: https, <= 600 chars).
 * @param onDetach called when the user removes the attached track.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostMusicPicker(
    config: FlagshipConfig,
    initialTrack: AudioTrack?,
    onAttach: (AudioTrack) -> Unit,
    onDetach: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sources = remember(config) { enabledAudioSources(config) }
    var attached by remember(initialTrack) { mutableStateOf(initialTrack) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var providerStatuses by remember { mutableStateOf<List<ProviderResult>>(emptyList()) }
    var retrySeq by remember { mutableIntStateOf(0) }
    var searchSeq by remember { mutableIntStateOf(0) }
    val playing by AudioStreamPlayer.playingUrl.collectAsState()
    val loading by AudioStreamPlayer.loading.collectAsState()

    // 400ms debounce; a new keystroke restarts this effect and cancels the pending search.
    LaunchedEffect(query) {
        delay(400)
        val clean = query.trim()
        if (clean != submitted) submitted = clean
    }
    LaunchedEffect(submitted, retrySeq) {
        if (sources.isEmpty()) return@LaunchedEffect
        val mySeq = ++searchSeq
        busy = true; providerStatuses = emptyList()
        val statuses = runCatching { AudioLibraryApi.searchAllDetailed(sources, submitted, config) }
            .getOrDefault(sources.map { ProviderResult(it, error = "Request failed") })
        if (mySeq != searchSeq) return@LaunchedEffect // a newer search started; drop stale results
        providerStatuses = statuses
        val lists = statuses.map { it.tracks }
        val merged = ArrayList<AudioTrack>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) lists.forEach { list -> list.getOrNull(i)?.let(merged::add) }
        results = merged.distinctBy { it.title.trim().lowercase() to it.artist.trim().lowercase() }
        busy = false
    }
    DisposableEffect(Unit) { onDispose { AudioStreamPlayer.stop() } }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Add music to your post", fontWeight = FontWeight.Black, fontSize = 19.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Close") }
            }
            if (sources.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Text("The audio library is turned off by the admin.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                return@Column
            }
            // Currently attached track, with Remove.
            attached?.let { track ->
                AudioTrackChip(track.title, track.artist, track.artwork, track.url, track.source, onRemove = { attached = null; onDetach() })
                Spacer(Modifier.height(12.dp))
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                placeholder = { Text("Search songs, artists or sounds", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotBlank()) IconButton(onClick = { query = ""; submitted = "" }) { Icon(Icons.Default.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitted = query.trim() }),
                shape = CircleShape, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            if (providerStatuses.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    providerStatuses.forEach { status ->
                        val label = AudioLibraryApi.providerLabel(status.source) + ": " + when {
                            status.tracks.isNotEmpty() -> "ok"
                            status.skipped -> "skipped"
                            status.error != null -> "error"
                            else -> "no results"
                        }
                        val tint = when { status.tracks.isNotEmpty() -> Color(0xFF2E7D32); status.skipped -> MaterialTheme.colorScheme.onSurfaceVariant; else -> Color(0xFFC62828) }
                        Text(label, fontSize = 11.sp, color = tint, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = .12f)).padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            when {
                busy -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Text("Searching every catalogue…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                results.isEmpty() -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.SearchOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(44.dp))
                        Spacer(Modifier.height(8.dp))
                        val allFailed = providerStatuses.isNotEmpty() && providerStatuses.none { it.tracks.isNotEmpty() }
                        Text(
                            if (allFailed) "All providers failed — check your connection and try again."
                            else if (submitted.isNotBlank()) "No results for '$submitted' on any provider — try another spelling or a different song or artist."
                            else "Search for a song or artist to add music to your post.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { retrySeq++ }, shape = CircleShape) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Retry")
                        }
                    }
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results, key = { it.id }) { track ->
                        val isPlaying = playing == track.url
                        val isAttached = attached?.url == track.url
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
                                .clickable { AudioStreamPlayer.toggle(track.url) }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
                                if (track.artwork.startsWith("http")) AsyncImage(track.artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                                if (isPlaying) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .45f)), contentAlignment = Alignment.Center) {
                                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else EqualizerBars(Color.White, true)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    AudioLibraryApi.providerLabel(track.source) + " · " + track.artist.ifBlank { "Unknown artist" } +
                                        if (track.durationSec > 0) "  ·  %d:%02d".format(track.durationSec / 60, track.durationSec % 60) else "",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { AudioStreamPlayer.toggle(track.url) }) {
                                Icon(if (isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle, if (isPlaying) "Stop preview" else "Preview", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                            }
                            Button(
                                onClick = {
                                    val error = PostMusic.audioUrlError(track.url)
                                    if (error != null) { Toast.makeText(context, error, Toast.LENGTH_LONG).show(); return@Button }
                                    AudioStreamPlayer.stop()
                                    attached = track
                                    onAttach(track)
                                    Toast.makeText(context, "Added: ${track.title}", Toast.LENGTH_SHORT).show()
                                },
                                enabled = !isAttached,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), shape = CircleShape
                            ) { Text(if (isAttached) "Added" else "Add to post", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}
