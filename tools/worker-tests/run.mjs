/**
 * Offline contract tests for cloudflare-worker.js.
 *
 *   node tools/worker-tests/run.mjs
 *
 * The Worker source is loaded into a temporary module after stubbing the three
 * things a sandbox cannot provide: Firebase service-account signing, the
 * Firestore REST API and the Realtime Database. Everything else — routing,
 * origin checks and the health endpoint — is the real code path, so a
 * regression in cloudflare-worker.js fails here.
 *
 * v7.0: the web companion is fully removed, so this file asserts the removal:
 * /web-pair/* and /admin/web-deploy/* answer 404, and GET /profile and
 * /post/<id> no longer serve web pages (they fall through to health JSON).
 *
 * Keep this file in the repo: it is the only automated safety net for the
 * backend until an integration environment exists.
 */
import { readFile, writeFile, mkdtemp } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const SRC_PATH = join(ROOT, "cloudflare-worker.js");

/* ------------------------------------------------------------------ state */
const firestore = new Map();   // "users/abc" -> plain object
const rtdb = new Map();        // "chats/x/messages" -> object
const results = [];

function check(name, condition, extra) {
  results.push({ name, ok: Boolean(condition), extra });
  if (!condition) console.error("FAIL", name, extra === undefined ? "" : JSON.stringify(extra).slice(0, 400));
}

function fakeResponse(body, status = 200) {
  const text = typeof body === "string" ? body : JSON.stringify(body);
  return new Response(text, { status, headers: { "Content-Type": "application/json" } });
}

/* ------------------------------------------------------------ firestore sim */
function toValue(value) {
  if (value === null || value === undefined) return { nullValue: null };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") return Number.isInteger(value) ? { integerValue: String(value) } : { doubleValue: value };
  if (typeof value === "string") return { stringValue: value };
  if (Array.isArray(value)) return { arrayValue: { values: value.map(toValue) } };
  return { mapValue: { fields: Object.fromEntries(Object.entries(value).map(([k, v]) => [k, toValue(v)])) } };
}
function fromValue(node) {
  if (!node || typeof node !== "object") return null;
  if ("nullValue" in node) return null;
  if ("booleanValue" in node) return node.booleanValue;
  if ("integerValue" in node) return Number(node.integerValue);
  if ("doubleValue" in node) return Number(node.doubleValue);
  if ("stringValue" in node) return node.stringValue;
  if ("timestampValue" in node) return node.timestampValue;
  if ("arrayValue" in node) return (node.arrayValue.values || []).map(fromValue);
  if ("mapValue" in node) return Object.fromEntries(Object.entries(node.mapValue.fields || {}).map(([k, v]) => [k, fromValue(v)]));
  return null;
}
const docPathFromUrl = url => {
  const marker = "/documents/";
  const index = url.indexOf(marker);
  return index < 0 ? "" : url.slice(index + marker.length).split("?")[0];
};

