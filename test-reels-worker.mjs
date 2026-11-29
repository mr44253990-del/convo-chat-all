// Node test for the v7.1 Phase C /reels/feed Worker proxy.
// Run: node --test test-reels-worker.mjs   (no network: upstream fetch is stubbed)
// Keys are NEVER in this file — env values below are fake test strings.
import assert from "node:assert/strict";
import { test } from "node:test";
import { readFile } from "node:fs/promises";
import { webcrypto } from "node:crypto";

const source = await readFile(new URL("./cloudflare-worker.js", import.meta.url), "utf8");
const moduleUrl = `data:text/javascript;base64,${Buffer.from(source).toString("base64")}`;
const { default: worker } = await import(moduleUrl);
globalThis.crypto ??= webcrypto;

const ctx = { waitUntil: () => {} };

function pexelsOk() {
  return Response.json({
    videos: [{
      id: 123, url: "https://www.pexels.com/video/123/",
      image: "https://images.pexels.com/poster.jpg",
      duration: 12, width: 720, height: 1280,
      user: { name: "Test Creator" },
      video_files: [
        { link: "https://videos.pexels.com/small.mp4", file_type: "video/mp4", width: 540, height: 960 },
        { link: "https://videos.pexels.com/medium.mp4", file_type: "video/mp4", width: 720, height: 1280 }
      ]
    }]
  });
}
function pixabayOk() {
  return Response.json({
    hits: [{
      id: 456, pageURL: "https://pixabay.com/videos/test-456/", tags: "sunset, beach",
      duration: 20, user: "pixabay-user",
      videos: {
        small: { url: "https://cdn.pixabay.com/small.mp4", width: 640, height: 360 },
        medium: { url: "https://cdn.pixabay.com/medium.mp4", width: 960, height: 540 },
        large: { url: "https://cdn.pixabay.com/large.mp4", width: 1920, height: 1080 }
      }
    }]
  });
}

function pixabayOkPortrait() {
  return Response.json({
    hits: [{
      id: 789, pageURL: "https://pixabay.com/videos/test-789/", tags: "city, night",
      duration: 15, user: "pixabay-user",
      videos: {
        small: { url: "https://cdn.pixabay.com/small.mp4", width: 360, height: 640 },
        medium: { url: "https://cdn.pixabay.com/medium.mp4", width: 540, height: 960 },
        large: { url: "https://cdn.pixabay.com/large.mp4", width: 1080, height: 1920 }
      }
    }]
  });
}

async function callFeed(env, query, upstream) {
  const calls = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (input, init = {}) => {
    const u = new URL(typeof input === "string" ? input : input.url);
    calls.push(u.toString());
    return upstream(u, init);
  };
  try {
    const req = new Request(`https://worker.test/reels/feed?${query}`, { method: "GET" });
    const res = await worker.fetch(req, env, ctx);
    const body = await res.json().catch(() => ({}));
    return { res, body, calls };
  } finally {
    globalThis.fetch = originalFetch;
  }
}

test("Pexels success: portrait medium file, attribution, 24h cache header", async () => {
  const { res, body, calls } = await callFeed(
    { PEXELS_API_KEY: "fake-test-key" },
    "providers=pexels&topic=nature&page=1",
    (u) => {
      assert.equal(u.hostname, "api.pexels.com");
      assert.equal(u.searchParams.get("orientation"), "portrait");
      return pexelsOk();
    }
  );
  assert.equal(res.status, 200);
  assert.equal(body.provider, "pexels");
  assert.equal(body.items.length, 1);
  assert.equal(body.items[0].videoUrl, "https://videos.pexels.com/medium.mp4");
  assert.equal(body.items[0].pageUrl, "https://www.pexels.com/video/123/");
  assert.equal(body.items[0].attributionText, "Videos provided by Pexels");
  assert.equal(body.items[0].id, "123");
  assert.match(res.headers.get("Cache-Control") || "", /max-age=86400/);
  assert.equal(calls.length, 1, "one upstream call only");
});

test("Pexels 429 falls back to Pixabay in fallback order", async () => {
  const { res, body, calls } = await callFeed(
    { PEXELS_API_KEY: "fake-test-key", PIXABAY_API_KEY: "fake-test-key-2" },
    "providers=pexels,pixabay&topic=city&page=2",
    (u) => {
      if (u.hostname === "api.pexels.com") return new Response("slow down", { status: 429, headers: { "Retry-After": "30" } });
      if (u.hostname === "pixabay.com") return pixabayOkPortrait();
      throw new Error(`unexpected upstream ${u}`);
    }
  );
  assert.equal(res.status, 200);
  assert.equal(body.provider, "pixabay");
  assert.equal(body.items.length, 1);
  assert.equal(body.items[0].videoUrl, "https://cdn.pixabay.com/medium.mp4");
  assert.equal(body.items[0].attributionText, "Videos from Pixabay");
  assert.equal(body.attempted[0].provider, "pexels");
  assert.equal(body.attempted[0].status, 429);
  assert.equal(body.attempted[1].provider, "pixabay");
  assert.ok(calls.some(c => c.includes("pixabay.com")), "pixabay was tried after pexels 429");
});

test("Pixabay portrait filter drops landscape clips", async () => {
  const { body } = await callFeed(
    { PIXABAY_API_KEY: "fake-test-key" },
    "providers=pixabay&topic=food&page=1",
    () => pixabayOk() // stub clip is landscape (960x540 medium)
  );
  // Landscape-only result -> no usable items -> 502 with attempted info (honest empty).
  assert.equal(body.items.length, 0);
  assert.equal(body.attempted[0].provider, "pixabay");
});

test("Missing Pexels key: provider reports keySet=false, never called", async () => {
  const { res, body, calls } = await callFeed(
    {},
    "providers=pexels&topic=nature&page=1",
    () => { throw new Error("must not call upstream without a key"); }
  );
  assert.equal(res.status, 502);
  assert.equal(body.items.length, 0);
  assert.equal(body.attempted[0].keySet, false);
  assert.match(body.attempted[0].error, /PEXELS_API_KEY/);
  assert.equal(calls.length, 0);
});

test("Archive fallback with no keys: search + metadata, short mp4 only", async () => {
  const { res, body } = await callFeed(
    {},
    "providers=archive&topic=nature&page=1",
    (u) => {
      if (u.pathname === "/advancedsearch.php") {
        return Response.json({ response: { docs: [{ identifier: "test_film", title: "Test Film", creator: "Prelinger" }] } });
      }
      if (u.pathname === "/metadata/test_film") {
        return Response.json({ files: [
          { name: "test_film.mp4", length: "45", size: "1000" },
          { name: "test_film_long.mp4", length: "3600", size: "999999" }
        ] });
      }
      throw new Error(`unexpected upstream ${u}`);
    }
  );
  assert.equal(res.status, 200);
  assert.equal(body.provider, "archive");
  assert.equal(body.items.length, 1);
  assert.equal(body.items[0].videoUrl, "https://archive.org/download/test_film/test_film.mp4");
  assert.equal(body.items[0].durationSec, 45);
  assert.equal(body.items[0].pageUrl, "https://archive.org/details/test_film");
});

test("Disabled provider is never called (client only sends enabled ones)", async () => {
  const { body, calls } = await callFeed(
    { PEXELS_API_KEY: "fake-test-key" },
    "providers=coverr&topic=nature&page=1",
    () => { throw new Error("coverr must not be called without a key"); }
  );
  assert.equal(body.items.length, 0);
  assert.equal(body.attempted[0].provider, "coverr");
  assert.equal(body.attempted[0].keySet, false);
  assert.equal(calls.length, 0);
});
