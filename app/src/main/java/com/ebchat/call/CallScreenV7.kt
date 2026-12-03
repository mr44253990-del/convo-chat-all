package com.ebchat.call

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ebchat.ui.WarmGlassTokens
import com.ebchat.ui.warmAccentBrush
import com.ebchat.ui.warmCallBackgroundBrush
import com.ebchat.ui.warmEndCallBrush
import com.ebchat.ui.warmPressScale
import com.ebchat.ui.warmSpeakerHaloBrush
import com.ebchat.ui.WarmCallTileColor

/**
 * v7 in-call UI. Self-contained: it takes plain state + callbacks and never touches
 * [CallEngine] or [GroupCallEngine] directly, so MainActivity / the coordinator can
 * wire it to either engine (or to previews/tests) without changing this file.
 *
 * Layout (1:1): large remote video (or a big avatar with initials when video is off),
 * caller name up top, timer + call-health dot, and exactly 6 controls in the bottom
 * row — Mute, Camera, Speaker, Screen-share, Audio/Video switch, End (red, larger).
 *
 * The caller supplies the video pictures through [remoteVideo] / [localVideo] slots
 * (typically an AndroidView hosting a SurfaceViewRenderer attached to the engine);
 * when a slot is empty the avatar is shown instead, so the screen also works for
 * audio-only calls with no renderer at all.
 */
data class CallParticipantV7(
    val uid: String,
    val name: String,
    val image: String = "",
    val videoOn: Boolean = false,
    val muted: Boolean = false,
    val isLocal: Boolean = false,
    val isActiveSpeaker: Boolean = false,
    val isScreenSharing: Boolean = false
)

data class CallScreenV7State(
    val callerName: String,
    val callerImage: String = "",
    /** True for a video call (or an audio call already upgraded to video). */
    val isVideo: Boolean = false,
    /** True while the call is still ringing on this phone (not yet answered). */
    val isIncoming: Boolean = false,
    /** Engine status: "calling", "ringing", "connecting", "connected", "reconnecting". */
    val status: String = "calling",
    /** Optional pre-formatted status line; derived from [status] when null. */
    val statusText: String? = null,
    val elapsedSeconds: Long = 0L,
    val muted: Boolean = false,
    val cameraOff: Boolean = false,
    val speakerOn: Boolean = false,
    val screenSharing: Boolean = false,
    /** The other side turned their camera off — show their avatar, not black video. */
    val remoteCameraOff: Boolean = false,
    /** Group variant: empty for a 1:1 call. */
    val participants: List<CallParticipantV7> = emptyList(),
    val activeSpeakerUid: String? = null
)

/** Every action the v7 call screen can trigger. All default to no-op for previews. */
data class CallScreenV7Callbacks(
    val onMute: () -> Unit = {},
    val onToggleCamera: () -> Unit = {},
    val onToggleSpeaker: () -> Unit = {},
    val onToggleScreenShare: () -> Unit = {},
    /** Audio <-> video switch for the current call. */
    val onSwitchAudioVideo: () -> Unit = {},
    val onEnd: () -> Unit = {},
    val onAnswer: () -> Unit = {},
    val onDecline: () -> Unit = {},
    /** "Reply with a message" on the incoming-call screen. */
    val onMessage: () -> Unit = {}
)

// v7.3 warm glass skin: deep warm-plum background with a soft coral wash,
// warm glass tiles, coral -> pink -> violet accent, pink halo on the active
// speaker, warm pill End button. End stays red and Answer stays green —
// those colours mean something.
private val CallBackground = warmCallBackgroundBrush()
private val CallTileBackground = WarmCallTileColor
private val CallPink = WarmGlassTokens.Pink
private val CallPinkViolet = WarmGlassTokens.Violet
private val EndRed = Color(0xFFE53935)
private val AnswerGreen = Color(0xFF2ECC71)

