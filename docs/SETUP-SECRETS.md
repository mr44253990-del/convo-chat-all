# SETUP-SECRETS — গোপন তথ্য সেটআপ (Convo Chat v7.0)

> **এই ফাইলগুলো কখনো Git-এ commit করবেন না।**
> **Never commit these files to Git.**

## 1. `app/google-services.json` — Firebase কনফিগ

- এই ফাইলটি **Firebase Console** থেকে ডাউনলোড করতে হয় (Project settings → Your apps → Android app `com.ebchat` → `google-services.json` ডাউনলোড করে `app/` ফোল্ডারে রাখুন)।
- অথবা CI-তে এটি একটি **secret** হিসেবে রাখুন, build-এর সময় `app/google-services.json` হিসেবে লিখে নিন।
- ফাইলটি `.gitignore`-এ আছে — ভুল করেও commit হবে না। ফাইল ছাড়া অ্যাপ build হবে না, তাই নতুন মেশিনে প্রথমে এটা নিন।

- Download it from the **Firebase Console** (Project settings → Your apps → Android app `com.ebchat` → `google-services.json`, place it in `app/`).
- Or keep it as a **CI secret** and write it to `app/google-services.json` during the build.
- It is in `.gitignore` and must never be committed. The app will not build without it.

## 2. Admin — Custom Claim (ইমেইল দিয়ে নয়)

- Admin কখনো ইমেইল দিয়ে চেনা হয় না। Admin হলো Firebase Auth-এর **Custom Claim** `admin: true`, যা শুধুমাত্র **server-side** (Firebase Admin SDK / Cloud Function) দিয়ে সেট করা যায়।
- Claim সেট করতে Firebase Admin SDK দিয়ে: `setCustomUserClaims(uid, { admin: true })`, তারপর ওই ব্যবহারকারীকে আবার sign-in করতে হবে (নতুন ID token-এ claim আসবে)।
- পুরনো hardcoded admin ইমেইল v7.0-তে সম্পূর্ণ তুলে দেওয়া হয়েছে — কোডে, Firestore rules-এ, RTDB rules-এ বা Worker-এ কোথাও ইমেইল দিয়ে admin চেনা হয় না।

- Admin is never identified by e-mail. Admin is the Firebase Auth **Custom Claim** `admin: true`, set only **server-side** (Firebase Admin SDK / Cloud Function): `setCustomUserClaims(uid, { admin: true })`; the user must sign in again so the new ID token carries the claim.
- The old hardcoded admin e-mail was fully removed in v7.0 — no code, Firestore rule, RTDB rule, or Worker checks admin by e-mail anymore.

## 3. পুরনো Service Account key ঘোরান (Rotate old keys)

- v6.x-এ ব্যবহৃত কোনো service-account key (JSON) যদি কখনো repo-তে, চ্যাটে বা স্ক্রিনশটে চলে গিয়ে থাকে, তাহলে Firebase Console → Project settings → Service accounts থেকে সেটি **revoke** করে নতুন key নিন।
- `service-account*.json` এবং `.env` — দুটোই `.gitignore`-এ আছে।

- If any service-account key from v6.x ever reached the repo, a chat, or a screenshot, **revoke** it in Firebase Console → Project settings → Service accounts and create a new one.
- `service-account*.json` and `.env` are both in `.gitignore`.

## 4. পুরনো Pages সাইট মুছে ফেলুন (Manual step — কোড দিয়ে হয় না)

- ওয়েব ভার্সন v7.0-তে সম্পূর্ণ তুলে দেওয়া হয়েছে। Cloudflare Dashboard → **Workers & Pages** → `convo-chat-companion` Pages project-টি **Delete** করুন।
- API Worker (`convo-chat-companion.mr4425390.workers.dev`) মুছবেন না — Android অ্যাপ এখনো push / AI / admin API-র জন্য ওই Worker ব্যবহার করে।

- The web version was fully removed in v7.0. In the Cloudflare Dashboard → **Workers & Pages**, **Delete** the `convo-chat-companion` Pages project.
- Do NOT delete the API Worker (`convo-chat-companion.mr4425390.workers.dev`) — the Android app still uses it for push / AI / admin APIs.

## 5. Release keystore

- Release signing key (`.jks`) কখনো repo-তে রাখবেন না — `*.jks` `.gitignore`-এ আছে। CI secret হিসেবে রাখুন।
- Never keep the release signing key (`.jks`) in the repo — `*.jks` is in `.gitignore`. Store it as a CI secret.
