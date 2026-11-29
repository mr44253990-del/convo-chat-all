# Calls v7

Redesigned call screen + fast connect. Package is `com.ebchat.call`.

## What changed

| File | Change |
|---|---|
| `app/src/main/java/com/ebchat/call/CallScreenV7.kt` (new) | New in-call UI. Self-contained composable: state + callbacks in, no engine coupling. |
| `app/src/main/java/com/ebchat/call/CallHealth.kt` (new) | `CallHealthMonitor` (ICE/RTT/jitter/loss → GOOD/DEGRADED/POOR) + `MissedCallReason` enum. |
| `app/src/main/java/com/ebchat/call/CallEngine.kt` (edit) | Fast-connect: TURN pre-fetch + cache, ICE pre-gather, signalling retry, 30 s expiry with a missed-call reason. No public function was removed; `timeout()` only gained an optional reason parameter. |
| `app/src/main/java/com/ebchat/call/GroupCallEngine.kt` (edit) | Same pre-fetch/retry treatment; the 8-participant limit is now the public constant `MAX_GROUP_CALL_PARTICIPANTS`. |
| `MainActivity.kt`, `CallScreen.kt` | **Not touched** — wiring is the coordinator's job (see below). |

## New call screen (`CallScreenV7`)

- `CallScreenV7(state: CallScreenV7State, health: CallHealth, callbacks: CallScreenV7Callbacks, remoteVideo, localVideo)` — 1:1 call. Large remote video filling the screen (or a big avatar with initials when video is off / remote camera is off), caller name up top (shrinks with length, 1 line, ellipsis), timer + health dot, and **exactly 6 controls** in the bottom row: **Mute, Camera, Speaker, Screen-share, Audio/Video switch, End (red, 72 dp — larger than the other five at 56 dp)**.
- `GroupCallScreenV7(state, health, callbacks, videoSlot)` — group variant: the active speaker is large, everyone else sits in a 3-column grid; same 6-control bottom row.
- `CallScreenV7Incoming(state, callbacks)` — incoming layout: **Decline / Message / Answer** (Decline red, Answer green). Used automatically by `CallScreenV7` while an incoming call is unanswered.
- Video pictures come through the `remoteVideo` / `localVideo` / `videoSlot` composable slots (typically an `AndroidView` hosting a `SurfaceViewRenderer` attached to the engine). When a slot is empty the avatar is shown, so audio-only calls need no renderer at all.
- `CallScreenV7State` carries everything the UI needs (`callerName`, `callerImage`, `isVideo`, `isIncoming`, `status`, `elapsedSeconds`, `muted`, `cameraOff`, `speakerOn`, `screenSharing`, `remoteCameraOff`, `participants`, `activeSpeakerUid`). `CallScreenV7Callbacks` carries the actions (`onMute`, `onToggleCamera`, `onToggleSpeaker`, `onToggleScreenShare`, `onSwitchAudioVideo`, `onEnd`, `onAnswer`, `onDecline`, `onMessage`).

## Fast-connect flow

Slow connect used to be: tap call → fetch TURN credentials over the network → create peer → write the offer to RTDB → wait. Every step was serial and a single failed RTDB write hung the call.

v7, in order:

