package com.ebchat.call

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ebchat.service.CallForegroundService
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*
import java.util.UUID
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Small-group WebRTC mesh engine. It deliberately uses the existing RTDB and TURN
 * gateway, so no new client secret or Worker binding is required. Mesh is capped
 * at eight participants to support compact group calls while keeping mobile CPU/bandwidth bounded.
 */
data class GroupCallParticipant(
    val uid: String,
    val name: String = "Convo Chat user",
    val image: String = "",
    val video: Boolean = true,
    val muted: Boolean = false,
    val connected: Boolean = false,
    val hostMuted: Boolean = false,
    val quality: String = "unknown",
    val iceState: String = "new",
    /** "Raise hand": asks for a turn to speak without interrupting. */
    val hand: Boolean = false
)

data class GroupCallState(
    val roomId: String = "",
    val groupId: String = "",
    val groupName: String = "",
    val status: String = "idle",
    val participants: List<GroupCallParticipant> = emptyList(),
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val video: Boolean = false,
    val cameraOff: Boolean = false,
    val screenSharing: Boolean = false,
    val connectedAt: Long = 0L,
    val hostId: String = "",
    val captionsEnabled: Boolean = false,
    val recording: Boolean = false,
    val error: String? = null,
    /** True when the room was closed by its host (everyone is disconnected together). */
    val endedByHost: Boolean = false,
    val handRaised: Boolean = false,
    /** Phase F (§9): uid of the loudest remote speaker right now (null when nobody speaks). */
    val activeSpeakerUid: String? = null,
    /** Phase F (§9): local video was switched off automatically by poor connection. */
    val autoDowngradedToAudio: Boolean = false
)

object GroupCallEngine {
    private const val TAG = "GROUP_CALL"
    /** Mesh limit: at most 8 people can be connected in one group call at once. */
    const val MAX_GROUP_CALL_PARTICIPANTS = 8
    /** Shown when someone tries to join a full group call (English + Bengali). */
    const val GROUP_CALL_FULL_MESSAGE = "This group call is full — up to 8 people can join at once (এই গ্রুপ কলে সর্বোচ্চ ৮ জন যোগ দিতে পারে)"
    /** Everyone in the group may join; only [MAX_GROUP_CALL_PARTICIPANTS] can be connected at once (mesh). */
    private const val MAX_ROOM_MEMBERS = 60
    private const val DEFAULT_WORKER = "https://convo-chat-companion.mr4425390.workers.dev"
    /** TURN credentials follow the admin's "calls" worker routing; primary/default otherwise. */
    private val GATEWAY: String get() = com.ebchat.data.WorkerRouter.resolve("calls", com.ebchat.data.WorkerRouter.primary.value.ifBlank { DEFAULT_WORKER }) + "/turn-credentials"

    private val _state = MutableStateFlow(GroupCallState())
    val state: StateFlow<GroupCallState> = _state
    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- Phase F (§9): call health, active speaker, auto-downgrade ----
    /** Live health from WebRTC stats (RTT/jitter/loss); null fields until the first sample. */
    private val healthMonitor = CallHealthMonitor()
    val health: StateFlow<CallHealth> = healthMonitor.health
    private val statsHandler = Handler(Looper.getMainLooper())
    private var statsSampling = false
    /** Consecutive POOR samples; 3 in a row (about 6 s) triggers auto-downgrade. */
    private var poorSamples = 0
    private val statsSampler = object : Runnable {
        override fun run() {
            if (!statsSampling) return
            sampleGroupStats()
            statsHandler.postDelayed(this, CallHealthMonitor.SAMPLE_INTERVAL_MS)
        }
    }

    // ---- v7 fast-connect: TURN pre-fetch, ICE pre-gather, signalling retry ----
    /** TURN credentials are cached for 1 h and refreshed once they are 45 min old. */
    private const val ICE_CACHE_TTL_MS = 60 * 60 * 1000L
    private const val ICE_CACHE_REFRESH_MS = 45 * 60 * 1000L
    /** Signalling (offer/answer/candidate, room open) writes: 3 attempts, backoff 1 s / 2 s / 4 s. */
    private const val SIGNALLING_MAX_ATTEMPTS = 3
    private const val SIGNALLING_RETRY_BASE_DELAY_MS = 1_000L
    private const val PRE_GATHER_TIMEOUT_MS = 5_000L

    @Volatile private var cachedIceServers: List<PeerConnection.IceServer>? = null
    @Volatile private var iceServersFetchedAt = 0L
    private var icePreGatheredAt = 0L
    private var iceProbe: PeerConnection? = null
    private var iceProbeCloseRunnable: Runnable? = null

    /**
     * Pre-fetch TURN credentials — call at app start and/or when a group chat opens,
     * so joining a group call connects from the 1 h cache instead of waiting on the
     * TURN gateway. Safe to call repeatedly; a fresh cache answers without a network call.
     */
    fun prefetchTurnCredentials() {
        fetchIceServers { _, _ -> }
    }

    /**
     * Warms the WebRTC stack before the user taps to join: factory init + TURN
     * pre-fetch + one throwaway PeerConnection that gathers ICE candidates (STUN
     * binding + TURN allocation path) so the real call's gathering starts warm. ICE
     * candidates are per-PeerConnection and cannot be reused — this only warms the
     * stack and the network path, it does not transfer candidates to the real call.
     */
    fun warmUp(app: Context) {
        if (!initialize(app)) return
        prefetchTurnCredentials()
        preGatherIceCandidates(app)
    }

