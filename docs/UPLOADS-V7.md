# Uploads v7 — unlimited, resumable uploads

## Problem

Chat file uploads used to hit a wall around 50–95 MB: the single-shot
`POST /storage/upload` Worker route sends the whole file as one HTTP body,
and the Worker enforces `MAX_UPLOAD_BYTES = 95 MB`. A large video failed
late, with no resume — the user had to start over from zero.

## What changed

There is now **no client-side file-size limit**. Any file is split into
8 MiB chunks and uploaded part by part, with pause / resume / retry.
The only cap is a documented **server-side** quota (see below).

| Piece | File |
|---|---|
| Chunked upload manager | `app/src/main/java/com/ebchat/data/ResumableUpload.kt` |
| Job / progress / error models | `app/src/main/java/com/ebchat/data/UploadModels.kt` |
| Chunked Worker endpoints | `firechat-storage-worker.js` (`/storage/upload/init`, `/part`, `/complete`, `/status`, `/abort`) |
| Progress UI | `app/src/main/java/com/ebchat/ui/OutgoingUploadUi.kt` (`ResumableUploadBubble`, plus pause/resume support in `OutgoingUploadBubble`) |

The old single-shot route and its existing callers (`uploadBytesWithProgress`,
`sendTrackedUpload`, `awaitTrackedUpload`) are untouched and keep working.

## Architecture

```
ChatScreen / ChatViewModel
  -> ResumableUploadManager (OkHttp, coroutines)
    -> POST /storage/upload/init      { bucket, kind, filename, totalBytes, ... }
    -> POST /storage/upload/part     ?uploadId&partIndex  (8 MiB, X-Part-Sha256)
    -> POST /storage/upload/complete { uploadId, bucket }
    -> GET  /storage/upload/status   ?uploadId&bucket      (resume reconciliation)
    -> POST /storage/upload/abort    { uploadId, bucket }  (cancel cleanup)
  -> Storage Worker (Cloudflare)
    -> Supabase Storage (service-role key, server-side only)
```

- **Chunk size:** 8 MiB (`RESUMABLE_CHUNK_SIZE_BYTES`). One chunk in flight
  at a time (sequential), so memory stays at one 8 MiB buffer and
  pause/cancel is always a clean cut between chunks. The Worker accepts
  parts up to 32 MiB (`MAX_PART_BYTES`).
- **Integrity:** every chunk is SHA-256 hashed on the client
  (`ResumableUploadManager.sha256Hex`) and sent as `X-Part-Sha256`. The
  Worker re-hashes the received bytes and rejects a mismatch (HTTP 400);
  the hash is checked again for every part while assembling the final
  file in `complete`.
- **Retry:** each chunk is retried up to 5 times (`MAX_CHUNK_RETRIES`)
  with exponential backoff (1s, 2s, 4s, 8s, 16s). Retryable failures are
  network / 5xx / hash-mismatch; auth (401/403) and quota (413) fail
  immediately. Retrying a chunk re-reads it from disk first.
- **Errors** (`UploadError`) always carry a Bengali and an English message
  — the UI never shows raw exception text.

## Resume behaviour (pause / process death)

Progress is persisted in **two** places, either of which is enough to resume:

1. **Client — Room.** `ResumableUploadManager` writes to a dedicated
   `resumable_uploads_db` database (`ResumableUploadEntity`, version 1)
   after every confirmed chunk. It is separate from `AppDatabase`, so no
   migration of the main cache was needed. Finished/cancelled jobs delete
   their row; only incomplete jobs are kept.
2. **Server — session record.** `init` stores a `session.json` plus one
   object per part under `__chunked/<uploadId>/` in the target bucket.
   The `uploadId` contains a random UUID, so staged parts are
   unguessable; they are deleted by `complete` / `abort`.

- `pause(jobId)` cancels between chunks and keeps the Room row.
- `resume(jobId)` / `retry(jobId)` first calls `GET .../status` and
  continues from the first missing chunk — finished chunks are never
  re-uploaded. If the server lost the session, a fresh session is started
  and the file re-uploads from zero (rare: Worker redeploy / manual delete).
- `restoreInterruptedUploads()` — call once at app start. Jobs that were
  `UPLOADING` when the process died come back as `PAUSED`; nothing
  auto-restarts without the user.
- `cancel(jobId)` stops the upload, deletes staged parts on the server
  (`abort`), and drops the Room row.

Limits: an upload does not continue while the app is killed (no
WorkManager job yet — it pauses and resumes on next launch), and it does
not survive an app uninstall (the Room row and the local file are gone;
the orphaned server session must be aborted or left to manual cleanup).
Zero-byte files are rejected by `init` (HTTP 400) — use the single-shot
route for those.

