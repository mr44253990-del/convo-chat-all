/**
 * Multi-provider storage config (Phase E).
 *
 * Source of truth for the admin schema in
 * `workspace/research/convo-chat-v71-multi-provider-storage-research.md`.
 * Values here are DEFAULTS only. The live config lives in Firestore
 * `app_config/storage_providers` and is merged over these defaults by the
 * entry worker; an admin can change enabled/weight/priority/kinds without
 * redeploying. Secrets are NEVER in this file, in Firestore, or in any
 * admin UI — only Worker-secret NAMES (secret_ref) are recorded here.
 *
 * Providers deliberately OFF by default:
 * - imgbb / pixeldrain: Phase 2 (optional overflow). ImgBB "unlimited" is
 *   unverified; Pixeldrain links expire after 60 days of no download and
 *   free hotlinking is not supported (download-link use only).
 * - catbox: default OFF, weight 0 — commercial use needs permission and
 *   datacenter IPs are filtered since 2026-07-06.
 * Never routed as primary: 0x0.st, file.io, transfer.sh, Telegraph,
 * GoFile (all expiring/dead — see research file).
 */

export const STORAGE_ROUTER_VERSION = "2.0.0";

export const FALLBACK_DEFAULTS = Object.freeze({
  maxAttempts: 3,
  perAttemptTimeoutMs: 30000,
  circuitBreakerFailures: 5,
  circuitBreakerCooldownMinutes: 15,
  mirrorBeforeExpiryHours: 48
});

export const QUOTA_GUARDS = Object.freeze({
  cloudinaryMonthlyCredits: 25,
  r2FreeGb: 10,
  b2FreeGb: 10,
  supabaseFreeGb: 1
});

export const FILE_KINDS = Object.freeze(["image", "video", "audio", "document", "other"]);

/**
 * Default provider table. `config` holds only non-secret settings.
 * `secret_ref` names the Cloudflare Worker secret(s); the entry worker
 * reads the VALUE from `env` at request time and never logs or returns it.
 */