    /** See [warmUp]: pre-gathers ICE candidates on a throwaway PeerConnection. */
    fun preGatherIceCandidates(app: Context) {
        if (!initialize(app)) return
        if (System.currentTimeMillis() - icePreGatheredAt < ICE_CACHE_REFRESH_MS) return
        if (iceProbe != null) return
        val servers = cachedIceServers ?: fallbackIceServers()
        runCatching {
            val config = PeerConnection.RTCConfiguration(servers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            val probe = factory?.createPeerConnection(config, object : PeerConnection.Observer {
                override fun onIceCandidate(candidate: IceCandidate) {}
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                    if (state == PeerConnection.IceGatheringState.COMPLETE) closeIceProbe()
                }
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
                override fun onAddStream(stream: MediaStream?) {}
                override fun onRemoveStream(stream: MediaStream?) {}
                override fun onDataChannel(channel: DataChannel?) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
            }) ?: return
            iceProbe = probe
            probe.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(sdp: SessionDescription) {
                    probe.setLocalDescription(SimpleSdpObserver(), sdp)
                }
            }, MediaConstraints())
            iceProbeCloseRunnable = Runnable { closeIceProbe() }
            mainHandler.postDelayed(iceProbeCloseRunnable!!, PRE_GATHER_TIMEOUT_MS)
        }.onFailure { Log.w(TAG, "ICE pre-gather failed", it); closeIceProbe() }
    }

    private fun closeIceProbe() {
        iceProbeCloseRunnable?.let(mainHandler::removeCallbacks)
        iceProbeCloseRunnable = null
        iceProbe?.let { probe -> runCatching { probe.close(); probe.dispose() } }
        iceProbe = null
        icePreGatheredAt = System.currentTimeMillis()
    }

    /**
     * Opens (createRoom) or reads (join) the room node with retry: 3 attempts,
     * backoff 1 s / 2 s / 4 s. [onOpened] receives the room snapshot when joining,
     * null when creating.
     */
    private fun openRoomWithRetry(
        ref: DatabaseReference,
        roomData: Map<String, Any?>,
        createRoom: Boolean,
        onOpened: (DataSnapshot?) -> Unit,
        onFailed: (String) -> Unit,
        attempt: Int = 1,
        delayMs: Long = SIGNALLING_RETRY_BASE_DELAY_MS
    ) {
        fun retryOrFail(error: Throwable) {
            if (attempt < SIGNALLING_MAX_ATTEMPTS) {
                mainHandler.postDelayed(
                    { openRoomWithRetry(ref, roomData, createRoom, onOpened, onFailed, attempt + 1, delayMs * 2) },
                    delayMs
                )
            } else onFailed(error.localizedMessage ?: "Could not open group call")
        }
        if (createRoom) {
            ref.setValue(roomData)
                .addOnSuccessListener { onOpened(null) }
                .addOnFailureListener(::retryOrFail)
        } else {
            ref.get()
                .addOnSuccessListener { snapshot -> onOpened(snapshot) }
                .addOnFailureListener(::retryOrFail)
        }
    }

    private data class PeerSlot(
        val uid: String,
        val peer: PeerConnection,
        var remoteVideo: VideoTrack? = null,
        var connected: Boolean = false,
        @Volatile var needsRenegotiation: Boolean = false
    )

    /** Profile name/photo from the app's own user record (Firebase Auth often has neither). */
    @Volatile var localName: String = ""
    @Volatile var localImage: String = ""

    private var context: Context? = null
    private var factory: PeerConnectionFactory? = null
    private var eglBase: EglBase? = null
    private var localAudio: AudioTrack? = null
    private var localVideo: VideoTrack? = null
    private var videoSource: VideoSource? = null
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private val remoteRenderers = ConcurrentHashMap<String, MutableSet<SurfaceViewRenderer>>()
    // Compose may create a SurfaceViewRenderer before EGL is ready. Track successful
    // init calls by renderer identity so a failed bind can be retried safely.
    private val initializedRenderers = Collections.newSetFromMap(IdentityHashMap<SurfaceViewRenderer, Boolean>())
    // A remote track may arrive before the PeerSlot is published or before Compose creates its renderer.
    // Keep it briefly so the host never loses the first video track and renders a permanent black tile.
    private val pendingRemoteTracks = ConcurrentHashMap<String, VideoTrack>()
    private val peers = ConcurrentHashMap<String, PeerSlot>()
    // ICE candidates can arrive before the corresponding remote SDP on mobile networks.
    // Queue them per peer and flush only after setRemoteDescription succeeds.
    private val pendingCandidates = ConcurrentHashMap<String, MutableList<IceCandidate>>()
    private var roomRef: DatabaseReference? = null
    private var participantsListener: ChildEventListener? = null
    private var signalListener: ChildEventListener? = null
    private var participantRefs = mutableMapOf<String, DatabaseReference>()
    private var myUid: String = ""
    private var activeMemberIds: List<String> = emptyList()
    private var isClosing = false
    private var hostId: String = ""
    private var roomValueListener: ValueEventListener? = null

    @Synchronized
    private fun initialize(app: Context): Boolean {
        if (factory != null) return true
        return runCatching {
            context = app.applicationContext
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(app.applicationContext)
                    .setEnableInternalTracer(false).createInitializationOptions()
            )
            eglBase = EglBase.create()
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
                .createPeerConnectionFactory()
            factory != null
        }.onFailure { Log.e(TAG, "WebRTC initialization failed", it) }.getOrDefault(false)
    }

    fun start(
        app: Context,
        groupId: String,
        groupName: String,
        memberIds: List<String>,
        video: Boolean,
        onReady: (Boolean) -> Unit
    ) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) { onReady(false); return }
        val selected = memberIds.distinct().toMutableList().apply {
            if (!contains(user.uid)) add(0, user.uid)
        }.take(MAX_ROOM_MEMBERS)
        val roomId = UUID.randomUUID().toString()
        joinInternal(app, roomId, groupId, groupName, selected, video, createRoom = true, onReady)
    }

    fun join(
        app: Context,
        roomId: String,
        groupId: String,
        groupName: String,
        memberIds: List<String>,
        video: Boolean,
        onReady: (Boolean) -> Unit
    ) {
        val selected = memberIds.distinct().take(MAX_ROOM_MEMBERS)
        joinInternal(app, roomId, groupId, groupName, selected, video, createRoom = false, onReady)
    }

    private fun joinInternal(
        app: Context,
        roomId: String,
        groupId: String,
        groupName: String,
        memberIds: List<String>,
        video: Boolean,
        createRoom: Boolean,
        onReady: (Boolean) -> Unit
    ) {
        if (!initialize(app)) { onReady(false); return }
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) { onReady(false); return }
        if (_state.value.status !in listOf("idle", "ended", "failed")) { onReady(true); return }
        myUid = user.uid
        activeMemberIds = memberIds
        isClosing = false
        val ref = FirebaseDatabase.getInstance().getReference("groupCalls").child(roomId)
        roomRef = ref
        hostId = if (createRoom) myUid else ""
        _state.value = GroupCallState(roomId, groupId, groupName, "connecting", video = video, hostId = hostId)
        startStatsSampling()
        fetchIceServers { servers, error ->
            if (error != null) { fail(error); onReady(false); return@fetchIceServers }
            if (!createLocalMedia(video)) { fail("Could not start microphone/camera"); onReady(false); return@fetchIceServers }
            val displayName = localName.ifBlank { user.displayName.orEmpty() }.ifBlank { "Convo Chat user" }
            val me = mapOf(
                "uid" to myUid, "name" to displayName,
                "image" to localImage.ifBlank { user.photoUrl?.toString() ?: "" }, "video" to video,
                "muted" to false, "joinedAt" to System.currentTimeMillis()
            )
            val roomData = mapOf(
                "roomId" to roomId, "groupId" to groupId, "groupName" to groupName,
                "hostId" to myUid, "status" to "active", "video" to video,
                "memberIds" to memberIds.associateWith { true },
                "createdAt" to System.currentTimeMillis(),
                "expiresAt" to System.currentTimeMillis() + 60 * 60 * 1000L
            )
            openRoomWithRetry(ref, roomData, createRoom, onOpened = { result ->
                // Early exits (ended room / full room) set `proceed = false` so the
                // join step below is skipped.
                var proceed = true
                if (!createRoom) {
                    val room = result as? DataSnapshot
                    hostId = room?.child("hostId")?.getValue(String::class.java).orEmpty()
                    _state.value = _state.value.copy(hostId = hostId)
                    if (room?.child("status")?.getValue(String::class.java) == "ended") {
                        clearGroupPointer(groupId, roomId)
                        fail("This call has already ended"); onReady(false); proceed = false
                    } else {
                        val live = room?.child("participants")?.children?.count { it.child("removed").getValue(Boolean::class.java) != true && it.key != myUid } ?: 0
                        if (live >= MAX_GROUP_CALL_PARTICIPANTS) { fail(GROUP_CALL_FULL_MESSAGE); onReady(false); proceed = false }
                    }
                } else publishGroupPointer(groupId, roomId, displayName, video)
                if (proceed) {
                ref.child("participants").child(myUid).setValue(me).addOnSuccessListener {
                    if (!createRoom && memberIds.isNotEmpty()) {
                        ref.child("participants").get().addOnSuccessListener { snapshot ->
                            snapshot.children.forEach { participant -> participantFrom(participant)?.let(::upsertParticipant) }
                            watchRoom(ref, servers)
                            onReady(true)
                        }
                    } else {
                        watchRoom(ref, servers)
                        onReady(true)
                    }
                    // Losing the connection only removes this participant. The room itself is
                    // closed explicitly: by the host (ends it for everyone) or by the last person.
                    ref.child("participants").child(myUid).onDisconnect().removeValue()
                    ref.child("lastActiveAt").setValue(ServerValue.TIMESTAMP)
                }.addOnFailureListener { fail(it.localizedMessage ?: "Could not join group call"); onReady(false) }
                }
            }, onFailed = { fail(it); onReady(false) })
        }
    }

    private fun watchRoom(ref: DatabaseReference, servers: List<PeerConnection.IceServer>) {
        roomValueListener = ref.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!isClosing && snapshot.child("status").getValue(String::class.java) == "ended") {
                    // The host hung up: the whole group call ends for every participant.
                    val byHost = hostId.isNotBlank() && hostId != myUid
                    cleanup("ended")
                    if (byHost) _state.value = _state.value.copy(endedByHost = true, error = "The host ended the call")
                    return
                }
                val remoteHostId = snapshot.child("hostId").getValue(String::class.java).orEmpty()
                if (remoteHostId.isNotBlank()) {
                    hostId = remoteHostId
                    _state.value = _state.value.copy(hostId = remoteHostId)
                }
                val meeting = snapshot.child("meetingState")
                _state.value = _state.value.copy(
                    captionsEnabled = meeting.child("captionsEnabled").getValue(Boolean::class.java) ?: false,
                    recording = meeting.child("recording").getValue(Boolean::class.java) ?: false
                )
            }
            override fun onCancelled(error: DatabaseError) { Log.w(TAG, "Room state listener cancelled: ${error.message}") }
        })
        participantsListener = ref.child("participants").addChildEventListener(object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                if (snapshot.child("removed").getValue(Boolean::class.java) == true) {
                    handleHostRemoval(snapshot.key)
                    return
                }
                participantFrom(snapshot)?.let { participant ->
                    applyParticipantState(participant)
                    if (participant.uid != myUid) {
                        val offerer = myUid < participant.uid
                        ensurePeer(participant.uid, servers, offerer)
                    }
                }
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                if (snapshot.child("removed").getValue(Boolean::class.java) == true) {
                    handleHostRemoval(snapshot.key)
                    return
                }
                participantFrom(snapshot)?.let { participant ->
                    applyParticipantState(participant)
                    if (participant.uid != myUid) ensurePeer(participant.uid, servers, myUid < participant.uid)
                }
            }
            override fun onChildRemoved(snapshot: DataSnapshot) {
                val uid = snapshot.key ?: return
                removePeer(uid)
                _state.value = _state.value.copy(participants = _state.value.participants.filterNot { it.uid == uid })
            }
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) { fail(error.message) }
        })
        signalListener = ref.child("signals").child(myUid).addChildEventListener(object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                handleSignal(snapshot, servers)
                snapshot.ref.removeValue()
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) { fail(error.message) }
        })
        _state.value = _state.value.copy(status = "connected", connectedAt = System.currentTimeMillis())
        activateRuntime()
    }

    private fun participantFrom(snapshot: DataSnapshot): GroupCallParticipant? {
        val uid = snapshot.key ?: snapshot.child("uid").getValue(String::class.java) ?: return null
        return GroupCallParticipant(
            uid = uid,
            name = snapshot.child("name").getValue(String::class.java) ?: "Convo Chat user",
            image = snapshot.child("image").getValue(String::class.java).orEmpty(),
            video = snapshot.child("video").getValue(Boolean::class.java) ?: true,
            muted = snapshot.child("muted").getValue(Boolean::class.java) ?: false,
            connected = uid == myUid || peers[uid]?.connected == true,
            hostMuted = snapshot.child("hostMuted").getValue(Boolean::class.java) ?: false,
            hand = snapshot.child("hand").getValue(Boolean::class.java) ?: false,
            quality = if (uid == myUid) "good" else "unknown",
            iceState = if (uid == myUid) "local" else "new"
        )
    }

    private fun applyParticipantState(participant: GroupCallParticipant) {
        if (participant.uid == myUid) {
            val effectiveMuted = participant.muted || participant.hostMuted
            localAudio?.setEnabled(!effectiveMuted)
            _state.value = _state.value.copy(muted = effectiveMuted)
        }
        upsertParticipant(participant)
    }

    private fun handleHostRemoval(uid: String?) {
        if (uid.isNullOrBlank()) return
        if (uid == myUid) {
            cleanup("removed")
        } else {
            removePeer(uid)
            _state.value = _state.value.copy(participants = _state.value.participants.filterNot { it.uid == uid })
        }
    }

    private fun upsertParticipant(participant: GroupCallParticipant) {
        val old = _state.value.participants
        val next = (old.filterNot { it.uid == participant.uid } + participant)
            .sortedWith(compareByDescending<GroupCallParticipant> { it.uid == myUid }.thenBy { it.name })
        _state.value = _state.value.copy(participants = next)
    }

    private fun createLocalMedia(video: Boolean): Boolean = runCatching {
        val f = factory ?: error("WebRTC factory unavailable")
        val audioSource = f.createAudioSource(MediaConstraints())
        localAudio = f.createAudioTrack("group_audio_$myUid", audioSource)
        if (video) {
            val app = context ?: error("Missing context")
            videoCapturer = createCameraCapturer(app) ?: error("No camera available")
            surfaceTextureHelper = SurfaceTextureHelper.create("Convo Group Camera", eglBase!!.eglBaseContext)
            videoSource = f.createVideoSource(false)
            // Follow the proven 1:1 call order: start the capturer before creating and
            // publishing the track. Several Camera2 devices do not deliver frames when
            // the track is created/sent before capture has been initialized.
            videoCapturer!!.initialize(surfaceTextureHelper, app, videoSource!!.capturerObserver)
            videoCapturer!!.startCapture(720, 1280, 24)
            localVideo = f.createVideoTrack("group_video_$myUid", videoSource)
            localVideo?.setEnabled(true)
            localVideo?.let { track -> localRenderer?.let(track::addSink) }
        }
        true
    }.onFailure { Log.e(TAG, "Local media failed", it) }.getOrDefault(false)

    private fun ensurePeer(remoteUid: String, servers: List<PeerConnection.IceServer>, offerer: Boolean) {
        if (remoteUid == myUid || peers.containsKey(remoteUid)) return
        val f = factory ?: return
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = f.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                sendSignal(remoteUid, mapOf("kind" to "candidate", "from" to myUid, "sdpMid" to candidate.sdpMid, "sdpMLineIndex" to candidate.sdpMLineIndex, "sdp" to candidate.sdp))
            }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                val connected = state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED
                peers[remoteUid]?.connected = connected
                updateParticipantConnection(remoteUid, connected, qualityForIceState(state), state.name.lowercase())
                when (state) {
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.CHECKING -> {
                        if (!isClosing) _state.value = _state.value.copy(status = "reconnecting")
                    }
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        if (!isClosing) _state.value = _state.value.copy(status = "connected", error = null)
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        removePeer(remoteUid)
                        if (!isClosing) _state.value = _state.value.copy(status = "reconnecting", error = "Connection to ${remoteUid.take(8)} was interrupted")
                    }
                    else -> Unit
                }
            }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionReceivingChange(p0: Boolean) = Unit
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) {
                // Older WebRTC builds/devices may deliver the remote video through
                // onAddStream instead of Unified Plan's onAddTrack. Support both so
                // the caller never gets a black remote tile when the peer is connected.
                stream?.videoTracks?.firstOrNull()?.let { attachRemoteVideo(remoteUid, it) }
            }
            override fun onRemoveStream(p0: MediaStream?) = Unit
            override fun onDataChannel(p0: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                (receiver?.track() as? VideoTrack)?.let { attachRemoteVideo(remoteUid, it) }
                streams?.firstOrNull()?.videoTracks?.firstOrNull()?.let { attachRemoteVideo(remoteUid, it) }
            }
        }) ?: return
        localAudio?.let { pc.addTrack(it, listOf("group")) }
        localVideo?.let { track ->
            track.setEnabled(true)
            pc.addTrack(track, listOf("group"))
        }
        peers[remoteUid] = PeerSlot(remoteUid, pc)
        pendingRemoteTracks.remove(remoteUid)?.let { track -> attachRemoteVideo(remoteUid, track) }
        if (offerer) pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                sendSignal(remoteUid, mapOf("kind" to "offer", "from" to myUid, "sdp" to sdp.description))
            }
            override fun onCreateFailure(error: String) { Log.w(TAG, "Offer failed for $remoteUid: $error") }
        }, MediaConstraints())
    }

    private fun handleSignal(snapshot: DataSnapshot, servers: List<PeerConnection.IceServer>) {
        val from = snapshot.child("from").getValue(String::class.java) ?: return
        val kind = snapshot.child("kind").getValue(String::class.java) ?: return
        ensurePeer(from, servers, offerer = false)
        val slot = peers[from] ?: return
        when (kind) {
            "offer" -> {
                val sdp = snapshot.child("sdp").getValue(String::class.java) ?: return
                val applyOffer = {
                    slot.peer.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            flushPendingCandidates(from, slot.peer)
                            slot.peer.createAnswer(object : SimpleSdpObserver() {
                                override fun onCreateSuccess(answer: SessionDescription) {
                                    slot.peer.setLocalDescription(object : SimpleSdpObserver() {
                                        override fun onSetSuccess() { mainHandler.post { renegotiateIfNeeded(slot) } }
                                    }, answer)
                                    sendSignal(from, mapOf("kind" to "answer", "from" to myUid, "sdp" to answer.description))
                                }
                            }, MediaConstraints())
                        }
                    }, SessionDescription(SessionDescription.Type.OFFER, sdp))
                }
                if (slot.peer.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
                    // Both sides offered at once (e.g. both switched to video). The lower uid wins;
                    // the other side rolls back, answers, then re-offers its own change.
                    if (myUid < from) return
                    slot.needsRenegotiation = true
                    slot.peer.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() { applyOffer() }
                        override fun onSetFailure(error: String) { applyOffer() }
                    }, SessionDescription(SessionDescription.Type.ROLLBACK, ""))
                } else applyOffer()
            }
            "answer" -> snapshot.child("sdp").getValue(String::class.java)?.let {
                slot.peer.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        flushPendingCandidates(from, slot.peer)
                        mainHandler.post { renegotiateIfNeeded(slot) }
                    }
                }, SessionDescription(SessionDescription.Type.ANSWER, it))
            }
            "candidate" -> {
                val mid = snapshot.child("sdpMid").getValue(String::class.java)
                val index = snapshot.child("sdpMLineIndex").getValue(Int::class.java) ?: 0
                val sdp = snapshot.child("sdp").getValue(String::class.java) ?: return
                val candidate = IceCandidate(mid, index, sdp)
                if (slot.peer.remoteDescription == null) {
                    pendingCandidates.getOrPut(from) { mutableListOf() }.add(candidate)
                } else {
                    slot.peer.addIceCandidate(candidate)
                }
            }
        }
    }

    private fun attachRemoteVideo(uid: String, track: VideoTrack) {
        mainHandler.post {
            val slot = peers[uid]
            if (slot == null) {
                pendingRemoteTracks[uid] = track
                return@post
            }
            pendingRemoteTracks.remove(uid)
            if (slot.remoteVideo !== track) {
                slot.remoteVideo?.let { old -> remoteRenderers[uid]?.forEach(old::removeSink) }
                slot.remoteVideo = track
            }
            remoteRenderers[uid]?.forEach { renderer ->
                runCatching { track.setEnabled(true); track.addSink(renderer) }
                    .onFailure { Log.w(TAG, "Remote renderer bind failed for $uid", it) }
            }
        }
    }

    /** Signalling write with retry: 3 attempts, backoff 1 s / 2 s / 4 s. */
    private fun sendSignal(targetUid: String, values: Map<String, Any?>, attempt: Int = 1, delayMs: Long = SIGNALLING_RETRY_BASE_DELAY_MS) {
        val ref = roomRef?.child("signals")?.child(targetUid)?.push() ?: return
        ref.setValue(values).addOnFailureListener {
            if (attempt < SIGNALLING_MAX_ATTEMPTS) {
                mainHandler.postDelayed({ sendSignal(targetUid, values, attempt + 1, delayMs * 2) }, delayMs)
            } else Log.w(TAG, "Signal to $targetUid failed after $SIGNALLING_MAX_ATTEMPTS attempts")
        }
    }

    private fun flushPendingCandidates(uid: String, peer: PeerConnection) {
        val queued = pendingCandidates.remove(uid) ?: return
        queued.forEach { candidate ->
            runCatching { peer.addIceCandidate(candidate) }
                .onFailure { Log.w(TAG, "Queued ICE candidate failed for $uid", it) }
        }
    }

    private fun updateParticipantConnection(uid: String, connected: Boolean, quality: String = "unknown", iceState: String = "new") {
        val old = _state.value.participants.firstOrNull { it.uid == uid } ?: return
        upsertParticipant(old.copy(connected = connected, quality = quality, iceState = iceState))
    }

    private fun qualityForIceState(state: PeerConnection.IceConnectionState): String = when (state) {
        PeerConnection.IceConnectionState.CONNECTED,
        PeerConnection.IceConnectionState.COMPLETED -> "good"
        PeerConnection.IceConnectionState.CHECKING,
        PeerConnection.IceConnectionState.NEW -> "fair"
        PeerConnection.IceConnectionState.DISCONNECTED -> "poor"
        PeerConnection.IceConnectionState.FAILED,
        PeerConnection.IceConnectionState.CLOSED -> "offline"
        else -> "unknown"
    }

    fun isHost(): Boolean = hostId.isNotBlank() && hostId == myUid

    fun toggleCaptions() {
        val enabled = !_state.value.captionsEnabled
        roomRef?.child("meetingState")?.child("captionsEnabled")?.setValue(enabled)
        _state.value = _state.value.copy(captionsEnabled = enabled)
    }

    fun toggleRecordingHook() {
        if (!isHost()) return
        val enabled = !_state.value.recording
        roomRef?.child("meetingState")?.child("recording")?.setValue(enabled)
        _state.value = _state.value.copy(recording = enabled)
    }

    fun hostMuteParticipant(uid: String, muted: Boolean) {
        if (!isHost() || uid == myUid) return
        roomRef?.child("participants")?.child(uid)?.child("hostMuted")?.setValue(muted)
    }

    fun removeParticipant(uid: String) {
        if (!isHost() || uid == myUid) return
        roomRef?.child("participants")?.child(uid)?.child("removed")?.setValue(true)
    }

    fun toggleHand() {
        val raised = !_state.value.handRaised
        roomRef?.child("participants")?.child(myUid)?.child("hand")?.setValue(raised)
        _state.value = _state.value.copy(handRaised = raised)
    }

    fun toggleMute() {
        val muted = !_state.value.muted
        localAudio?.setEnabled(!muted)
        roomRef?.child("participants")?.child(myUid)?.child("muted")?.setValue(muted)
        _state.value = _state.value.copy(muted = muted)
    }

    fun toggleCamera() {
        if (_state.value.screenSharing) return
        // Turning the camera on when none has been started yet (call began as audio / screen share).
        if (_state.value.cameraOff && videoCapturer == null) { recoverLocalVideo(); return }
        val off = !_state.value.cameraOff
        localVideo?.setEnabled(!off)
        roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(!off)
        // Phase F (§9): turning the camera back on clears an auto-downgrade.
        _state.value = _state.value.copy(cameraOff = off, autoDowngradedToAudio = if (off) _state.value.autoDowngradedToAudio else false)
    }

    // ---- Phase F (§9): health / active speaker / downgrade ----
    private fun firstConnectedPeer(): PeerConnection? =
        peers.values.firstOrNull { it.connected }?.peer ?: peers.values.firstOrNull()?.peer

    /** Starts the 2 s stats loop (health + active speaker). No-op when already running. */
    fun startStatsSampling() {
        if (statsSampling) return
        statsSampling = true
        poorSamples = 0
        healthMonitor.start { firstConnectedPeer() }
        statsHandler.post(statsSampler)
    }

    fun stopStatsSampling() {
        statsSampling = false
        statsHandler.removeCallbacks(statsSampler)
        healthMonitor.stop()
        poorSamples = 0
    }

    /**
     * One stats pass: health comes from [CallHealthMonitor]; the active speaker
     * is the remote peer with the loudest inbound-rtp `audioLevel` (WebRTC
     * reports 0.0–1.0 per audio track). Nothing is shown when no peer is
     * loud enough — silence is silence, not a guessed speaker.
     */
    private fun sampleGroupStats() {
        healthMonitor.sampleNow()
        val slots = peers.values.toList()
        if (slots.isEmpty()) { publishActiveSpeaker(emptyMap()); return }
        val levels = ConcurrentHashMap<String, Double>()
        val pending = AtomicInteger(slots.size)
        slots.forEach { slot ->
            runCatching {
                slot.peer.getStats(RTCStatsCollectorCallback { report ->
                    var level = 0.0
                    report.statsMap.values.forEach { stat ->
                        if (stat.type == "inbound-rtp" && stat.members["kind"] == "audio") {
                            (stat.members["audioLevel"] as? Number)?.toDouble()?.let { if (it > level) level = it }
                        }
                    }
                    levels[slot.uid] = level
                    if (pending.decrementAndGet() == 0) publishActiveSpeaker(levels)
                })
            }.onFailure {
                if (pending.decrementAndGet() == 0) publishActiveSpeaker(levels)
            }
        }
    }

    private fun publishActiveSpeaker(levels: Map<String, Double>) {
        val best = levels.entries.filter { it.value > 0.02 }.maxByOrNull { it.value }
        val uid = best?.key
        if (uid != _state.value.activeSpeakerUid) {
            _state.value = _state.value.copy(activeSpeakerUid = uid)
        }
        // Sustained POOR health (3 samples, ~6 s) drops local video to audio-only
        // so the call stays intelligible instead of freezing for everyone.
        if (healthMonitor.health.value.level == CallHealthLevel.POOR) poorSamples++ else poorSamples = 0
        if (poorSamples >= 3 && _state.value.video && !_state.value.cameraOff && !_state.value.screenSharing) {
            poorSamples = 0
            downgradeToAudio(auto = true)
        }
    }

    /** Manual audio-only switch (the Audio/Video control when already on video). */
    fun switchToAudio() = downgradeToAudio(auto = false)

    private fun downgradeToAudio(auto: Boolean) {
        if (!_state.value.video || _state.value.cameraOff) return
        localVideo?.setEnabled(false)
        roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(false)
        _state.value = _state.value.copy(cameraOff = true, autoDowngradedToAudio = auto)
        Log.i(TAG, "Group call downgraded to audio-only" + if (auto) " (poor connection)" else " (manual)")
    }

    fun switchCamera() {
        runCatching { (videoCapturer as? CameraVideoCapturer)?.switchCamera(null) }
    }

    /** Recover a camera capture after a transient device/background renderer failure. */
    fun recoverLocalVideo(): Boolean {
        val app = context ?: return false
        val source = videoSource ?: return false
        if (!_state.value.video || _state.value.screenSharing) return false
        return runCatching {
            videoCapturer?.stopCapture()
            videoCapturer?.dispose()
            val camera = createCameraCapturer(app) ?: error("No camera available")
            camera.initialize(surfaceTextureHelper, app, source.capturerObserver)
            camera.startCapture(720, 1280, 24)
            videoCapturer = camera
            localVideo?.setEnabled(true)
            localVideo?.let(::replacePublishedVideoTrack)
            roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(true)
            _state.value = _state.value.copy(cameraOff = false, error = null)
            CallForegroundService.start(
                app,
                "group:${_state.value.roomId}",
                _state.value.groupName,
                _state.value.video,
                groupId = _state.value.groupId,
                roomId = _state.value.roomId,
                groupName = _state.value.groupName,
                memberIds = activeMemberIds
            )
            localRenderer?.let { renderer -> localVideo?.addSink(renderer) }
            true
        }.onFailure { Log.e(TAG, "Local video recovery failed", it) }.getOrDefault(false)
    }

    private fun renegotiate(slot: PeerSlot) {
        if (isClosing) return
        if (slot.peer.signalingState() != PeerConnection.SignalingState.STABLE) { slot.needsRenegotiation = true; return }
        slot.needsRenegotiation = false
        slot.peer.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                slot.peer.setLocalDescription(SimpleSdpObserver(), sdp)
                sendSignal(slot.uid, mapOf("kind" to "offer", "from" to myUid, "sdp" to sdp.description))
            }
            override fun onCreateFailure(error: String) { Log.w(TAG, "Renegotiation offer failed for ${slot.uid}: $error") }
        }, MediaConstraints())
    }

    private fun renegotiateIfNeeded(slot: PeerSlot) {
        if (slot.needsRenegotiation && slot.peer.signalingState() == PeerConnection.SignalingState.STABLE) renegotiate(slot)
    }

    /**
     * Audio → video upgrade during a live group call. Starts the camera, publishes the new
     * track to every connected peer and renegotiates, so nobody has to hang up and call again.
     */
    fun upgradeToVideo(): Boolean {
        if (_state.value.video) return true
        val app = context ?: return false
        val f = factory ?: return false
        if (_state.value.status !in listOf("connected", "reconnecting", "active")) return false
        return runCatching {
            val camera = createCameraCapturer(app) ?: error("No camera available")
            surfaceTextureHelper = SurfaceTextureHelper.create("Convo Group Camera", eglBase!!.eglBaseContext)
            val source = f.createVideoSource(false)
            camera.initialize(surfaceTextureHelper, app, source.capturerObserver)
            camera.startCapture(720, 1280, 24)
            videoCapturer = camera
            videoSource = source
            val track = f.createVideoTrack("group_video_$myUid", source)
            track.setEnabled(true)
            localVideo = track
            peers.values.forEach { slot ->
                runCatching { slot.peer.addTrack(track, listOf("group")) }
                    .onFailure { Log.w(TAG, "Could not publish video to ${slot.uid}", it) }
                renegotiate(slot)
            }
            roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(true)
            _state.value = _state.value.copy(video = true, cameraOff = false, error = null)
            upsertParticipantVideo(myUid, true)
            CallForegroundService.start(
                app, "group:${_state.value.roomId}", _state.value.groupName, true,
                groupId = _state.value.groupId, roomId = _state.value.roomId,
                groupName = _state.value.groupName, memberIds = activeMemberIds
            )
            refreshLocalRenderer()
            if (!_state.value.speaker) toggleSpeaker()
            true
        }.onFailure { Log.e(TAG, "Video upgrade failed", it) }.getOrDefault(false)
    }

    private fun upsertParticipantVideo(uid: String, video: Boolean) {
        _state.value = _state.value.copy(participants = _state.value.participants.map { if (it.uid == uid) it.copy(video = video) else it })
    }

    /** Lets more people into the running call (ring them with [onInvite]). Host rights not required. */
    fun addMembers(uids: List<String>, onDone: (Boolean) -> Unit = {}) {
        val ref = roomRef ?: return onDone(false)
        val fresh = uids.filter { it.isNotBlank() && it != myUid }.distinct()
        if (fresh.isEmpty()) return onDone(false)
        ref.child("memberIds").updateChildren(fresh.associateWith { true })
            .addOnSuccessListener { activeMemberIds = (activeMemberIds + fresh).distinct(); onDone(true) }
            .addOnFailureListener { Log.w(TAG, "Could not add call members: ${it.message}"); onDone(false) }
    }

    fun memberIds(): List<String> = activeMemberIds

    private val audioRouteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun publishGroupPointer(groupId: String, roomId: String, hostName: String, video: Boolean) {
        if (groupId.isBlank()) return
        runCatching {
            com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("groups").document(groupId).update(
                mapOf(
                    "activeCallRoomId" to roomId, "activeCallHostId" to myUid, "activeCallHostName" to hostName,
                    "activeCallVideo" to video, "activeCallStartedAt" to System.currentTimeMillis()
                )
            )
        }
    }

    /** Removes the "Join call" bar from the group chat, but only if it still points at [roomId]. */
    fun clearGroupPointer(groupId: String, roomId: String) {
        if (groupId.isBlank() || roomId.isBlank()) return
        runCatching {
            val doc = com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("groups").document(groupId)
            doc.get().addOnSuccessListener { snap ->
                if (snap.getString("activeCallRoomId") == roomId) {
                    doc.update(mapOf("activeCallRoomId" to "", "activeCallStartedAt" to 0L))
                }
            }
        }
    }

    fun toggleSpeaker() {
        val app = context ?: return
        val manager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val enabled = !_state.value.speaker
        // Update the UI first; audio routing can block for a while on some phones, so it runs
        // off the main thread (this is what used to freeze the call animations).
        _state.value = _state.value.copy(speaker = enabled)
        audioRouteExecutor.execute {
            runCatching {
                manager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    if (enabled) manager.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let(manager::setCommunicationDevice)
                    else manager.clearCommunicationDevice()
                } else @Suppress("DEPRECATION") run { manager.isSpeakerphoneOn = enabled }
            }
        }
    }

    /** True when screen sharing was started from an audio-only call (no camera to return to). */
    private var screenShareWithoutCamera = false

    /**
     * Screen sharing in a group call — works from video AND audio calls. Android 14+ only allows
     * capture once the media-projection foreground service is running, so this waits for it
     * (capturing earlier used to crash the app from a background thread).
     */
    fun startScreenShare(permissionData: Intent): Boolean {
        val app = context ?: return false
        val f = factory ?: return false
        if (_state.value.status !in listOf("connected", "reconnecting", "active")) return false
        val requestedAt = System.currentTimeMillis()
        val startService: (Boolean, Boolean) -> Unit = { video, share ->
            runCatching {
                CallForegroundService.start(
                    app, "group:${_state.value.roomId}", _state.value.groupName, video, screenShare = share,
                    groupId = _state.value.groupId, roomId = _state.value.roomId, groupName = _state.value.groupName, memberIds = activeMemberIds
                )
            }
        }
        startService(true, true)
        fun attempt(triesLeft: Int) {
            val ready = android.os.Build.VERSION.SDK_INT < 34 || CallForegroundService.projectionForegroundAt >= requestedAt
            if (!ready && triesLeft > 0) { mainHandler.postDelayed({ attempt(triesLeft - 1) }, 100); return }
            val ok = ready && beginScreenCapture(app, f, permissionData)
            if (!ok) {
                android.widget.Toast.makeText(app, "Screen sharing could not start on this phone", android.widget.Toast.LENGTH_LONG).show()
                startService(_state.value.video && !screenShareWithoutCamera, false)
            }
        }
        mainHandler.postDelayed({ attempt(40) }, 120)
        return true
    }

    private fun beginScreenCapture(app: Context, f: PeerConnectionFactory, permissionData: Intent): Boolean = runCatching {
        runCatching { videoCapturer?.stopCapture() }
        videoCapturer?.dispose(); videoCapturer = null
        if (surfaceTextureHelper == null) surfaceTextureHelper = SurfaceTextureHelper.create("Convo Group Camera", eglBase!!.eglBaseContext)
        val source = videoSource ?: f.createVideoSource(true).also { videoSource = it }
        val capturer = ScreenCapturerAndroid(permissionData, object : MediaProjection.Callback() {
            override fun onStop() { mainHandler.post { stopScreenShare() } }
        })
        val metrics = app.resources.displayMetrics
        val scale = (720f / metrics.widthPixels.coerceAtLeast(1)).coerceAtMost(1f)
        capturer.initialize(surfaceTextureHelper, app, source.capturerObserver)
        capturer.startCapture((metrics.widthPixels * scale).toInt().coerceAtLeast(360) / 2 * 2, (metrics.heightPixels * scale).toInt().coerceAtLeast(640) / 2 * 2, 15)
        videoCapturer = capturer
        val existing = localVideo
        screenShareWithoutCamera = existing == null || !_state.value.video
        val track = existing ?: f.createVideoTrack("group_video_$myUid", source).also { localVideo = it }
        track.setEnabled(true)
        if (existing == null) peers.values.forEach { slot ->
            // Audio call: publish the new screen track to everyone and renegotiate.
            runCatching { slot.peer.addTrack(track, listOf("group")) }
            renegotiate(slot)
        }
        roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(true)
        _state.value = _state.value.copy(video = true, screenSharing = true, cameraOff = false)
        upsertParticipantVideo(myUid, true)
        refreshLocalRenderer()
        true
    }.onFailure { Log.e(TAG, "Screen share failed", it) }.getOrDefault(false)

    fun stopScreenShare(): Boolean {
        val app = context ?: return false
        val source = videoSource ?: return false
        if (!_state.value.screenSharing) return true
        if (screenShareWithoutCamera) {
            // The call had no camera before sharing: just stop the screen, do not start a camera.
            screenShareWithoutCamera = false
            return runCatching {
                runCatching { videoCapturer?.stopCapture() }
                videoCapturer?.dispose(); videoCapturer = null
                localVideo?.setEnabled(false)
                roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(false)
                _state.value = _state.value.copy(screenSharing = false, cameraOff = true)
                upsertParticipantVideo(myUid, false)
                CallForegroundService.start(
                    app, "group:${_state.value.roomId}", _state.value.groupName, false,
                    groupId = _state.value.groupId, roomId = _state.value.roomId, groupName = _state.value.groupName, memberIds = activeMemberIds
                )
                true
            }.getOrDefault(false)
        }
        return runCatching {
            videoCapturer?.stopCapture(); videoCapturer?.dispose()
            val camera = createCameraCapturer(app) ?: error("No camera available")
            camera.initialize(surfaceTextureHelper, app, source.capturerObserver)
            camera.startCapture(720, 1280, 24)
            videoCapturer = camera
            localVideo?.setEnabled(true)
            localVideo?.let(::replacePublishedVideoTrack)
            roomRef?.child("participants")?.child(myUid)?.child("video")?.setValue(true)
            _state.value = _state.value.copy(screenSharing = false, cameraOff = false)
            CallForegroundService.start(
                app,
                "group:${_state.value.roomId}",
                _state.value.groupName,
                _state.value.video,
                screenShare = false,
                groupId = _state.value.groupId,
                roomId = _state.value.roomId,
                groupName = _state.value.groupName,
                memberIds = activeMemberIds
            )
            localRenderer?.let { renderer -> localVideo?.addSink(renderer) }
            true
        }.onFailure { Log.e(TAG, "Camera restore failed", it) }.getOrDefault(false)
    }

    private fun replacePublishedVideoTrack(track: VideoTrack) {
        track.setEnabled(true)
        peers.values.forEach { slot ->
            val videoSender = slot.peer.senders.firstOrNull { sender -> sender.track()?.kind() == MediaStreamTrack.VIDEO_TRACK_KIND }
            runCatching {
                if (videoSender != null) videoSender.setTrack(track, false)
                else slot.peer.addTrack(track, listOf("group"))
            }.onFailure { Log.w(TAG, "Video sender replacement failed for ${slot.uid}", it) }
        }
        mainHandler.post { localRenderer?.let { track.addSink(it) } }
    }

    fun attachLocalRenderer(renderer: SurfaceViewRenderer) {
        mainHandler.post {
            if (localRenderer !== renderer) {
                localRenderer?.let { old ->
                    runCatching { localVideo?.removeSink(old) }
                    initializedRenderers.remove(old)
                }
                localRenderer = renderer
            }
            val eglContext = eglBase?.eglBaseContext
            if (eglContext == null) {
                // Keep the reference; the next retry binds the track after EGL is ready.
                mainHandler.postDelayed({
                    if (localRenderer === renderer && !isClosing) attachLocalRenderer(renderer)
                }, 100L)
                return@post
            }
            runCatching {
                if (initializedRenderers.add(renderer)) {
                    renderer.init(eglContext, null)
                    renderer.setEnableHardwareScaler(true)
                    renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                    renderer.setMirror(true)
                }
                localVideo?.let { track ->
                    track.setEnabled(true)
                    track.removeSink(renderer)
                    track.addSink(renderer)
                }
            }.onFailure {
                initializedRenderers.remove(renderer)
                Log.w(TAG, "Local renderer bind failed", it)
                if (localRenderer === renderer && !isClosing) {
                    mainHandler.postDelayed({ attachLocalRenderer(renderer) }, 250L)
                }
            }
        }
    }

    fun refreshLocalRenderer() {
        mainHandler.post {
            val renderer = localRenderer ?: return@post
            val track = localVideo ?: return@post
            runCatching {
                track.setEnabled(true)
                track.removeSink(renderer)
                track.addSink(renderer)
            }.onFailure { Log.w(TAG, "Local renderer refresh failed", it) }
        }
    }

    fun attachRemoteRenderer(uid: String, renderer: SurfaceViewRenderer) {
        mainHandler.post {
            val renderers = remoteRenderers.getOrPut(uid) { ConcurrentHashMap.newKeySet() }
            renderers.add(renderer)
            val eglContext = eglBase?.eglBaseContext
            if (eglContext == null) {
                mainHandler.postDelayed({
                    if (remoteRenderers[uid]?.contains(renderer) == true && !isClosing) attachRemoteRenderer(uid, renderer)
                }, 100L)
                return@post
            }
            runCatching {
                if (initializedRenderers.add(renderer)) {
                    renderer.init(eglContext, null)
                    renderer.setEnableHardwareScaler(true)
                    renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                    renderer.setMirror(false)
                }
                val track = peers[uid]?.remoteVideo ?: pendingRemoteTracks.remove(uid)
                track?.let { videoTrack ->
                    peers[uid]?.remoteVideo = videoTrack
                    videoTrack.setEnabled(true)
                    videoTrack.addSink(renderer)
                }
            }.onFailure {
                initializedRenderers.remove(renderer)
                Log.w(TAG, "Remote renderer bind failed for $uid", it)
                if (remoteRenderers[uid]?.contains(renderer) == true && !isClosing) {
                    mainHandler.postDelayed({ attachRemoteRenderer(uid, renderer) }, 250L)
                }
            }
        }
    }

    fun detachLocalRenderer(renderer: SurfaceViewRenderer) {
        mainHandler.post {
            runCatching { localVideo?.removeSink(renderer) }
            if (localRenderer === renderer) localRenderer = null
            initializedRenderers.remove(renderer)
            runCatching { renderer.release() }
        }
    }

    fun detachRemoteRenderer(uid: String, renderer: SurfaceViewRenderer) {
        mainHandler.post {
            runCatching { peers[uid]?.remoteVideo?.removeSink(renderer) }
            remoteRenderers[uid]?.let { renderers ->
                renderers.remove(renderer)
                if (renderers.isEmpty()) remoteRenderers.remove(uid, renderers)
            }
            initializedRenderers.remove(renderer)
            runCatching { renderer.release() }
        }
    }

    /**
     * Hang up. The host ends the call for the whole group; anyone else only leaves, and the
     * call keeps running for the others. The last person to leave also closes the room.
     */
    fun end() {
        if (isClosing || _state.value.status in listOf("idle", "ended", "failed")) return
        val current = _state.value
        val others = current.participants.count { it.uid != myUid }
        val closesRoom = isHost() || others == 0
        roomRef?.child("participants")?.child(myUid)?.removeValue()
        if (closesRoom) {
            roomRef?.child("status")?.setValue("ended")
            clearGroupPointer(current.groupId, current.roomId)
        }
        cleanup("ended")
    }

    /** Leave without closing the room even when hosting (the next participant keeps talking). */
    fun leave() {
        if (isClosing || _state.value.status in listOf("idle", "ended", "failed")) return
        roomRef?.child("participants")?.child(myUid)?.removeValue()
        cleanup("ended")
    }

    private fun removePeer(uid: String) {
        peers.remove(uid)?.peer?.let { runCatching { it.close(); it.dispose() } }
        pendingCandidates.remove(uid)
        pendingRemoteTracks.remove(uid)
        remoteRenderers.remove(uid)
        updateParticipantConnection(uid, false)
    }

    private fun activateRuntime() {
        context?.let { app ->
            CallForegroundService.start(
                app,
                "group:${_state.value.roomId}",
                _state.value.groupName,
                _state.value.video,
                screenShare = false,
                groupId = _state.value.groupId,
                roomId = _state.value.roomId,
                groupName = _state.value.groupName,
                memberIds = activeMemberIds
            )
            val manager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
        }
    }

    private fun cleanup(finalStatus: String) {
        if (isClosing) return
        isClosing = true
        stopStatsSampling()
        roomRef?.child("participants")?.child(myUid)?.removeValue()
        participantsListener?.let { roomRef?.child("participants")?.removeEventListener(it) }
        signalListener?.let { roomRef?.child("signals")?.child(myUid)?.removeEventListener(it) }
        roomValueListener?.let { roomRef?.removeEventListener(it) }
        participantsListener = null; signalListener = null; roomValueListener = null
        peers.values.forEach { slot ->
            runCatching { slot.remoteVideo?.let { track -> remoteRenderers[slot.uid]?.forEach(track::removeSink) } }
            runCatching { slot.peer.close(); slot.peer.dispose() }
        }
        runCatching { localVideo?.let { track -> localRenderer?.let(track::removeSink) } }
        remoteRenderers.values.flatten().forEach { renderer -> runCatching { renderer.release() } }
        localRenderer?.let { renderer -> runCatching { renderer.release() } }
        initializedRenderers.clear()
        peers.clear(); remoteRenderers.clear(); pendingRemoteTracks.clear(); localRenderer = null
        runCatching { videoCapturer?.stopCapture() }; videoCapturer?.dispose(); videoCapturer = null
        surfaceTextureHelper?.dispose(); surfaceTextureHelper = null
        localVideo?.dispose(); localVideo = null; videoSource?.dispose(); videoSource = null
        localAudio?.dispose(); localAudio = null
        context?.let(CallForegroundService::stop)
        activeMemberIds = emptyList()
        hostId = ""
        runCatching {
            val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (manager != null) audioRouteExecutor.execute {
                runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) manager.clearCommunicationDevice()
                    else @Suppress("DEPRECATION") run { manager.isSpeakerphoneOn = false }
                    manager.mode = AudioManager.MODE_NORMAL
                }
            }
        }
        _state.value = _state.value.copy(status = finalStatus, hostId = "", captionsEnabled = false, recording = false, speaker = false, screenSharing = false, activeSpeakerUid = null, autoDowngradedToAudio = false)
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        _state.value = _state.value.copy(status = "failed", error = message)
        cleanup("failed")
    }

    private fun createCameraCapturer(app: Context): VideoCapturer? {
        val enumerator: CameraEnumerator = if (Camera2Enumerator.isSupported(app)) Camera2Enumerator(app) else Camera1Enumerator(false)
        enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }?.let { enumerator.createCapturer(it, null)?.let { cap -> return cap } }
        return enumerator.deviceNames.firstOrNull()?.let { name -> enumerator.createCapturer(name, null) }
    }

    /** Public STUN servers used when the TURN gateway cannot be reached; most networks connect with these. */
    private fun fallbackIceServers(): List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder(listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302")).createIceServer()
    )

    /**
     * Loads TURN credentials, from the 1 h cache when fresh. Under 45 min old the cache
     * is used as-is (fast connect); 45–60 min old it is used *and* refreshed in the
     * background; older than 1 h (or empty) it is fetched from the gateway. Only real
     * TURN answers are cached — the public-STUN fallback is static and never cached.
     * v5.5: this can no longer fail a call or crash the app — a network error, an HTTP
     * error or an unreadable answer now falls back to public STUN servers, so answering
     * always continues.
     */
    private fun fetchIceServers(callback: (List<PeerConnection.IceServer>, String?) -> Unit) {
        val now = System.currentTimeMillis()
        val cached = cachedIceServers
        if (cached != null) {
            val age = now - iceServersFetchedAt
            if (age < ICE_CACHE_REFRESH_MS) return callback(cached, null)
            if (age < ICE_CACHE_TTL_MS) {
                callback(cached, null)
                fetchIceServersFromNetwork { _, _ -> }
                return
            }
        }
        fetchIceServersFromNetwork(callback)
    }

    private fun fetchIceServersFromNetwork(callback: (List<PeerConnection.IceServer>, String?) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser ?: return callback(emptyList(), "Please sign in again")
        var delivered = false
        fun deliver(servers: List<PeerConnection.IceServer>) { mainHandler.post { if (!delivered) { delivered = true; callback(servers, null) } } }
        user.getIdToken(false).addOnSuccessListener { result ->
            val token = result.token
            if (token.isNullOrBlank()) { deliver(fallbackIceServers()); return@addOnSuccessListener }
            runCatching {
                val request = Request.Builder().url(GATEWAY).header("Authorization", "Bearer $token")
                    .post("{}".toRequestBody("application/json".toMediaType())).build()
                OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build().newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: java.io.IOException) {
                        Log.w("GROUP_CALL", "TURN gateway unreachable, using STUN: ${e.message}")
                        deliver(fallbackIceServers())
                    }
                    override fun onResponse(call: Call, response: Response) {
                        val servers = runCatching {
                            response.use {
                                if (!it.isSuccessful) error("TURN gateway HTTP ${it.code}")
                                val root = JSONObject(it.body?.string().orEmpty())
                                val list = mutableListOf<PeerConnection.IceServer>()
                                val array = root.optJSONArray("iceServers") ?: JSONArray()
                                for (i in 0 until array.length()) {
                                    val item = array.getJSONObject(i); val urlsJson = item.optJSONArray("urls")
                                    val urls = (if (urlsJson != null) (0 until urlsJson.length()).map { index -> urlsJson.getString(index) } else listOf(item.optString("urls"))).filter { u -> u.isNotBlank() }
                                    if (urls.isEmpty()) continue
                                    list += PeerConnection.IceServer.builder(urls).setUsername(item.optString("username")).setPassword(item.optString("credential")).createIceServer()
                                }
                                list
                            }
                        }.onFailure { Log.w("GROUP_CALL", "TURN answer unusable, using STUN: ${it.message}") }.getOrDefault(mutableListOf())
                        if (servers.isNotEmpty()) {
                            cachedIceServers = servers
                            iceServersFetchedAt = System.currentTimeMillis()
                        }
                        deliver(servers.ifEmpty { fallbackIceServers() } + if (servers.isNotEmpty()) fallbackIceServers() else emptyList())
                    }
                })
            }.onFailure { deliver(fallbackIceServers()) }
        }.addOnFailureListener { deliver(fallbackIceServers()) }
    }
}

