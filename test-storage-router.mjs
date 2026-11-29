/**
 * Phase E tests: multi-provider storage router.
 *
 * Run: node test-storage-router.mjs
 * Covers (no real accounts, no real secrets — every upstream is mocked):
 *  - config: kind routing, eligibility by type/size, weighted round-robin
 *  - retry: 429 honours Retry-After; 5xx uses exponential backoff
 *  - S3 SigV4: Authorization header shape; signature changes with body
 *  - router: fallback R2 -> B2, all-fail error, circuit breaker open/skip/half-open
 *  - worker bundle: POST /storage/upload/v2 (R2, record saved, no secrets
 *    leaked), GET /storage/providers, admin PUT rejects secret values,
 *    POST /storage/mirror mirrors an expiring Pixeldrain file to R2
 */
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { generateKeyPairSync, sign as rsaSign, webcrypto, createHash } from "node:crypto";

import {
  DEFAULT_PROVIDERS, kindOfMime, eligibleProviders, weightedPick,
  mergeProviderConfig, validateProviderConfig
} from "./workers/storage/config.js";
import { fetchWithRetry, parseRetryAfter } from "./workers/storage/retry.js";
import { s3Put } from "./workers/storage/s3.js";
import {
  createRouterState, routeUpload, isCircuitOpen,
  recordProviderFailure, circuitBreakerView, mirrorExpiringFile
} from "./workers/storage/router.js";
import { uploadToProvider } from "./workers/storage/providers.js";

globalThis.crypto ??= webcrypto;

// ---------- 1. config ----------
assert.equal(kindOfMime("image/jpeg"), "image");
assert.equal(kindOfMime("video/mp4"), "video");
assert.equal(kindOfMime("audio/ogg"), "audio");
assert.equal(kindOfMime("application/pdf"), "document");
assert.equal(kindOfMime("application/octet-stream"), "other");

const image5mb = eligibleProviders(DEFAULT_PROVIDERS, { kind: "image", mime: "image/jpeg", size: 5 * 1024 * 1024 });
assert.deepEqual(image5mb.map(p => p.id), ["r2", "cloudinary", "b2", "supabase"], "image 5MB: r2/cloudinary first (priority 1), then b2, supabase");
const video200mb = eligibleProviders(DEFAULT_PROVIDERS, { kind: "video", mime: "video/mp4", size: 200 * 1024 * 1024 });
assert.deepEqual(video200mb.map(p => p.id), ["r2", "b2"], "video 200MB: only the two S3 providers (cloudinary 100MB, supabase 50MB)");
const image60mb = eligibleProviders(DEFAULT_PROVIDERS, { kind: "image", mime: "image/jpeg", size: 60 * 1024 * 1024 });
assert.ok(!image60mb.some(p => p.id === "supabase"), "60MB image: supabase (50MB cap) is not eligible");
assert.ok(!eligibleProviders(DEFAULT_PROVIDERS, { kind: "image", mime: "image/jpeg", size: 1 }).some(p => p.id === "imgbb"), "imgbb is OFF by default");
assert.ok(!eligibleProviders(DEFAULT_PROVIDERS, { kind: "image", mime: "image/jpeg", size: 1 }).some(p => p.id === "catbox"), "catbox is OFF by default, weight 0");

const counts = { r2: 0, b2: 0, cloudinary: 0 };
for (let i = 0; i < 100; i++) counts[weightedPick(image5mb.filter(p => p.id !== "supabase"), i).id]++;
assert.deepEqual(counts, { r2: 50, b2: 30, cloudinary: 20 }, "weighted round-robin 50/30/20 over 100 picks");

const merged = mergeProviderConfig({ providers: [{ id: "r2", weight: 60 }, { id: "nope", weight: 5 }] });
assert.equal(merged.providers.find(p => p.id === "r2").weight, 60, "stored admin weight overrides default");
assert.equal(merged.providers.find(p => p.id === "b2").weight, 30, "untouched providers keep defaults");
assert.ok(!merged.providers.some(p => p.id === "nope"), "unknown provider ids are dropped");
assert.equal(validateProviderConfig({ providers: [{ id: "r2", weight: 60 }] }).ok, true);
assert.equal(validateProviderConfig({ providers: [{ id: "r2", secret_ref: "abc" }] }).ok, false, "secret values are rejected in admin config");
assert.equal(validateProviderConfig({ providers: [{ id: "r2", weight: 101 }] }).ok, false, "weight > 100 rejected");
assert.equal(validateProviderConfig({ providers: [{ id: "0x0", weight: 10 }] }).ok, false, "0x0.st can never be added as a provider");

