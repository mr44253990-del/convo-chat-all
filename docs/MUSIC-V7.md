# Music v7.0 — search, library and post music

## Providers

No key needed (work out of the box when the admin turns the library on):

| Provider | What you get | Notes |
|---|---|---|
| Audius | Full tracks, indie artists | Needs only an app name (`audioAudiusAppName`) |
| iTunes Search | 30-second previews, commercial songs | Country via `audioItunesCountry` |
| Deezer | 30-second previews, very large catalogue | — |
| Radio Browser | Live radio stations | Tries `de1` → `nl1` → `at1` hosts in turn |
| Openverse | Openly licensed music and sounds | — |
| Free Music Archive (FMA) | Free / Creative Commons tracks | Reached through the public archive.org mirror of the FMA collection. FMA's own API is shut down (freemusicarchive.org/app-developers), so no new key can be issued and the library never calls freemusicarchive.org directly. Always on when the library is on; no on/off switch. An `audioFmaApiKey` field exists in the admin panel (stored like the Jamendo / Freesound keys) for a future FMA API, but it is not used yet and the mirror is never gated on it. |

Free key / client id — entered by the admin in config only, never hardcoded, never in git:

| Provider | What you get | Key |
|---|---|---|
| Jamendo | Full indie tracks | Free client id from devportal.jamendo.com → `audioJamendoClientId` |
| Freesound | Sound effects, loops, clips | Free API key from freesound.org/apiv2/apply → `audioFreesoundKey` |

A keyed provider with no key configured is **skipped** (reported as `skipped`, not an
error) and simply contributes no tracks.

v7.2: ccMixter, Wikimedia Commons and Internet Archive audio each have an admin
on/off switch (`audioCcmixterEnabled`, `audioWikimediaEnabled`,
`audioArchiveEnabled`, all default ON) in Admin → Audio library; a switched-off
provider is not queried (`enabledAudioSources` in `AudioLibraryUi.kt`, used by both
the library sheet and the post-music picker). The admin "Test APIs" check only
tests providers left switched on. FMA is the exception: it has no switch and its
`audioFmaApiKey` field is stored but not used (see the FMA row above) — do not gate
the archive.org mirror on the key.

### Freesound key setup (admin)

1. Create a free account at https://freesound.org and apply for an API key at
   https://freesound.org/apiv2/apply (free tier; the key is a low-risk, read-only key).
2. In the app: Admin → Audio library → paste the key in **"Freesound API key
   (optional)"** → Save. Same flow for the Jamendo client id.
3. The key is stored in the app configuration (Firestore `flagshipConfig`), which
   signed-in users can read — use only free, low-risk keys here, as the existing admin
   panel already warns. Never paste a key into code, a comment, or a chat message, and
   never commit one: keys go via Secrets / admin config only (see `docs/SETUP-SECRETS.md`
   for how this repo handles secrets).
4. Verify with **Test APIs** on the same admin panel — Freesound appears once a key
   is saved. Rotate a leaked key at freesound.org and replace it in the admin panel.

## Search behaviour

`AudioLibraryApi.searchAll(sources, query, config)` (and the per-provider
`searchAllDetailed(...)` behind it):

- **Parallel** — every enabled provider is queried at once (`async` per provider).
- **Per-provider errors** — one provider timing out or returning an error never fails
  the whole search. `searchAllDetailed` returns a `ProviderResult` per provider
  (`tracks`, `error`, `skipped`); the UI shows a status row such as
  `Audius: ok, Jamendo: error — …`. `searchAll` merges only the providers that answered.
- **Dedupe** — merged results are deduped by (title, artist), ignoring case and
  surrounding whitespace, keeping the first copy; the merged list is interleaved so
  each provider gets its share.
- **Cache** — in-memory only, keyed by (sorted sources, normalised query), 5-minute
  TTL, max 20 entries (oldest evicted first). Nothing is written to disk and nothing
  survives an app restart. `AudioLibraryApi.clearCache()` drops it (tests / manual refresh).
- **Empty query** = trending / popular for that provider (Audius trending, Deezer chart,
  iTunes "top hits", Radio Browser popular in BD, and so on).

UI (`AudioLibraryUi.kt`, `AudioLibrarySheet`): 400 ms debounce on typing; a new
keystroke cancels the pending search, and a sequence guard discards results from a
search that finished after a newer one started, so a slow provider can never
overwrite fresher results. While searching, pulsing skeleton rows are shown. The
empty state explains *why*: "No results for 'X' on any provider — try another
spelling…" when providers answered but found nothing, versus "All providers failed —
check your connection…" when every provider errored, with a **Retry** button.
Recent searches (last 8, on-device `SharedPreferences` only) appear as chips while
the box is empty. Tapping a row or its play button previews the track through the
shared `AudioStreamPlayer` (one track playing at a time, app-wide).

