# Storage v7.1 — মাল্টি-প্রোভাইডার রাউটার (Phase E)

**স্ট্যাটাস:** Worker-সাইড সম্পূর্ণ, CI টেস্টসহ। রিয়েল অ্যাকাউন্ট/কি ছাড়া লাইভ
প্রোভাইডারে টেস্ট হয়নি — নিচে "বাকি" দেখুন। রিয়েল ফোনে টেস্ট হয়নি।

## এক নজরে

```
Android --Firebase ID token--> Cloudflare Worker (convo-chat-storage)
                                   POST /storage/upload/v2
                                      |
                                   Router (weighted round-robin)
                                      |
              R2 (50) | B2 (30) | Cloudinary-ছবি (20) | Supabase-ছোট (10)
                                      |  fallback সর্বোচ্চ ৩ বার
                                      v
                           Firestore `files/{id}`:
                           provider, url, delete_token, sha256, size,
                           mime, expires_at, status, ...
```

- **আপলোড শুধু Worker দিয়ে।** Android কখনো প্রোভাইডারে সরাসরি যায় না;
  কি/secret কখনো অ্যাপে, গিটে, Firestore-এ বা চ্যাটে যায় না — শুধু
  Cloudflare Worker secret-এ (`wrangler secret put`)।
- **প্রাইমারি:** R2 (আগেই আছে) + Backblaze B2 (দ্বিতীয় S3, একই SigV4
  কোডপাথ) + Cloudinary (ছবি ≤10 MB / ভিডিও ≤100 MB, থাম্বনেইল সহ) +
  Supabase (ছোট ফাইল ≤50 MB, weight কম)।
- **Phase 2 (ঐচ্ছিক, ডিফল্ট OFF):** ImgBB (শুধু ছবি ≤32 MB) + Pixeldrain
  (বড় ফাইল ডাউনলোড-লিংক; ফ্রিতে hotlink চলে না, 60 দিন ডাউনলোড না হলে
  মেয়াদ শেষ)।
- **কখনো প্রাইমারি নয় (ডিফল্ট OFF, কোডে যোগ করাও যাবে না):** 0x0.st,
  file.io, transfer.sh, Telegraph, GoFile — মেয়াদোত্তীর্ণ/মৃত। Catbox
  ডিফল্ট OFF (বাণিজ্যিক ব্যবহারে অনুমতি + ডেটাসেন্টার IP ফিল্টার)।
  `validateProviderConfig` অজানা provider id প্রত্যাখ্যান করে।

## রাউটিং নিয়ম

| ফাইল | যায় |
|---|---|
| ছবি ≤10 MB | Cloudinary (থাম্বনেইল সহ) / R2 / B2 / Supabase — weight অনুযায়ী |
| ভিডিও ≤100 MB | Cloudinary / R2 / B2 |
| ভিডিও >100 MB, যেকোনো বড় ফাইল | R2 / B2 (S3 multipart-সদৃশ; single-shot Worker সীমা 95 MB — বড় ফাইলে chunked v1 এন্ডপয়েন্ট ব্যবহার করুন, routed chunked v2 এখনো বাকি) |
| ছোট ফাইল ≤50 MB | Supabase (weight 10 — 1 GB কোটা মাথায় রেখে কম) |
| বড় ফাইল ডাউনলোড-শেয়ার (ঐচ্ছিক) | Pixeldrain — শুধু ডাউনলোড পেজ লিংক, ইনলাইন প্রিভিউ নয় |

- **Weighted round-robin:** শুধু `enabled=true` ও `weight>0` প্রোভাইডারের
  মধ্যে; ডিফল্ট R2 50 / B2 30 / Cloudinary-ছবি 20 / Supabase 10।
- **ফলব্যাক:** 5xx/timeout/কোটা-শেষে পরের প্রোভাইডার, সর্বোচ্চ ৩ বার;
  4xx ভ্যালিডেশন/কনফিগ ভুলে ফলব্যাক নয়। সব ফেল করলে "আবার চেষ্টা
  করুন" + অ্যাডমিনকে `/storage/providers` দেখতে বলা হয়।
- **সার্কিট ব্রেকার:** পরপর ৫ বার ফেল → ১৫ মিনিট বাদ, তারপর half-open
  প্রোব। খোলা ব্রেকার ট্রেইলে `skipped: true` হিসেবে দেখায়।
