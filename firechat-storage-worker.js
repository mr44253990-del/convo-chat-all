/**
 * GENERATED FILE — do not edit by hand.
 * Source: workers/storage/entry.js + workers/storage/*.js (+ legacy.js).
 * Rebuild with: node tools/build-storage-worker.mjs
 * Secrets are never in this file — only Worker-secret NAMES (see docs/STORAGE-V71.md).
 */

// workers/storage/legacy.js
var VERSION = "1.0.0";
var AUTH_SCOPE = "https://www.googleapis.com/auth/datastore";
var MAX_UPLOAD_BYTES = 95 * 1024 * 1024;
var CHUNK_SIZE_BYTES = 8 * 1024 * 1024;
var MAX_PART_BYTES = 32 * 1024 * 1024;
var SERVER_QUOTA_BYTES = 10 * 1024 * 1024 * 1024;
var CHUNKED_STAGING_PREFIX = "__chunked";
var BUCKET_DEFINITIONS = Object.freeze([
  { field: "bucketAvatars", defaultId: "avatars", purpose: "Profile, cover, and group photos" },
  { field: "bucketChatImages", defaultId: "chat_images", purpose: "Chat attachments, stories, and payment proofs" },
  { field: "bucketVoiceNotes", defaultId: "voice_notes", purpose: "Voice messages" },
  { field: "bucketPosts", defaultId: "posts", purpose: "Post images and videos" },
  { field: "bucketReels", defaultId: "reels", purpose: "Reel videos" },
  { field: "bucketThumbnails", defaultId: "thumbnails", purpose: "Post/reel thumbnails" },
  { field: "bucketUpdates", defaultId: "updates", purpose: "Signed APK updates" }
]);
var MEDIA_KIND_BUCKET_FIELD = Object.freeze({
  post: "bucketPosts",
  reel: "bucketReels",
  thumbnail: "bucketThumbnails",
  update: "bucketUpdates"
});
var BUCKET_ID_PATTERN = /^[a-z0-9][a-z0-9_-]{1,62}$/;
var jwksCache = null;
var jwksExpiresAt = 0;
var googleTokenCache = "";
var googleTokenExpiresAt = 0;
var googleTokenAccount = "";
var legacy_default = {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    if (request.method === "OPTIONS") {
      return new Response("OK", {
        headers: corsHeaders({
          "Access-Control-Allow-Methods": "GET, POST, DELETE, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Part-Sha256"
        })
      });
    }
    if (request.method === "GET" && (path === "/" || path === "/health")) {
      const account = readServiceAccount(env);
      const firebaseConfigured = Boolean(account?.project_id && account?.client_email && account?.private_key);
      const supabaseSecretConfigured = Boolean(String(env.SUPABASE_SERVICE_ROLE_KEY || "").trim());
      const ok = firebaseConfigured && supabaseSecretConfigured;
      const missing = [];
      if (!firebaseConfigured) missing.push("Set the Cloudflare secret FIREBASE_SERVICE_ACCOUNT to a valid Firebase service-account JSON.");
      if (!supabaseSecretConfigured) missing.push("Set the Cloudflare secret SUPABASE_SERVICE_ROLE_KEY to the Supabase service_role/secret key.");
      return jsonResponse({
        ok,
        service: "Convo Chat Unified Supabase Storage",
        version: VERSION,
        firebaseConfigured,
        supabaseServiceRoleConfigured: supabaseSecretConfigured,
        projectId: account?.project_id || null,
        configDocument: "app_config/storage",
        uploadLimitBytes: MAX_UPLOAD_BYTES,
        uploadLimitNote: "Single-shot /storage/upload only. Chunked uploads have no client size cap; see chunkedUpload.",
        chunkedUpload: {
          enabled: true,
          chunkSizeBytes: CHUNK_SIZE_BYTES,
          maxPartBytes: MAX_PART_BYTES,
          serverQuotaBytes: SERVER_QUOTA_BYTES,
          clientSizeLimitBytes: null,
          endpoints: [
            "/storage/upload/init",
            "/storage/upload/part",
            "/storage/upload/complete",
            "/storage/upload/status",
            "/storage/upload/abort"
          ]
        },
        timestamp: Date.now(),
        instructions: missing
      }, ok ? 200 : 503);
    }
    if (request.method === "POST" && path === "/admin/storage/test") {
      const auth = await authenticateAdmin(request, env);
      if (!auth.ok) return auth.response;
      try {
        const payload = await request.json().catch(() => ({}));
        const config = await readStorageConfig(auth.account);
        if (!config) {
          return jsonResponse({
            ok: false,
            error: "Storage settings have not been saved yet",
            message: "Save the Supabase provider, Project URL, and Storage Worker URL in Admin Settings first.",
            instructions: ["Open Admin control center \u2192 Unified app storage", "Enter the Supabase Project URL and this Worker's HTTPS URL, then tap Save + test"]
          }, 409);
        }
        if (config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not selected", message: "Enable Supabase in Admin Settings before running the storage setup test." }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) {
          return jsonResponse({
            ok: false,
            error: "Invalid Supabase Project URL",
            message: "The saved value must be an HTTPS Supabase API base such as https://your-project.supabase.co; custom proxy hosts and path prefixes are allowed, but do not append /storage/v1.",
            instructions: ["Correct the Project URL in Admin Settings and save again"]
          }, 400);
        }
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const bucketDefinitions = readConfiguredBuckets(config);
        if (!bucketDefinitions.ok) {
          return jsonResponse({ ok: false, error: bucketDefinitions.error, message: "Bucket IDs in app_config/storage are invalid.", instructions: ["Use seven unique IDs containing 2\u201363 lowercase letters, digits, underscores, or hyphens", "Save the corrected IDs in Admin Settings and test again"] }, 400);
        }
        const createMissing = typeof payload.createMissingBuckets === "boolean" ? payload.createMissingBuckets : config.autoCreateBuckets !== false;
        return await testSupabaseStorage(base, serviceKey, createMissing, bucketDefinitions.buckets);
      } catch (error) {
        return jsonResponse({
          ok: false,
          error: safeError(error),
          message: "Storage diagnostics could not finish. Check the Worker secrets and its Firestore service-account access.",
          instructions: ["Confirm FIREBASE_SERVICE_ACCOUNT has Firestore access", "Confirm SUPABASE_SERVICE_ROLE_KEY is set in this Worker", "Review Cloudflare Worker logs for the upstream failure"]
        }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/upload") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider", message: "An admin must enable Supabase in Admin Settings before uploads can use this Worker." }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const configured = readConfiguredBuckets(config);
        if (!configured.ok) return jsonResponse({ ok: false, error: configured.error }, 503);
        const activeBucketIds = new Set(configured.buckets.map((item) => item.id));
        const bucket = String(url.searchParams.get("bucket") || "").trim().toLowerCase();
        const kind = String(url.searchParams.get("kind") || "attachment").trim().toLowerCase();
        const requestedName = String(url.searchParams.get("filename") || "file");
        const contentType = String(request.headers.get("Content-Type") || "application/octet-stream").slice(0, 160);
        const contentLength = Number(request.headers.get("Content-Length") || 0);
        if (!activeBucketIds.has(bucket)) {
          return jsonResponse({ ok: false, error: "Unknown storage bucket", message: `Configured buckets: ${[...activeBucketIds].join(", ")}.`, instructions: ["Update the bucket IDs in Admin Settings and run Save + test"] }, 400);
        }
        if (!request.body) return jsonResponse({ ok: false, error: "Upload body is empty" }, 400);
        if (Number.isFinite(contentLength) && contentLength > MAX_UPLOAD_BYTES) {
          return jsonResponse({ ok: false, error: "File exceeds the 95 MB Worker limit", maxBytes: MAX_UPLOAD_BYTES }, 413);
        }
        const kindField = MEDIA_KIND_BUCKET_FIELD[kind];
        const expectedBucket = kindField ? String(config[kindField] || BUCKET_DEFINITIONS.find((item) => item.field === kindField)?.defaultId || "") : "";
        if (expectedBucket && bucket !== expectedBucket) {
          return jsonResponse({ ok: false, error: `Upload kind '${kind}' must use the configured '${expectedBucket}' bucket` }, 400);
        }
        const attachmentBuckets = /* @__PURE__ */ new Set([config.bucketAvatars || "avatars", config.bucketChatImages || "chat_images", config.bucketVoiceNotes || "voice_notes"]);
        if (!expectedBucket && (!(/* @__PURE__ */ new Set(["attachment", "avatar", "story", "voice"])).has(kind) || !attachmentBuckets.has(bucket))) {
          return jsonResponse({ ok: false, error: "Unsupported upload category/bucket combination" }, 400);
        }
        const updatesBucket = String(config.bucketUpdates || "updates");
        const isAdmin = isAdminCaller(auth.caller, env);
        if ((bucket === updatesBucket || kind === "update") && !isAdmin) {
          return jsonResponse({ ok: false, error: "Only the admin can upload app updates" }, 403);
        }
        if (kind === "update" && !requestedName.toLowerCase().endsWith(".apk")) {
          return jsonResponse({ ok: false, error: "App update uploads must be APK files" }, 400);
        }
        const safeName = safeFileName(requestedName);
        const now = Date.now();
        const objectPath = bucket === updatesBucket ? `releases/${now}_${crypto.randomUUID()}_${safeName}` : `${auth.caller.sub}/${new Date(now).toISOString().slice(0, 10)}/${now}_${crypto.randomUUID()}_${safeName}`;
        const encodedPath = encodeStoragePath(objectPath);
        const upstream = await fetch(`${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodedPath}`, {
          method: "POST",
          headers: supabaseHeaders(serviceKey, {
            "Content-Type": contentType,
            "Cache-Control": bucket === updatesBucket ? "public, max-age=300" : "public, max-age=3600",
            "x-upsert": "false"
          }),
          body: request.body
        });
        if (!upstream.ok) {
          const detail = await responseDetail(upstream);
          const message = upstream.status === 404 || upstream.status === 400 ? `Supabase rejected the upload for bucket '${bucket}'. The bucket may be missing, private, or named incorrectly.` : `Supabase upload failed (HTTP ${upstream.status}).`;
          return jsonResponse({
            ok: false,
            error: message,
            message: detail,
            upstreamStatus: upstream.status,
            instructions: ["In Admin Settings, tap Save + test to create/verify the configured buckets", "Ensure the bucket is public for app media", "Confirm the Worker secret SUPABASE_SERVICE_ROLE_KEY is the service_role/secret key"]
          }, 502);
        }
        const expiresAt = ["post", "reel", "thumbnail"].includes(kind) ? now + 10 * 24 * 60 * 60 * 1e3 : 0;
        const publicUrl = `${base}/storage/v1/object/public/${encodeURIComponent(bucket)}/${encodedPath}`;
        return jsonResponse({
          ok: true,
          success: true,
          provider: "supabase",
          bucket,
          objectPath,
          key: `supabase:${bucket}/${objectPath}`,
          publicUrl,
          expiresAt,
          kind,
          contentType
        }, 201);
      } catch (error) {
        return jsonResponse({ ok: false, error: "Storage upload could not be completed", message: safeError(error) }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/upload/init") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const payload = await request.json().catch(() => ({}));
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider", message: "An admin must enable Supabase in Admin Settings before uploads can use this Worker." }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const configured = readConfiguredBuckets(config);
        if (!configured.ok) return jsonResponse({ ok: false, error: configured.error }, 503);
        const bucket = String(payload.bucket || "").trim().toLowerCase();
        const kind = String(payload.kind || "attachment").trim().toLowerCase();
        const requestedName = String(payload.filename || "file");
        const contentType = String(payload.contentType || "application/octet-stream").slice(0, 160);
        const totalBytes = Number(payload.totalBytes);
        const clientChunkSize = Number(payload.chunkSizeBytes) || CHUNK_SIZE_BYTES;
        const target = validateUploadTarget(config, configured, bucket, kind, requestedName, auth.caller, env);
        if (!target.ok) return jsonResponse({ ok: false, error: target.error, message: target.message }, target.status);
        if (!Number.isFinite(totalBytes) || totalBytes <= 0) {
          return jsonResponse({ ok: false, error: "totalBytes must be greater than zero", message: "Empty files cannot use chunked upload; use the single-shot /storage/upload endpoint instead." }, 400);
        }
        if (totalBytes > SERVER_QUOTA_BYTES) {
          return jsonResponse({ ok: false, error: "File exceeds the server storage quota", message: `Chunked uploads are capped at ${SERVER_QUOTA_BYTES} bytes by the server quota (not a client limit).`, maxBytes: SERVER_QUOTA_BYTES, serverQuotaBytes: SERVER_QUOTA_BYTES }, 413);
        }
        if (!Number.isFinite(clientChunkSize) || clientChunkSize <= 0 || clientChunkSize > MAX_PART_BYTES) {
          return jsonResponse({ ok: false, error: `chunkSizeBytes must be between 1 and ${MAX_PART_BYTES}` }, 400);
        }
        const chunkSizeBytes = Math.min(clientChunkSize, MAX_PART_BYTES);
        const totalChunks = Math.ceil(totalBytes / chunkSizeBytes);
        const uploadId = `up_${Date.now()}_${crypto.randomUUID()}`;
        const safeName = safeFileName(requestedName);
        const now = Date.now();
        const updatesBucket = String(config.bucketUpdates || "updates");
        const objectPath = bucket === updatesBucket ? `releases/${now}_${crypto.randomUUID()}_${safeName}` : `${auth.caller.sub}/${new Date(now).toISOString().slice(0, 10)}/${now}_${crypto.randomUUID()}_${safeName}`;
        const session = {
          uploadId,
          bucket,
          kind,
          filename: safeName,
          contentType,
          totalBytes,
          totalChunks,
          chunkSizeBytes,
          objectPath,
          ownerUid: auth.caller.sub,
          createdAt: now,
          receivedParts: [],
          partSha256: {}
        };
        const stored = await writeChunkedSession(base, serviceKey, bucket, session);
        if (!stored) {
          return jsonResponse({ ok: false, error: "Could not start the chunked upload session", message: "Supabase did not accept the session record; retry the upload." }, 502);
        }
        return jsonResponse({
          ok: true,
          uploadId,
          bucket,
          kind,
          objectPath,
          chunkSizeBytes,
          totalChunks,
          totalBytes,
          contentType,
          serverQuotaBytes: SERVER_QUOTA_BYTES,
          clientSizeLimitBytes: null
        }, 201);
      } catch (error) {
        return jsonResponse({ ok: false, error: "Chunked upload could not be started", message: safeError(error) }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/upload/part") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider" }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const uploadId = String(url.searchParams.get("uploadId") || "").trim();
        const partIndex = Number(url.searchParams.get("partIndex"));
        const bucket = String(url.searchParams.get("bucket") || "").trim().toLowerCase();
        if (!uploadId || !Number.isInteger(partIndex) || partIndex < 0 || !bucket) {
          return jsonResponse({ ok: false, error: "uploadId, bucket and partIndex query parameters are required" }, 400);
        }
        const session = await readChunkedSession(base, serviceKey, bucket, uploadId);
        if (!session) {
          return jsonResponse({ ok: false, error: "Chunked upload session not found", message: "The session may have expired or been aborted; start a new upload." }, 404);
        }
        if (session.ownerUid !== auth.caller.sub && !isAdminCaller(auth.caller, env)) {
          return jsonResponse({ ok: false, error: "Not allowed to upload to another user's session" }, 403);
        }
        if (partIndex >= session.totalChunks) {
          return jsonResponse({ ok: false, error: `partIndex ${partIndex} is out of range (0..${session.totalChunks - 1})` }, 400);
        }
        const expectedHash = String(request.headers.get("X-Part-Sha256") || "").trim().toLowerCase();
        if (!/^[0-9a-f]{64}$/.test(expectedHash)) {
          return jsonResponse({ ok: false, error: "X-Part-Sha256 header with the chunk SHA-256 hex is required" }, 400);
        }
        const expectedSize = partIndex === session.totalChunks - 1 ? session.totalBytes - partIndex * session.chunkSizeBytes : session.chunkSizeBytes;
        const bytes = new Uint8Array(await request.arrayBuffer());
        if (bytes.length !== expectedSize) {
          return jsonResponse({ ok: false, error: `Part ${partIndex} must be ${expectedSize} bytes, got ${bytes.length}` }, 400);
        }
        const actualHash = await sha256Hex(bytes);
        if (actualHash !== expectedHash) {
          return jsonResponse({ ok: false, error: `Part ${partIndex} failed its SHA-256 check`, message: "The part was corrupted in transit; re-send the same part.", expectedSha256: expectedHash, actualSha256: actualHash }, 400);
        }
        if (!session.receivedParts.includes(partIndex)) {
          const stored = await putSupabaseObject(
            base,
            serviceKey,
            session.bucket,
            chunkedPartPath(uploadId, partIndex),
            bytes,
            "application/octet-stream",
            true
          );
          if (!stored.ok) {
            return jsonResponse({ ok: false, error: `Could not store part ${partIndex} (HTTP ${stored.status})`, message: stored.detail }, 502);
          }
          session.receivedParts = [...session.receivedParts, partIndex].sort((a, b) => a - b);
          session.partSha256[String(partIndex)] = actualHash;
          await writeChunkedSession(base, serviceKey, session.bucket, session);
        }
        return jsonResponse({
          ok: true,
          uploadId,
          partIndex,
          receivedParts: session.receivedParts,
          receivedCount: session.receivedParts.length,
          totalChunks: session.totalChunks,
          bytesReceived: chunkedBytesReceived(session)
        });
      } catch (error) {
        return jsonResponse({ ok: false, error: "Chunk part could not be stored", message: safeError(error) }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/upload/complete") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const payload = await request.json().catch(() => ({}));
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider" }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const uploadId = String(payload.uploadId || "").trim();
        const bucket = String(payload.bucket || "").trim().toLowerCase();
        if (!uploadId || !bucket) {
          return jsonResponse({ ok: false, error: "uploadId and bucket are required" }, 400);
        }
        const session = await readChunkedSession(base, serviceKey, bucket, uploadId);
        if (!session) {
          return jsonResponse({ ok: false, error: "Chunked upload session not found", message: "The session may have expired or been aborted; start a new upload." }, 404);
        }
        if (session.ownerUid !== auth.caller.sub && !isAdminCaller(auth.caller, env)) {
          return jsonResponse({ ok: false, error: "Not allowed to complete another user's upload" }, 403);
        }
        if (session.receivedParts.length !== session.totalChunks) {
          const missing = [];
          for (let i = 0; i < session.totalChunks; i++) {
            if (!session.receivedParts.includes(i)) missing.push(i);
          }
          return jsonResponse({
            ok: false,
            error: "Upload is incomplete",
            message: `${session.receivedParts.length}/${session.totalChunks} parts received; upload the missing parts first.`,
            receivedParts: session.receivedParts,
            missingParts: missing,
            receivedCount: session.receivedParts.length,
            totalChunks: session.totalChunks
          }, 409);
        }
        let nextPart = 0;
        let assemblyError = null;
        const stream = new ReadableStream({
          async pull(controller) {
            if (assemblyError) {
              controller.error(assemblyError);
              return;
            }
            if (nextPart >= session.totalChunks) {
              controller.close();
              return;
            }
            const index = nextPart++;
            try {
              const partBytes = await getSupabaseObject(base, serviceKey, session.bucket, chunkedPartPath(session.uploadId, index));
              if (partBytes === null) throw new Error(`Part ${index} is missing from staged storage`);
              if (await sha256Hex(partBytes) !== session.partSha256[String(index)]) {
                throw new Error(`Part ${index} failed its SHA-256 check during assembly`);
              }
              controller.enqueue(partBytes);
            } catch (error) {
              assemblyError = error;
              controller.error(error);
            }
          }
        });
        const assembled = await putSupabaseObject(
          base,
          serviceKey,
          session.bucket,
          session.objectPath,
          stream,
          session.contentType,
          false,
          session.totalBytes
        );
        if (!assembled.ok) {
          return jsonResponse({
            ok: false,
            error: `Could not assemble the final file (HTTP ${assembled.status})`,
            message: assembled.detail,
            instructions: ["Staged parts are kept \u2014 retry POST /storage/upload/complete", "If the failure repeats, check Supabase Storage write permission for the bucket"]
          }, 502);
        }
        for (let i = 0; i < session.totalChunks; i++) {
          await deleteChunkedObject(base, serviceKey, session.bucket, chunkedPartPath(session.uploadId, i));
        }
        await deleteChunkedObject(base, serviceKey, session.bucket, chunkedSessionPath(session.uploadId));
        const now = Date.now();
        const expiresAt = ["post", "reel", "thumbnail"].includes(session.kind) ? now + 10 * 24 * 60 * 60 * 1e3 : 0;
        const publicUrl = `${base}/storage/v1/object/public/${encodeURIComponent(session.bucket)}/${encodeStoragePath(session.objectPath)}`;
        return jsonResponse({
          ok: true,
          success: true,
          provider: "supabase",
          bucket: session.bucket,
          objectPath: session.objectPath,
          key: `supabase:${session.bucket}/${session.objectPath}`,
          publicUrl,
          expiresAt,
          kind: session.kind,
          contentType: session.contentType,
          totalBytes: session.totalBytes
        }, 201);
      } catch (error) {
        return jsonResponse({ ok: false, error: "Chunked upload could not be completed", message: safeError(error) }, 502);
      }
    }
    if (request.method === "GET" && path === "/storage/upload/status") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider" }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const uploadId = String(url.searchParams.get("uploadId") || "").trim();
        const bucket = String(url.searchParams.get("bucket") || "").trim().toLowerCase();
        if (!uploadId || !bucket) {
          return jsonResponse({ ok: false, error: "uploadId and bucket query parameters are required" }, 400);
        }
        const session = await readChunkedSession(base, serviceKey, bucket, uploadId);
        if (!session) return jsonResponse({ ok: false, error: "Chunked upload session not found" }, 404);
        if (session.ownerUid !== auth.caller.sub && !isAdminCaller(auth.caller, env)) {
          return jsonResponse({ ok: false, error: "Not allowed to inspect another user's upload" }, 403);
        }
        return jsonResponse({
          ok: true,
          state: "active",
          uploadId,
          bucket,
          kind: session.kind,
          objectPath: session.objectPath,
          totalBytes: session.totalBytes,
          totalChunks: session.totalChunks,
          chunkSizeBytes: session.chunkSizeBytes,
          receivedParts: session.receivedParts,
          receivedCount: session.receivedParts.length,
          bytesReceived: chunkedBytesReceived(session)
        });
      } catch (error) {
        return jsonResponse({ ok: false, error: "Upload status could not be read", message: safeError(error) }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/upload/abort") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const payload = await request.json().catch(() => ({}));
        const config = await readStorageConfig(auth.account);
        if (!config || config.provider !== "supabase") {
          return jsonResponse({ ok: false, error: "Supabase is not the active storage provider" }, 409);
        }
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const uploadId = String(payload.uploadId || "").trim();
        const bucket = String(payload.bucket || "").trim().toLowerCase();
        if (!uploadId || !bucket) {
          return jsonResponse({ ok: false, error: "uploadId and bucket are required" }, 400);
        }
        const session = await readChunkedSession(base, serviceKey, bucket, uploadId);
        if (!session) return jsonResponse({ ok: true, aborted: false, alreadyGone: true, uploadId });
        if (session.ownerUid !== auth.caller.sub && !isAdminCaller(auth.caller, env)) {
          return jsonResponse({ ok: false, error: "Not allowed to abort another user's upload" }, 403);
        }
        for (let i = 0; i < session.totalChunks; i++) {
          await deleteChunkedObject(base, serviceKey, session.bucket, chunkedPartPath(session.uploadId, i));
        }
        await deleteChunkedObject(base, serviceKey, session.bucket, chunkedSessionPath(session.uploadId));
        return jsonResponse({ ok: true, aborted: true, uploadId });
      } catch (error) {
        return jsonResponse({ ok: false, error: "Upload could not be aborted", message: safeError(error) }, 502);
      }
    }
    if (request.method === "POST" && path === "/storage/delete") {
      const auth = await authenticateCaller(request, env);
      if (!auth.ok) return auth.response;
      try {
        const payload = await request.json().catch(() => ({}));
        const config = await readStorageConfig(auth.account);
        if (!config) return jsonResponse({ ok: false, error: "Storage configuration not found" }, 503);
        const base = normalizeSupabaseBase(config.supabaseUrl);
        if (!base) return jsonResponse({ ok: false, error: "Invalid Supabase Project URL in app_config/storage" }, 503);
        const serviceKey = getSupabaseServiceKey(env);
        if (!serviceKey) return missingServiceKeyResponse();
        const configured = readConfiguredBuckets(config);
        if (!configured.ok) return jsonResponse({ ok: false, error: configured.error }, 503);
        const updatesBucket = String(config.bucketUpdates || "updates");
        const target = parseDeleteTarget(payload, base);
        if (!target || !BUCKET_ID_PATTERN.test(target.bucket) || !validStoragePath(target.objectPath)) {
          return jsonResponse({ ok: false, error: "Invalid Supabase object key or URL" }, 400);
        }
        const isAdmin = isAdminCaller(auth.caller, env);
        const isUpdateObject = target.bucket === updatesBucket || target.bucket === "updates" || target.objectPath.startsWith("releases/");
        if (isUpdateObject && !isAdmin) return jsonResponse({ ok: false, error: "Only the admin can delete app update files" }, 403);
        if (!isUpdateObject && !isAdmin && !target.objectPath.startsWith(`${auth.caller.sub}/`)) {
          return jsonResponse({ ok: false, error: "Not allowed to delete another user's media" }, 403);
        }
        const upstream = await fetch(`${base}/storage/v1/object/${encodeURIComponent(target.bucket)}/${encodeStoragePath(target.objectPath)}`, {
          method: "DELETE",
          headers: supabaseHeaders(serviceKey)
        });
        if (!upstream.ok && upstream.status !== 404) {
          return jsonResponse({ ok: false, error: `Supabase delete failed (HTTP ${upstream.status})`, message: await responseDetail(upstream), upstreamStatus: upstream.status }, 502);
        }
        return jsonResponse({ ok: true, deleted: upstream.status !== 404, alreadyDeleted: upstream.status === 404, bucket: target.bucket, objectPath: target.objectPath });
      } catch (error) {
        return jsonResponse({ ok: false, error: "Storage deletion could not be completed", message: safeError(error) }, 502);
      }
    }
    return jsonResponse({ ok: false, error: "Not found" }, 404);
  }
};
async function testSupabaseStorage(base, serviceKey, createMissing, bucketDefinitions) {
  const listResponse = await fetch(`${base}/storage/v1/bucket`, { headers: supabaseHeaders(serviceKey) });
  if (!listResponse.ok) {
    const status = listResponse.status;
    const detail = await responseDetail(listResponse);
    const badKey = status === 401 || status === 403;
    return jsonResponse({
      ok: false,
      error: badKey ? "Supabase rejected the Worker service-role key" : `Could not list Supabase buckets (HTTP ${status})`,
      message: detail,
      projectHost: new URL(base).host,
      upstreamStatus: status,
      instructions: badKey ? ["In Supabase Dashboard \u2192 Project Settings \u2192 API, copy the service_role/secret key", "Set it as Cloudflare Worker secret SUPABASE_SERVICE_ROLE_KEY (not in Android, Firestore, or Admin Settings)", "Redeploy/restart the Worker and test again"] : ["Check the Supabase Project URL", "Confirm the project is active and Storage is enabled", "Review the Cloudflare Worker logs"]
    }, 502);
  }
  let listed = await listResponse.json().catch(() => []);
  if (!Array.isArray(listed)) listed = [];
  const bucketChecks = [];
  const instructions = [];
  for (const definition of bucketDefinitions) {
    let bucket = listed.find((item) => String(item?.id || item?.name || "") === definition.id) || null;
    let created = false;
    if (!bucket && createMissing) {
      const createResponse = await fetch(`${base}/storage/v1/bucket`, {
        method: "POST",
        headers: supabaseHeaders(serviceKey, { "Content-Type": "application/json" }),
        body: JSON.stringify({ id: definition.id, name: definition.id, public: true })
      });
      if (createResponse.ok) {
        bucket = await createResponse.json().catch(() => ({ id: definition.id, public: true }));
        created = true;
      } else if (createResponse.status === 409) {
        const refreshed = await fetch(`${base}/storage/v1/bucket`, { headers: supabaseHeaders(serviceKey) });
        const refreshedBuckets = refreshed.ok ? await refreshed.json().catch(() => []) : [];
        bucket = Array.isArray(refreshedBuckets) ? refreshedBuckets.find((item) => String(item?.id || item?.name || "") === definition.id) || null : null;
      } else {
        const detail = await responseDetail(createResponse);
        bucketChecks.push({
          id: definition.id,
          purpose: definition.purpose,
          exists: false,
          created: false,
          public: false,
          write: false,
          delete: false,
          ready: false,
          message: `Bucket creation failed (HTTP ${createResponse.status}): ${detail}`
        });
        continue;
      }
    }
    if (!bucket) {
      bucketChecks.push({
        id: definition.id,
        purpose: definition.purpose,
        exists: false,
        created: false,
        public: false,
        write: false,
        delete: false,
        ready: false,
        message: createMissing ? "Bucket creation did not return a bucket; retry the setup test" : "Bucket is missing"
      });
      instructions.push(createMissing ? `Bucket '${definition.id}' was not created; check the service-role key and Supabase Storage settings.` : `Create a public bucket named '${definition.id}' in Supabase Dashboard \u2192 Storage, or enable automatic bucket creation.`);
      continue;
    }
    const isPublic = bucket.public === true;
    if (!isPublic) {
      bucketChecks.push({
        id: definition.id,
        purpose: definition.purpose,
        exists: true,
        created,
        public: false,
        write: false,
        delete: false,
        ready: false,
        message: "Bucket exists but is private; app media requires a public bucket"
      });
      instructions.push(`Change '${definition.id}' to Public in Supabase Dashboard \u2192 Storage \u2192 bucket settings, then test again.`);
      continue;
    }
    const objectPath = `__worker_health__/check-${Date.now()}-${crypto.randomUUID()}.txt`;
    const objectUrl = `${base}/storage/v1/object/${encodeURIComponent(definition.id)}/${encodeStoragePath(objectPath)}`;
    const uploadResponse = await fetch(objectUrl, {
      method: "POST",
      headers: supabaseHeaders(serviceKey, { "Content-Type": "text/plain", "Cache-Control": "no-store", "x-upsert": "false" }),
      body: new TextEncoder().encode("Convo Chat storage health check")
    });
    if (!uploadResponse.ok) {
      const detail = await responseDetail(uploadResponse);
      bucketChecks.push({
        id: definition.id,
        purpose: definition.purpose,
        exists: true,
        created,
        public: true,
        write: false,
        delete: false,
        ready: false,
        message: `Upload smoke test failed (HTTP ${uploadResponse.status}): ${detail}`
      });
      instructions.push(`Check that the Worker key has Storage write permission for '${definition.id}'.`);
      continue;
    }
    const deleteResponse = await fetch(objectUrl, { method: "DELETE", headers: supabaseHeaders(serviceKey) });
    if (!deleteResponse.ok && deleteResponse.status !== 404) {
      const detail = await responseDetail(deleteResponse);
      bucketChecks.push({
        id: definition.id,
        purpose: definition.purpose,
        exists: true,
        created,
        public: true,
        write: true,
        delete: false,
        ready: false,
        message: `Upload worked, but cleanup failed (HTTP ${deleteResponse.status}): ${detail}`
      });
      instructions.push(`Check delete permission for '${definition.id}' or remove '${objectPath}' manually from Supabase Storage.`);
      continue;
    }
    bucketChecks.push({
      id: definition.id,
      purpose: definition.purpose,
      exists: true,
      created,
      public: true,
      write: true,
      delete: true,
      ready: true,
      message: created ? "Created; upload/delete check passed" : "Upload/delete check passed"
    });
  }
  const readyCount = bucketChecks.filter((item) => item.ready).length;
  const ok = readyCount === bucketDefinitions.length;
  if (!ok && instructions.length === 0) instructions.push("Open the bucket details below, correct the reported issue, and tap Save + test again.");
  return jsonResponse({
    ok,
    success: ok,
    service: "Convo Chat Unified Supabase Storage",
    version: VERSION,
    provider: "supabase",
    projectHost: new URL(base).host,
    autoCreatedMissingBuckets: createMissing,
    readyBuckets: readyCount,
    totalBuckets: bucketDefinitions.length,
    buckets: bucketChecks,
    message: ok ? `Supabase is ready: ${readyCount}/${bucketDefinitions.length} public buckets passed upload and delete checks.` : `Storage setup needs attention: ${readyCount}/${bucketDefinitions.length} buckets are ready.`,
    instructions
  }, ok ? 200 : 503);
}
async function authenticateCaller(request, env) {
  const account = readServiceAccount(env);
  if (!account?.project_id || !account?.client_email || !account?.private_key) {
    return { ok: false, response: jsonResponse({ ok: false, error: "FIREBASE_SERVICE_ACCOUNT Worker secret is missing or invalid", instructions: ["Set the Cloudflare Worker secret FIREBASE_SERVICE_ACCOUNT to a valid service-account JSON"] }, 503) };
  }
  const caller = await verifyFirebaseIdToken(request, account.project_id);
  if (!caller) return { ok: false, response: jsonResponse({ ok: false, error: "Unauthorized Firebase caller", instructions: ["Sign in again and retry the request"] }, 401) };
  return { ok: true, caller, account };
}
async function authenticateAdmin(request, env) {
  const auth = await authenticateCaller(request, env);
  if (!auth.ok) return auth;
  if (!isAdminCaller(auth.caller, env)) {
    return { ok: false, response: jsonResponse({ ok: false, error: "Admin only" }, 403) };
  }
  return auth;
}
function isAdminCaller(caller, env) {
  return caller?.admin === true;
}
async function verifyFirebaseIdToken(request, projectId) {
  try {
    const authorization = request.headers.get("Authorization") || "";
    if (!authorization.startsWith("Bearer ")) return null;
    const parts = authorization.slice(7).split(".");
    if (parts.length !== 3) return null;
    const header = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[0])));
    const payload = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[1])));
    const now = Math.floor(Date.now() / 1e3);
    if (header.alg !== "RS256" || !header.kid || payload.aud !== projectId || payload.iss !== `https://securetoken.google.com/${projectId}` || Number(payload.exp) <= now || Number(payload.iat) > now + 60 || !payload.sub) return null;
    const jwks = await getFirebaseJwks();
    const key = jwks.keys?.find((item) => item.kid === header.kid);
    if (!key) return null;
    const cryptoKey = await crypto.subtle.importKey(
      "jwk",
      key,
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
      false,
      ["verify"]
    );
    const valid = await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5",
      cryptoKey,
      base64UrlToBytes(parts[2]),
      new TextEncoder().encode(`${parts[0]}.${parts[1]}`)
    );
    return valid ? payload : null;
  } catch (_) {
    return null;
  }
}
async function getFirebaseJwks() {
  if (jwksCache && Date.now() < jwksExpiresAt) return jwksCache;
  const response = await fetch("https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com", {
    cf: { cacheTtl: 3600, cacheEverything: true }
  });
  if (!response.ok) throw new Error("Firebase signing keys are unavailable");
  jwksCache = await response.json();
  jwksExpiresAt = Date.now() + 60 * 60 * 1e3;
  return jwksCache;
}
async function readStorageConfig(account) {
  const token = await getGoogleAccessToken(account, AUTH_SCOPE);
  return firestoreGet(account.project_id, "app_config/storage", token);
}
function validateUploadTarget(config, configured, bucket, kind, requestedName, caller, env) {
  const activeBucketIds = new Set(configured.buckets.map((item) => item.id));
  if (!activeBucketIds.has(bucket)) {
    return { ok: false, status: 400, error: "Unknown storage bucket", message: `Configured buckets: ${[...activeBucketIds].join(", ")}.` };
  }
  const kindField = MEDIA_KIND_BUCKET_FIELD[kind];
  const expectedBucket = kindField ? String(config[kindField] || BUCKET_DEFINITIONS.find((item) => item.field === kindField)?.defaultId || "") : "";
  if (expectedBucket && bucket !== expectedBucket) {
    return { ok: false, status: 400, error: `Upload kind '${kind}' must use the configured '${expectedBucket}' bucket` };
  }
  const attachmentBuckets = /* @__PURE__ */ new Set([config.bucketAvatars || "avatars", config.bucketChatImages || "chat_images", config.bucketVoiceNotes || "voice_notes"]);
  if (!expectedBucket && (!(/* @__PURE__ */ new Set(["attachment", "avatar", "story", "voice"])).has(kind) || !attachmentBuckets.has(bucket))) {
    return { ok: false, status: 400, error: "Unsupported upload category/bucket combination" };
  }
  const updatesBucket = String(config.bucketUpdates || "updates");
  const isAdmin = isAdminCaller(caller, env);
  if ((bucket === updatesBucket || kind === "update") && !isAdmin) {
    return { ok: false, status: 403, error: "Only the admin can upload app updates" };
  }
  if (kind === "update" && !String(requestedName || "").toLowerCase().endsWith(".apk")) {
    return { ok: false, status: 400, error: "App update uploads must be APK files" };
  }
  return { ok: true };
}
function chunkedSessionPath(uploadId) {
  return `${CHUNKED_STAGING_PREFIX}/${uploadId}/session.json`;
}
function chunkedPartPath(uploadId, partIndex) {
  return `${CHUNKED_STAGING_PREFIX}/${uploadId}/part-${String(partIndex).padStart(6, "0")}`;
}
function chunkedBytesReceived(session) {
  return session.receivedParts.reduce((sum, index) => sum + (index === session.totalChunks - 1 ? session.totalBytes - index * session.chunkSizeBytes : session.chunkSizeBytes), 0);
}
async function readChunkedSession(base, serviceKey, bucket, uploadId) {
  if (!BUCKET_ID_PATTERN.test(bucket || "")) return null;
  if (!/^[A-Za-z0-9_-]{1,160}$/.test(uploadId || "")) return null;
  const upstream = await fetch(
    `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodeStoragePath(chunkedSessionPath(uploadId))}`,
    { headers: supabaseHeaders(serviceKey) }
  );
  if (!upstream.ok) return null;
  const session = await upstream.json().catch(() => null);
  return session && typeof session === "object" && Array.isArray(session.receivedParts) ? session : null;
}
async function writeChunkedSession(base, serviceKey, bucket, session) {
  const upstream = await fetch(
    `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodeStoragePath(chunkedSessionPath(session.uploadId))}`,
    {
      method: "POST",
      headers: supabaseHeaders(serviceKey, { "Content-Type": "application/json", "x-upsert": "true" }),
      body: JSON.stringify(session)
    }
  );
  return upstream.ok;
}
async function deleteChunkedObject(base, serviceKey, bucket, objectPath) {
  const upstream = await fetch(
    `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodeStoragePath(objectPath)}`,
    { method: "DELETE", headers: supabaseHeaders(serviceKey) }
  );
  return upstream.ok || upstream.status === 404;
}
async function getSupabaseObject(base, serviceKey, bucket, objectPath) {
  const upstream = await fetch(
    `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodeStoragePath(objectPath)}`,
    { headers: supabaseHeaders(serviceKey) }
  );
  if (!upstream.ok) return null;
  return new Uint8Array(await upstream.arrayBuffer());
}
async function putSupabaseObject(base, serviceKey, bucket, objectPath, body, contentType, upsert, contentLength) {
  const headers = supabaseHeaders(serviceKey, {
    "Content-Type": contentType,
    "x-upsert": upsert ? "true" : "false"
  });
  if (Number.isFinite(contentLength)) headers["Content-Length"] = String(contentLength);
  const upstream = await fetch(
    `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodeStoragePath(objectPath)}`,
    { method: "POST", headers, body }
  );
  if (upstream.ok) return { ok: true, status: upstream.status };
  return { ok: false, status: upstream.status, detail: await responseDetail(upstream) };
}
async function sha256Hex(bytes) {
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return [...new Uint8Array(digest)].map((item) => item.toString(16).padStart(2, "0")).join("");
}
function readConfiguredBuckets(config) {
  const buckets = BUCKET_DEFINITIONS.map((definition) => ({
    id: String(config?.[definition.field] || definition.defaultId).trim().toLowerCase(),
    purpose: definition.purpose
  }));
  const ids = buckets.map((bucket) => bucket.id);
  if (ids.some((id) => !BUCKET_ID_PATTERN.test(id))) return { ok: false, error: "Invalid bucket ID. Use 2\u201363 lowercase letters, digits, underscores, or hyphens." };
  if (new Set(ids).size !== ids.length) return { ok: false, error: "Every storage category must have a unique bucket ID." };
  return { ok: true, buckets };
}
async function getGoogleAccessToken(account, scope) {
  const now = Math.floor(Date.now() / 1e3);
  if (googleTokenCache && googleTokenAccount === account.client_email && googleTokenExpiresAt > now + 60) return googleTokenCache;
  const claim = {
    iss: account.client_email,
    scope,
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  };
  const input = `${base64UrlEncode({ alg: "RS256", typ: "JWT" })}.${base64UrlEncode(claim)}`;
  const assertion = `${input}.${await signRs256(input, account.private_key)}`;
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion })
  });
  const result = await response.json().catch(() => ({}));
  if (!response.ok || !result.access_token) throw new Error(`Firebase service token failed (HTTP ${response.status})`);
  googleTokenCache = String(result.access_token);
  googleTokenAccount = account.client_email;
  googleTokenExpiresAt = now + Math.min(3500, Number(result.expires_in || 3600));
  return googleTokenCache;
}
async function signRs256(value, pem) {
  const base64 = String(pem || "").replace(/-----BEGIN PRIVATE KEY-----/g, "").replace(/-----END PRIVATE KEY-----/g, "").replace(/\s+/g, "");
  if (!base64) throw new Error("Firebase private key is missing");
  const binary = atob(base64);
  const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
  const key = await crypto.subtle.importKey(
    "pkcs8",
    bytes.buffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(value));
  return base64UrlEncode(new Uint8Array(signature));
}
async function firestoreGet(projectId, documentPath, token) {
  const safePath = documentPath.split("/").map(encodeURIComponent).join("/");
  const response = await fetch(
    `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents/${safePath}`,
    { headers: { Authorization: `Bearer ${token}` } }
  );
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`Firestore config read failed (HTTP ${response.status})`);
  const document = await response.json();
  return Object.fromEntries(Object.entries(document.fields || {}).map(([key, value]) => [key, fromFirestoreValue(value)]));
}
function fromFirestoreValue(value) {
  if (!value) return null;
  if ("stringValue" in value) return value.stringValue;
  if ("integerValue" in value) return Number(value.integerValue);
  if ("doubleValue" in value) return value.doubleValue;
  if ("booleanValue" in value) return value.booleanValue;
  if ("timestampValue" in value) return Date.parse(value.timestampValue);
  if ("nullValue" in value) return null;
  if (value.arrayValue) return (value.arrayValue.values || []).map(fromFirestoreValue);
  if (value.mapValue) return Object.fromEntries(Object.entries(value.mapValue.fields || {}).map(([key, item]) => [key, fromFirestoreValue(item)]));
  return null;
}
function readServiceAccount(env) {
  try {
    return JSON.parse(env.FIREBASE_SERVICE_ACCOUNT || "{}");
  } catch (_) {
    return null;
  }
}
function getSupabaseServiceKey(env) {
  return String(env.SUPABASE_SERVICE_ROLE_KEY || "").trim();
}
function missingServiceKeyResponse() {
  return jsonResponse({
    ok: false,
    error: "Supabase Worker secret is missing",
    message: "The app configuration is saved, but the Worker has no server-side Supabase service-role key.",
    instructions: [
      "In Supabase Dashboard \u2192 Project Settings \u2192 API, copy the service_role/secret key for the same project",
      "In Cloudflare, run: npx wrangler secret put SUPABASE_SERVICE_ROLE_KEY --config wrangler-storage.toml",
      "Paste the key into the Wrangler prompt only; never put it in Android or Firestore",
      "Retry Save + test in Admin Settings"
    ]
  }, 503);
}
function normalizeSupabaseBase(value) {
  try {
    const url = new URL(String(value || "").trim());
    if (url.protocol !== "https:" || !url.hostname || url.username || url.password || url.search || url.hash) return "";
    const prefix = url.pathname.replace(/\/+$/, "");
    return `${url.origin}${prefix}`;
  } catch (_) {
    return "";
  }
}
function supabaseHeaders(serviceKey, extra = {}) {
  return {
    apikey: serviceKey,
    Authorization: `Bearer ${serviceKey}`,
    ...extra
  };
}
async function responseDetail(response) {
  const text = await response.text().catch(() => "");
  if (!text) return response.statusText || "No details returned";
  try {
    const value = JSON.parse(text);
    return String(value.message || value.msg || value.error_description || value.error || text).slice(0, 300);
  } catch (_) {
    return text.slice(0, 300);
  }
}
function safeFileName(value) {
  const basename = String(value || "file").replace(/\\/g, "/").split("/").pop() || "file";
  const safe = basename.normalize("NFKD").replace(/[^A-Za-z0-9._-]/g, "_").replace(/\.{2,}/g, ".").replace(/^\.+/, "").slice(-140);
  return safe || "file";
}
function encodeStoragePath(path) {
  return String(path).split("/").map((segment) => encodeURIComponent(segment)).join("/");
}
function parseDeleteTarget(payload, base) {
  const rawKey = String(payload.key || "").trim();
  if (rawKey.startsWith("supabase:")) {
    const value = rawKey.slice("supabase:".length);
    const separator = value.indexOf("/");
    if (separator <= 0) return null;
    return { bucket: value.slice(0, separator), objectPath: value.slice(separator + 1) };
  }
  const rawUrl = String(payload.url || "").trim();
  if (!rawUrl) return null;
  try {
    const url = new URL(rawUrl);
    if (url.origin !== base) return null;
    const marker = "/storage/v1/object/public/";
    if (!url.pathname.startsWith(marker)) return null;
    const path = url.pathname.slice(marker.length);
    const [encodedBucket, ...encodedSegments] = path.split("/");
    if (!encodedBucket || encodedSegments.length === 0) return null;
    const bucket = decodeURIComponent(encodedBucket);
    const objectPath = encodedSegments.map((segment) => decodeURIComponent(segment)).join("/");
    return { bucket, objectPath };
  } catch (_) {
    return null;
  }
}
function validStoragePath(value) {
  if (!value || value.length > 900 || value.startsWith("/") || value.includes("\\") || value.includes("//")) return false;
  const segments = value.split("/");
  return segments.every((segment) => segment && segment !== "." && segment !== ".." && !/[\u0000-\u001f]/.test(segment));
}
function base64UrlEncode(value) {
  const bytes = value instanceof Uint8Array ? value : new TextEncoder().encode(JSON.stringify(value));
  let binary = "";
  for (let offset = 0; offset < bytes.length; offset += 32768) {
    binary += String.fromCharCode(...bytes.subarray(offset, Math.min(offset + 32768, bytes.length)));
  }
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function base64UrlToBytes(value) {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(value.length / 4) * 4, "=");
  const binary = atob(base64);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}
