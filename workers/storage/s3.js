/**
 * Minimal AWS Signature Version 4 PUT for S3-compatible storage.
 * Shared by R2 and Backblaze B2 — the same code path, two buckets
 * (the research calls B2 "R2-এর জমজ"). Uses WebCrypto only, so it runs
 * in Workers and in Node 18+ (tests).
 */

const encoder = new TextEncoder();

async function hmacSha256(key, data) {
  const cryptoKey = await crypto.subtle.importKey(
    "raw", key, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]
  );
  return new Uint8Array(await crypto.subtle.sign("HMAC", cryptoKey, data));
}

async function sha256HexBytes(bytes) {
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, "0")).join("");
}

function toHex(bytes) {
  return [...bytes].map(b => b.toString(16).padStart(2, "0")).join("");
}

function amzDate(now = new Date()) {
  const pad = n => String(n).padStart(2, "0");
  const date = `${now.getUTCFullYear()}${pad(now.getUTCMonth() + 1)}${pad(now.getUTCDate())}`;
  const time = `${date}T${pad(now.getUTCHours())}${pad(now.getUTCMinutes())}${pad(now.getUTCSeconds())}Z`;
  return { date, time };
}

/**
 * PUT one object to an S3-compatible endpoint.
 * `endpoint` is the origin, e.g. https://<account>.r2.cloudflarestorage.com
 * or https://s3.us-west-004.backblazeb2.com (no trailing slash, no bucket).
 * Returns {ok, status, detail} — never throws for HTTP errors.
 */
export async function s3Put(
  { endpoint, region, accessKey, secretKey, bucket, key, body, contentType },
  { fetchImpl = globalThis.fetch, now = new Date() } = {}
) {
  const bytes = body instanceof Uint8Array ? body : encoder.encode(String(body ?? ""));
  const { date, time } = amzDate(now);
  const host = new URL(endpoint).host;
  const path = `/${encodeURIComponent(bucket)}/${key.split("/").map(encodeURIComponent).join("/")}`;
  const payloadHash = await sha256HexBytes(bytes);
  const signedHeaders = "content-type;host;x-amz-content-sha256;x-amz-date";
  const canonicalRequest = [
    "PUT", path, "",
    `content-type:${contentType}\nhost:${host}\nx-amz-content-sha256:${payloadHash}\nx-amz-date:${time}\n`,
    signedHeaders, payloadHash
  ].join("\n");
  const scope = `${date}/${region}/s3/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256", time, scope, await sha256HexBytes(encoder.encode(canonicalRequest))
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

/** Public URL for an object in a public S3 bucket. */
export function s3PublicUrl(publicBaseUrl, endpoint, bucket, key) {
  const base = String(publicBaseUrl || "").trim().replace(/\/+$/, "");
  if (base) return `${base}/${key.split("/").map(encodeURIComponent).join("/")}`;
  return `${String(endpoint).replace(/\/+$/, "")}/${encodeURIComponent(bucket)}/${key.split("/").map(encodeURIComponent).join("/")}`;
}