- **রিট্রাই:** 429-এ `Retry-After` মানা হয় (সেকেন্ড বা HTTP-date);
  5xx-এ exponential backoff; 4xx (429 ছাড়া) fail-fast।
- **মেয়াদ ব্যবস্থাপনা:** `expires_at` থাকা ফাইলে মেয়াদের ৪৮ ঘণ্টা আগে
  cron (`0 3 * * *`, `wrangler-storage.toml` `[triggers]`) R2-তে মিরর
  করে URL বদলে দেয়; পুরনো URL রেকর্ডে `previousUrl` হিসেবে থাকে।

## এন্ডপয়েন্ট (নতুন)

| এন্ডপয়েন্ট | কে | কী করে |
|---|---|---|
| `POST /storage/upload/v2?kind=&filename=` | যেকোনো লগইন ইউজার | রাউটেড আপলোড; ফেরত: `provider, url, key, deleteRef, sha256, size, mime, expiresAt, thumbnailUrl?, attempts[], recordId, recordSaved` |
| `GET /storage/providers` | লগইন ইউজার | প্রোভাইডার স্ট্যাটাস — শুধু boolean/config, সিক্রেটের মান কখনো নয় |
| `GET /admin/storage/providers` | অ্যাডমিন | লাইভ কনফিগ |
| `PUT /admin/storage/providers` | অ্যাডমিন | কনফিগ বদল; সিক্রেট-জাতীয় কিছু থাকলে 400 |
| `POST /storage/mirror` | অ্যাডমিন বা `MIRROR_CRON_SECRET` | মেয়াদোত্তীর্ণ-ঘনিষ্ঠ ফাইল মিরর |
| `GET /health` | সবাই | আগের health + `storageRouter` সারাংশ |

পুরনো v1 রুট (`/storage/upload`, chunked `/storage/upload/*`,
`/storage/delete`, `/admin/storage/test`) অপরিবর্তিত — বান্ডেলে legacy
হিসেবে delegate হয়। `kind=update` (APK) আগের মতোই অ্যাডমিন-অনলি।

## ফাইল কাঠামো (Worker মডিউল ভাঙার শুরু)

```
workers/storage/
  entry.js              নতুন রুট + health মার্জ + cron scheduled()
  legacy.js             আগের firechat-storage-worker.js (অপরিবর্তিত)
  config.js             ডিফল্ট প্রোভাইডার টেবিল, eligibility, weighted pick,
                        অ্যাডমিন স্কিমা ভ্যালিডেশন
  router.js             round-robin + fallback + circuit breaker + mirror
  providers.js          R2/B2 (S3), Cloudinary, Supabase, ImgBB, Pixeldrain, Catbox
  s3.js                 AWS SigV4 PUT (R2/B2 শেয়ার করে)
  retry.js              Retry-After-সহ fetch, TTL ক্যাশ
  firestore-records.js  Firestore `files` রেকর্ড (লেখা/পড়া/মেয়াদোত্তীর্ণ তালিকা)
tools/build-storage-worker.mjs   esbuild দিয়ে বান্ডেল -> firechat-storage-worker.js
firechat-storage-worker.js       GENERATED — হাতে এডিট নয়; কমিটেড থাকে
```

বিল্ড: `node tools/build-storage-worker.mjs` (esbuild npx দিয়ে আসে)।
টেস্ট: `node test-firechat-storage-worker.mjs` (আগের v1 টেস্ট, অপরিবর্তিত)
+ `node test-storage-router.mjs` (নতুন: রাউটিং, weight, ফলব্যাক,
সার্কিট ব্রেকার, Retry-After, SigV4, Cloudinary সাইনিং, v2 আপলোড,
অ্যাডমিন গার্ড, মিরর — সব mocked upstream দিয়ে)। CI-তে `storage-worker`
জব বান্ডেল rebuild করে stale হলে ফেল করে, তারপর দুটো টেস্ট চালায়।

## সেটআপ (অ্যাডমিন/ডেভেলপার)

