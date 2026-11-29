/**
 * Convo Chat storage Worker — modular entry (Phase E, v2.0.0).
 *
 * GENERATED BUNDLE SOURCE — the deployable file is `firechat-storage-worker.js`,
 * built from this file + `workers/storage/*` by `node tools/build-storage-worker.mjs`
 * (esbuild). Do not edit the built file by hand.
 *
 * Routes added in Phase E (everything else delegates to the legacy
 * Supabase-only worker in `workers/storage/legacy.js`, unchanged):
 *   POST /storage/upload/v2        multi-provider routed upload
 *   GET  /storage/providers        provider status (no secrets, ever)
 *   GET  /admin/storage/providers  admin: read provider config
 *   PUT  /admin/storage/providers  admin: write provider config (no secrets allowed)
 *   POST /storage/mirror           admin/cron: mirror expiring files to R2/B2
 *   scheduled (cron)               daily mirror run
 *
 * Uploads go ONLY through this Worker. Android sends a Firebase ID token;
 * every provider key/secret stays in Cloudflare Worker secrets.
 */

import legacyWorker, {
  VERSION as LEGACY_VERSION,
  MAX_UPLOAD_BYTES,
  BUCKET_DEFINITIONS,
  MEDIA_KIND_BUCKET_FIELD,
  authenticateCaller,
  authenticateAdmin,
  isAdminCaller,
  readStorageConfig,
  getGoogleAccessToken,
  firestoreGet,
  readServiceAccount,
  safeFileName,
  sha256Hex,
  jsonResponse,
  safeError
} from "./legacy.js";
import {
  STORAGE_ROUTER_VERSION,
  FALLBACK_DEFAULTS,
  DEFAULT_PROVIDERS,
  kindOfMime,
  mergeProviderConfig,
  validateProviderConfig,
  providerStatusView
} from "./config.js";
import { createTtlCache } from "./retry.js";
import {
  createRouterState,
  routeUpload,
  mirrorExpiringFile,
  circuitBreakerView
} from "./router.js";
import {
  writeFileRecord,
  listExpiringFiles
} from "./firestore-records.js";

const AUTH_SCOPE = "https://www.googleapis.com/auth/datastore";
const CONFIG_CACHE_TTL_MS = 60 * 1000;
const configCache = createTtlCache(CONFIG_CACHE_TTL_MS);
const routerState = createRouterState();

