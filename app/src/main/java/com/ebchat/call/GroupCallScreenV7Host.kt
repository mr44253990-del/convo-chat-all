package com.ebchat.call

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.ebchat.data.Group
import com.ebchat.data.User
import com.ebchat.ui.WarmGlassTokens
import com.ebchat.ui.tr
import com.ebchat.ui.FirebaseAuthSafe
import kotlinx.coroutines.delay
import org.webrtc.SurfaceViewRenderer

/**
 * v7 group-call host: reuses the old [GroupCallScreen]'s join logic
 * (permissions -> start/join, onRoomReady, ended-by-host handling, add-people,
 * screen-share, PiP) but renders [GroupCallScreenV7] instead of the old grid.
 *
 * MainActivity's "group_call" route points here. The old [GroupCallScreen] file
 * stays in the repo until this host is verified on a real device.
 *
 * Phase F (§9) closed the gaps below: the engine now samples real WebRTC
 * stats (CallHealthMonitor + inbound-rtp audio levels), so the v7 screen
 * shows a real health dot, the loudest speaker gets the large tile, the
 * Audio/Video switch goes both ways, sustained POOR health auto-downgrades
 * local video to audio-only, and tapping a tile opens the host menu
 * (mute / remove / captions / recording hook). Live captions text and real
 * call recording are still hooks, not transcription/recording — the toggles
 * only share the on/off state with the room.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupCallScreenV7Host(
    group: Group,
    video: Boolean,
    onClose: () -> Unit,
    onMinimize: () -> Unit = {},
    onRoomReady: (String) -> Unit = {},
    joinRoomId: String? = null,
    autoStart: Boolean = true,
    /** People who can be added while the call is running (friends / group members). */
    candidates: List<User> = emptyList(),
    /** Ring the picked people: (userIds, roomId, video). */
    onInvite: (List<String>, String, Boolean) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val state by GroupCallEngine.state.collectAsState()
    var permissionResult by remember { mutableStateOf<Map<String, Boolean>?>(null) }
    var started by remember { mutableStateOf(false) }
    var joinRequested by remember { mutableStateOf(autoStart) }
    var showAddPeople by remember { mutableStateOf(false) }
    var sawLiveCall by remember { mutableStateOf(false) }
    val localUid = FirebaseAuthSafe.currentUserUid().orEmpty()

    BackHandler(enabled = started && state.status !in listOf("idle", "ended", "failed")) { onMinimize() }

    // The call is over (host ended it for everyone, we were removed, or the last
    // person left): tell the user why and close instead of leaving frozen tiles.
    LaunchedEffect(state.status) {
        if (state.status in listOf("connected", "reconnecting", "active")) sawLiveCall = true
        if (sawLiveCall && state.status in listOf("ended", "removed")) {
            val reason = when {
                state.endedByHost -> "The host ended the call for everyone"
                state.status == "removed" -> "You were removed from the call"
                else -> "Call ended"
            }
            Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
            delay(350)
            onClose()
        }
    }
    // Tell everyone when someone raises a hand.
    val raisedNames = state.participants.filter { it.hand && it.uid != localUid }.map { it.name }
    LaunchedEffect(raisedNames.size) {
        if (raisedNames.isNotEmpty()) Toast.makeText(context, "✋ ${raisedNames.last()} raised a hand", Toast.LENGTH_SHORT).show()
    }

    val upgradeCameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (!GroupCallEngine.upgradeToVideo()) Toast.makeText(context, "Could not start the camera", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(context, "Camera permission is needed for video", Toast.LENGTH_SHORT).show()
    }
    val switchToVideo: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (!GroupCallEngine.upgradeToVideo()) Toast.makeText(context, "Could not start the camera", Toast.LENGTH_SHORT).show()
        } else upgradeCameraLauncher.launch(Manifest.permission.CAMERA)
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result -> permissionResult = result }

    LaunchedEffect(group.id, joinRequested) {
        if (!joinRequested) return@LaunchedEffect
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (video) add(Manifest.permission.CAMERA)
        }
        val missing = needed.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) permissionResult = needed.associateWith { true }
        else permissionsLauncher.launch(missing.toTypedArray())
    }

    LaunchedEffect(permissionResult, joinRequested) {
        val result = permissionResult ?: return@LaunchedEffect
        val audioGranted = result[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cameraGranted = result[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!joinRequested || (!started && !audioGranted)) return@LaunchedEffect
        if (!started && audioGranted) {
            started = true
            // Returning to a call that is already running (from the floating pill): don't start a new one.
            GroupCallEngine.state.value.let { live ->
                if (live.groupId == group.id && live.status !in listOf("idle", "ended", "failed")) return@LaunchedEffect
            }
            val startCall: ((Boolean) -> Unit) -> Unit = { ready ->
                if (joinRoomId.isNullOrBlank()) {
                    try {
                        (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                            .vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
                    } catch (_: Exception) {
                    }
                    GroupCallEngine.start(
                        app = context,
                        groupId = group.id,
                        groupName = group.name,
                        memberIds = group.members,
                        video = video && cameraGranted,
                        onReady = ready
                    )
                } else {
                    GroupCallEngine.join(
                        app = context,
                        roomId = joinRoomId,
                        groupId = group.id,
                        groupName = group.name,
                        memberIds = group.members,
                        video = video && cameraGranted,
                        onReady = ready
                    )
                }
            }
            startCall { ok ->
                if (!ok) started = false
                else if (joinRoomId.isNullOrBlank()) {
                    GroupCallEngine.state.value.roomId.takeIf { it.isNotBlank() }?.let(onRoomReady)
                }
            }
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            GroupCallEngine.startScreenShare(result.data!!)
        }
    }

    // Add-people dialog (same flow as the old screen).
    if (showAddPeople) {
        val inCall = remember(state.participants) { state.participants.map { it.uid }.toSet() }
        var query by remember { mutableStateOf("") }
        var picked by remember { mutableStateOf(setOf<String>()) }
        val options = remember(candidates, inCall, query, group.members) {
            candidates.filter { it.uid !in inCall && it.uid != localUid }
                .filter { query.isBlank() || it.name.contains(query, true) || it.username.contains(query, true) }
                .sortedWith(compareByDescending<User> { it.uid in group.members }.thenByDescending { it.isOnline }.thenBy { it.name.lowercase() })
                .take(40)
        }
        AlertDialog(
            onDismissRequest = { showAddPeople = false },
            title = { Text("Add people to this call", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "They get a call invitation and can join right away.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Search people") }, modifier = Modifier.fillMaxWidth())
                    if (options.isEmpty()) Text("No one else to add.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(options, key = { it.uid }) { person ->
                            val on = person.uid in picked
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .clickable { picked = if (on) picked - person.uid else picked + person.uid }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = .16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(person.name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    if (person.profileImageUrl.isNotBlank()) coil.compose.AsyncImage(
                                        person.profileImageUrl, null,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier.matchParentSize().clip(CircleShape)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(person.name.ifBlank { "Convo Chat user" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (person.uid in group.members) "Group member" + (if (person.isOnline) " · online" else "") else "@${person.username}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Checkbox(checked = on, onCheckedChange = { picked = if (on) picked - person.uid else picked + person.uid })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = picked.isNotEmpty(), onClick = {
                    val ids = picked.toList()
                    val roomId = state.roomId
                    showAddPeople = false
                    GroupCallEngine.addMembers(ids) { ok ->
                        if (ok) {
                            onInvite(ids, roomId, state.video)
                            Toast.makeText(context, "Invitation sent to ${ids.size}", Toast.LENGTH_SHORT).show()
                        } else Toast.makeText(context, "Only the host can add people on this server version", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Invite ${picked.size.takeIf { it > 0 } ?: ""}".trim()) }
            },
            dismissButton = { TextButton(onClick = { showAddPeople = false }) { Text("Cancel") } }
        )
    }

    // PiP: MainActivity keeps this route composed while the floating window is up.
    val inPip by CallPipState.inPip.collectAsState()
    if (inPip && state.status !in listOf("idle", "ended", "failed")) {
        GroupCallPipContent(state)
        return
    }

    // Elapsed timer for the v7 screen.
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.connectedAt, state.status) {
        while (state.connectedAt > 0L && state.status != "ended") {
            elapsedSeconds = (System.currentTimeMillis() - state.connectedAt) / 1000L
            delay(1000)
        }
    }

    // Phase F (§9): real call health from WebRTC stats (was a default, no-data object).
    val callHealth by GroupCallEngine.health.collectAsState()
    // Phase F (§9): tap a tile for the host menu (mute / remove / captions / recording).
    var hostMenuParticipant by remember { mutableStateOf<CallParticipantV7?>(null) }

    val participants = remember(state.participants, state.video, state.cameraOff, state.muted, state.screenSharing, state.handRaised, state.activeSpeakerUid) {
        buildList {
            add(
                CallParticipantV7(
                    uid = localUid,
                    name = (if (state.handRaised) "✋ " else "") + GroupCallEngine.localName.ifBlank { "You" },
                    image = GroupCallEngine.localImage,
                    videoOn = state.video && !state.cameraOff,
                    muted = state.muted,
                    isLocal = true,
                    isActiveSpeaker = state.activeSpeakerUid == localUid,
                    isScreenSharing = state.screenSharing
                )
            )
            state.participants.filter { it.uid != localUid }.forEach {
                add(
                    CallParticipantV7(
                        uid = it.uid,
                        name = (if (it.hand) "✋ " else "") + it.name,
                        image = it.image,
                        videoOn = it.video,
                        muted = it.muted || it.hostMuted,
                        isActiveSpeaker = state.activeSpeakerUid == it.uid
                    )
                )
            }
        }
    }
    val v7State = CallScreenV7State(
        callerName = group.name,
        isVideo = state.video,
        isIncoming = false,
        status = state.status,
        elapsedSeconds = elapsedSeconds,
        muted = state.muted,
        cameraOff = state.cameraOff,
        speakerOn = state.speaker,
        screenSharing = state.screenSharing,
        participants = participants,
        activeSpeakerUid = state.activeSpeakerUid
    )
    val callbacks = CallScreenV7Callbacks(
        onMute = { GroupCallEngine.toggleMute() },
        onToggleCamera = { GroupCallEngine.toggleCamera() },
        onToggleSpeaker = { GroupCallEngine.toggleSpeaker() },
        onToggleScreenShare = {
            if (state.screenSharing) GroupCallEngine.stopScreenShare()
            else {
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(manager.createScreenCaptureIntent())
            }
        },
        // Phase F (§9): audio <-> video both ways — video now really switches
        // down to audio (GroupCallEngine.switchToAudio).
        onSwitchAudioVideo = { if (!state.video) switchToVideo() else GroupCallEngine.switchToAudio() },
        onEnd = { GroupCallEngine.end(); onClose() }
    )

    Box(Modifier.fillMaxSize()) {
        when {
            !joinRequested -> {
                // v7.3 warm glass skin: warm plum glass card with a warm pink rim.
                Card(
                    modifier = Modifier.fillMaxWidth().padding(12.dp)
                        .border(1.dp, WarmGlassTokens.Pink.copy(alpha = .45f), RoundedCornerShape(24.dp)),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2E1826).copy(alpha = 0.95f))
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Group call ready", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Join ${group.name} when you are ready. No one will be notified again when you re-open this room.")
                        Button(
                            onClick = {
                                permissionResult = null
                                joinRequested = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = WarmGlassTokens.Pink, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            androidx.compose.material3.Icon(Icons.Default.Call, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(tr("Join Call"))
                        }
                    }
                }
            }
            state.status == "failed" -> {
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(state.error ?: "Group call failed", color = MaterialTheme.colorScheme.error)
                    Button(
                        onClick = {
                            GroupCallEngine.end()
                            started = false
                            val cameraAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (joinRoomId.isNullOrBlank()) {
                                GroupCallEngine.start(context, group.id, group.name, group.members, video && cameraAllowed) { ok ->
                                    started = ok
                                    if (ok) GroupCallEngine.state.value.roomId.takeIf { it.isNotBlank() }?.let(onRoomReady)
                                }
                            } else {
                                GroupCallEngine.join(context, joinRoomId, group.id, group.name, group.members, video && cameraAllowed) { ok ->
                                    started = ok
                                }
                            }
                        }
                    ) {
                        androidx.compose.material3.Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Retry call")
                    }
                }
            }
            else -> {
                GroupCallScreenV7(
                    state = v7State,
                    // Phase F (§9): real health from WebRTC stats; the dot stays
                    // grey until the first sample arrives (never fake bars).
                    health = callHealth,
                    onParticipantClick = { hostMenuParticipant = it },
                    callbacks = callbacks,
                    videoSlot = { participant ->
                        if (participant.isLocal) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext -> SurfaceViewRenderer(viewContext) },
                                update = { renderer -> GroupCallEngine.attachLocalRenderer(renderer) },
                                onRelease = { GroupCallEngine.detachLocalRenderer(it) }
                            )
                        } else {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext -> SurfaceViewRenderer(viewContext) },
                                update = { renderer -> GroupCallEngine.attachRemoteRenderer(participant.uid, renderer) },
                                onRelease = { GroupCallEngine.detachRemoteRenderer(participant.uid, it) }
                            )
                        }
                    }
                )
                // Add people + raise hand live above the v7 control row (the row
                // itself has exactly 6 controls and no room for them).
                // Phase F (§9): say so when poor connection paused our video.
                if (state.autoDowngradedToAudio && state.status in listOf("connected", "reconnecting", "active")) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = .55f),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 168.dp)
                            .border(1.dp, WarmGlassTokens.Pink.copy(alpha = .45f), RoundedCornerShape(50))
                    ) {
                        Text(
                            "Video paused — poor connection (tap Camera to restart video)",
                            color = Color.White, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
                if (state.status in listOf("connected", "reconnecting", "active")) {
                    Row(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color.White.copy(alpha = .16f),
                            modifier = Modifier.clickable { showAddPeople = true }
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Icon(Icons.Default.PersonAdd, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add people", color = Color.White, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            // v7.3: a raised hand fills warm pink instead of white.
                            color = if (state.handRaised) WarmGlassTokens.Pink else Color.White.copy(alpha = .16f),
                            modifier = Modifier.clickable { GroupCallEngine.toggleHand() }
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (state.handRaised) "Lower hand" else "Raise hand ✋",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }
        }
        // Phase F (§9): host menu — mute / remove (host only), captions and the
        // recording hook, previously only on the old group-call screen.
        hostMenuParticipant?.let { p ->
            val isHost = GroupCallEngine.isHost()
            val target = state.participants.find { it.uid == p.uid }
            Dialog(onDismissRequest = { hostMenuParticipant = null }) {
                // v7.3 warm glass skin: warm cream card with a soft pink rim.
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = WarmGlassTokens.Cream,
                    modifier = Modifier.border(1.dp, WarmGlassTokens.Pink.copy(alpha = .25f), RoundedCornerShape(28.dp))
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (p.muted) Text("Muted", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.captionsEnabled) Text("Captions on", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.recording) Text("Recording on", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (isHost && !p.isLocal && target != null) {
                            Button(onClick = {
                                GroupCallEngine.hostMuteParticipant(target.uid, !target.hostMuted)
                                hostMenuParticipant = null
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (target.hostMuted) "Unmute participant" else "Mute participant")
                            }
                            Button(
                                onClick = { GroupCallEngine.removeParticipant(p.uid); hostMenuParticipant = null },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Remove from call") }
                        }
                        OutlinedButton(
                            onClick = { GroupCallEngine.toggleCaptions(); hostMenuParticipant = null },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (state.captionsEnabled) "Disable captions" else "Enable captions") }
                        if (isHost) {
                            OutlinedButton(
                                onClick = { GroupCallEngine.toggleRecordingHook(); hostMenuParticipant = null },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (state.recording) "Stop recording" else "Start recording") }
                        }
                        TextButton(onClick = { hostMenuParticipant = null }, modifier = Modifier.fillMaxWidth()) { Text("Close") }
                    }
                }
            }
        }
        if (joinRequested && state.status in listOf("connecting", "idle", "reconnecting")) {
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    state.error ?: "Connecting to ${group.name}…",
                    color = Color.White.copy(alpha = .8f),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}
