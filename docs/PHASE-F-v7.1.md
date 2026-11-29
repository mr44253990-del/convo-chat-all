# Phase F — v7.1: Login / Home / Smoothness / Premium / Glitches

Plan: `convo-chat-v71-deep-research-plan.md` §8 + §9.
Branch: `feature/v7.1-login-home-premium` (from `feature/v7.1-admin-story` @ `79579e4`).
Status: **implemented, CI build pending** — no local compile succeeded (see "Local build" below);
the GitHub Actions run is the build gate. **Not tested on a real phone.**

## What was done

### §8.1 Login + launch-crash guards
- `ConvoApp`: `CrashGuard.install()` first; `FirebaseAuth.getInstance()` in
  `runCatching` — unconfigured Firebase now means offline mode, never a crash.
  (Phase A never fixed this on this branch; it was a prerequisite.)
- `CrashGuard`: rotated reports `crashes/crash-<ts>.txt` (newest 3), 32k-char trace,
  `startup=true` flag (crash < 3 s after launch), last 200 logcat lines, secrets masked.
- `FirebaseSafe` (new): `FirebaseAuthSafe.currentUser()/currentUserUid()/isSignedIn()`,
  all `runCatching`. `MainActivity` + `HomeScreen` launch paths use it.
- `ChatViewModel`: `listenFlagshipControl()` / `listenStorageRoutingConfig()` guarded
  (they called `FirebaseFirestore.getInstance()` unguarded in `init`).
- `AuthScreen`: Google button disabled with an inline reason when the web client ID
  is a placeholder (never a Toast); `imePadding()` on the form; entrance animation
  ≤ ~460 ms and skipped under reduced motion; "Firebase Unconfigured" banner kept.
- `.gitignore`: removed the contradictory `!debug.keystore` line.

### §8.2 Home
- Chats tab top bar uses shared Convo Glass `FrostedTopBar` (pinned `CompactTopSearch`
  + filter menu + app-lock); other tabs keep the branded `TopAppBar`.
- Story ring strip above the chat list, reusing Phase B `StoriesHorizontalSection`
  (record view, seen state, profile/message actions).
- Per-row swipe: right = Pin/unpin, left = Archive (`SwipeToDismissBox`, row snaps back;
  Mute stays in the long-press menu). Folder-switch drag only fires off-row.
- Already present and verified: chat folder tabs, pinned search, collapsing header,
  stable list keys, `NotesStrip`.

### §8.3 Smoothness
- `VideoPlayerManager`: cache 512 MB → 250 MB (plan §4.2 budget); single shared
  ExoPlayer (pool of 1, ≤ 2); local-file playback via `ProgressiveMediaSource`
  (the HTTP cache data source cannot open `file://` URIs).
- `StartupTimer` logs cold start under the `STARTUP` logcat tag. **No cold-start or
  scroll numbers are claimed** — they must be measured on a device.

### §8.4 Premium (only truly enforceable gates)
- `PremiumGate` (new): `isPremiumActive` (lifetime, or `premiumUntil` in the future);
  `Feature` = `CUSTOM_THEME`, `ANIMATED_RING`, `STORY_HIGHLIGHT`, `OFFLINE_REELS_SAVE`.