## Server quota — the only limit

`SERVER_QUOTA_BYTES = 10 GiB` in `firechat-storage-worker.js`. It is a
**server-side abuse guard, not a client cap**: the Android client never
rejects a file for being too large, and `GET /health` reports
`chunkedUpload.clientSizeLimitBytes: null`. A file over the quota gets a
clear HTTP 413 (`File exceeds the server storage quota`). Change the quota
in that one constant if Supabase/R2 billing requires it. The single-shot
95 MB limit (`MAX_UPLOAD_BYTES`) still applies to `/storage/upload` only.

## How ChatViewModel should call it (wiring — coordinator's job)

Do **not** edit `ChatViewModel.kt` / `ChatScreen.kt` in this change; the
coordinator does the wiring. Sketch:

```kotlin
// One manager per ViewModel, created with the same Storage Worker base URL
// the existing uploadThroughStorageWorker() uses.
private val uploadManager by lazy {
    ResumableUploadManager(
        context = applicationContext,
        storageWorkerBaseUrl = "<storage worker base URL>",
        // Suspend fun returning a fresh Firebase ID token, or null if signed out.
        idTokenProvider = { currentFirebaseIdToken() }
    )
}

init {
    viewModelScope.launch { uploadManager.restoreInterruptedUploads() }
}

// Sending a large file instead of uploadBytesWithProgress:
val jobId = uploadManager.enqueueFile(file, bucket = "chat_images",
    kind = "attachment", contentType = mimeType, chatId = activeChatId.orEmpty())

// In ChatScreen, collect one job's progress and render it:
val progress by uploadManager.observe(jobId).collectAsState()
progress?.let {
    ResumableUploadBubble(
        progress = it, fileName = file.name, accent = bubbleAccent,
        onPause = { viewModelScope.launch { uploadManager.pause(jobId) } },
        onResume = { viewModelScope.launch { uploadManager.resume(jobId) } },
        onRetry = { viewModelScope.launch { uploadManager.retry(jobId) } },
        onCancel = { viewModelScope.launch { uploadManager.cancel(jobId) } }
    )
    if (it.state == UploadState.DONE && it.publicUrl != null) {
        // Dismiss the bubble and send the message with it.publicUrl.
    }
}
```

`ResumableUploadManager.progress` (`StateFlow<Map<String, UploadProgress>>`)
covers all jobs at once; `allProgress` is the same list newest-first.
`UploadProgress` carries `bytesSent` / `totalBytes` / `percent` /
`fraction` / `etaSeconds` / `state` (`QUEUED / UPLOADING / PAUSED /
FAILED / DONE / CANCELLED`) / `publicUrl` / `error`. The existing
`OutgoingUploadBubble` also accepts optional `bytesSent`, `paused`,
`onPause`, `onResume` params (all defaulted, so current call sites are
unaffected) and shows `sent / total` plus a Pause/Resume button when they
are supplied.

## Verification status

- `node --check firechat-storage-worker.js` — passes.
- Kotlin was written against the existing dependency set (OkHttp 4.10,
  Room 2.7, coroutines 1.10, `org.json` — all already in
  `app/build.gradle.kts`); **no new dependency was added**.
- `./gradlew` was **not** run in this change (out of scope for this task);
  the coordinator should run a build / unit-test pass before merging.
- The existing worker test (`test-firechat-storage-worker.mjs`) was not
  re-run here; it should be run before deploying, plus a real end-to-end
  check: deploy the Worker, upload a file > 95 MB from the app, pause
  mid-upload, kill the app, relaunch, resume, and confirm the final
  message carries the assembled file.
- Known risk to verify in that check: `complete` streams the staged parts
  into the final object with an explicit `Content-Length`. If Supabase
  ever rejects that streamed assembly, `complete` returns HTTP 502 and
  the staged parts are kept, so the client can safely retry `complete`.

## Wiring status — 2026-11-29

Wired into the app (commits `5002cd5`, `6d5f481`): `ChatViewModel` creates one
`ResumableUploadManager` per Storage Worker URL, restores interrupted uploads
as PAUSED on start, and `sendResumableFile()` is used by the file picker and
the scanned-document path; `ChatScreen` renders `ResumableUploadBubble` for
active jobs of the open chat. Falls back to the single-shot path when the
Storage Worker is not configured. Android Release CI green on the wiring
commit (run 46238946083: validate + release-arm64, signed APK uploaded).
Still NOT tested on a real phone: no > 95 MB upload, pause/kill/resume, or
slow-connection check has been run on a device.
