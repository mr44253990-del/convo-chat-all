# SETUP-SECRETS — গোপন তথ্য সেটআপ (Convo Chat v7.0)

> **এই ফাইলগুলো কখনো Git-এ commit করবেন না।**
> **Never commit these files to Git.**

## 1. `app/google-services.json` — Firebase কনফিগ

- এই ফাইলটি **Firebase Console** থেকে ডাউনলোড করতে হয় (Project settings → Your apps → Android app `com.ebchat` → `google-services.json` ডাউনলোড করে `app/` ফোল্ডারে রাখুন)।
- অথবা CI-তে এটি একটি **secret** হিসেবে রাখুন, build-এর সময় `app/google-services.json` হিসেবে লিখে নিন।
- ⚠️ **বর্তমান অবস্থা (v7.2):** মালিক 2026-12-02-এ এই ফাইলটি নিজে repo-তে commit করেছেন (upstream `2f4144c`), তাই এখন checkout-এই ফাইলটি থাকে এবং `GOOGLE_SERVICES_JSON` secret না থাকলেও build-এ Firebase config পাওয়া যায়। আদর্শভাবে এই ফাইলে কোনো secret থাকে না, কিন্তু ভবিষ্যতে নতুন key/ফাইল এলে আবার secret পথে যাওয়াই নিরাপদ।

- Download it from the **Firebase Console** (Project settings → Your apps → Android app `com.ebchat` → `google-services.json`, place it in `app/`).
- Or keep it as a **CI secret** and write it to `app/google-services.json` during the build.
- ⚠️ **Current state (v7.2):** the owner committed this file to the repo himself on 2026-12-02 (upstream `2f4144c`), so checkout now includes it and the build gets Firebase config even without the `GOOGLE_SERVICES_JSON` secret. Ideally this file holds no secret; if a new key/file arrives later, prefer the secret path again.

## 2. Admin — Custom Claim (preferred) + owner e-mail fallback

- Admin-এর **পছন্দের পথ** হলো Firebase Auth-এর **Custom Claim** `admin: true`, যা শুধুমাত্র **server-side** (Firebase Admin SDK / Cloud Function) দিয়ে সেট করা যায়।
- Claim সেট করতে Firebase Admin SDK দিয়ে: `setCustomUserClaims(uid, { admin: true })`, তারপর ওই ব্যবহারকারীকে আবার sign-in করতে হবে (নতুন ID token-এ claim আসবে) — logout/login ছাড়া নতুন claim কাজ করবে না।
- **Fallback:** অ্যাপের মালিক `mr4425390@gmail.com` সবসময় admin — এই ইমেইলে sign-in করলেই admin, claim থাকুক বা না থাকুক। v7.2-তে মালিকের অনুরোধে এই পুরনো পথটি ফিরিয়ে আনা হয়েছে, যাতে claim কখনো সেট না হলেও মালিকের admin access না হারায়। Claim-ই এখনো server-side-এর পছন্দের পথ; ইমেইল শুধু মালিকের জন্য legacy fallback।
- Admin চেনা হয় `AdminAccess.kt`-তে, Firestore rules (`firestore.rules`-এর `isAdmin()`), এবং RTDB rules (`database.rules.json`)-এ — তিন জায়গাতেই claim **অথবা** owner ইমেইল।

- The **preferred** admin path is the Firebase Auth **Custom Claim** `admin: true`, set only **server-side** (Firebase Admin SDK / Cloud Function): `setCustomUserClaims(uid, { admin: true })`; the user must sign out and sign in again so the new ID token carries the claim — logout/login is still required after any claim change.
- **Fallback:** the app owner `mr4425390@gmail.com` is always admin — signing in with that e-mail grants admin with or without the claim. This legacy path was restored in v7.2 at the owner's request so owner admin access never depends on a claim being set. The claim remains the preferred server-side path; e-mail is only a fallback for the owner.
- Admin is checked in `AdminAccess.kt`, Firestore rules (`isAdmin()` in `firestore.rules`), and RTDB rules (`database.rules.json`) — in all three, claim **or** owner e-mail.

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