- Story highlights: `Story.highlighted` + Room migration 15→16; highlighted stories
  skip the 12-hour expiry and media deletion; owner can toggle from the viewer
  (gold star). Premium page shows the trial, BDT prices and the manual
  bKash/Nagad/Rocket verification flow — **no Play Billing is built** (that decision
  is the user's).
- Offline reels: `OfflineReels` (new) saves up to 10 reels to `filesDir/offline_reels/`,
  oldest deleted when full; "Saved offline (n)" pill + saved-reels dialog in the
  reels feed; Save action in the video page, premium-gated with a Toast + Premium
  page for free users.
- Animated premium ring on avatars (gold/pink/violet sweep, 2600 ms).
- Premium page: at-a-glance card (trial, BDT prices, implemented features, manual
  verification, "Play Billing নয়") + comparison rows for the new perks.
- Promo throttle already existed (max once per 3 days). Trial is auto-granted at
  signup (14 days). Custom-theme gating was already real.

### §9 Glitches
- **"Screenshot on = crash":** no crash stack was ever captured (the old CrashGuard
  had no logcat buffer). Root cause found in code: three independent `FLAG_SECURE`
  owners racing — MainActivity (route-based), CallScreen (own effect + unconditional
  clear in `onDispose`), view-once viewer (`DisposableEffect` clear). Any one could
  clear a flag another still needed. Fix: ref-counted `ScreenshotGuard` (new,
  `Owner` = `ROUTE` / `VIEW_ONCE` / `CALL`; flag stays on while any owner holds it)
  + CrashGuard logcat buffer. The exact stack was never captured — this is a
  code-level fix, not a stack-verified one.
- **Group-call host gaps (v7 screen):** engine now samples real WebRTC stats
  (`CallHealthMonitor` + inbound-rtp `audioLevel` every 2 s): real health dot,
  active speaker (loudest peer > 0.02) gets the large tile, Audio/Video switch
  goes both ways (`switchToAudio()`), sustained POOR health (3 samples, ~6 s)
  auto-downgrades local video to audio-only with an on-screen notice, and tapping
  a tile opens the host menu (Mute/Unmute + Remove for host only, Captions toggle,
  recording-hook toggle for host only). Live captions text and real call recording
  are still hooks, not transcription/recording.
- **Tests:** `PhaseFTest` (Premium gate, screenshot-guard ref-count, health
  classification). CI `validate` job now also runs `:app:testDebugUnitTest`
  (plan §1.6). Fixed two tests that had never run: `ExampleRobolectricTest`
  expected `"My Application"` (real app name is `"Convo Chat"`), and
  `GreetingScreenshotTest` rendered a `Greeting` composable that no longer exists
  (now a plain render assertion; the stale golden `greeting.png` was removed).
- **`.gitignore`:** `debug.keystore` contradiction fixed (see note below).

## Honestly NOT implemented (do not claim)
- Large-file upload priority (needs Worker routing, server-side).
- Profile music (needs a `User` song field + picker + player).
- Voice-to-text / AI "unlimited" (no free-tier limit exists in-app today).
- HD reels (source quality is used for everyone).
- Ad-free reels (no ads in reels today).
- Live captions text / real call recording in group calls (hooks only).

## Notes / caveats
- **Debug keystore:** `debug.keystore` is **not tracked in git**, so the README's
  claim of "one stable debug keystore" with Debug SHA-1
  `92:1B:62:30:48:C5:93:25:09:A5:F7:F9:05:95:83:90:9A:92:AF:F0` is unverified/stale.
  APKs from CI are debug-signed with the runner's ephemeral keystore — **they will
  not update over the old app**. Same old `RELEASE_KEYSTORE_BASE64` secret is still
  needed for update-compatible builds (plan §12).
- **Local build:** no JDK/Android SDK on the VM at the start. A Temurin JDK 17 was
  installed to `/opt/jdk17` and platform-36 + build-tools 36.0.0 were downloaded
  with curl into `~/Android/sdk` (sdkmanager's Java HTTP stack cannot use this
  VM's authenticated egress proxy). Gradle 9.3.1 was downloaded with curl to
  `/opt/gradle-9.3.1`, but the Gradle daemon's client↔daemon socket communication
  fails in this sandbox ("Could not dispatch a message to the daemon"), so no
  local compile was possible. **CI is the build gate for this phase.**
- **APK:** debug-signed (no release keystore secret). **Not tested on a real phone.**

## Remaining for the user (plan §12)
- Fresh `GOOGLE_SERVICES_JSON` with `client_type: 1` + Firebase SHA (Google sign-in).
- Same old `RELEASE_KEYSTORE_BASE64` + passwords/alias (update-compatible signing).
- Pexels/Pixabay keys, B2/Cloudinary, Tenor/Groq keys.
- Test the APK on the Infinix phone (cold start, scroll, login, group call,
  screenshot on/off, offline reels, story highlight).