function corsHeaders(extra = {}) {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Part-Sha256",
    "Access-Control-Allow-Methods": "GET, POST, DELETE, OPTIONS",
    "Cache-Control": "no-store",
    ...extra
  };
}
function jsonResponse(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: corsHeaders({ "Content-Type": "application/json; charset=utf-8" })
  });
}
function safeError(error) {
  return String(error?.message || "Request failed").slice(0, 280);
}

// workers/storage/config.js
var STORAGE_ROUTER_VERSION = "2.0.0";
var FALLBACK_DEFAULTS = Object.freeze({
  maxAttempts: 3,
  perAttemptTimeoutMs: 3e4,
  circuitBreakerFailures: 5,
  circuitBreakerCooldownMinutes: 15,
  mirrorBeforeExpiryHours: 48
});
var QUOTA_GUARDS = Object.freeze({
  cloudinaryMonthlyCredits: 25,
  r2FreeGb: 10,
  b2FreeGb: 10,
  supabaseFreeGb: 1
});
var FILE_KINDS = Object.freeze(["image", "video", "audio", "document", "other"]);
var DEFAULT_PROVIDERS = Object.freeze([
  {
    id: "r2",
    enabled: true,
    weight: 50,
    priority: 1,
    kinds: ["image", "video", "audio", "document", "other"],
    max_file_bytes: 536870912,
    allowed_mime: ["*"],
    permanent: true,
    secret_ref: "R2_S3_ACCESS_KEY_ID / R2_S3_SECRET_ACCESS_KEY (Worker secret)",
    config: {
      bucket: "",
      endpoint: "",
      region: "auto",
      public_base_url: ""
    }
  },
  {
    id: "b2",
    enabled: true,
    weight: 30,
    priority: 2,
    kinds: ["image", "video", "audio", "document", "other"],
    max_file_bytes: 536870912,
    allowed_mime: ["*"],
    permanent: true,
    secret_ref: "B2_APPLICATION_KEY_ID / B2_APPLICATION_KEY (Worker secret)",
    config: {
      bucket: "",
      endpoint: "",
      region: "us-west-004",
      public_base_url: ""
    }
  },
  {
    id: "cloudinary",
    enabled: true,
    weight: 20,
    priority: 1,
    kinds: ["image", "video"],
    max_file_bytes: 104857600,
    allowed_mime: ["image/*", "video/*"],
    permanent: true,
    secret_ref: "CLOUDINARY_API_KEY / CLOUDINARY_API_SECRET (Worker secret)",
    config: {
      cloud_name: "",
      folder: "convo-chat"
    }
  },
  {
    id: "supabase",
    enabled: true,
    weight: 10,
    priority: 3,
    kinds: ["image", "video", "audio", "document", "other"],
    max_file_bytes: 52428800,
    allowed_mime: ["*"],
    permanent: true,
    secret_ref: "SUPABASE_SERVICE_ROLE_KEY (Worker secret, already set)",
    config: {
      note: "Small files only (<=50 MB). Bucket comes from app_config/storage."
    }
  },
  {
    id: "imgbb",
    enabled: false,
    weight: 10,
    priority: 3,
    kinds: ["image"],
    max_file_bytes: 33554432,
    allowed_mime: ["image/jpeg", "image/png", "image/gif", "image/webp", "image/heic"],
    permanent: true,
    secret_ref: "IMGBB_API_KEY (Worker secret)",
    config: {}
  },
  {
    id: "pixeldrain",
    enabled: false,
    weight: 10,
    priority: 4,
    kinds: ["video", "document", "other"],
    max_file_bytes: 10737418240,
    allowed_mime: ["*"],
    permanent: false,
    expires_after_days: 60,
    secret_ref: "PIXELDRAIN_API_KEY (Worker secret)",
    config: { auto_mirror_to: "r2", mirror_before_expiry_hours: 48 }
  },
  {
    id: "catbox",
    enabled: false,
    weight: 0,
    priority: 99,
    kinds: ["image"],
    max_file_bytes: 209715200,
    allowed_mime: ["image/*"],
    permanent: true,
    secret_ref: "CATBOX_USERHASH (Worker secret, optional)",
    config: { note: "Worker datacenter IP may be filtered (2026-07 policy). Default OFF." }
  }
]);
var PROVIDER_IDS = Object.freeze(DEFAULT_PROVIDERS.map((p) => p.id));
function kindOfMime(mime) {
  const type = String(mime || "").toLowerCase().split(";")[0].trim();
  if (type.startsWith("image/")) return "image";
  if (type.startsWith("video/")) return "video";
  if (type.startsWith("audio/")) return "audio";
  if (type.startsWith("text/") || type === "application/pdf" || type.includes("document") || type.includes("sheet") || type.includes("presentation") || type === "application/zip" || type === "application/x-zip-compressed") return "document";
  return "other";
}
function mimeMatches(patterns, mime) {
  const type = String(mime || "").toLowerCase().split(";")[0].trim();
  return (patterns || ["*"]).some((pattern) => {
    if (pattern === "*") return true;
    if (pattern.endsWith("/*")) return type.startsWith(pattern.slice(0, -1));
    return type === pattern.toLowerCase();
  });
}
function eligibleProviders(providers, { kind, mime, size }) {
  return (providers || []).filter((p) => p.enabled && p.weight > 0).filter((p) => (p.kinds || []).includes(kind)).filter((p) => mimeMatches(p.allowed_mime, mime)).filter((p) => Number.isFinite(size) && size > 0 && size <= Number(p.max_file_bytes || 0)).sort((a, b) => a.priority - b.priority || b.weight - a.weight);
}
function weightedPick(providers, counter) {
  const total = providers.reduce((sum, p) => sum + (p.weight || 0), 0);
  if (total <= 0 || providers.length === 0) return null;
  let slot = (counter % total + total) % total;
  for (const provider of providers) {
    slot -= provider.weight || 0;
    if (slot < 0) return provider;
  }
  return providers[providers.length - 1];
}
function mergeProviderConfig(stored) {
  const defaults = DEFAULT_PROVIDERS.map((p) => structuredClone(p));
  if (!stored || !Array.isArray(stored.providers)) {
    return { version: 1, default_provider: "r2", providers: defaults, fallback: { ...FALLBACK_DEFAULTS }, quota_guards: { ...QUOTA_GUARDS } };
  }
  const byId = new Map(defaults.map((p) => [p.id, p]));
  for (const saved of stored.providers) {
    const base = byId.get(saved?.id);
    if (!base) continue;
    for (const key of ["enabled", "weight", "priority", "kinds", "max_file_bytes", "allowed_mime", "permanent", "expires_after_days"]) {
      if (saved[key] !== void 0) base[key] = saved[key];
    }
    if (saved.config && typeof saved.config === "object") {
      base.config = { ...base.config, ...saved.config };
    }
  }
  return {
    version: 1,
    default_provider: stored.default_provider || "r2",
    providers: defaults,
    fallback: { ...FALLBACK_DEFAULTS, ...stored.fallback || {} },
    quota_guards: { ...QUOTA_GUARDS, ...stored.quota_guards || {} }
  };
}
function validateProviderConfig(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return { ok: false, error: "Config body must be a JSON object" };
  }
  const raw = JSON.stringify(body);
  if (/secret|api[_-]?key|password|token|private/i.test(raw)) {
    return { ok: false, error: "Secrets are not allowed in admin config \u2014 set them only as Cloudflare Worker secrets (wrangler secret put)" };
  }
  if (body.providers !== void 0) {
    if (!Array.isArray(body.providers)) return { ok: false, error: "providers must be an array" };
    for (const p of body.providers) {
      if (!p || typeof p !== "object") return { ok: false, error: "Each provider must be an object" };
      if (!PROVIDER_IDS.includes(p.id)) return { ok: false, error: `Unknown provider id: ${String(p.id)}` };
      if (p.enabled !== void 0 && typeof p.enabled !== "boolean") return { ok: false, error: `Provider ${p.id}: enabled must be boolean` };
      if (p.weight !== void 0 && (!Number.isInteger(p.weight) || p.weight < 0 || p.weight > 100)) {
        return { ok: false, error: `Provider ${p.id}: weight must be an integer 0..100` };
      }
      if (p.priority !== void 0 && (!Number.isInteger(p.priority) || p.priority < 1 || p.priority > 99)) {
        return { ok: false, error: `Provider ${p.id}: priority must be an integer 1..99` };
      }
      if (p.kinds !== void 0 && (!Array.isArray(p.kinds) || p.kinds.some((k) => !FILE_KINDS.includes(k)))) {
        return { ok: false, error: `Provider ${p.id}: kinds must use ${FILE_KINDS.join(", ")}` };
      }
      if (p.max_file_bytes !== void 0 && (!Number.isInteger(p.max_file_bytes) || p.max_file_bytes <= 0)) {
        return { ok: false, error: `Provider ${p.id}: max_file_bytes must be a positive integer` };
      }
    }
  }
  if (body.fallback !== void 0) {
    const f = body.fallback;
    if (f.max_attempts !== void 0 && (!Number.isInteger(f.max_attempts) || f.max_attempts < 1 || f.max_attempts > 5)) {
      return { ok: false, error: "fallback.max_attempts must be an integer 1..5" };
    }
    if (f.circuit_breaker_failures !== void 0 && (!Number.isInteger(f.circuit_breaker_failures) || f.circuit_breaker_failures < 1)) {
      return { ok: false, error: "fallback.circuit_breaker_failures must be a positive integer" };
    }
    if (f.circuit_breaker_cooldown_minutes !== void 0 && (!Number.isInteger(f.circuit_breaker_cooldown_minutes) || f.circuit_breaker_cooldown_minutes < 1)) {
      return { ok: false, error: "fallback.circuit_breaker_cooldown_minutes must be a positive integer" };
    }
  }
  return { ok: true };
}
function providerStatusView(providers, env) {
  const secretPresence = {
    r2: Boolean(env.R2_S3_ACCESS_KEY_ID && env.R2_S3_SECRET_ACCESS_KEY && env.R2_BUCKET && env.R2_ENDPOINT),
    b2: Boolean(env.B2_APPLICATION_KEY_ID && env.B2_APPLICATION_KEY && env.B2_BUCKET && env.B2_ENDPOINT),
    cloudinary: Boolean(env.CLOUDINARY_CLOUD_NAME && env.CLOUDINARY_API_KEY && env.CLOUDINARY_API_SECRET),
    supabase: Boolean(env.SUPABASE_SERVICE_ROLE_KEY),
    imgbb: Boolean(env.IMGBB_API_KEY),
    pixeldrain: Boolean(env.PIXELDRAIN_API_KEY),
    catbox: true
    // anonymous upload works without a secret; userhash is optional
  };
  return providers.map((p) => ({
    id: p.id,
    enabled: p.enabled,
    weight: p.weight,
    priority: p.priority,
    kinds: p.kinds,
    max_file_bytes: p.max_file_bytes,
    permanent: p.permanent,
    secret_ref: p.secret_ref,
    secretsConfigured: secretPresence[p.id] === true,
    ready: p.enabled && secretPresence[p.id] === true
  }));
}