// ---------- 2. retry ----------
assert.equal(parseRetryAfter("2"), 2000);
assert.equal(parseRetryAfter("0"), 0);
assert.ok(parseRetryAfter("not-a-date") === null);

const delays = [];
const sleep = ms => { delays.push(ms); return Promise.resolve(); };
let retryCalls = 0;
const retryAfterResponse = await fetchWithRetry("https://example.test/x", {}, {
  fetchImpl: async () => (++retryCalls === 1
    ? new Response("slow down", { status: 429, headers: { "Retry-After": "1" } })
    : new Response("ok", { status: 200 })),
  maxAttempts: 3, baseDelayMs: 500, sleep
});
assert.equal(retryAfterResponse.status, 200);
assert.deepEqual(delays, [1000], "429 Retry-After: 1 is honoured (1000ms), not the backoff value");
delays.length = 0;
retryCalls = 0;
await fetchWithRetry("https://example.test/y", {}, {
  fetchImpl: async () => (++retryCalls === 1
    ? new Response("boom", { status: 500 })
    : new Response("ok", { status: 200 })),
  maxAttempts: 3, baseDelayMs: 500, sleep
});
assert.deepEqual(delays, [500], "5xx retries with exponential backoff (500ms first)");
const notFound = await fetchWithRetry("https://example.test/z", {}, {
  fetchImpl: async () => new Response("nope", { status: 404 }),
  maxAttempts: 3, sleep
});
assert.equal(notFound.status, 404, "404 fails fast, no retry");

// ---------- 3. S3 SigV4 ----------
const captured = [];
const s3Fetch = async (url, init) => { captured.push({ url, init }); return new Response("", { status: 200 }); };
await s3Put({
  endpoint: "https://test-r2.example.com", region: "auto",
  accessKey: "TESTKEY", secretKey: "TESTSECRET",
  bucket: "convo-test", key: "u1/2026-11-29/photo.jpg",
  body: new Uint8Array([1, 2, 3]), contentType: "image/jpeg"
}, { fetchImpl: s3Fetch, now: new Date("2026-11-29T10:00:00Z") });
const authHeader = captured[0].init.headers.Authorization;
assert.match(authHeader, /^AWS4-HMAC-SHA256 Credential=TESTKEY\/20261129\/auto\/s3\/aws4_request, SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date, Signature=[0-9a-f]{64}$/);
assert.equal(captured[0].url, "https://test-r2.example.com/convo-test/u1/2026-11-29/photo.jpg");
captured.length = 0;
await s3Put({
  endpoint: "https://test-r2.example.com", region: "auto",
  accessKey: "TESTKEY", secretKey: "TESTSECRET",
  bucket: "convo-test", key: "u1/2026-11-29/photo.jpg",
  body: new Uint8Array([9, 9, 9]), contentType: "image/jpeg"
}, { fetchImpl: s3Fetch, now: new Date("2026-11-29T10:00:00Z") });
assert.notEqual(captured[0].init.headers.Authorization, authHeader, "signature changes when the body changes");

