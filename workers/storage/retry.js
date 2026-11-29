/**
 * fetchWithRetry — retries 429 / 5xx / network errors with exponential
 * backoff, and HONOURS Retry-After on 429 (seconds or HTTP-date).
 * Only retryable failures are retried; 4xx other than 429 fail fast.
 * Works in Workers and in Node (tests) — no Worker-only APIs.
 */

export function parseRetryAfter(value, nowMs = Date.now()) {
  if (value === null || value === undefined || value === "") return null;
  const seconds = Number(value);
  if (Number.isFinite(seconds) && seconds >= 0) return Math.min(seconds, 3600) * 1000;
  const date = Date.parse(String(value));
  if (Number.isFinite(date)) return Math.max(0, Math.min(date - nowMs, 3600000));
  return null;
}

export function isRetryableStatus(status) {
  return status === 429 || status === 408 || (status >= 500 && status <= 599);
}

export async function fetchWithRetry(
  url,
  init = {},
  {
    fetchImpl = globalThis.fetch,
    maxAttempts = 3,
    baseDelayMs = 500,
    maxDelayMs = 30000,
    timeoutMs = 30000,
    sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
  } = {}
) {
  let lastError = null;
  let lastResponse = null;
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
    try {
      const response = await fetchImpl(url, { ...init, ...(controller ? { signal: controller.signal } : {}) });
      lastResponse = response;
      if (response.ok || !isRetryableStatus(response.status)) return response;
      lastError = new Error(`Upstream HTTP ${response.status}`);
      if (attempt === maxAttempts) return response;
      const retryAfter = response.headers?.get
        ? parseRetryAfter(response.headers.get("Retry-After"))
        : null;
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

/** Tiny TTL cache for live config reads (Worker memory, per-isolate). */
export function createTtlCache(ttlMs) {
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