export const DEFAULT_PROVIDERS = Object.freeze([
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

export const PROVIDER_IDS = Object.freeze(DEFAULT_PROVIDERS.map(p => p.id));

/** Mime prefix -> file kind. Unknown mimes are "other". */
export function kindOfMime(mime) {
  const type = String(mime || "").toLowerCase().split(";")[0].trim();
  if (type.startsWith("image/")) return "image";
  if (type.startsWith("video/")) return "video";
  if (type.startsWith("audio/")) return "audio";
  if (
    type.startsWith("text/") || type === "application/pdf" ||
    type.includes("document") || type.includes("sheet") ||
    type.includes("presentation") || type === "application/zip" ||
    type === "application/x-zip-compressed"
  ) return "document";
  return "other";
}

function mimeMatches(patterns, mime) {
  const type = String(mime || "").toLowerCase().split(";")[0].trim();
  return (patterns || ["*"]).some(pattern => {
    if (pattern === "*") return true;
    if (pattern.endsWith("/*")) return type.startsWith(pattern.slice(0, -1));
    return type === pattern.toLowerCase();
  });
}

/** Providers eligible for this file, sorted by priority then weight. */
export function eligibleProviders(providers, { kind, mime, size }) {
  return (providers || [])
    .filter(p => p.enabled && p.weight > 0)
    .filter(p => (p.kinds || []).includes(kind))
    .filter(p => mimeMatches(p.allowed_mime, mime))
    .filter(p => Number.isFinite(size) && size > 0 && size <= Number(p.max_file_bytes || 0))
    .sort((a, b) => (a.priority - b.priority) || (b.weight - a.weight));
}

/**
 * Weighted round-robin pick. `counter` is a monotonically increasing
 * number kept by the router; the pick is deterministic for a given
 * counter, which keeps tests stable and spreads load by weight.
 */
export function weightedPick(providers, counter) {
  const total = providers.reduce((sum, p) => sum + (p.weight || 0), 0);
  if (total <= 0 || providers.length === 0) return null;
  let slot = ((counter % total) + total) % total;
  for (const provider of providers) {
    slot -= provider.weight || 0;
    if (slot < 0) return provider;
  }
  return providers[providers.length - 1];
}

/** Merge a stored admin config doc over the defaults. Unknown ids are dropped. */
export function mergeProviderConfig(stored) {
  const defaults = DEFAULT_PROVIDERS.map(p => structuredClone(p));
  if (!stored || !Array.isArray(stored.providers)) {
    return { version: 1, default_provider: "r2", providers: defaults, fallback: { ...FALLBACK_DEFAULTS }, quota_guards: { ...QUOTA_GUARDS } };
  }
  const byId = new Map(defaults.map(p => [p.id, p]));
  for (const saved of stored.providers) {
    const base = byId.get(saved?.id);
    if (!base) continue; // unknown provider id: ignore, never invent one
    for (const key of ["enabled", "weight", "priority", "kinds", "max_file_bytes", "allowed_mime", "permanent", "expires_after_days"]) {
      if (saved[key] !== undefined) base[key] = saved[key];
    }
    if (saved.config && typeof saved.config === "object") {
      base.config = { ...base.config, ...saved.config };
    }
  }
  return {
    version: 1,
    default_provider: stored.default_provider || "r2",
    providers: defaults,
    fallback: { ...FALLBACK_DEFAULTS, ...(stored.fallback || {}) },
    quota_guards: { ...QUOTA_GUARDS, ...(stored.quota_guards || {}) }
  };
}

/**
 * Validate an admin-supplied provider config body. Returns {ok} or
 * {ok:false, error}. Rejects anything that looks like a secret value:
 * the admin UI/config may only carry secret REFERENCES, never values.
 */
export function validateProviderConfig(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return { ok: false, error: "Config body must be a JSON object" };
  }
  const raw = JSON.stringify(body);
  if (/secret|api[_-]?key|password|token|private/i.test(raw)) {
    return { ok: false, error: "Secrets are not allowed in admin config — set them only as Cloudflare Worker secrets (wrangler secret put)" };
  }
  if (body.providers !== undefined) {
    if (!Array.isArray(body.providers)) return { ok: false, error: "providers must be an array" };
    for (const p of body.providers) {
      if (!p || typeof p !== "object") return { ok: false, error: "Each provider must be an object" };
      if (!PROVIDER_IDS.includes(p.id)) return { ok: false, error: `Unknown provider id: ${String(p.id)}` };
      if (p.enabled !== undefined && typeof p.enabled !== "boolean") return { ok: false, error: `Provider ${p.id}: enabled must be boolean` };
      if (p.weight !== undefined && (!Number.isInteger(p.weight) || p.weight < 0 || p.weight > 100)) {
        return { ok: false, error: `Provider ${p.id}: weight must be an integer 0..100` };
      }
      if (p.priority !== undefined && (!Number.isInteger(p.priority) || p.priority < 1 || p.priority > 99)) {
        return { ok: false, error: `Provider ${p.id}: priority must be an integer 1..99` };
      }
      if (p.kinds !== undefined && (!Array.isArray(p.kinds) || p.kinds.some(k => !FILE_KINDS.includes(k)))) {
        return { ok: false, error: `Provider ${p.id}: kinds must use ${FILE_KINDS.join(", ")}` };
      }
      if (p.max_file_bytes !== undefined && (!Number.isInteger(p.max_file_bytes) || p.max_file_bytes <= 0)) {
        return { ok: false, error: `Provider ${p.id}: max_file_bytes must be a positive integer` };
      }
    }
  }
  if (body.fallback !== undefined) {
    const f = body.fallback;
    if (f.max_attempts !== undefined && (!Number.isInteger(f.max_attempts) || f.max_attempts < 1 || f.max_attempts > 5)) {
      return { ok: false, error: "fallback.max_attempts must be an integer 1..5" };
    }
    if (f.circuit_breaker_failures !== undefined && (!Number.isInteger(f.circuit_breaker_failures) || f.circuit_breaker_failures < 1)) {
      return { ok: false, error: "fallback.circuit_breaker_failures must be a positive integer" };
    }
    if (f.circuit_breaker_cooldown_minutes !== undefined && (!Number.isInteger(f.circuit_breaker_cooldown_minutes) || f.circuit_breaker_cooldown_minutes < 1)) {
      return { ok: false, error: "fallback.circuit_breaker_cooldown_minutes must be a positive integer" };
    }
  }
  return { ok: true };
}

/** Public status view: config + secret presence, never secret values. */
export function providerStatusView(providers, env) {
  const secretPresence = {
    r2: Boolean(env.R2_S3_ACCESS_KEY_ID && env.R2_S3_SECRET_ACCESS_KEY && env.R2_BUCKET && env.R2_ENDPOINT),
    b2: Boolean(env.B2_APPLICATION_KEY_ID && env.B2_APPLICATION_KEY && env.B2_BUCKET && env.B2_ENDPOINT),
    cloudinary: Boolean(env.CLOUDINARY_CLOUD_NAME && env.CLOUDINARY_API_KEY && env.CLOUDINARY_API_SECRET),
    supabase: Boolean(env.SUPABASE_SERVICE_ROLE_KEY),
    imgbb: Boolean(env.IMGBB_API_KEY),
    pixeldrain: Boolean(env.PIXELDRAIN_API_KEY),
    catbox: true // anonymous upload works without a secret; userhash is optional
  };
  return providers.map(p => ({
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
