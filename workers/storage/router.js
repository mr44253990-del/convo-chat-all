/**
 * Storage router — weighted round-robin, fallback (max 3 attempts),
 * circuit breaker (N consecutive failures -> cooldown, then half-open).
 * Pure logic + in-memory state; the entry worker owns one router instance
 * per isolate. State is intentionally in-memory: a breaker that survives
 * a Worker restart is not required, and no user data is stored here.
 */

import { eligibleProviders, weightedPick } from "./config.js";
import { uploadToProvider, ProviderError } from "./providers.js";

export function createRouterState() {
  return {
    counter: 0,
    breakers: new Map() // providerId -> { failures, openedAtMs|null }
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

export function isCircuitOpen(state, providerId, cooldownMs, now = Date.now()) {
  const breaker = breakerState(state, providerId);
  if (breaker.openedAtMs === null) return false;
  if (now - breaker.openedAtMs >= cooldownMs) {
    // Half-open: allow one probe attempt; a success closes the breaker.
    breaker.openedAtMs = null;
    breaker.failures = 0;
    return false;
  }
  return true;
}

export function recordProviderSuccess(state, providerId) {
  const breaker = breakerState(state, providerId);
  breaker.failures = 0;
  breaker.openedAtMs = null;
}

export function recordProviderFailure(state, providerId, failureThreshold, cooldownMs, now = Date.now()) {
  const breaker = breakerState(state, providerId);
  breaker.failures += 1;
  if (breaker.failures >= failureThreshold) {
    breaker.openedAtMs = now;
  }
  return breaker;
}

export function circuitBreakerView(state, now = Date.now()) {
  return [...state.breakers.entries()].map(([provider, breaker]) => ({
    provider,
    consecutiveFailures: breaker.failures,
    open: breaker.openedAtMs !== null,
    openedAtMs: breaker.openedAtMs
  }));
}

/**
 * Route one upload. Returns { result, attempts } where attempts is the
 * trail [{provider, ok, error?}]. Throws when every eligible provider
 * failed (caller turns it into a user-facing "try again" + admin alert).
 */
export async function routeUpload(
  { providers, fallback, kind, mime, size },
  input,
  ctx,
  state,
  now = Date.now()
) {
  const maxAttempts = fallback?.max_attempts ?? 3;
  const failureThreshold = fallback?.circuit_breaker_failures ?? 5;
  const cooldownMs = (fallback?.circuit_breaker_cooldown_minutes ?? 15) * 60 * 1000;
  const eligible = eligibleProviders(providers, { kind, mime, size });
  if (eligible.length === 0) {
    throw new Error("No storage provider is enabled for this file type/size");
  }
  const attempts = [];
  const tried = new Set();
  // Order: weighted round-robin first pick (even if its breaker is open —
  // the loop records that as `skipped` so the trail stays honest), then
  // priority order for the rest.
  const first = weightedPick(eligible, state.counter++);
  const ordered = first ? [first, ...eligible.filter(p => p.id !== first.id)] : [...eligible];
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
      if (!retryable) break; // validation/config error: trying another provider will not help
    }
  }
  const failures = attempts.filter(a => !a.ok && !a.skipped).map(a => `${a.provider}: ${a.error}`).join(" | ");
  throw new Error(failures ? `All storage providers failed — ${failures}` : "No storage provider was available (all circuit breakers open)");
}

/**
 * Mirror one expiring file record to a permanent provider (default R2).
 * `record` is a Firestore files-row: { provider, url, deleteRef, sha256,
 * size, mime, expires_at, ... }. Returns the updated record fields, or
 * null when the file does not need mirroring yet. The caller persists the
 * returned fields and keeps the OLD url until the mirror succeeds.
 */
export async function mirrorExpiringFile(record, { providers, fallback }, ctx, now = Date.now()) {
  const mirrorBeforeMs = (fallback?.mirror_before_expiry_hours ?? 48) * 60 * 60 * 1000;
  if (!record?.expires_at || Number(record.expires_at) <= 0) return null;
  if (Number(record.expires_at) - now > mirrorBeforeMs) return null; // not due yet
  if (record.mirrored === true) return null;
  const mirrorTo = record.auto_mirror_to
    || providers.find(p => p.id === "pixeldrain")?.config?.auto_mirror_to
    || "r2";
  return mirrorToProvider(record, mirrorTo, { providers }, ctx, now);
}

/**
 * Mirror with a forced target provider (used by the cron job). Separated
 * from routeUpload so a mirror never lands on a random weighted pick.
 */
export async function mirrorToProvider(record, targetProviderId, { providers }, ctx, now = Date.now()) {
  const target = providers.find(p => p.id === targetProviderId && p.enabled);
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