/** 1:1 call screen. Incoming (unanswered) calls render [CallScreenV7Incoming] instead. */
@Composable
fun CallScreenV7(
    state: CallScreenV7State,
    health: CallHealth = CallHealth(),
    callbacks: CallScreenV7Callbacks = CallScreenV7Callbacks(),
    modifier: Modifier = Modifier,
    remoteVideo: @Composable BoxScope.() -> Unit = {},
    localVideo: @Composable BoxScope.() -> Unit = {}
) {
    if (state.isIncoming && state.status != "connected") {
        CallScreenV7Incoming(state = state, callbacks = callbacks, modifier = modifier)
        return
    }
    val showRemoteVideo = state.isVideo && !state.remoteCameraOff
    Box(modifier.fillMaxSize().background(CallBackground)) {
        if (showRemoteVideo) {
            Box(Modifier.fillMaxSize()) { remoteVideo() }
            // Dark scrim so the name / timer stay readable over bright video.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent, Color.Black.copy(alpha = 0.55f))
                    )
                )
            )
        } else {
            // Audio call, or video with the remote camera off: big centred avatar.
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Soft warm halo behind the avatar — the liquid-glass glow.
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(240.dp)
                            .background(warmSpeakerHaloBrush(), CircleShape)
                    )
                    CallAvatarV7(
                        name = state.callerName,
                        image = state.callerImage,
                        size = 168,
                        initialsSize = 60.sp
                    )
                }
                Spacer(Modifier.height(20.dp))
                CallNameV7(name = state.callerName)
                Spacer(Modifier.height(10.dp))
                CallStatusLineV7(state = state, health = health)
                Spacer(Modifier.height(120.dp))
            }
        }
        if (showRemoteVideo) {
            // Name + timer float over the video, top-centre.
            Column(
                Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CallNameV7(name = state.callerName, overVideo = true)
                Spacer(Modifier.height(8.dp))
                CallStatusLineV7(state = state, health = health, overVideo = true)
            }
            // Self-view, top-end corner.
            Box(
                Modifier.align(Alignment.TopEnd)
                    .padding(top = 108.dp, end = 14.dp)
                    .size(width = 96.dp, height = 128.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(CallTileBackground)
                    .border(1.dp, CallPink.copy(alpha = .45f), RoundedCornerShape(20.dp))
            ) {
                localVideo()
                Text(
                    "You", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                )
            }
        }
        // Bottom row: exactly 6 controls.
        CallControlRowV7(
            state = state,
            callbacks = callbacks,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 28.dp)
        )
    }
}

/**
 * Group variant: the active speaker is large, everyone else sits in a grid below.
 * [videoSlot] renders one participant's live video inside their tile (empty = avatar).
 */
