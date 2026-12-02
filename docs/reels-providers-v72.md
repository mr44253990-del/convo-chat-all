# Online Reels Providers — v7.2

Route: `GET /reels/feed` in `cloudflare-worker.js` (Worker API v56).
No sign-in required — this is public stock footage, like `/link-preview`.

## How the feed works

- Query params: `q` (search text, default `nature`), `limit` (default 20, max 50),
  `page` (default 1), `provider` (optional comma list, e.g. `provider=pixabay,archive`,
  limits the chain to those providers — the per-provider toggle).
- Providers are tried **in priority order**. The first provider that returns at
  least one video wins; a failed reply (429/5xx or any other error) or an empty
  result falls through to the next provider. If every provider fails the route
  answers `502` with `tried` listing what happened per provider.
- Every video is normalized to the same shape:

```json
{
  "id": "pexels:12345",
  "provider": "pexels",
  "providerName": "Pexels",
  "title": "",
  "videoUrl": "https://…mp4",
  "thumbnailUrl": "https://…jpg",
  "sourceUrl": "https://www.pexels.com/video/…",
  "author": "Jane Doe",
  "authorUrl": "https://…",
  "duration": 12,
  "width": 1080,
  "height": 1920,
  "tags": ["nature", "forest"],
  "license": "Pexels License",
  "mimeType": "video/mp4"
}
```

- `sourceUrl` is always the provider page URL — the app shares it for
  attribution. It never points at a re-upload; the app plays/downloads the
  provider's own file URL.
- Responses are cached at the edge for **24 hours** (`caches.default`, keyed by
  the full request URL, so different queries/pages/limits cache separately).
- Each upstream call has an 8-second timeout.
- API keys live **only in Worker secrets** — never in code.

## Providers in the feed (priority order)

| # | Provider | Key needed | Worker secret | Notes |
|---|----------|------------|---------------|-------|
| 1 | Pexels | Yes | `PEXELS_API_KEY` | `GET https://api.pexels.com/videos/search`, key in the bare `Authorization` header (not `Bearer`). Portrait, medium size. Picks the mp4 file closest to 1080p wide. No attribution required. **Note (2026-10): Pexels has paused issuing new API keys** — an existing key works; if no key is configured the provider is skipped and the chain falls through. |
| 2 | Pixabay | Yes | `PIXABAY_API_KEY` | `GET https://pixabay.com/api/videos/?key=…&q=…&video_type=film`, key as a query param. Uses the `medium` (1080p) rendition, falling back to `small`/`large`. No poster frame is returned for videos, so `thumbnailUrl` is empty — the app should show a placeholder. `per_page` below 3 is rejected by Pixabay, so the Worker clamps it. |
| 3 | Coverr | Yes | `COVERR_API_KEY` | `GET https://api.coverr.co/videos?query=…&urls=true&sort=popular`, key in the `x-api-key` header. `urls=true` returns direct mp4 links (`mp4_preview` preferred). Free Demo tier: 50 requests/hour. **Attribution is required on the free tier.** Note: the `/videos/search` path in Coverr's OpenAPI schema does not exist — `GET /videos?query=…` is the real search endpoint. Mostly 16:9 landscape; very little vertical footage. |
| 4 | Internet Archive | No | — | `GET https://archive.org/advancedsearch.php?q=… AND mediatype:(movies)` (sorted by downloads), then one `GET https://archive.org/metadata/<id>` per item (parallel, max 10) to resolve the mp4 — search results carry no file URLs. Prefers the `*_512kb.mp4` derivative, else the smallest mp4, to stay light on mobile data. Thumbnail is `https://archive.org/services/img/<id>`. No query returns Prelinger public-domain films. Rights vary per item; `license` carries the item's `licenseurl` when present. |
| 5 | Wikimedia Commons | No | — | `GET https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=filetype:video <q>&gsrnamespace=6&prop=videoinfo`. Commons serves **WebM (VP9), not MP4** — the Worker picks the largest VP9 derivative at or below 720p (`mimeType: video/webm`); ExoPlayer plays VP9/WebM on Android. Licence per file is in `license` (`LicenseShortName`, e.g. `CC0`); most Commons video is CC-BY-SA, so the app must show the attribution (`sourceUrl` + `author` + `license`). A descriptive `User-Agent` is sent, as Wikimedia requires. |

## Worker secrets to set

```bash
npx wrangler secret put PEXELS_API_KEY
npx wrangler secret put PIXABAY_API_KEY
npx wrangler secret put COVERR_API_KEY
```

Keyless providers (Internet Archive, Wikimedia Commons) work with no secrets at
all, so the feed still returns videos when none of the three keys is set.

## Candidates rejected (not added)

| Candidate | Why rejected |
|-----------|--------------|
| Videvo | **Unverifiable.** No API endpoint or developer docs could be found (two web searches, 2026-12-02); sources disagree on whether it even has an API (Slashdot lists "Has API", SourceForge lists "Offers API: Not Supported"). Per the v7.2 rule — do not add what cannot be verified — it is not in the feed. Re-check if Videvo publishes real API docs. |
| Videezy | **No public API.** Two 2026 sources state Videezy does not provide API access. |
| Mixkit | No public API (per task brief). |
| Mazwai | Closed (per task brief). |
| Dareful | No API (per task brief). |
| Openverse | No video endpoint (per task brief). |

## App-side work still needed (not in this change)

- Admin provider switches are done (v7.2 follow-up): `FlagshipConfig`
  `reelsPexelsEnabled` / `reelsPixabayEnabled` / `reelsCoverrEnabled` /
  `reelsArchiveEnabled` / `reelsWikimediaEnabled` (all default ON), toggled in
  Admin → Reels & TikTok and exposed by `ReelsProviders.enabledIds(config)` in
  `app/src/main/java/com/ebchat/data/ReelsProviders.kt`. **No Worker change is
  needed**: the Worker already filters its chain on the `provider=a,b` query
  parameter. The feed client is in the working tree (`ReelsFeedClient.kt`,
  wired in `HomeScreen.kt`: `ReelsFeedScreen` receives
  `ReelsProviders.enabledIds(config)` and `fetchPage` passes it as `provider=`,
  never calling the feed when the list is empty). `Post` already has
  all of those fields (`app/src/main/java/com/ebchat/data/Models.kt`), so no
  model change was needed for it.
- `WorkerHealth.REQUIRED_API_VERSION` is already `56` (verified), so the app no
  longer treats the redeployed Worker as outdated.
- Wikimedia Commons videos are WebM/VP9: ExoPlayer handles `video/webm`, and
  `OfflineReels` now saves by the URL extension (`.webm` kept, `.mp4` kept).
- Pixabay videos have no `thumbnailUrl`; the feed UI needs a placeholder state.