async function readProviderConfig(account) {
  const cached = configCache.get();
  if (cached) return cached;
  try {
    const token = await getGoogleAccessToken(account, AUTH_SCOPE);
    const stored = await firestoreGet(account.project_id, "app_config/storage_providers", token);
    const merged = mergeProviderConfig(stored);
    configCache.set(merged);
    return merged;
  } catch (_) {
    // Firestore unreachable: keep serving with defaults rather than
    // failing every upload. Admin status shows configSource: "defaults".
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
    return String(config[kindField] || BUCKET_DEFINITIONS.find(d => d.field === kindField)?.defaultId || "");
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
      bytes, filename: safeName, contentType, kind,
      mime: contentType, size: bytes.length, sha256,
      objectKey, ownerUid: auth.caller.sub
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
        input, ctx, routerState, now
      );
    } catch (error) {
      return jsonResponse({
        ok: false, error: "Upload failed on every available storage provider",
        message: safeError(error),
        attempts: [],
        instructions: ["Try again — the router retries the next provider automatically", "If this repeats, an admin should check GET /storage/providers for open circuit breakers and missing Worker secrets"]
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
      ...(result.thumbnailUrl ? { thumbnailUrl: result.thumbnailUrl } : {}),
      ...(result.downloadUrl ? { downloadUrl: result.downloadUrl } : {})
    };
    let recordSaved = false;
    try {
      const token = await getGoogleAccessToken(auth.account, AUTH_SCOPE);
      recordSaved = await writeFileRecord(auth.account.project_id, token, recordId, record);
    } catch (_) {
      recordSaved = false;
    }
    return jsonResponse({
      ok: true, success: true,
      provider: record.provider,
      url: result.url,
      key: result.key,
      deleteRef: result.deleteRef || null,
      sha256, size: bytes.length, mime: contentType,
      expiresAt: record.expires_at,
      kind, category,
      ...(result.thumbnailUrl ? { thumbnailUrl: result.thumbnailUrl } : {}),
      attempts,
      recordId, recordSaved,
      ...(recordSaved ? {} : { warning: "File uploaded, but the Firestore files record could not be saved — the URL above is still valid; an admin should check Worker logs." })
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
    const token = await getGoogleAccessToken(auth.account, AUTH_SCOPE);
    // Merge over CURRENT live config (not defaults) so a partial PUT that
    // only touches one provider does not reset the others.
    const current = await readProviderConfig(auth.account);
    const next = {
      version: 1,
      default_provider: body.default_provider || current.default_provider,
      providers: current.providers.map(p => {
        const change = (body.providers || []).find(item => item.id === p.id);
        if (!change) return p;
        const updated = { ...p };
        for (const key of ["enabled", "weight", "priority", "kinds", "max_file_bytes", "allowed_mime", "permanent", "expires_after_days"]) {
          if (change[key] !== undefined) updated[key] = change[key];
        }
        if (change.config && typeof change.config === "object") updated.config = { ...p.config, ...change.config };
        return updated;
      }),
      fallback: { ...current.fallback, ...(body.fallback || {}) },
      quota_guards: { ...current.quota_guards, ...(body.quota_guards || {}) }
    };
    // Firestore REST PATCH with nested maps/arrays needs typed values;
    const encodeValue = value => {
      if (value === null || value === undefined) return { nullValue: null };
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
        providers: next.providers.map(p => ({
          id: p.id, enabled: p.enabled, weight: p.weight, priority: p.priority,
          kinds: p.kinds, max_file_bytes: p.max_file_bytes, allowed_mime: p.allowed_mime,
          permanent: p.permanent, ...(p.expires_after_days ? { expires_after_days: p.expires_after_days } : {}),
          config: p.config || {}
        })),
        fallback: next.fallback,
        quota_guards: next.quota_guards
      }).map(([k, v]) => [k, encodeValue(v)])
    );
    const updateMask = Object.keys(docFields).map(k => `updateMask.fieldPaths=${encodeURIComponent(k)}`).join("&");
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
  const token = await getGoogleAccessToken(account, AUTH_SCOPE);
  const withinMs = (providerConfig.fallback.mirror_before_expiry_hours ?? FALLBACK_DEFAULTS.mirrorBeforeExpiryHours) * 60 * 60 * 1000;
  const due = await listExpiringFiles(account.project_id, token, { withinMs });
  const ctx = { env, fetchImpl: globalThis.fetch, perAttemptTimeoutMs: providerConfig.fallback.per_attempt_timeout_ms || FALLBACK_DEFAULTS.perAttemptTimeoutMs, supabase: { base: "", bucket: "" } };
  const results = { checked: due.length, mirrored: 0, failed: [], skipped: 0 };
  for (const record of due) {
    try {
      const mirrored = await mirrorExpiringFile(record, providerConfig, ctx);
      if (!mirrored) { results.skipped += 1; continue; }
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

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if (request.method === "POST" && path === "/storage/upload/v2") return handleUploadV2(request, env);
    if (request.method === "GET" && path === "/storage/providers") return handleProvidersStatus(request, env);
    if (request.method === "GET" && path === "/admin/storage/providers") return handleAdminGetConfig(request, env);
    if (request.method === "PUT" && path === "/admin/storage/providers") return handleAdminPutConfig(request, env);
    if (request.method === "POST" && path === "/storage/mirror") return handleMirror(request, env);

    if (request.method === "GET" && (path === "/" || path === "/health")) {
      // Legacy health + router summary. Legacy may answer 503 when a
      // secret is missing; the router fields are merged either way.
      const legacyResponse = await legacyWorker.fetch(request, env);
      let body = {};
      try { body = await legacyResponse.json(); } catch (_) { body = {}; }
      let providerConfig = null;
      try {
        const account = readServiceAccount(env);
        if (account?.project_id) providerConfig = await readProviderConfig(account);
      } catch (_) { providerConfig = null; }
      const providers = providerConfig
        ? providerStatusView(providerConfig.providers, env)
        : DEFAULT_PROVIDERS.map(p => ({ id: p.id, enabled: p.enabled, ready: false, secretsConfigured: false }));
      return jsonResponse({
        ...body,
        service: "Convo Chat Storage (multi-provider router)",
        version: STORAGE_ROUTER_VERSION,
        legacyVersion: LEGACY_VERSION,
        storageRouter: {
          version: STORAGE_ROUTER_VERSION,
          providers,
          circuitBreakers: circuitBreakerView(routerState),
          configSource: providerConfig ? "firestore:app_config/storage_providers" : "defaults"
        }
      }, legacyResponse.status);
    }

    return legacyWorker.fetch(request, env);
  },

  async scheduled(_event, env, ctx) {
    // Cloudflare Cron Trigger (wrangler-storage.toml [triggers]): mirror
    // files expiring within 48h to a permanent provider, daily.
    if (ctx?.waitUntil) ctx.waitUntil(runMirrorJob(env));
    else await runMirrorJob(env);
  }
};