## Post-music flow

1. Composer: `PostComposerScreen` → **Add music** (also in the Music tool tab) opens
   `PostMusicPicker` (bottom sheet). Text-only posts are unaffected when no track
   is picked.
2. Picker: `PostMusicPicker.kt` searches with the same parallel API, plays 30-second
   previews in the list (tap a row / play button), **Add to post** attaches the track,
   and the attached track is shown at the top with **Remove**.
3. Validation: `PostMusic` (`data/PostMusic.kt`) is the single gate — a track may be
   attached only when its URL is `https` and ≤ 600 characters
   (`PostMusic.isValidAudioUrl` / `audioUrlError`). The composer re-checks on attach.
4. Publish: the existing `ChatViewModel.createPost(..., audio = pickedAudio)` path
   stores only the stream address and track details on the post — `audioUrl`,
   `audioTitle`, `audioArtist`, `audioArtwork`, `audioSource` (see `Post` in
   `data/Models.kt`). No audio file is ever uploaded.
5. Model note: `Post` already carried `audioUrl` / `audioTitle` / `audioArtist` /
   `audioSource`. The requested `audioProvider` name is therefore an alias, not a
   second stored field: `val Post.audioProvider: String get() = audioSource` in
   `data/SocialModels.kt`, plus `Post.toAudioTrack()` to rebuild a playable
   `AudioTrack` from a post. If a separately stored `audioProvider` field is ever
   wanted, add it to `Post` in `Models.kt` and to the Firestore mapping in
   `ChatViewModel.createPost` — do not duplicate it in `SocialModels.kt`.

## Feed mini player — call site for the coordinator

`PostMusicPlayer` (`ui/PostMusicPlayer.kt`) is the mini player for feed / post-detail
screens. It is **not yet wired into the feed** — that is the coordinator's job, and
`HomeScreen.kt` / `PostDetailScreen.kt` were not touched here. Suggested call site,
inside the existing post card where `post.audioUrl` is already rendered
(`HomeScreen.kt`, near the current `AudioTrackChip` usage for posts):

```kotlin
if (post.audioUrl.startsWith("https://")) {
    PostMusicPlayer(post = post, autoplay = false, modifier = Modifier.padding(vertical = 6.dp))
}
```

or, replacing the existing chip, `PostMusicPlayer(track = post.toAudioTrack()!!, …)`
once `toAudioTrack()` is known non-null. The `Post` overload renders nothing when
the post has no music, so it is safe to call unconditionally.

## Autoplay rules

- `PostMusicPlayer(track/post, autoplay: Boolean = false)` — **default is no autoplay**.
  Sound must never start without a user tap unless the caller explicitly passes
  `autoplay = true`.
- Even with `autoplay = true`, a track the user paused by hand is never auto-started
  again (`AudioStreamPlayer.userStopped(url)`), and playback stops when the player
  leaves the screen.
- Feed callers should pass `autoplay = false` and let the user tap play. (The feed's
  existing `autoPlayVideo` story/post behaviour in `HomeScreen.kt` is separate and
  unchanged.)
- Previews in the library sheet and the picker are always tap-to-play, never automatic.

## Files changed (v7.0, music engineer)

- `data/AudioLibrary.kt` — FMA (archive.org mirror), `ProviderResult` /
  `searchAllDetailed`, parallel + dedupe + 5-min in-memory cache, `test()` covers FMA.
- `ui/AudioLibraryUi.kt` — 400 ms debounce + stale-search guard, skeleton, per-provider
  status row, differentiated empty state + Retry, recent searches, FMA in labels/colours
  and in `enabledAudioSources` (always on with the library).
- `data/SocialModels.kt` — `Post.audioProvider` alias + `Post.toAudioTrack()` (no model
  fields added/renamed; `Post` lives in `Models.kt`).
- `data/PostMusic.kt` (new) — attach/detach draft state + https / ≤ 600-char validation.
- `ui/PostMusicPicker.kt` (new) — bottom-sheet picker for the composer.
- `ui/PostComposerScreen.kt` — "Add music" opens `PostMusicPicker`; attached-track chip
  with Remove; publish path unchanged, text-only posts still work.
- `ui/PostMusicPlayer.kt` (new) — feed mini player (play/pause, title/artist, real
  elapsed-time progress bar, `autoplay` default false).

## Known limits

- FMA tracks have no duration in the metadata used here, so the mini player shows an
  indeterminate progress bar for them (same as live radio).
- FMA search does one archive.org search plus one metadata fetch per result (first 10,
  in parallel); if archive.org is slow, FMA is simply the slowest provider in the mix.
- No new dependencies were added (OkHttp + `org.json` + coroutines only, all already
  in `gradle/libs.versions.toml`). Build was not run here (per task constraints);
  the coordinator should run the Gradle build.