1. **Warm-up (app start / chat opens)** — call `CallEngine.warmUp(context)` (1:1) or `GroupCallEngine.warmUp(context)` (group). This initialises the WebRTC factory, pre-fetches TURN credentials, and pre-gathers ICE candidates on a throwaway `PeerConnection`. `prefetchTurnCredentials()` / `preGatherIceCandidates(context)` can also be called separately. Warm-up is skipped if it ran within the last 45 min.
2. **TURN cache (1 h, refresh at 45 min)** — `fetchIceServers()` now serves cached credentials when they are under 45 min old (call starts instantly, no gateway round-trip); at 45–60 min it serves the cache *and* refreshes in the background; older than 1 h it fetches from the gateway. Only real TURN answers are cached; the public-STUN fallback is static and never cached. Callers of `startOutgoing` / `acceptIncoming` / group `joinInternal` did not change — they just get fast answers now.
3. **ICE pre-gather** — the throwaway peer runs `createOffer` + `setLocalDescription` so STUN binding / TURN allocation happens before the user taps call (closed on gathering-complete or after 5 s). Honest limit: ICE candidates are per-`PeerConnection` and cannot be reused, so pre-gather warms the stack and the network path; it does not transfer candidates to the real call.
4. **Signalling retry (3 attempts, backoff 1 s / 2 s / 4 s)** — the 1:1 offer write (`setCallValueWithRetry`) and answer write (`updateCallValueWithRetry`), the group room open/read (`openRoomWithRetry`), and every group signal (`sendSignal`: offer/answer/candidate) now retry instead of failing on the first network blip. After the 3rd failure the call fails with a message instead of hanging.
5. **30 s expiry with a reason** — an outgoing call that is still `calling` / `ringing` / `connecting` after 30 s (`CALL_RING_TIMEOUT_MS`, matching the `expiresAt` already written to RTDB) is reported as missed via `CallEngine.reportMissedCall(reason)` / `timeout(reason)`: RTDB gets `status = "missed"` + `missedReason`, and `CallState.missedReason` is set for the missed-call UI. The timer is cancelled as soon as the call connects or ends. The callee side reads `missedReason` back from RTDB in `listenCall`.

## Health thresholds (`CallHealthMonitor`)

Samples the live `PeerConnection` every 2 s via `getStats` (WebRTC 125.6422.06.1): nominated candidate-pair `currentRoundTripTime`, inbound-rtp `packetsLost` / `packetsReceived` (delta loss %) and `jitter`. Exposed as `CallEngine.callHealth: StateFlow<CallHealth>`; sampling starts when the peer is created and stops on cleanup. `CallHealth.rttMs` is `null` until the first sample — the UI shows a grey dot until then.

| Level | Condition |
|---|---|
| GOOD (green) | RTT < 150 ms **and** loss < 2% |
| DEGRADED (yellow) | RTT < 400 ms **and** loss < 5% (but not GOOD) |
| POOR (red) | RTT ≥ 400 ms **or** loss ≥ 5% |

A sample that measures only one of RTT/loss is classified on what it measured; a sample measuring neither keeps the previous level.

## Missed-call reasons (`MissedCallReason`)

Each value carries an English label and a Bengali label; `displayText()` returns Bengali first with English in parentheses.

| Reason | English | Bengali |
|---|---|---|
| `TIMEOUT_30S` | No answer in 30 seconds | ৩০ সেকেন্ডে উত্তর পাওয়া যায়নি |
| `DOZE_OR_BACKGROUND_RESTRICTED` | The other phone may be asleep or restricting background calls | অন্য ফোনটি ঘুমন্ত অবস্থায় থাকতে পারে বা ব্যাকগ্রাউন্ড কল বন্ধ থাকতে পারে |
| `NETWORK` | Network problem — check the connection and try again | নেটওয়ার্ক সমস্যা — সংযোগ যাচাই করে আবার চেষ্টা করুন |
| `DECLINED` | Call declined | কলটি প্রত্যাখ্যান করা হয়েছে |
| `BUSY` | The other person is busy | অন্য ব্যক্তি ব্যস্ত আছেন |
| `UNKNOWN` | Call could not connect | কলটি সংযোগ করা যায়নি |

`MissedCallReason.fromName(name)` parses the string stored in RTDB (unknown → `UNKNOWN`).

## Group-call limit

`GroupCallEngine.MAX_GROUP_CALL_PARTICIPANTS = 8` (public constant; previously a private `MAX_PARTICIPANTS`). Joining a full room fails with `GroupCallEngine.GROUP_CALL_FULL_MESSAGE`: "This group call is full — up to 8 people can join at once (এই গ্রুপ কলে সর্বোচ্চ ৮ জন যোগ দিতে পারে)".

## How MainActivity should switch to CallScreenV7 (coordinator)

`MainActivity` / the call host was intentionally not edited. Suggested wiring:

