package com.ebchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ebchat.data.AudioLibraryApi
import com.ebchat.data.AudioStreamPlayer
import com.ebchat.data.AudioTrack
import com.ebchat.data.Post
import com.ebchat.data.toAudioTrack
import kotlinx.coroutines.delay

private fun formatDuration(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Mini player for a track attached to a post, for feed / post-detail screens (v7.0).
 *
 * Play/pause, track title and artist, and a progress bar. The progress is real elapsed
 * playback time (ticked while this track is playing) against the track's known duration;
 * tracks with no known duration (live radio, archive.org tracks) show an indeterminate
 * bar instead of a guessed one.
 *
 * Autoplay: NEVER autoplay with sound unless the caller explicitly passes
 * `autoplay = true` (default false). Even then, a track the user paused by hand
 * ([AudioStreamPlayer.userStopped]) is never auto-started again. Callers in the feed
 * should pass `autoplay = false` and let the user tap play — see docs/MUSIC-V7.md.
 *
 * The player uses the shared [AudioStreamPlayer], so starting a track here stops any
 * preview / story song playing elsewhere. Leaving the screen stops this track.
 *
 * @param track the attached track; renders nothing when [AudioTrack.url] is not https.
 * @param autoplay true only when the caller deliberately wants sound without a tap.
 * @param onRemove optional remove button (composer preview); feed callers omit it.
 */
@Composable
fun PostMusicPlayer(
    track: AudioTrack,
    autoplay: Boolean = false,
    modifier: Modifier = Modifier,
    onRemove: (() -> Unit)? = null
) {
    val playing by AudioStreamPlayer.playingUrl.collectAsState()
    val loading by AudioStreamPlayer.loading.collectAsState()
    val isPlaying = playing == track.url
    // Real elapsed playback time, counted only while this track is actually playing.
    var elapsedSec by remember(track.url) { mutableIntStateOf(0) }
    LaunchedEffect(isPlaying, track.url) {
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            delay(1000)
            if (AudioStreamPlayer.playingUrl.value == track.url) elapsedSec++ else break
        }
    }
    // Autoplay only on an explicit opt-in from the caller, never by default, and never
    // for a track the user stopped by hand.
    LaunchedEffect(track.url, autoplay) {
        if (autoplay && !AudioStreamPlayer.userStopped(track.url) && AudioStreamPlayer.playingUrl.value != track.url) {
            AudioStreamPlayer.play(track.url)
        }
    }
    DisposableEffect(track.url) {
        onDispose { if (AudioStreamPlayer.playingUrl.value == track.url) AudioStreamPlayer.stop(byUser = false) }
    }
    // Render nothing for a non-https track. This check sits after all hooks on purpose:
    // returning before them would break Compose's hook ordering if the URL ever changed.
    if (!track.url.startsWith("https://")) return

    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f))
            .clickable { AudioStreamPlayer.toggle(track.url) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
            if (track.artwork.startsWith("http")) AsyncImage(track.artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().clip(CircleShape))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(track.title.ifBlank { "Audio" }, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (track.durationSec > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("${formatDuration(elapsedSec.coerceAtMost(track.durationSec))} / ${formatDuration(track.durationSec)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                listOf(track.artist, AudioLibraryApi.providerLabel(track.source)).filter { it.isNotBlank() }.joinToString("  ·  "),
                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            if (track.durationSec > 0) {
                LinearProgressIndicator(
                    progress = { (elapsedSec.toFloat() / track.durationSec).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                )
            } else {
                // No known duration (radio / archive.org): indeterminate while playing, flat otherwise.
                if (isPlaying) LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                else Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .12f)))
            }
        }
        Spacer(Modifier.width(8.dp))
        if (isPlaying) {
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else EqualizerBars(MaterialTheme.colorScheme.primary, true)
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            if (isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
            if (isPlaying) "Pause" else "Play",
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp)
        )
        if (onRemove != null) IconButton(onClick = { AudioStreamPlayer.stop(); onRemove() }, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Close, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** Overload for a post: plays the music stored on it, or renders nothing when it has none. */
@Composable
fun PostMusicPlayer(
    post: Post,
    autoplay: Boolean = false,
    modifier: Modifier = Modifier,
    onRemove: (() -> Unit)? = null
) {
    val track = remember(post.audioUrl, post.audioTitle, post.audioArtist, post.audioSource) { post.toAudioTrack() }
    if (track != null) PostMusicPlayer(track = track, autoplay = autoplay, modifier = modifier, onRemove = onRemove)
}