// ---------- 4. router fallback + circuit breaker ----------
function providerCtx({ r2Status = 200, b2Status = 200, cloudinaryStatus = 200 } = {}) {
  const calls = [];
  const fetchImpl = async (input, init = {}) => {
    const url = typeof input === "string" ? input : input.url;
    calls.push(url);
    if (url.startsWith("https://test-r2.example.com")) return new Response(r2Status === 200 ? "" : "r2 down", { status: r2Status });
    if (url.startsWith("https://s3.us-west-004.backblazeb2.com")) return new Response(b2Status === 200 ? "" : "b2 down", { status: b2Status });
    if (url.includes("api.cloudinary.com")) return Response.json({ secure_url: "https://res.cloudinary.com/demo/image/upload/v1/x.jpg", public_id: "x" });
    return new Response("", { status: 404 });
  };
  return {
    calls,
    env: {
      R2_S3_ACCESS_KEY_ID: "R2KEY", R2_S3_SECRET_ACCESS_KEY: "R2SECRET",
      R2_BUCKET: "convo-test", R2_ENDPOINT: "https://test-r2.example.com",
      R2_PUBLIC_BASE_URL: "https://media.example.com",
      B2_APPLICATION_KEY_ID: "B2KEY", B2_APPLICATION_KEY: "B2SECRET",
      B2_BUCKET: "convo-b2", B2_ENDPOINT: "https://s3.us-west-004.backblazeb2.com",
      B2_PUBLIC_BASE_URL: "https://b2media.example.com",
      CLOUDINARY_CLOUD_NAME: "demo", CLOUDINARY_API_KEY: "ck", CLOUDINARY_API_SECRET: "cs"
    },
    fetchImpl,
    perAttemptTimeoutMs: 5000,
    supabase: { base: "", bucket: "" }
  };
}
const videoInput = {
  bytes: new Uint8Array([1, 2, 3]), filename: "clip.mp4",
  contentType: "video/mp4", kind: "video", mime: "video/mp4",
  size: 150 * 1024 * 1024, sha256: "abc", objectKey: "u1/clip.mp4", ownerUid: "u1"
};
const fallbackCtx = providerCtx({ r2Status: 500, b2Status: 200 });
const fallbackState = createRouterState();
const routed = await routeUpload(
  { providers: DEFAULT_PROVIDERS, fallback: { max_attempts: 3, circuit_breaker_failures: 5, circuit_breaker_cooldown_minutes: 15 }, kind: "video", mime: "video/mp4", size: videoInput.size },
  videoInput, fallbackCtx, fallbackState
);
assert.equal(routed.result.provider ?? routed.result.url.includes("b2media"), true);
assert.ok(routed.result.url.startsWith("https://b2media.example.com/"), "R2 500 -> falls back to B2");
assert.deepEqual(routed.attempts.map(a => a.provider), ["r2", "b2"]);
assert.equal(routed.attempts[0].ok, false);

const allFailCtx = providerCtx({ r2Status: 500, b2Status: 503 });
await assert.rejects(
  routeUpload(
    { providers: DEFAULT_PROVIDERS, fallback: { max_attempts: 3, circuit_breaker_failures: 5, circuit_breaker_cooldown_minutes: 15 }, kind: "video", mime: "video/mp4", size: videoInput.size },
    videoInput, allFailCtx, createRouterState()
  ),
  /All storage providers failed/
);

// Circuit breaker: 5 consecutive R2 failures -> open for 15 minutes.
const breakerState = createRouterState();
for (let i = 0; i < 5; i++) recordProviderFailure(breakerState, "r2", 5, 15 * 60 * 1000, 1000);
assert.equal(isCircuitOpen(breakerState, "r2", 15 * 60 * 1000, 2000), true, "breaker opens after 5 failures");
assert.equal(circuitBreakerView(breakerState, 2000).find(b => b.provider === "r2").open, true);
assert.equal(isCircuitOpen(breakerState, "r2", 15 * 60 * 1000, 16 * 60 * 1000 + 1000), false, "breaker half-opens after the 15-minute cooldown");

// Open breaker is skipped by the router, not retried.
const openCtx = providerCtx({ r2Status: 200, b2Status: 200 });
const openState = createRouterState();
for (let i = 0; i < 5; i++) recordProviderFailure(openState, "r2", 5, 15 * 60 * 1000, Date.now());
const skipped = await routeUpload(
  { providers: DEFAULT_PROVIDERS, fallback: { max_attempts: 3, circuit_breaker_failures: 5, circuit_breaker_cooldown_minutes: 15 }, kind: "video", mime: "video/mp4", size: videoInput.size },
  videoInput, openCtx, openState
);
assert.ok(skipped.result.url.startsWith("https://b2media.example.com/"), "open R2 breaker -> B2 serves the upload");
assert.ok(skipped.attempts.some(a => a.provider === "r2" && a.skipped === true), "open breaker is recorded as skipped, not as a failed attempt");

