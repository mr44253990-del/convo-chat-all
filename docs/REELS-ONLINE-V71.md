# Online Reels — v7.1 Phase C

**Branch:** `feature/v7.1-reels` · **Worker API version:** 56 (release 5.1.0)
**Plan:** `convo-chat-v71-deep-research-plan.md` §4, §11 Phase C ·
**Research:** `workspace/convo-chat-v71-reels-providers-research.md`

## What it is

When the admin turns it on, the Reels tab shows an endless, TikTok-style
vertical feed of free stock videos through the Cloudflare Worker proxy —
instead of the local reel posts. (TikTok browser mode, when on, still wins.)

Provider order (fixed by the plan): **Pexels (#1, `orientation=portrait`) →
Pixabay (#2) → Coverr (#3, `is_vertical`) → Internet Archive (#4, keyless
fallback)**. Mixkit / Videvo / Openverse / Mazwai are deliberately NOT
implemented — they have no usable live video API (Mazwai is shut down).

## What the admin must do

1. **Worker secrets** (Cloudflare dashboard → Worker → Settings →
   Variables, or `wrangler secret put`). Never type a key in chat, in the
   app, or in git:
   - `PEXELS_API_KEY` — free, instant at pexels.com/api. **Required** for #1.
   - `PIXABAY_API_KEY` — free, instant at pixabay.com/api/docs. **Required** for #2.
   - `COVERR_API_KEY` — free Demo key at coverr.co/developers. **Optional** for #3.
   - Internet Archive needs **no key**.
2. **Redeploy the Worker** (Admin → Server health → Update Worker, or paste
   the new `cloudflare-worker.js`). The app requires Worker API ≥ 56.
3. **Admin → Control Center → Reels experience → “Online Reels (free
   providers)” ON**, plus per-provider toggles (Pexels / Pixabay / Coverr /
   Internet Archive). A disabled provider is never called — its quota is
   never touched.
4. Without any key, only Internet Archive can serve; with no provider
   enabled, the tab says so honestly instead of showing fake videos.

## How it works

- **Proxy only:** `GET <worker>/reels/feed?providers=…&topic=…&page=…`.
  The app never calls a provider directly and never holds a key. The Worker
  tries providers in fallback order; on 429/5xx/empty it falls to the next
  one and reports every attempt (`attempted[]` with `keySet` booleans only —
  never a key value). The client cools a 429'd provider down for 10 min.
- **24h edge cache:** successful feed responses are cached in
  `caches.default` for 24h (`Cache-Control: public, max-age=86400`) — required
  by Pexels/Pixabay terms and protects the free limits (Pexels 200/h,
  Pixabay 100/min, Coverr Demo 50/h).
- **Random feed:** no provider has a true-random endpoint — random topic +
  random page (1–20) + client-side shuffle. `seenIds` kept 7 days in Room
  (`reel_seen`); seen videos are filtered out, then pruned.
- **Like:** local only (Room `reel_likes`). **No like count is shown
  anywhere and nothing is uploaded** — the heart only shows whether *you*
  liked it.
- **Share:** the provider's page URL (e.g. the Pexels video page), never the
  raw MP4 — that is what the attribution terms require.
- **Attribution:** every video shows its credit line at the bottom
  (“Videos provided by Pexels” etc.); tapping it opens the provider.
- **Cache / preload (Media3):** one `SimpleCache`, **250 MB** LRU, in
  `cacheDir/media3_reel_cache`. Cache key is the stable `provider:id`
  (MediaItem mediaId / DataSpec key) — never a signed URL, because Coverr's
  signed URLs expire. Next 1–2 videos are preloaded with `CacheWriter`;
  player pool holds at most **2** ExoPlayers. A video swiped past is evicted
  from the cache immediately (`removeResource`), so only current + preloaded
  stay cached.

## Files

| Area | Files |
|---|---|
| Worker proxy | `cloudflare-worker.js` (`/reels/feed`, `fetchReelsPexels/Pixabay/Coverr/Archive`, `WORKER_API_VERSION` 56), `test-reels-worker.mjs` (6 tests, run in CI validate) |
| App | `app/src/main/java/com/ebchat/reels/` — `ReelsModels.kt` (config + `ReelsFeedPlanner`), `ReelsRepository.kt` (Worker call + 429 cooldown), `OnlineReelsViewModel.kt`, `OnlineReelsScreen.kt` |
| Cache/players | `app/src/main/java/com/ebchat/video/VideoPlayerManager.kt` (250 MB, 2-player pool, `provider:id` cache key, `evictCacheKey`) |
| Local state | `AppDatabase.kt` — Room v15, `reel_likes` + `reel_seen`, `MIGRATION_14_15` |
| Admin | `FlagshipConfig.onlineReelsEnabled` + `onlineReelsProvidersJson` (JSON, never a key), `AdminControlCenterScreen.kt` Reels card, `HomeScreen.kt` tab 6, `WorkerRouter` “reels” service, `WorkerHealth.REQUIRED_API_VERSION` 56 |
| Tests | `app/src/test/java/com/ebchat/reels/ReelsFeedPlannerTest.kt` (11 tests — **written but NOT executed anywhere yet**, see limits below) |

## Known limits (honest)

- **Not tested on a real phone.** CI compiles release Kotlin and runs the
  Worker tests; no Infinix/emulator playback check has been done.
- **JVM unit tests do not run in CI (pre-existing project condition, Phase A
  scope).** This project (AGP 9.1.1, debug variant disabled) registers no
  runnable unit-test task: `testDebugUnitTest` and `testReleaseUnitTest` do
  not exist, and `:app:test --dry-run` shows an empty graph (`:app:test
  SKIPPED`). The pre-existing test sources do not even compile as a set
  (`GreetingScreenshotTest` references a `Greeting` composable that does not
  exist; `ExampleRobolectricTest` expects the wrong app name — both already
  noted in the plan §1.6). The 11 Reels tests are written to run once Phase A
  fixes the test setup; until then the Worker node tests (6/6, in CI) are the
  executed safety net for the feed/fallback logic.
- Coverr's auth header (`x-api-key`) and pagination params are from the
  docs, not a live check — the research file lists this as “verify before
  integration”. If Coverr answers 401, the feed falls back and the tab shows
  the attempt honestly.
- Pixabay video URLs are not guaranteed long-lived; the feed re-fetches
  fresh URLs per batch and never persists them.
- Internet Archive clips are archival (Prelinger, ≤60s) — fine as a
  fallback, not a TikTok replacement.
- The Worker `/reels/feed` endpoint is public (no Firebase auth) and relies
  on the 24h edge cache to protect quotas. If it is abused, the next step is
  requiring a Firebase ID token on that route.
- Media3 cache-key behaviour relies on `MediaItem.mediaId` being used as the
  `DataSpec` key (standard Media3 behaviour); if a future Media3 version
  changed that, seen-video eviction would silently no-op while the 250 MB
  LRU bound still holds.
