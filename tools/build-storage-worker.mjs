#!/usr/bin/env node
/**
 * Build the deployable storage Worker from the modular sources.
 *
 *   node tools/build-storage-worker.mjs
 *
 * Bundles workers/storage/entry.js (+ legacy.js, config, router,
 * providers, s3, retry, firestore-records) into the single self-contained
 * ESM file `firechat-storage-worker.js` that wrangler-storage.toml deploys
 * and that test-firechat-storage-worker.mjs imports. The built file must
 * stay committed so `wrangler deploy` works without a build step.
 *
 * Uses esbuild (fetched via npx on first run; pinned version below).
 * Never writes secrets: the bundle contains only secret NAMES.
 */
import { execSync } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const entry = join(root, "workers", "storage", "entry.js");
const out = join(root, "firechat-storage-worker.js");
const ESBUILD_VERSION = "0.28.2";

const banner = [
  "/**",
  " * GENERATED FILE — do not edit by hand.",
  " * Source: workers/storage/entry.js + workers/storage/*.js (+ legacy.js).",
  " * Rebuild with: node tools/build-storage-worker.mjs",
  " * Secrets are never in this file — only Worker-secret NAMES (see docs/STORAGE-V71.md).",
  " */"
].join("\n");

execSync(
  `npx --yes esbuild@${ESBUILD_VERSION} ${JSON.stringify(entry)} --bundle --format=esm --platform=neutral --outfile=${JSON.stringify(out)}`,
  { cwd: root, stdio: "inherit" }
);

// Prepend the banner ourselves (esbuild --banner escapes newlines).
const bundled = readFileSync(out, "utf8");
writeFileSync(out, `${banner}\n\n${bundled}`);

// esbuild puts the banner before the bundled code; verify the result.
execSync(`node --check ${JSON.stringify(out)}`, { cwd: root, stdio: "inherit" });
const built = readFileSync(out, "utf8");
if (!built.includes("GENERATED FILE")) throw new Error("Build banner missing from firechat-storage-worker.js");
if (/R2_S3_SECRET_ACCESS_KEY["'\s]*[:=]["'][A-Za-z0-9]/i.test(built)) {
  throw new Error("Refusing to write a bundle that looks like it contains a secret value");
}
console.log(`Built ${out} (${built.length} bytes) from workers/storage/*.js`);
