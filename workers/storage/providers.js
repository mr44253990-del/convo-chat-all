/**
 * Provider upload implementations (Phase E).
 *
 * Every function has the same shape:
 *   upload(providerId, input, ctx) -> { url, key, deleteRef, expiresAt, thumbnailUrl? }
 * and throws ProviderError on failure. `retryable` marks 5xx/timeout/
 * quota-style failures the router may retry on the NEXT provider;
 * 4xx validation failures are not retryable.
 *
 * Secrets come only from `ctx.env` (Cloudflare Worker secrets). No secret
 * value is ever logged or included in a return value or error message.
 */

import { s3Put, s3PublicUrl } from "./s3.js";
import { fetchWithRetry } from "./retry.js";

export class ProviderError extends Error {
  constructor(provider, message, { retryable = true, status = 0 } = {}) {
    super(message);
    this.provider = provider;
    this.retryable = retryable;
    this.status = status;
  }
}

function toBlob(bytes, contentType) {
  return new Blob([bytes], { type: contentType || "application/octet-stream" });
}

function requireEnv(env, names, provider) {
  const missing = names.filter(name => !String(env[name] || "").trim());
  if (missing.length > 0) {
    throw new ProviderError(provider, `Worker secret not configured (${missing.length} missing)`, { retryable: false });
  }
}

async function cloudinarySignature(params, apiSecret) {
  const sorted = Object.keys(params).sort().map(k => `${k}=${params[k]}`).join("&");
  const digest = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(sorted + apiSecret));
  return [...new Uint8Array(digest)].map(b => b.toString(16).padStart(2, "0")).join("");
}

function cloudinaryThumbUrl(secureUrl) {
  if (typeof secureUrl !== "string") return null;
  const marker = "/upload/";
  const at = secureUrl.indexOf(marker);
  if (at < 0) return null;
  return `${secureUrl.slice(0, at + marker.length)}w_320,c_limit,f_auto,q_auto/${secureUrl.slice(at + marker.length)}`;
}

const PROVIDERS = {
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
    const timestamp = Math.floor(Date.now() / 1000);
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
    // Free tier does NOT support hotlinking: the canonical URL is the
    // download page, not a direct file URL. 60-day inactivity expiry.
    return {
      url: `https://pixeldrain.com/u/${data.id}`,
      key: `pixeldrain:${data.id}`,
      deleteRef: data.id,
      expiresAt: Date.now() + 60 * 24 * 60 * 60 * 1000,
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

export function hasProvider(providerId) {
  return Object.prototype.hasOwnProperty.call(PROVIDERS, providerId);
}

export async function uploadToProvider(providerId, input, ctx) {
  const impl = PROVIDERS[providerId];
  if (!impl) throw new ProviderError(providerId, `Unknown provider: ${providerId}`, { retryable: false });
  return impl(input, ctx);
}