// Mirror: not due yet -> null; due -> mirrored to R2.
const mirrorCtx = providerCtx();
const notDue = await mirrorExpiringFile(
  { id: "f1", provider: "pixeldrain", url: "https://pixeldrain.com/u/abc", expires_at: Date.now() + 10 * 24 * 60 * 60 * 1000, mirrored: false },
  { providers: DEFAULT_PROVIDERS, fallback: { mirror_before_expiry_hours: 48 } }, mirrorCtx
);
assert.equal(notDue, null, "file expiring in 10 days is not mirrored yet (48h window)");
mirrorCtx.fetchImpl = async (input, init = {}) => {
  const url = typeof input === "string" ? input : input.url;
  if (url === "https://pixeldrain.com/u/abc") return new Response(new Uint8Array([7, 8, 9]), { status: 200 });
  return providerCtx().fetchImpl(input, init);
};
const dueRecord = { id: "f2", provider: "pixeldrain", url: "https://pixeldrain.com/u/abc", expires_at: Date.now() + 60 * 60 * 1000, mirrored: false, mime: "video/mp4", kind: "video", filename: "big.mp4" };
const mirrored = await mirrorExpiringFile(dueRecord, { providers: DEFAULT_PROVIDERS, fallback: { mirror_before_expiry_hours: 48 } }, mirrorCtx);
assert.equal(mirrored.provider, "r2", "expiring file is mirrored to R2");
assert.equal(mirrored.expires_at, 0, "mirrored copy is permanent");
assert.equal(mirrored.previousProvider, "pixeldrain");

// Cloudinary signed upload: signature is verifiable from the multipart body.
const cloudCtx = providerCtx();
let cloudBody = "";
cloudCtx.fetchImpl = async (input, init = {}) => {
  cloudBody = await new Response(init.body).text();
  return Response.json({ secure_url: "https://res.cloudinary.com/demo/image/upload/v1/convo-chat/u1_pic.jpg", public_id: "convo-chat/u1_pic" });
};
const cloudResult = await uploadToProvider("cloudinary", {
  bytes: new Uint8Array([1]), filename: "pic.jpg", contentType: "image/jpeg",
  kind: "image", mime: "image/jpeg", size: 1, sha256: "x",
  objectKey: "u1/pic.jpg", ownerUid: "u1"
}, cloudCtx);
assert.ok(cloudResult.thumbnailUrl?.includes("/upload/w_320,c_limit,f_auto,q_auto/"), "cloudinary returns a thumbnail URL");
const field = name => cloudBody.match(new RegExp(`name="${name}"\\r\\n\\r\\n([^\\r]+)`))?.[1];
const expectedSig = createHash("sha1")
  .update(`folder=${field("folder")}&public_id=${field("public_id")}&timestamp=${field("timestamp")}cs`)
  .digest("hex");
assert.equal(field("signature"), expectedSig, "cloudinary signature = sha1(sorted params + api_secret)");

// ---------- 5. worker bundle: v2 upload, providers status, admin config, mirror ----------
const source = await readFile(new URL("./firechat-storage-worker.js", import.meta.url), "utf8");
const { default: storageWorker } = await import(`data:text/javascript;base64,${Buffer.from(source).toString("base64")}`);