```bash
# 1. Worker secret বসান (মান কখনো গিটে/চ্যাটে নয়):
npx wrangler secret put R2_S3_ACCESS_KEY_ID --config wrangler-storage.toml
npx wrangler secret put R2_S3_SECRET_ACCESS_KEY --config wrangler-storage.toml
# + R2_BUCKET / R2_ENDPOINT / R2_PUBLIC_BASE_URL (ঐচ্ছিক) — এগুলো secret নয়,
#   তবে endpoint/bucket নামও Firestore-এ রাখা হয় না; env-এই থাকে।
# B2 ও Cloudinary-র জন্য একইভাবে (নামের তালিকা wrangler-storage.toml-এ)।

# 2. ডেপ্লয়:
npx wrangler deploy --config wrangler-storage.toml

# 3. অ্যাডমিন কনফিগ (Firestore app_config/storage_providers):
#    PUT /admin/storage/providers — শুধু enabled/weight/priority/kinds/
#    max_file_bytes; সিক্রেটের নামও এখানে নয়, শুধু wrangler secret-এ।
#    অ্যাডমিন UI এখনো বাকি — আপাতত curl/অ্যাডমিন টোকেন দিয়ে।
```

কনফিগ ৬০ সেকেন্ড in-memory ক্যাশে থাকে; PUT করলে ক্যাশ clear হয়।
Firestore ডক না থাকলে ডিফল্ট টেবিল ব্যবহৃত হয়।

## সার্ভার দ্রুত করা (এই Phase-এ যা হয়েছে)

- প্রোভাইডার কনফিগ ৬০s TTL ক্যাশ (প্রতি আপলোডে Firestore read নয়)।
- 429-এ `Retry-After` মানা + exponential backoff (আগে ছিল না)।
- Worker কোড মডিউলে ভাঙার শুরু: `workers/storage/*` (উপরে দেখুন);
  `cloudflare-worker.js` (FCM/কল) এখনো এক ফাইল — পরের ধাপে একইভাবে
  ভাঙতে হবে। রিলস প্যারালাল ফেচ Phase C-র কাজ, এখানে নয়।
- JWKS/Google টোকেন ক্যাশ আগের মতোই আছে (legacy)।

## বাকি (সত্যি করে)

1. **অ্যাকাউন্ট/কি লাগবে (ইউজারের):** Backblaze B2 অ্যাকাউন্ট + application
   key, Cloudinary অ্যাকাউন্ট (cloud name/api key/secret); ঐচ্ছিকভাবে
   ImgBB key, Pixeldrain key। এগুলো ছাড়া রাউটার শুধু R2 + Supabase-এ
   চলবে (ডিফল্টে B2/Cloudinary `secretsConfigured: false` দেখাবে)।
2. **লাইভ টেস্ট হয়নি:** R2/B2/Cloudinary-তে আসল আপলোড, আসল
   Pixeldrain মেয়াদ (60 দিন — বিরোধ 90/120 দিনের সাথে), ImgBB
   "আনলিমিটেড" দাবি — সবই mocked টেস্ট; প্রোডাকশনে যাওয়ার আগে ছোট
   ফাইল দিয়ে প্রতিটা প্রোভাইডারে হাতে-কলমে যাচাই লাগবে।
3. **অ্যাডমিন কনফিগ UI বাকি:** `AdminControlCenterScreen`-এ
   "Unified app storage"-এর পাশে প্রোভাইডার টগল/weight সেকশন যোগ
   করতে হবে (API তৈরি, UI নয়)।
4. **Android v2 adoption বাকি:** অ্যাপ এখনো v1
   (`/storage/upload` + chunked) ব্যবহার করে — `ResumableUpload`/
   `ChatViewModel`-এ `/storage/upload/v2` ব্যবহার + `attempts`/
   `provider` দেখানো বাকি। v2 single-shot 95 MB; routed chunked
   আপলোড (বড় ফাইলে রাউটার) এখনো বাকি।
5. **ডেপ্লয় হয়নি:** Worker ডেপ্লয় করতে `CLOUDFLARE_API_TOKEN`
   (বা হাতে `wrangler deploy`) লাগবে; এই Phase-এ শুধু কোড + টেস্ট।
6. **রিলস প্যারালাল ফেচ / `cloudflare-worker.js` মডিউল ভাঙা** — পরের
   Phase-এর কাজ; এখানে শুধু স্টোরেজ Worker ভাঙা হয়েছে।