// workers/storage/retry.js
function parseRetryAfter(value, nowMs = Date.now()) {
  if (value === null || value === void 0 || value === "") return null;
  const seconds = Number(value);
  if (Number.isFinite(seconds) && seconds >= 0) return Math.min(seconds, 3600) * 1e3;
  const date = Date.parse(String(value));
  if (Number.isFinite(date)) return Math.max(0, Math.min(date - nowMs, 36e5));
  return null;
}
function isRetryableStatus(status) {
  return status === 429 || status === 408 || status >= 500 && status <= 599;
}
async function fetchWithRetry(url, init = {}, {
  fetchImpl = globalThis.fetch,
  maxAttempts = 3,
  baseDelayMs = 500,
  maxDelayMs = 3e4,
  timeoutMs = 3e4,
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
} = {}) {
  let lastError = null;
  let lastResponse = null;
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
    try {
      const response = await fetchImpl(url, { ...init, ...controller ? { signal: controller.signal } : {} });
      lastResponse = response;
      if (response.ok || !isRetryableStatus(response.status)) return response;
      lastError = new Error(`Upstream HTTP ${response.status}`);
      if (attempt === maxAttempts) return response;
      const retryAfter = response.headers?.get ? parseRetryAfter(response.headers.get("Retry-After")) : null;
      const backoff = Math.min(maxDelayMs, baseDelayMs * 2 ** (attempt - 1));
      await sleep(retryAfter !== null ? retryAfter : backoff);
    } catch (error) {
      lastError = error;
      if (attempt === maxAttempts) throw error;
      await sleep(Math.min(maxDelayMs, baseDelayMs * 2 ** (attempt - 1)));
    } finally {
      if (timer) clearTimeout(timer);
    }
  }
  if (lastResponse) return lastResponse;
  throw lastError || new Error("fetchWithRetry failed");
}
function createTtlCache(ttlMs) {
  let value = null;
  let expiresAt = 0;
  return {
    get(now = Date.now()) {
      return now < expiresAt ? value : null;
    },
    set(next, now = Date.now()) {
      value = next;
      expiresAt = now + ttlMs;
    },
    clear() {
      value = null;
      expiresAt = 0;
    }
  };
}