const projectId = "convo-test-project";
const serviceRoleKey = "storage-worker-test-secret";
const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
const firebasePublicJwk = { ...publicKey.export({ format: "jwk" }), kid: "test-firebase-key", alg: "RS256", use: "sig" };
const firebasePrivateKey = privateKey.export({ format: "pem", type: "pkcs8" }).toString();
const env = {
  FIREBASE_SERVICE_ACCOUNT: JSON.stringify({ project_id: projectId, client_email: "worker@test-project.iam.gserviceaccount.com", private_key: firebasePrivateKey }),
  SUPABASE_SERVICE_ROLE_KEY: serviceRoleKey,
  R2_S3_ACCESS_KEY_ID: "R2KEY", R2_S3_SECRET_ACCESS_KEY: "R2SECRET-FAKE",
  R2_BUCKET: "convo-test", R2_ENDPOINT: "https://test-r2.example.com",
  R2_PUBLIC_BASE_URL: "https://media.example.com",
  B2_APPLICATION_KEY_ID: "B2KEY", B2_APPLICATION_KEY: "B2SECRET-FAKE",
  B2_BUCKET: "convo-b2", B2_ENDPOINT: "https://s3.us-west-004.backblazeb2.com",
  B2_PUBLIC_BASE_URL: "https://b2media.example.com",
  MIRROR_CRON_SECRET: "cron-secret-fake"
};
const upstreamCalls = [];
const originalFetch = globalThis.fetch;
const firestoreDocs = new Map();
globalThis.fetch = async (input, init = {}) => {
  const url = new URL(typeof input === "string" ? input : input.url);
  const method = String(init.method || "GET").toUpperCase();
  upstreamCalls.push({ url: url.toString(), method });
  if (url.hostname === "www.googleapis.com" && url.pathname.includes("/service_accounts/v1/jwk/")) {
    return Response.json({ keys: [firebasePublicJwk] });
  }
  if (url.hostname === "oauth2.googleapis.com" && url.pathname === "/token") {
    return Response.json({ access_token: "google-access-token", expires_in: 3600 });
  }
  if (url.hostname === "firestore.googleapis.com") {
    if (url.pathname.endsWith("/documents/app_config/storage")) {
      return Response.json({ fields: {
        provider: { stringValue: "supabase" },
        supabaseUrl: { stringValue: "https://demo-project.supabase.co" },
        bucketChatImages: { stringValue: "chat_images" },
        bucketAvatars: { stringValue: "avatars" },
        bucketVoiceNotes: { stringValue: "voice_notes" }
      } });
    }
    if (url.pathname.endsWith("/documents/app_config/storage_providers")) {
      if (method === "PATCH") { firestoreDocs.set("storage_providers", await new Response(init.body).json().catch(() => ({}))); return Response.json({}); }
      return new Response("not found", { status: 404 });
    }
    if (url.pathname.endsWith("/documents:runQuery") && method === "POST") {
      return Response.json([{
        document: {
          name: `projects/${projectId}/databases/(default)/documents/files/f2`,
          fields: {
            provider: { stringValue: "pixeldrain" },
            url: { stringValue: "https://pixeldrain.com/u/abc" },
            expires_at: { integerValue: String(Date.now() + 60 * 60 * 1000) },
            mirrored: { booleanValue: false },
            status: { stringValue: "active" },
            mime: { stringValue: "video/mp4" },
            kind: { stringValue: "video" },
            filename: { stringValue: "big.mp4" }
          }
        }
      }]);
    }
    if (url.pathname.includes("/documents/files/")) return Response.json({});
    return new Response("not found", { status: 404 });
  }
  if (url.hostname === "test-r2.example.com") return new Response("", { status: 200 });
  if (url.hostname === "s3.us-west-004.backblazeb2.com") return new Response("", { status: 200 });
  if (url.hostname === "pixeldrain.com" && url.pathname === "/u/abc") return new Response(new Uint8Array([7, 8, 9]), { status: 200 });
  throw new Error(`Unexpected mocked fetch: ${method} ${url}`);
};