@Composable
fun GroupCallScreenV7(
    state: CallScreenV7State,
    health: CallHealth = CallHealth(),
    callbacks: CallScreenV7Callbacks = CallScreenV7Callbacks(),
    modifier: Modifier = Modifier,
    // Phase F (§9): tap a tile to open the host menu (mute / remove / captions).
    onParticipantClick: (CallParticipantV7) -> Unit = {},
    videoSlot: @Composable BoxScope.(CallParticipantV7) -> Unit = {}
) {
    val participants = state.participants
    val active = participants.firstOrNull { it.uid == state.activeSpeakerUid }
        ?: participants.firstOrNull { it.isActiveSpeaker }
        ?: participants.firstOrNull { !it.isLocal }
        ?: participants.firstOrNull()
    val others = participants.filterNot { it.uid == active?.uid }
    Box(modifier.fillMaxSize().background(CallBackground)) {
        Column(Modifier.fillMaxSize().padding(bottom = 118.dp)) {
            // Active speaker, large — a warm coral/pink halo and gradient rim
            // mark who is speaking.
            if (active != null) {
                Box(
                    Modifier.fillMaxWidth().weight(1f).padding(12.dp)
                        .background(warmSpeakerHaloBrush(), RoundedCornerShape(28.dp))
                ) {
                    Box(
                        Modifier.fillMaxSize().padding(5.dp)
                            .clip(RoundedCornerShape(24.dp)).background(CallTileBackground)
                            .border(2.dp, warmAccentBrush, RoundedCornerShape(24.dp))
                            .clickable { onParticipantClick(active) }
                    ) {
                        videoSlot(active)
                        if (!active.videoOn) {
                            CallAvatarV7(
                                name = active.name, image = active.image,
                                size = 120, initialsSize = 44.sp,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        ParticipantLabelV7(
                            participant = active, isActiveSpeaker = true,
                            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("Waiting for participants…", color = Color.White.copy(alpha = 0.7f))
                }
            }
            // Everyone else in a grid.
            if (others.isNotEmpty()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxWidth().height(196.dp).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(others, key = { it.uid }) { participant ->
                        Box(
                            Modifier.aspectRatio(1f).clip(RoundedCornerShape(20.dp))
                                .background(CallTileBackground)
                                .border(
                                    1.dp,
                                    if (participant.isActiveSpeaker) CallPink.copy(alpha = .6f) else Color.White.copy(alpha = .12f),
                                    RoundedCornerShape(20.dp)
                                )
                                .clickable { onParticipantClick(participant) }
                        ) {
                            videoSlot(participant)
                            if (!participant.videoOn) {
                                CallAvatarV7(
                                    name = participant.name, image = participant.image,
                                    size = 56, initialsSize = 20.sp,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                            ParticipantLabelV7(
                                participant = participant, isActiveSpeaker = false,
                                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                            )
                        }
                    }
                }
            }
            // Timer + health under the tiles.
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallHealthDotV7(health = health)
                Spacer(Modifier.width(8.dp))
                Text(
                    formatCallDurationV7(state.elapsedSeconds),
                    color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp
                )
            }
        }
        CallControlRowV7(
            state = state,
            callbacks = callbacks,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 28.dp)
        )
    }
}

/** Incoming call: big avatar + name, then Decline / Message / Answer. */
@Composable
fun CallScreenV7Incoming(
    state: CallScreenV7State,
    callbacks: CallScreenV7Callbacks = CallScreenV7Callbacks(),
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(CallBackground)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(0.18f))
            Box(contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(220.dp)
                        .background(warmSpeakerHaloBrush(), CircleShape)
                )
                CallAvatarV7(
                    name = state.callerName, image = state.callerImage,
                    size = 148, initialsSize = 54.sp
                )
            }
            Spacer(Modifier.height(18.dp))
            CallNameV7(name = state.callerName)
            Spacer(Modifier.height(10.dp))
            Text(
                if (state.isVideo) "Incoming video call" else "Incoming audio call",
                color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp
            )
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth().padding(bottom = 40.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                CallActionButtonV7(
                    icon = Icons.Default.CallEnd, label = "Decline",
                    background = EndRed, size = 68, onClick = callbacks.onDecline
                )
                CallActionButtonV7(
                    icon = Icons.Default.Message, label = "Message",
                    background = Color.White.copy(alpha = .12f), size = 56, onClick = callbacks.onMessage
                )
                CallActionButtonV7(
                    icon = Icons.Default.Call, label = "Answer",
                    background = AnswerGreen, size = 68, onClick = callbacks.onAnswer
                )
            }
        }
    }
}

/**
 * The bottom row: exactly 6 controls, no more.
 * Mute, Camera, Speaker, Screen-share, Audio/Video switch, End (red, larger).
 */
@Composable
private fun CallControlRowV7(
    state: CallScreenV7State,
    callbacks: CallScreenV7Callbacks,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CallControlButtonV7(
            icon = if (state.muted) Icons.Default.MicOff else Icons.Default.Mic,
            label = if (state.muted) "Unmute" else "Mute",
            active = state.muted, onClick = callbacks.onMute
        )
        CallControlButtonV7(
            icon = if (state.cameraOff) Icons.Default.VideocamOff else Icons.Default.Videocam,
            label = "Camera", active = state.cameraOff, onClick = callbacks.onToggleCamera
        )
        CallControlButtonV7(
            icon = if (state.speakerOn) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
            label = "Speaker", active = state.speakerOn, onClick = callbacks.onToggleSpeaker
        )
        CallControlButtonV7(
            icon = if (state.screenSharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
            label = if (state.screenSharing) "Stop share" else "Share",
            active = state.screenSharing, onClick = callbacks.onToggleScreenShare
        )
        CallControlButtonV7(
            icon = if (state.isVideo) Icons.Default.Call else Icons.Default.Videocam,
            label = if (state.isVideo) "Audio" else "Video",
            onClick = callbacks.onSwitchAudioVideo
        )
        // End: a warm red pill, larger than the other five.
        CallControlButtonV7(
            icon = Icons.Default.CallEnd, label = "End",
            pill = true, onClick = callbacks.onEnd
        )
    }
}