// workers/storage/s3.js
var encoder = new TextEncoder();
async function hmacSha256(key, data) {
  const cryptoKey = await crypto.subtle.importKey(
    "raw",
    key,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  return new Uint8Array(await crypto.subtle.sign("HMAC", cryptoKey, data));
}
async function sha256HexBytes(bytes) {
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function toHex(bytes) {
  return [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function amzDate(now = /* @__PURE__ */ new Date()) {
  const pad = (n) => String(n).padStart(2, "0");
  const date = `${now.getUTCFullYear()}${pad(now.getUTCMonth() + 1)}${pad(now.getUTCDate())}`;
  const time = `${date}T${pad(now.getUTCHours())}${pad(now.getUTCMinutes())}${pad(now.getUTCSeconds())}Z`;
  return { date, time };
}
async function s3Put({ endpoint, region, accessKey, secretKey, bucket, key, body, contentType }, { fetchImpl = globalThis.fetch, now = /* @__PURE__ */ new Date() } = {}) {
  const bytes = body instanceof Uint8Array ? body : encoder.encode(String(body ?? ""));
  const { date, time } = amzDate(now);
  const host = new URL(endpoint).host;
  const path = `/${encodeURIComponent(bucket)}/${key.split("/").map(encodeURIComponent).join("/")}`;
  const payloadHash = await sha256HexBytes(bytes);
  const signedHeaders = "content-type;host;x-amz-content-sha256;x-amz-date";
  const canonicalRequest = [
    "PUT",
    path,
    "",
    `content-type:${contentType}
host:${host}
x-amz-content-sha256:${payloadHash}
x-amz-date:${time}
`,
    signedHeaders,
    payloadHash
  ].join("\n");
  const scope = `${date}/${region}/s3/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256",
    time,
    scope,
    await sha256HexBytes(encoder.encode(canonicalRequest))
  ].join("\n");
  const kDate = await hmacSha256(encoder.encode(`AWS4${secretKey}`), encoder.encode(date));
  const kRegion = await hmacSha256(kDate, encoder.encode(region));
  const kService = await hmacSha256(kRegion, encoder.encode("s3"));
  const kSigning = await hmacSha256(kService, encoder.encode("aws4_request"));
  const signature = toHex(await hmacSha256(kSigning, encoder.encode(stringToSign)));
  const authorization = `AWS4-HMAC-SHA256 Credential=${accessKey}/${scope}, SignedHeaders=${signedHeaders}, Signature=${signature}`;
  const response = await fetchImpl(`${endpoint}${path}`, {
    method: "PUT",
    headers: {
      "Content-Type": contentType,
      "x-amz-date": time,
      "x-amz-content-sha256": payloadHash,
      Authorization: authorization
    },
    body: bytes
  });
  if (response.ok) return { ok: true, status: response.status };
  const detail = (await response.text().catch(() => "")).slice(0, 300);
  return { ok: false, status: response.status, detail: detail || response.statusText || `S3 PUT failed (${response.status})` };
}
function s3PublicUrl(publicBaseUrl, endpoint, bucket, key) {
  const base = String(publicBaseUrl || "").trim().replace(/\/+$/, "");
  if (base) return `${base}/${key.split("/").map(encodeURIComponent).join("/")}`;
  return `${String(endpoint).replace(/\/+$/, "")}/${encodeURIComponent(bucket)}/${key.split("/").map(encodeURIComponent).join("/")}`;
}

// workers/storage/providers.js
var ProviderError = class extends Error {
  constructor(provider, message, { retryable = true, status = 0 } = {}) {
    super(message);
    this.provider = provider;
    this.retryable = retryable;
    this.status = status;
  }
};
function toBlob(bytes, contentType) {
  return new Blob([bytes], { type: contentType || "application/octet-stream" });
}
function requireEnv(env, names, provider) {
  const missing = names.filter((name) => !String(env[name] || "").trim());
  if (missing.length > 0) {
    throw new ProviderError(provider, `Worker secret not configured (${missing.length} missing)`, { retryable: false });
  }
}
async function cloudinarySignature(params, apiSecret) {
  const sorted = Object.keys(params).sort().map((k) => `${k}=${params[k]}`).join("&");
  const digest = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(sorted + apiSecret));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function cloudinaryThumbUrl(secureUrl) {
  if (typeof secureUrl !== "string") return null;
  const marker = "/upload/";
  const at = secureUrl.indexOf(marker);
  if (at < 0) return null;
  return `${secureUrl.slice(0, at + marker.length)}w_320,c_limit,f_auto,q_auto/${secureUrl.slice(at + marker.length)}`;
}
var PROVIDERS = {
  async r2(input, ctx) {
    return s3Upload("r2", input, ctx, {
      accessKey: ctx.env.R2_S3_ACCESS_KEY_ID,
      secretKey: ctx.env.R2_S3_SECRET_ACCESS_KEY,
      bucket: ctx.env.R2_BUCKET,
      endpoint: ctx.env.R2_ENDPOINT,
      region: ctx.env.R2_REGION || "auto",
      publicBaseUrl: ctx.env.R2_PUBLIC_BASE_URL
    });
  },
  async b2(input, ctx) {
    return s3Upload("b2", input, ctx, {
      accessKey: ctx.env.B2_APPLICATION_KEY_ID,
      secretKey: ctx.env.B2_APPLICATION_KEY,
      bucket: ctx.env.B2_BUCKET,
      endpoint: ctx.env.B2_ENDPOINT,
      region: ctx.env.B2_REGION || "us-west-004",
      publicBaseUrl: ctx.env.B2_PUBLIC_BASE_URL
    });
  },
  async cloudinary(input, ctx) {
    const { env } = ctx;
    requireEnv(env, ["CLOUDINARY_CLOUD_NAME", "CLOUDINARY_API_KEY", "CLOUDINARY_API_SECRET"], "cloudinary");
    const cloudName = String(env.CLOUDINARY_CLOUD_NAME).trim();
    const resourceType = input.kind === "video" ? "video" : input.kind === "image" ? "image" : "raw";
    const timestamp = Math.floor(Date.now() / 1e3);
    const params = {
      timestamp: String(timestamp),
      folder: String(env.CLOUDINARY_FOLDER || "convo-chat"),
      public_id: input.objectKey.replace(/\.[^.]+$/, "").replace(/[^A-Za-z0-9/_-]/g, "_")
    };
    const signature = await cloudinarySignature(params, String(env.CLOUDINARY_API_SECRET));
    const form = new FormData();
    form.append("file", toBlob(input.bytes, input.contentType), input.filename);
    form.append("api_key", String(env.CLOUDINARY_API_KEY));
    form.append("timestamp", params.timestamp);
    form.append("folder", params.folder);
    form.append("public_id", params.public_id);
    form.append("signature", signature);
    const response = await fetchWithRetry(
      `https://api.cloudinary.com/v1_1/${encodeURIComponent(cloudName)}/${resourceType}/upload`,
      { method: "POST", body: form },
      { fetchImpl: ctx.fetchImpl, maxAttempts: 2, timeoutMs: ctx.perAttemptTimeoutMs }
    );
    if (!response.ok) {
      const detail = (await response.text().catch(() => "")).slice(0, 200);
      throw new ProviderError("cloudinary", `Cloudinary upload failed (HTTP ${response.status})${detail ? `: ${detail}` : ""}`, { status: response.status, retryable: response.status >= 500 || response.status === 429 });
    }
    const data = await response.json().catch(() => ({}));
    if (!data.secure_url || !data.public_id) {
      throw new ProviderError("cloudinary", "Cloudinary did not return a secure_url", { retryable: false });
    }
    return {
      url: data.secure_url,
      key: `cloudinary:${data.public_id}`,
      deleteRef: data.public_id,
      expiresAt: 0,
      thumbnailUrl: input.kind === "image" ? cloudinaryThumbUrl(data.secure_url) : null
    };
  },
  async supabase(input, ctx) {
    const { env } = ctx;
    requireEnv(env, ["SUPABASE_SERVICE_ROLE_KEY"], "supabase");
    const base = ctx.supabase?.base;
    const bucket = ctx.supabase?.bucket;
    if (!base || !bucket) {
      throw new ProviderError("supabase", "Supabase base URL or bucket is not configured in app_config/storage", { retryable: false });
    }
    const encodedPath = input.objectKey.split("/").map(encodeURIComponent).join("/");
    const response = await fetchWithRetry(
      `${base}/storage/v1/object/${encodeURIComponent(bucket)}/${encodedPath}`,
      {
        method: "POST",
        headers: {
          apikey: String(env.SUPABASE_SERVICE_ROLE_KEY),
          Authorization: `Bearer ${String(env.SUPABASE_SERVICE_ROLE_KEY)}`,
          "Content-Type": input.contentType,
          "Cache-Control": "public, max-age=3600",
          "x-upsert": "false"
        },
        body: input.bytes
      },
      { fetchImpl: ctx.fetchImpl, maxAttempts: 2, timeoutMs: ctx.perAttemptTimeoutMs }
    );
    if (!response.ok) {
      const detail = (await response.text().catch(() => "")).slice(0, 200);
      throw new ProviderError("supabase", `Supabase upload failed (HTTP ${response.status})${detail ? `: ${detail}` : ""}`, { status: response.status, retryable: response.status >= 500 || response.status === 429 });
    }
    return {
      url: `${base}/storage/v1/object/public/${encodeURIComponent(bucket)}/${encodedPath}`,
      key: `supabase:${bucket}/${input.objectKey}`,
      deleteRef: `supabase:${bucket}/${input.objectKey}`,
      expiresAt: 0
    };
  },
  async imgbb(input, ctx) {
    const { env } = ctx;
    requireEnv(env, ["IMGBB_API_KEY"], "imgbb");
    const form = new FormData();
    form.append("key", String(env.IMGBB_API_KEY));
    form.append("image", toBlob(input.bytes, input.contentType), input.filename);
    form.append("name", input.filename);
    const response = await fetchWithRetry(
      "https://api.imgbb.com/1/upload",
      { method: "POST", body: form },
      { fetchImpl: ctx.fetchImpl, maxAttempts: 2, timeoutMs: ctx.perAttemptTimeoutMs }
    );
    const data = await response.json().catch(() => ({}));
    if (!response.ok || !data?.data?.url) {
      throw new ProviderError("imgbb", `ImgBB upload failed (HTTP ${response.status})`, { status: response.status, retryable: response.status >= 500 || response.status === 429 });
    }
    return {
      url: data.data.url,
      key: `imgbb:${data.data.id || ""}`,
      deleteRef: data.data.delete_url || null,
      expiresAt: 0,
      thumbnailUrl: data.data.thumb?.url || null
    };
  },
  async pixeldrain(input, ctx) {
    const { env } = ctx;
    requireEnv(env, ["PIXELDRAIN_API_KEY"], "pixeldrain");
    const form = new FormData();
    form.append("file", toBlob(input.bytes, input.contentType), input.filename);
    const basic = btoa(`:${String(env.PIXELDRAIN_API_KEY)}`);
    const response = await fetchWithRetry(
      "https://pixeldrain.com/api/file",
      { method: "POST", headers: { Authorization: `Basic ${basic}` }, body: form },
      { fetchImpl: ctx.fetchImpl, maxAttempts: 2, timeoutMs: ctx.perAttemptTimeoutMs }
    );
    const data = await response.json().catch(() => ({}));
    if (!response.ok || !data?.id) {
      throw new ProviderError("pixeldrain", `Pixeldrain upload failed (HTTP ${response.status})`, { status: response.status, retryable: response.status >= 500 || response.status === 429 });
    }
    return {
      url: `https://pixeldrain.com/u/${data.id}`,
      key: `pixeldrain:${data.id}`,
      deleteRef: data.id,
      expiresAt: Date.now() + 60 * 24 * 60 * 60 * 1e3,
      downloadUrl: `https://pixeldrain.com/api/file/${data.id}`
    };
  },
  async catbox(input, ctx) {
    const form = new FormData();
    form.append("reqType", "fileUpload");
    form.append("fileToUpload", toBlob(input.bytes, input.contentType), input.filename);
    if (ctx.env.CATBOX_USERHASH) form.append("userhash", String(ctx.env.CATBOX_USERHASH));
    const response = await fetchWithRetry(
      "https://catbox.moe/user/api.php",
      { method: "POST", body: form },
      { fetchImpl: ctx.fetchImpl, maxAttempts: 2, timeoutMs: ctx.perAttemptTimeoutMs }
    );
    const text = (await response.text().catch(() => "")).trim();
    if (!response.ok || !/^https:\/\/files\.catbox\.moe\//.test(text)) {
      throw new ProviderError("catbox", `Catbox upload failed (HTTP ${response.status})`, { status: response.status, retryable: response.status >= 500 || response.status === 429 });
    }
    return { url: text, key: `catbox:${text.split("/").pop()}`, deleteRef: null, expiresAt: 0 };
  }
};
async function s3Upload(providerId, input, ctx, s3) {
  if (!s3.accessKey || !s3.secretKey || !s3.bucket || !s3.endpoint) {
    throw new ProviderError(providerId, "S3 Worker secrets/endpoint are not configured", { retryable: false });
  }
  const result = await s3Put(
    {
      endpoint: String(s3.endpoint).trim(),
      region: s3.region,
      accessKey: String(s3.accessKey).trim(),
      secretKey: String(s3.secretKey).trim(),
      bucket: String(s3.bucket).trim(),
      key: input.objectKey,
      body: input.bytes,
      contentType: input.contentType
    },
    { fetchImpl: ctx.fetchImpl }
  );
  if (!result.ok) {
    throw new ProviderError(providerId, `S3 upload failed (HTTP ${result.status})${result.detail ? `: ${result.detail}` : ""}`, { status: result.status, retryable: result.status >= 500 || result.status === 429 });
  }
  return {
    url: s3PublicUrl(s3.publicBaseUrl, s3.endpoint, s3.bucket, input.objectKey),
    key: `${providerId}:${s3.bucket}/${input.objectKey}`,
    deleteRef: `${providerId}:${s3.bucket}/${input.objectKey}`,
    expiresAt: 0
  };
}
async function uploadToProvider(providerId, input, ctx) {
  const impl = PROVIDERS[providerId];
  if (!impl) throw new ProviderError(providerId, `Unknown provider: ${providerId}`, { retryable: false });
  return impl(input, ctx);
}

// workers/storage/router.js
function createRouterState() {
  return {
    counter: 0,
    breakers: /* @__PURE__ */ new Map()
    // providerId -> { failures, openedAtMs|null }
  };
}
function breakerState(state, providerId) {
  let breaker = state.breakers.get(providerId);
  if (!breaker) {
    breaker = { failures: 0, openedAtMs: null };
    state.breakers.set(providerId, breaker);
  }
  return breaker;
}
function isCircuitOpen(state, providerId, cooldownMs, now = Date.now()) {
  const breaker = breakerState(state, providerId);
  if (breaker.openedAtMs === null) return false;
  if (now - breaker.openedAtMs >= cooldownMs) {
    breaker.openedAtMs = null;
    breaker.failures = 0;
    return false;
  }
  return true;
}
function recordProviderSuccess(state, providerId) {
  const breaker = breakerState(state, providerId);
  breaker.failures = 0;
  breaker.openedAtMs = null;
}
function recordProviderFailure(state, providerId, failureThreshold, cooldownMs, now = Date.now()) {
  const breaker = breakerState(state, providerId);
  breaker.failures += 1;
  if (breaker.failures >= failureThreshold) {
    breaker.openedAtMs = now;
  }
  return breaker;
}
function circuitBreakerView(state, now = Date.now()) {
  return [...state.breakers.entries()].map(([provider, breaker]) => ({
    provider,
    consecutiveFailures: breaker.failures,
    open: breaker.openedAtMs !== null,
    openedAtMs: breaker.openedAtMs
  }));
}
async function routeUpload({ providers, fallback, kind, mime, size }, input, ctx, state, now = Date.now()) {
  const maxAttempts = fallback?.max_attempts ?? 3;
  const failureThreshold = fallback?.circuit_breaker_failures ?? 5;
  const cooldownMs = (fallback?.circuit_breaker_cooldown_minutes ?? 15) * 60 * 1e3;
  const eligible = eligibleProviders(providers, { kind, mime, size });
  if (eligible.length === 0) {
    throw new Error("No storage provider is enabled for this file type/size");
  }
  const attempts = [];
  const tried = /* @__PURE__ */ new Set();
  const first = weightedPick(eligible, state.counter++);
  const ordered = first ? [first, ...eligible.filter((p) => p.id !== first.id)] : [...eligible];
  for (const provider of ordered) {
    if (attempts.length >= maxAttempts || tried.has(provider.id)) continue;
    if (isCircuitOpen(state, provider.id, cooldownMs, now)) {
      attempts.push({ provider: provider.id, ok: false, error: "circuit breaker open", skipped: true });
      continue;
    }
    tried.add(provider.id);
    try {
      const result = await uploadToProvider(provider.id, input, ctx);
      recordProviderSuccess(state, provider.id);
      attempts.push({ provider: provider.id, ok: true });
      return { result, attempts };
    } catch (error) {
      const retryable = error instanceof ProviderError ? error.retryable : true;
      recordProviderFailure(state, provider.id, failureThreshold, cooldownMs, now);
      attempts.push({ provider: provider.id, ok: false, error: String(error?.message || error).slice(0, 200), retryable });
      if (!retryable) break;
    }
  }
  const failures = attempts.filter((a) => !a.ok && !a.skipped).map((a) => `${a.provider}: ${a.error}`).join(" | ");
  throw new Error(failures ? `All storage providers failed \u2014 ${failures}` : "No storage provider was available (all circuit breakers open)");
}
async function mirrorExpiringFile(record, { providers, fallback }, ctx, now = Date.now()) {
  const mirrorBeforeMs = (fallback?.mirror_before_expiry_hours ?? 48) * 60 * 60 * 1e3;
  if (!record?.expires_at || Number(record.expires_at) <= 0) return null;
  if (Number(record.expires_at) - now > mirrorBeforeMs) return null;
  if (record.mirrored === true) return null;
  const mirrorTo = record.auto_mirror_to || providers.find((p) => p.id === "pixeldrain")?.config?.auto_mirror_to || "r2";
  return mirrorToProvider(record, mirrorTo, { providers }, ctx, now);
}
async function mirrorToProvider(record, targetProviderId, { providers }, ctx, now = Date.now()) {
  const target = providers.find((p) => p.id === targetProviderId && p.enabled);
  if (!target) throw new Error(`Mirror target provider '${targetProviderId}' is not enabled`);
  const download = await ctx.fetchImpl(record.url);
  if (!download.ok) throw new Error(`Could not download expiring file for mirroring (HTTP ${download.status})`);
  const bytes = new Uint8Array(await download.arrayBuffer());
  const filename = String(record.filename || record.key || "file").split("/").pop() || "file";
  const input = {
    bytes,
    filename,
    contentType: record.mime || "application/octet-stream",
    kind: record.kind || "other",
    mime: record.mime || "application/octet-stream",
    size: bytes.length,
    sha256: record.sha256 || "",
    objectKey: `mirrored/${record.id || Date.now()}/${filename}`,
    ownerUid: record.ownerUid || "mirror"
  };
  const result = await uploadToProvider(targetProviderId, input, ctx);
  return {
    provider: targetProviderId,
    url: result.url,
    key: result.key,
    deleteRef: result.deleteRef || null,
    expires_at: 0,
    mirrored: true,
    mirroredAt: now,
    previousProvider: record.provider || null,
    previousUrl: record.url
  };
}

// workers/storage/firestore-records.js
function toValue(value) {
  if (value === null || value === void 0) return { nullValue: null };
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (Number.isInteger(value)) return { integerValue: String(value) };
  if (typeof value === "number") return { doubleValue: value };
  return { stringValue: String(value) };
}
function recordToFirestoreFields(record) {
  return Object.fromEntries(
    Object.entries(record).filter(([, value]) => value !== void 0).map(([key, value]) => [key, toValue(value)])
  );
}
function firestoreValueToJs(value) {
  if (!value) return null;
  if ("stringValue" in value) return value.stringValue;
  if ("integerValue" in value) return Number(value.integerValue);
  if ("doubleValue" in value) return value.doubleValue;
  if ("booleanValue" in value) return value.booleanValue;
  if ("timestampValue" in value) return Date.parse(value.timestampValue);
  if ("nullValue" in value) return null;
  if (value.arrayValue) return (value.arrayValue.values || []).map(firestoreValueToJs);
  if (value.mapValue) {
    return Object.fromEntries(
      Object.entries(value.mapValue.fields || {}).map(([k, v]) => [k, firestoreValueToJs(v)])
    );
  }
  return null;
}
function firestoreDocToRecord(doc) {
  if (!doc || typeof doc !== "object") return null;
  const id = String(doc.name || "").split("/").pop() || null;
  const fields = Object.fromEntries(
    Object.entries(doc.fields || {}).map(([k, v]) => [k, firestoreValueToJs(v)])
  );
  return { id, ...fields };
}
async function firestoreFetch(projectId, path, token, { method = "GET", body } = {}) {
  const response = await fetch(
    `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents${path}`,
    {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        ...body ? { "Content-Type": "application/json" } : {}
      },
      ...body ? { body: JSON.stringify(body) } : {}
    }
  );
  return response;
}
async function writeFileRecord(projectId, token, recordId, record) {
  const fields = recordToFirestoreFields(record);
  const updateMask = Object.keys(fields).map((k) => `updateMask.fieldPaths=${encodeURIComponent(k)}`).join("&");
  const response = await firestoreFetch(
    projectId,
    `/files/${encodeURIComponent(recordId)}?${updateMask}`,
    token,
    { method: "PATCH", body: { fields } }
  );
  return response.ok;
}
async function listExpiringFiles(projectId, token, { withinMs, now = Date.now(), pageSize = 50 } = {}) {
  const response = await fetch(
    `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases/(default)/documents:runQuery`,
    {
      method: "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId: "files" }],
          where: {
            compositeFilter: {
              op: "AND",
              filters: [
                { fieldFilter: { field: { fieldPath: "status" }, op: "EQUAL", value: { stringValue: "active" } } },
                { fieldFilter: { field: { fieldPath: "mirrored" }, op: "EQUAL", value: { booleanValue: false } } },
                { fieldFilter: { field: { fieldPath: "expires_at" }, op: "LESS_THAN_OR_EQUAL", value: { integerValue: String(now + withinMs) } } },
                { fieldFilter: { field: { fieldPath: "expires_at" }, op: "GREATER_THAN", value: { integerValue: "0" } } }
              ]
            }
          },
          orderBy: [{ field: { fieldPath: "expires_at" }, direction: "ASCENDING" }],
          limit: pageSize
        }
      })
    }
  );
  if (!response.ok) throw new Error(`Firestore expiring-files query failed (HTTP ${response.status})`);
  const rows = await response.json().catch(() => []);
  return (Array.isArray(rows) ? rows : []).map((row) => firestoreDocToRecord(row.document)).filter(Boolean);
}