function base64url(value) {
  return Buffer.from(typeof value === "string" ? value : JSON.stringify(value)).toString("base64url");
}
function firebaseIdToken({ uid, email, admin }) {
  const header = base64url({ alg: "RS256", typ: "JWT", kid: "test-firebase-key" });
  const now = Math.floor(Date.now() / 1000);
  const payload = base64url({ aud: projectId, iss: `https://securetoken.google.com/${projectId}`, sub: uid, email, ...(admin === true ? { admin: true } : {}), iat: now, exp: now + 3600 });
  const input = `${header}.${payload}`;
  const signature = rsaSign("RSA-SHA256", Buffer.from(input), privateKey).toString("base64url");
  return `${input}.${signature}`;
}
function request(path, { token, method = "POST", body, headers = {} } = {}) {
  return new Request(`https://convo-storage.test.workers.dev${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body && !(body instanceof Uint8Array) ? { "Content-Type": "application/json" } : {}),
      ...headers
    },
    body: body == null ? undefined : body instanceof Uint8Array ? body : JSON.stringify(body)
  });
}

try {
  const userToken = firebaseIdToken({ uid: "user-123", email: "user@example.com" });
  const adminToken = firebaseIdToken({ uid: "admin-uid", admin: true });

  // v2 upload: image routes weighted-first to R2 (counter starts at 0).
  const uploaded = await storageWorker.fetch(request("/storage/upload/v2?kind=attachment&filename=hello.jpg", {
    token: userToken, body: new Uint8Array([10, 20, 30]), headers: { "Content-Type": "image/jpeg" }
  }), env);
  const uploadedBody = await uploaded.json();
  assert.equal(uploaded.status, 201, JSON.stringify(uploadedBody));
  assert.equal(uploadedBody.ok, true);
  assert.equal(uploadedBody.provider, "r2");
  assert.ok(uploadedBody.url.startsWith("https://media.example.com/user-123/"), "R2 public URL uses the configured base");
  assert.equal(uploadedBody.sha256, createHash("sha256").update(Buffer.from([10, 20, 30])).digest("hex"), "sha256 of the uploaded bytes is returned");
  assert.equal(uploadedBody.recordSaved, true, "Firestore files record is written");
  assert.equal(uploadedBody.expiresAt, 0, "R2 copy is permanent");
  assert.equal(JSON.stringify(uploadedBody).includes("R2SECRET-FAKE"), false, "v2 response never leaks a secret");
  assert.ok(upstreamCalls.some(c => c.url.startsWith("https://test-r2.example.com/convo-test/")), "v2 upload PUTs to R2");

  const unauthenticated = await storageWorker.fetch(request("/storage/upload/v2?kind=attachment&filename=x.jpg", { body: new Uint8Array([1]) }), env);
  assert.equal(unauthenticated.status, 401, "v2 upload requires a Firebase ID token");

  // Provider status: booleans only, never secret values.
  const status = await storageWorker.fetch(request("/storage/providers", { token: userToken, method: "GET" }), env);
  const statusBody = await status.json();
  assert.equal(status.status, 200);
  assert.equal(statusBody.providers.find(p => p.id === "r2").secretsConfigured, true);
  assert.equal(statusBody.providers.find(p => p.id === "cloudinary").secretsConfigured, false, "cloudinary secrets are not set in this env");
  assert.equal(statusBody.providers.find(p => p.id === "imgbb").enabled, false);
  assert.equal(JSON.stringify(statusBody).includes("R2SECRET-FAKE"), false, "status never leaks secrets");
  assert.ok(Array.isArray(statusBody.circuitBreakers), "circuit breaker state is reported");

  // Admin config: secret values are rejected; a clean partial PUT works.
  const badPut = await storageWorker.fetch(request("/admin/storage/providers", {
    token: adminToken, method: "PUT", body: { providers: [{ id: "r2", weight: 60, api_key: "leak-me" }] }
  }), env);
  assert.equal(badPut.status, 400, "admin config containing anything key-like is rejected");
  const goodPut = await storageWorker.fetch(request("/admin/storage/providers", {
    token: adminToken, method: "PUT", body: { providers: [{ id: "r2", weight: 60 }] }
  }), env);
  const goodPutBody = await goodPut.json();
  assert.equal(goodPut.status, 200, JSON.stringify(goodPutBody));
  assert.equal(goodPutBody.providers.find(p => p.id === "r2").weight, 60);
  assert.equal(goodPutBody.providers.find(p => p.id === "b2").weight, 30, "partial PUT keeps the other providers");
  const userPut = await storageWorker.fetch(request("/admin/storage/providers", {
    token: userToken, method: "PUT", body: { providers: [{ id: "r2", weight: 10 }] }
  }), env);
  assert.equal(userPut.status, 403, "only the admin can change provider config");

  // Mirror via cron secret: the expiring Pixeldrain file is mirrored to R2.
  const mirror = await storageWorker.fetch(request("/storage/mirror", {
    method: "POST", headers: { Authorization: "Bearer cron-secret-fake" }, body: {}
  }), env);
  const mirrorBody = await mirror.json();
  assert.equal(mirror.status, 200, JSON.stringify(mirrorBody));
  assert.equal(mirrorBody.checked, 1);
  assert.equal(mirrorBody.mirrored, 1);
  assert.deepEqual(mirrorBody.failed, []);

  // Legacy routes still work through the bundle (delegation check).
  const legacyHealth = await storageWorker.fetch(request("/health", { method: "GET" }), env);
  const legacyHealthBody = await legacyHealth.json();
  assert.equal(legacyHealthBody.ok, true);
  assert.equal(legacyHealthBody.storageRouter.version, "2.0.0", "health merges the router summary");
  assert.ok(legacyHealthBody.storageRouter.providers.some(p => p.id === "b2"));

  console.log("Storage router checks passed: routing/weights/fallback/circuit breaker, Retry-After, SigV4, Cloudinary signing, v2 upload + record, admin config guard, mirror job, legacy delegation.");
} finally {
  globalThis.fetch = originalFetch;
}