@Composable
private fun CallControlButtonV7(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    // v7.3: warm glass by default; an active control (muted, camera off…)
    // fills with the warm coral -> pink gradient instead of plain white.
    background: Color = Color.White.copy(alpha = .16f),
    size: Int = 56,
    /** Warm pill (End): wider than tall, coral-deep -> red gradient. */
    pill: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = warmPressScale(interactionSource)
    val shape = if (pill) RoundedCornerShape(999.dp) else CircleShape
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .then(if (pill) Modifier.width(88.dp).height(56.dp) else Modifier.size(size.dp))
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .clip(shape)
                .then(
                    when {
                        pill -> Modifier.background(warmEndCallBrush)
                        active -> Modifier.background(warmAccentBrush)
                        else -> Modifier.background(background)
                    }
                )
                .border(
                    1.dp,
                    if (active || pill) CallPink.copy(alpha = .6f) else Color.White.copy(alpha = .18f),
                    shape
                )
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon, label,
                tint = Color.White,
                modifier = Modifier.size(if (pill) 26.dp else (size * 0.45f).dp)
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun CallActionButtonV7(
    icon: ImageVector,
    label: String,
    background: Color,
    size: Int = 68,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = warmPressScale(interactionSource)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size.dp)
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .clip(CircleShape).background(background)
                .border(1.dp, Color.White.copy(alpha = .18f), CircleShape)
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size((size * 0.45f).dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
    }
}

/** Caller name: shrinks as the name gets longer, one line, ellipsis. */
@Composable
private fun CallNameV7(name: String, overVideo: Boolean = false) {
    val fontSize = when {
        name.length > 24 -> 20.sp
        name.length > 14 -> 24.sp
        else -> 28.sp
    }
    Text(
        text = name.ifBlank { "Convo Chat user" },
        color = Color.White,
        fontSize = fontSize,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(if (overVideo) 0.92f else 0.9f)
    )
}

@Composable
private fun CallStatusLineV7(
    state: CallScreenV7State,
    health: CallHealth,
    overVideo: Boolean = false
) {
    val status = state.statusText ?: when (state.status) {
        "connected" -> "Connected • ${formatCallDurationV7(state.elapsedSeconds)}"
        "calling" -> "Calling…"
        "ringing" -> "Ringing…"
        "reconnecting" -> "Reconnecting…"
        else -> "Connecting…"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        CallHealthDotV7(health = health)
        Spacer(Modifier.width(8.dp))
        Text(
            status, color = Color.White.copy(alpha = if (overVideo) 0.95f else 0.82f),
            fontSize = 14.sp, textAlign = TextAlign.Center
        )
    }
}

/** Green / yellow / red dot + RTT. Grey with no text while no sample has arrived yet. */
@Composable
fun CallHealthDotV7(health: CallHealth, modifier: Modifier = Modifier) {
    val color = when {
        health.rttMs == null -> Color(0xFF8A94A3)
        health.level == CallHealthLevel.GOOD -> Color(0xFF4CAF50)
        health.level == CallHealthLevel.DEGRADED -> Color(0xFFFFC107)
        else -> Color(0xFFF44336)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        if (health.rttMs != null) {
            Spacer(Modifier.width(5.dp))
            Text("${health.rttMs} ms", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
        }
    }
}

/** Big avatar: photo when present, otherwise initials on a coloured circle. */
@Composable
private fun CallAvatarV7(
    name: String,
    image: String,
    size: Int = 148,
    initialsSize: androidx.compose.ui.unit.TextUnit = 54.sp,
    modifier: Modifier = Modifier
) {
    // v7.3: warm coral -> pink -> violet gradient with a soft white rim (photo
    // covers it when present, so the gradient only shows behind initials).
    Box(
        modifier.size(size.dp).clip(CircleShape)
            .background(Brush.linearGradient(listOf(WarmGlassTokens.Coral, CallPink, CallPinkViolet)))
            .border(2.dp, Color.White.copy(alpha = .25f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initialsForV7(name), color = Color.White,
            fontSize = initialsSize, fontWeight = FontWeight.Bold
        )
        if (image.isNotBlank()) {
            AsyncImage(
                model = image, contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        }
    }
}

@Composable
private fun ParticipantLabelV7(
    participant: CallParticipantV7,
    isActiveSpeaker: Boolean,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (participant.muted) {
            Icon(
                Icons.Default.MicOff, "Muted", tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = participant.name + if (isActiveSpeaker) " • Speaking" else "",
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** First letters of the first two name parts, e.g. "Rakibul Islam" -> "RI". */
fun initialsForV7(name: String): String {
    val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "?"
    return parts.take(2).joinToString("") { it.first().uppercaseChar().toString() }
}

fun formatCallDurationV7(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0L)
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, secs)
    else "%02d:%02d".format(minutes, secs)
}