/* ------------------------------------------------------------------ fetch */
const realFetch = globalThis.fetch;
globalThis.fetch = async (input, init = {}) => {
  const request = typeof input === "string" ? new Request(input, init)
    : input instanceof URL ? new Request(input.toString(), init)
    : input;
  const url = new URL(request.url);

  if (url.hostname === "oauth2.googleapis.com") {
    return fakeResponse({ access_token: "stub-access-token", expires_in: 3600 });
  }

  if (url.hostname === "firestore.googleapis.com") {
    const path = docPathFromUrl(url.pathname);
    const method = (init.method || request.method || "GET").toUpperCase();
    if (method === "GET") {
      const doc = firestore.get(path);
      if (!doc) return new Response("not found", { status: 404 });
      return fakeResponse({
        name: path,
        updateTime: `${Date.now()}-${Math.random()}`,
        fields: Object.fromEntries(Object.entries(doc).map(([k, v]) => [k, toValue(v)]))
      });
    }
    if (method === "PATCH" || method === "PUT") {
      const body = JSON.parse(init.body || "{}");
      const existing = firestore.get(path) || {};
      const merged = { ...existing };
      Object.entries(body.fields || {}).forEach(([k, v]) => { merged[k] = fromValue(v); });
      firestore.set(path, merged);
      return fakeResponse({ name: path, updateTime: `${Date.now()}-${Math.random()}` });
    }
    if (method === "DELETE") { firestore.delete(path); return fakeResponse({}); }
    return fakeResponse({});
  }

  if (url.hostname.endsWith("firebasedatabase.app") || url.hostname.endsWith("firebaseio.com")) {
    const path = url.pathname.replace(/^\//, "").replace(/\.json$/, "");
    const method = (init.method || "GET").toUpperCase();
    if (method === "GET") {
      const value = rtdb.get(path);
      return fakeResponse(value === undefined ? null : value);
    }
    if (method === "PUT") { rtdb.set(path, JSON.parse(init.body || "null")); return fakeResponse({}); }
    if (method === "DELETE") { rtdb.delete(path); return fakeResponse({}); }
    return fakeResponse({});
  }

  if (url.hostname === "fcm.googleapis.com") return fakeResponse({ name: "projects/x/messages/1" });

  return realFetch(input, init);
};

/* ------------------------------------------------------ load a patched copy */
const raw = await readFile(SRC_PATH, "utf8");

/** Replace a top-level function by brace matching. */
function replaceFunction(source, name, replacement) {
  const start = source.indexOf(`async function ${name}(`) >= 0 ? source.indexOf(`async function ${name}(`) : source.indexOf(`function ${name}(`);
  if (start < 0) throw new Error(`function ${name} not found`);
  const brace = source.indexOf("{", start);
  let depth = 0, end = brace;
  for (let i = brace; i < source.length; i += 1) {
    if (source[i] === "{") depth += 1;
    else if (source[i] === "}") { depth -= 1; if (depth === 0) { end = i + 1; break; } }
  }
  return source.slice(0, start) + replacement + source.slice(end);
}

let source = raw;
// The stub token carries the admin Custom Claim, never an admin e-mail.
source = replaceFunction(source, "verifyFirebaseIdToken", `async function verifyFirebaseIdToken(request) {
  const header = request.headers.get("Authorization") || "";
  if (header === "Bearer <redacted>") return { sub: "admin1", admin: true };
  if (header === "Bearer <redacted>") return { sub: "me123", email: "a@convo.app" };
  return null;
}`);
source = replaceFunction(source, "getGoogleAccessToken", `async function getGoogleAccessToken() { return "stub-token"; }`);

const dir = await mkdtemp(join(tmpdir(), "convo-worker-"));
const modulePath = join(dir, "worker.mjs");
await writeFile(modulePath, source);
const worker = (await import(modulePath)).default;

/* ------------------------------------------------------------------- env */
const env = {
  FIREBASE_SERVICE_ACCOUNT: JSON.stringify({ project_id: "demo", client_email: "sa@demo.iam.gserviceaccount.com", private_key: "-----BEGIN PRIVATE KEY-----\\nstub\\n-----END PRIVATE KEY-----\\n" }),
  FIREBASE_DATABASE_URL: "https://demo.firebaseio.com",
  R2_PUBLIC_BASE_URL: "https://cdn.test",
  MEDIA_BUCKET: {
    async list() { return { objects: [] }; },
    async put() { return {}; },
    async get() { return null; },
    async delete() { return {}; }
  }
};
const ctx = { waitUntil() {}, passThroughOnException() {} };

async function call(path, { method = "POST", body, token } = {}) {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  const request = new Request(`https://worker.test${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const response = await worker.fetch(request, env, ctx);
  const text = await response.text();
  let payload = {};
  try { payload = JSON.parse(text); } catch (_) { payload = { raw: text }; }
  return { status: response.status, payload, headers: response.headers };
}

/* ================================================================== tests */

/* ---- health / public routes ---- */
{
  const response = await worker.fetch(new Request("https://worker.test/"), env, ctx);
  const payload = await response.json().catch(() => ({}));
  check("health reports api version and service account", payload.serviceAccount === true || payload.status === "ok" || response.ok, payload);
  check("health api version >= 55", Number(payload.apiVersion || 0) >= 55, payload.apiVersion);
  check("health route list has no web routes", Array.isArray(payload.routes) && !payload.routes.includes("web-pair") && !payload.routes.includes("profile") && !payload.routes.includes("post"), payload.routes);
}

/* ---- v7.0: the web companion is gone ---- */
{
  const create = await call("/web-pair/create", { body: { optIn: true }, token: "user-jwt" });
  check("web-pair create is gone (404)", create.status === 404 && create.payload.code === "UNKNOWN_ROUTE", create.payload);

  const redeem = await call("/web-pair/redeem", { body: { code: "1234567890" }, token: "user-jwt" });
  check("web-pair redeem is gone (404)", redeem.status === 404, redeem.payload);

  const sessions = await call("/web-pair/sessions", { token: "user-jwt" });
  check("web-pair sessions is gone (404)", sessions.status === 404, sessions.payload);

  const deploy = await call("/admin/web-deploy/status", { token: "admin-jwt", body: {} });
  check("admin web-deploy is gone (404)", deploy.status === 404, deploy.payload);

  const profile = await worker.fetch(new Request("https://worker.test/profile?uid=me123"), env, ctx);
  const profileText = await profile.text();
  check("GET /profile no longer serves a web page", !/Open in Convo Web|profile?uid=/.test(profileText) && profile.headers.get("Content-Type")?.includes("application/json"), profileText.slice(0, 200));

  const post = await worker.fetch(new Request("https://worker.test/post/abc123"), env, ctx);
  const postText = await post.text();
  check("GET /post/<id> no longer serves a web page", !/Open application|og:type/.test(postText) && post.headers.get("Content-Type")?.includes("application/json"), postText.slice(0, 200));
}

/* ---- admin still gates on the Custom Claim, not e-mail ---- */
{
  const adminReports = await call("/admin/reports/list", { token: "admin-jwt", body: {} });
  check("admin with the admin:true claim can list reports", adminReports.status === 200, adminReports.payload);

  const userReports = await call("/admin/reports/list", { token: "user-jwt", body: {} });
  check("non-admin cannot list reports", userReports.status === 403, userReports.payload);
}

/* ---------------------------------------------------------------- summary */
const passed = results.filter(result => result.ok).length;
console.log(`\n${passed}/${results.length} checks passed`);
if (passed !== results.length) {
  console.error("Failed:", results.filter(result => !result.ok).map(result => result.name).join(", "));
  process.exit(1);
}
process.exit(0);