// workers/storage/entry.js
var AUTH_SCOPE2 = "https://www.googleapis.com/auth/datastore";
var CONFIG_CACHE_TTL_MS = 60 * 1e3;
var configCache = createTtlCache(CONFIG_CACHE_TTL_MS);
var routerState = createRouterState();
async function readProviderConfig(account) {
  const cached = configCache.get();
  if (cached) return cached;
  try {
    const token = await getGoogleAccessToken(account, AUTH_SCOPE2);
    const stored = await firestoreGet(account.project_id, "app_config/storage_providers", token);
    const merged = mergeProviderConfig(stored);
    configCache.set(merged);
    return merged;
  } catch (_) {
    const merged = mergeProviderConfig(null);
    configCache.set(merged);
    return merged;
  }
}
function configSourceIsLive(account) {
  return Boolean(account?.project_id);
}
function supabaseBucketForCategory(config, category) {
  const kindField = MEDIA_KIND_BUCKET_FIELD[category];
  if (kindField) {
    return String(config[kindField] || BUCKET_DEFINITIONS.find((d) => d.field === kindField)?.defaultId || "");
  }
  if (category === "avatar") return String(config.bucketAvatars || "avatars");
  if (category === "voice") return String(config.bucketVoiceNotes || "voice_notes");
  return String(config.bucketChatImages || "chat_images");
}
async function handleUploadV2(request, env) {
  const auth = await authenticateCaller(request, env);
  if (!auth.ok) return auth.response;
  const url = new URL(request.url);
  try {
    const storageConfig = await readStorageConfig(auth.account);
    const providerConfig = await readProviderConfig(auth.account);
    const category = String(url.searchParams.get("kind") || "attachment").trim().toLowerCase();
    const requestedName = String(url.searchParams.get("filename") || "file");
    const contentType = String(request.headers.get("Content-Type") || "application/octet-stream").slice(0, 160);
    const contentLength = Number(request.headers.get("Content-Length") || 0);
    if (!request.body) return jsonResponse({ ok: false, error: "Upload body is empty" }, 400);
    if (Number.isFinite(contentLength) && contentLength > MAX_UPLOAD_BYTES) {
      return jsonResponse({ ok: false, error: "File exceeds the 95 MB single-shot Worker limit", maxBytes: MAX_UPLOAD_BYTES, note: "Use the chunked /storage/upload/* endpoints for larger files; routed chunked upload (v2) is planned." }, 413);
    }
    const updatesBucket = String(storageConfig?.bucketUpdates || "updates");
    if ((category === "update" || String(url.searchParams.get("bucket") || "") === updatesBucket) && !isAdminCaller(auth.caller, env)) {
      return jsonResponse({ ok: false, error: "Only the admin can upload app updates" }, 403);
    }
    if (category === "update" && !requestedName.toLowerCase().endsWith(".apk")) {
      return jsonResponse({ ok: false, error: "App update uploads must be APK files" }, 400);
    }
    const bytes = new Uint8Array(await request.arrayBuffer());
    if (bytes.length === 0) return jsonResponse({ ok: false, error: "Upload body is empty" }, 400);
    if (bytes.length > MAX_UPLOAD_BYTES) {
      return jsonResponse({ ok: false, error: "File exceeds the 95 MB single-shot Worker limit", maxBytes: MAX_UPLOAD_BYTES }, 413);
    }
    const kind = kindOfMime(contentType);
    const sha256 = await sha256Hex(bytes);
    const safeName = safeFileName(requestedName);
    const now = Date.now();
    const objectKey = `${auth.caller.sub}/${new Date(now).toISOString().slice(0, 10)}/${now}_${crypto.randomUUID()}_${safeName}`;
    const supabaseBucket = storageConfig ? supabaseBucketForCategory(storageConfig, category) : "";
    const supabaseBase = storageConfig?.supabaseUrl || "";
    const input = {
      bytes,
      filename: safeName,
      contentType,
      kind,
      mime: contentType,
      size: bytes.length,
      sha256,
      objectKey,
      ownerUid: auth.caller.sub
    };
    const ctx = {
      env,
      fetchImpl: globalThis.fetch,
      perAttemptTimeoutMs: providerConfig.fallback.per_attempt_timeout_ms || FALLBACK_DEFAULTS.perAttemptTimeoutMs,
      supabase: { base: supabaseBase, bucket: supabaseBucket }
    };
    let routed;
    try {
      routed = await routeUpload(
        { providers: providerConfig.providers, fallback: providerConfig.fallback, kind, mime: contentType, size: bytes.length },
        input,
        ctx,
        routerState,
        now
      );
    } catch (error) {
      return jsonResponse({
        ok: false,
        error: "Upload failed on every available storage provider",
        message: safeError(error),
        attempts: [],
        instructions: ["Try again \u2014 the router retries the next provider automatically", "If this repeats, an admin should check GET /storage/providers for open circuit breakers and missing Worker secrets"]
      }, 502);
    }
    const { result, attempts } = routed;
    const recordId = crypto.randomUUID();
    const record = {
      provider: result.key.split(":")[0],
      url: result.url,
      delete_token: result.deleteRef || "",
      sha256,
      size: bytes.length,
      mime: contentType,
      expires_at: Number(result.expiresAt || 0),
      status: "active",
      ownerUid: auth.caller.sub,
      kind,
      category,
      filename: safeName,
      key: result.key,
      createdAt: now,
      mirrored: false,
      ...result.thumbnailUrl ? { thumbnailUrl: result.thumbnailUrl } : {},
      ...result.downloadUrl ? { downloadUrl: result.downloadUrl } : {}
    };
    let recordSaved = false;
    try {
      const token = await getGoogleAccessToken(auth.account, AUTH_SCOPE2);
      recordSaved = await writeFileRecord(auth.account.project_id, token, recordId, record);
    } catch (_) {
      recordSaved = false;
    }
    return jsonResponse({
      ok: true,
      success: true,
      provider: record.provider,
      url: result.url,
      key: result.key,
      deleteRef: result.deleteRef || null,
      sha256,
      size: bytes.length,
      mime: contentType,
      expiresAt: record.expires_at,
      kind,
      category,
      ...result.thumbnailUrl ? { thumbnailUrl: result.thumbnailUrl } : {},
      attempts,
      recordId,
      recordSaved,
      ...recordSaved ? {} : { warning: "File uploaded, but the Firestore files record could not be saved \u2014 the URL above is still valid; an admin should check Worker logs." }
    }, 201);
  } catch (error) {
    return jsonResponse({ ok: false, error: "Routed upload could not be completed", message: safeError(error) }, 502);
  }
}
async function handleProvidersStatus(request, env) {
  const auth = await authenticateCaller(request, env);
  if (!auth.ok) return auth.response;
  const providerConfig = await readProviderConfig(auth.account);
  return jsonResponse({
    ok: true,
    version: STORAGE_ROUTER_VERSION,
    configSource: configSourceIsLive(auth.account) ? "firestore:app_config/storage_providers (60s cache)" : "defaults",
    fallback: providerConfig.fallback,
    quota_guards: providerConfig.quota_guards,
    providers: providerStatusView(providerConfig.providers, env),
    circuitBreakers: circuitBreakerView(routerState),
    note: "Secrets are never returned. Set them only with: wrangler secret put <NAME> --config wrangler-storage.toml"
  });
}
async function handleAdminGetConfig(request, env) {
  const auth = await authenticateAdmin(request, env);
  if (!auth.ok) return auth.response;
  const providerConfig = await readProviderConfig(auth.account);
  return jsonResponse({ ok: true, version: 1, ...providerConfig });
}
async function handleAdminPutConfig(request, env) {
  const auth = await authenticateAdmin(request, env);
  if (!auth.ok) return auth.response;
  const body = await request.json().catch(() => null);
  const validation = validateProviderConfig(body);
  if (!validation.ok) return jsonResponse({ ok: false, error: validation.error }, 400);
  try {
    const token = await getGoogleAccessToken(auth.account, AUTH_SCOPE2);
    const current = await readProviderConfig(auth.account);
    const next = {
      version: 1,
      default_provider: body.default_provider || current.default_provider,
      providers: current.providers.map((p) => {
        const change = (body.providers || []).find((item) => item.id === p.id);
        if (!change) return p;
        const updated = { ...p };
        for (const key of ["enabled", "weight", "priority", "kinds", "max_file_bytes", "allowed_mime", "permanent", "expires_after_days"]) {
          if (change[key] !== void 0) updated[key] = change[key];
        }
        if (change.config && typeof change.config === "object") updated.config = { ...p.config, ...change.config };
        return updated;
      }),
      fallback: { ...current.fallback, ...body.fallback || {} },
      quota_guards: { ...current.quota_guards, ...body.quota_guards || {} }
    };
    const encodeValue = (value) => {
      if (value === null || value === void 0) return { nullValue: null };
      if (typeof value === "string") return { stringValue: value };
      if (typeof value === "boolean") return { booleanValue: value };
      if (Number.isInteger(value)) return { integerValue: String(value) };
      if (typeof value === "number") return { doubleValue: value };
      if (Array.isArray(value)) return { arrayValue: { values: value.map(encodeValue) } };
      if (typeof value === "object") {
        return { mapValue: { fields: Object.fromEntries(Object.entries(value).map(([k, v]) => [k, encodeValue(v)])) } };
      }
      return { stringValue: String(value) };
    };
    const docFields = Object.fromEntries(
      Object.entries({
        version: 1,
        default_provider: next.default_provider,
        providers: next.providers.map((p) => ({
          id: p.id,
          enabled: p.enabled,
          weight: p.weight,
          priority: p.priority,
          kinds: p.kinds,
          max_file_bytes: p.max_file_bytes,
          allowed_mime: p.allowed_mime,
          permanent: p.permanent,
          ...p.expires_after_days ? { expires_after_days: p.expires_after_days } : {},
          config: p.config || {}
        })),
        fallback: next.fallback,
        quota_guards: next.quota_guards
      }).map(([k, v]) => [k, encodeValue(v)])
    );
    const updateMask = Object.keys(docFields).map((k) => `updateMask.fieldPaths=${encodeURIComponent(k)}`).join("&");
    const response = await fetch(
      `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(auth.account.project_id)}/databases/(default)/documents/app_config/storage_providers?${updateMask}`,
      {
        method: "PATCH",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({ fields: docFields })
      }
    );
    if (!response.ok) {
      return jsonResponse({ ok: false, error: `Could not save provider config (Firestore HTTP ${response.status})` }, 502);
    }
    configCache.clear();
    return jsonResponse({ ok: true, saved: true, version: 1, ...next });
  } catch (error) {
    return jsonResponse({ ok: false, error: "Provider config could not be saved", message: safeError(error) }, 502);
  }
}
function isCronCall(request, env) {
  const auth = String(request.headers.get("Authorization") || "");
  const secret = String(env.MIRROR_CRON_SECRET || "").trim();
  return Boolean(secret) && auth === `Bearer ${secret}`;
}
async function runMirrorJob(env) {
  const account = readServiceAccount(env);
  if (!account?.project_id || !account?.client_email || !account?.private_key) {
    return { ok: false, error: "FIREBASE_SERVICE_ACCOUNT Worker secret is missing or invalid" };
  }
  const providerConfig = await readProviderConfig(account);
  const token = await getGoogleAccessToken(account, AUTH_SCOPE2);
  const withinMs = (providerConfig.fallback.mirror_before_expiry_hours ?? FALLBACK_DEFAULTS.mirrorBeforeExpiryHours) * 60 * 60 * 1e3;
  const due = await listExpiringFiles(account.project_id, token, { withinMs });
  const ctx = { env, fetchImpl: globalThis.fetch, perAttemptTimeoutMs: providerConfig.fallback.per_attempt_timeout_ms || FALLBACK_DEFAULTS.perAttemptTimeoutMs, supabase: { base: "", bucket: "" } };
  const results = { checked: due.length, mirrored: 0, failed: [], skipped: 0 };
  for (const record of due) {
    try {
      const mirrored = await mirrorExpiringFile(record, providerConfig, ctx);
      if (!mirrored) {
        results.skipped += 1;
        continue;
      }
      const updated = {
        ...record,
        provider: mirrored.provider,
        url: mirrored.url,
        key: mirrored.key,
        delete_token: mirrored.deleteRef || "",
        expires_at: 0,
        mirrored: true,
        mirroredAt: mirrored.mirroredAt,
        previousProvider: mirrored.previousProvider,
        previousUrl: mirrored.previousUrl
      };
      const saved = await writeFileRecord(account.project_id, token, record.id, updated);
      if (!saved) throw new Error("Could not save the mirrored files record");
      results.mirrored += 1;
    } catch (error) {
      results.failed.push({ id: record.id, provider: record.provider, error: safeError(error) });
    }
  }
  return { ok: true, ...results };
}
async function handleMirror(request, env) {
  const auth = await authenticateCaller(request, env);
  const cron = isCronCall(request, env);
  if (!cron && (!auth.ok || !isAdminCaller(auth.caller, env))) {
    return auth.ok ? jsonResponse({ ok: false, error: "Admin only" }, 403) : auth.response;
  }
  try {
    const summary = await runMirrorJob(env);
    if (!summary.ok) return jsonResponse(summary, 503);
    return jsonResponse({ ok: true, job: "mirror-expiring-files", ...summary });
  } catch (error) {
    return jsonResponse({ ok: false, error: "Mirror job could not run", message: safeError(error) }, 502);
  }
}
var entry_default = {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    if (request.method === "POST" && path === "/storage/upload/v2") return handleUploadV2(request, env);
    if (request.method === "GET" && path === "/storage/providers") return handleProvidersStatus(request, env);
    if (request.method === "GET" && path === "/admin/storage/providers") return handleAdminGetConfig(request, env);
    if (request.method === "PUT" && path === "/admin/storage/providers") return handleAdminPutConfig(request, env);
    if (request.method === "POST" && path === "/storage/mirror") return handleMirror(request, env);
    if (request.method === "GET" && (path === "/" || path === "/health")) {
      const legacyResponse = await legacy_default.fetch(request, env);
      let body = {};
      try {
        body = await legacyResponse.json();
      } catch (_) {
        body = {};
      }
      let providerConfig = null;
      try {
        const account = readServiceAccount(env);
        if (account?.project_id) providerConfig = await readProviderConfig(account);
      } catch (_) {
        providerConfig = null;
      }
      const providers = providerConfig ? providerStatusView(providerConfig.providers, env) : DEFAULT_PROVIDERS.map((p) => ({ id: p.id, enabled: p.enabled, ready: false, secretsConfigured: false }));
      return jsonResponse({
        ...body,
        service: "Convo Chat Storage (multi-provider router)",
        version: STORAGE_ROUTER_VERSION,
        legacyVersion: VERSION,
        storageRouter: {
          version: STORAGE_ROUTER_VERSION,
          providers,
          circuitBreakers: circuitBreakerView(routerState),
          configSource: providerConfig ? "firestore:app_config/storage_providers" : "defaults"
        }
      }, legacyResponse.status);
    }
    return legacy_default.fetch(request, env);
  },
  async scheduled(_event, env, ctx) {
    if (ctx?.waitUntil) ctx.waitUntil(runMirrorJob(env));
    else await runMirrorJob(env);
  }
};
export {
  entry_default as default
};