```kotlin
// 1. Warm up early (e.g. in MainActivity.onCreate and/or when a chat opens):
CallEngine.warmUp(applicationContext)
GroupCallEngine.warmUp(applicationContext)

// 2. Collect engine state + health and map them to the UI state:
val callState by CallEngine.state.collectAsState()
val health by CallEngine.callHealth.collectAsState()
val uiState = CallScreenV7State(
    callerName = callState.remoteName,
    callerImage = callState.remoteImage,
    isVideo = callState.video,
    isIncoming = callState.direction == "incoming",
    status = callState.status,
    elapsedSeconds = elapsedSeconds, // from callState.connectedAt, as CallScreen does today
    muted = callState.muted,
    cameraOff = callState.cameraOff,
    speakerOn = callState.speaker,
    screenSharing = callState.screenSharing,
    remoteCameraOff = callState.remoteCameraOff
)

// 3. Render, passing the existing renderer attach/detach as video slots:
CallScreenV7(
    state = uiState,
    health = health,
    callbacks = CallScreenV7Callbacks(
        onMute = CallEngine::toggleMute,
        onToggleCamera = { /* camera-permission check, then CallEngine.toggleCamera() */ },
        onToggleSpeaker = CallEngine::toggleSpeaker,
        onToggleScreenShare = { /* MediaProjection launcher, then CallEngine.startScreenShare(it) */ },
        onSwitchAudioVideo = { /* CallEngine.upgradeToVideo() when audio, or downgrade path when video */ },
        onEnd = { CallEngine.end() },
        onAnswer = { /* CallEngine.acceptIncoming(...) as today */ },
        onDecline = { CallEngine.decline(callState.callId) },
        onMessage = { /* open the chat to reply with a message */ }
    ),
    remoteVideo = {
        AndroidView(
            factory = { ctx -> SurfaceViewRenderer(ctx).also { CallEngine.attachRemoteRenderer(it) } },
            modifier = Modifier.fillMaxSize(),
            onRelease = CallEngine::detachRenderer
        )
    },
    localVideo = {
        AndroidView(
            factory = { ctx -> SurfaceViewRenderer(ctx).also { CallEngine.attachLocalRenderer(it) } },
            modifier = Modifier.fillMaxSize(),
            onRelease = CallEngine::detachRenderer
        )
    }
)
```

- For group calls, map `GroupCallEngine.state` participants to `List<CallParticipantV7>` (uid/name/image/video/muted/isLocal/active-speaker) and render `GroupCallScreenV7`, passing `GroupCallEngine.attachRemoteRenderer(uid, renderer)` in `videoSlot`.
- Missed-call UI: read `CallEngine.state.value.missedReason` and show `reason.displayText()`.
- Keep `CallScreen` / `GroupCallScreen` until the v7 screen is verified on a real device; the old screens were not deleted.

## Not done / limits

- No Gradle build was run (per task constraints), so compilation is verified by inspection only — brace/paren balance checked, `return@` labels checked against their enclosing lambdas, and only WebRTC 125 APIs already used in the project (`getStats`, `RTCStatsCollectorCallback`, `createPeerConnection`, `createOffer`/`setLocalDescription`, `IceGatheringState.COMPLETE`) were used. A `./gradlew assembleDebug` is still needed before shipping.
- No real-device call test was done; fast-connect timings (cache hit vs. cold TURN fetch) are unmeasured.
- `DOZE_OR_BACKGROUND_RESTRICTED` is a reason the UI/callers can report when the FCM path indicates the callee device is doze/background-restricted; the engine does not detect Doze itself — it reports `TIMEOUT_30S` for an unanswered ring.

## Wiring status — 2026-11-29

Wired into the app (commit `e2dd4c9`): new `GroupCallScreenV7Host`
(`call/GroupCallScreenV7Host.kt`) reuses the old screen's join logic and
renders `GroupCallScreenV7`; MainActivity's `group_call` route points at it,
and `CallEngine.warmUp` + `GroupCallEngine.warmUp` run in `onCreate`. The old
`GroupCallScreen` is kept until this is verified on a real device. Honest
gaps: no call-health data in `GroupCallEngine` (default `CallHealth`), no
active-speaker detection, Audio/Video switch only upgrades audio → video.
A Gradle build now runs in CI (the "no build was run" note above is stale
for the wiring commits). Still NOT tested on a real phone: no 3+ phone group
call, no audio → video switch, no fast-connect timing measurement.
