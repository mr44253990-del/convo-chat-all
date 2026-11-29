# Phase B (v7.1) — অ্যাডমিন মেসেজিং + স্টোরি + চ্যাট/শেয়ার স্ক্রিন + গ্লিচ হান্ট

**ব্রাঞ্চ:** `feature/v7.1-admin-story` (অরিজিনাল রেপো `convo-chat-all`, বেস `convo-chat-v7/main` @ `a450326`)
**প্ল্যান:** `convo-chat-v71-deep-research-plan.md` §৩, §৫, §৬, §৯, §১১ Phase B/D
**কমিট:** `039ab4a` (Phase B) + `03b520a`, `765b402`, `3ac71e4` (কম্পাইল ফিক্স) — HEAD `3ac71e4`
**Actions (গ্রিন):** run [46258791451](https://github.com/mr44253990-del/convo-chat-all/actions/runs/46258791451) — Validate ✓, presence Edge Function tests ✓, release-arm64 ✓ (৩টি কম্পাইল ফিক্সের পর; প্রথম রানে `ChatWindowInsets`/`IncomingShareHub`/`PostGallery` ইমপোর্ট ভুল ছিল)
**APK (debug-signed প্রিভিউ — keystore সিক্রেট নেই বলে):** [Convo-Chat-v7.0.0-arm64-v8a-release.apk](https://github.com/mr44253990-del/convo-chat-all/actions/runs/46258791451) (Actions artifact `Convo-Chat-v7.0.0-arm64-v8a-release`, ৪৯,৬৪৬,৯৪১ বাইট ≈ ৪৭.৩ MB) — SHA-256: `43467df7a61cc320cafb75e686ee9f4702f4fdb3469f2a1b2ded9e6a934e7636` (CI-র `.sha256` ফাইল ও লোকাল `sha256sum` মিলেছে)

## যা করা হয়েছে

### ১. অ্যাডমিন মেসেজিং (§৩)
- `AdminMessagingGate` (`ui/AdminMessaging.kt`): `shouldBypassRequest(senderAdmin, recipientAdmin)` — অ্যাডমিন→যে কেউ, যে কেউ→অ্যাডমিন: রিকোয়েস্ট ছাড়া; নন-অ্যাডমিন→নন-অ্যাডমিন অচেনা: আগের request ফ্লো অপরিবর্তিত।
- অ্যাডমিন চেনা হয় শুধু Custom Claim (`admin: true`, `AdminAccess`) দিয়ে নিজের ক্ষেত্রে, আর অন্য ইউজারের ক্ষেত্রে অ্যাডমিন-নিয়ন্ত্রিত `users/{uid}.role == "admin"` ফিল্ড দিয়ে — ইমেইল দিয়ে নয়।
- `ChatViewModel.sendMessage`: বাইপাস হলে request ডক বানায় না, সরাসরি পাঠায়। `startCall`: বাইপাস হলে pending ব্লক করে না।
- `ChatScreen`: অ্যাডমিন চ্যাটে "Message request pending" ব্লক দেখায় না, কম্পোজার/কল লক হয় না (`conversationAccepted` বাইপাস ধরে)।
- `UserProfileScreen`: অ্যাডমিনের প্রোফাইলে "Send message request"-এর বদলে "Message admin" বোতাম।
- স্প্যাম/রেট-লিমিট: `AdminMessageRateLimiter` — অ্যাডমিন→অচেনা প্রথম মেসেজ মিনিটে সর্বোচ্চ ১০টি; বেশি হলে Toast দিয়ে আটকায়। প্রতিষ্ঠিত চ্যাটের রিপ্লাই কখনো লিমিট হয় না। Bulk/broadcast আলাদা ফিচার, এখানে নেই।
- Rules: RTDB `database.rules.json`-এ `admins/{uid}` মিরর নোড — পড়তে পারে যেকোনো সাইন-ইন ইউজার, লিখতে পারে শুধু `auth.token.admin == true` (মান শুধু `true`)। Firestore `firestore.rules`-এ `message_requests`-এর পাশে বাইপাস নীতি ডকুমেন্ট করা হয়েছে (বাইপাসে request ডকই বানানো হয় না বলে ওই rule বদলাতে হয়নি)।

### ২. স্টোরি (§৫)
- `Story` মডেলে `audioProvider` যোগ; `uploadStory` গানের নাম/শিল্পী/প্রোভাইডার সেভ করে। **বাগ ফিক্স:** Firestore থেকে স্টোরি পড়ার সময় `audioUrl/audioTitle/audioArtist` ফেলে দেওয়া হতো — গান প্রতিবার রিলোডে হারিয়ে যেত; এখন পার্স করা হয়।
- Room `cached_stories`-এ অডিও কলাম + `MIGRATION_14_15` (DB version 14 → 15), যাতে ক্যাশ করা স্টোরিতেও গান থাকে।
- রিং লজিক (`StoryRing`, `StoriesHorizontalSection`): না-দেখা = রঙিন গ্রেডিয়েন্ট রিং → ট্যাপে সরাসরি ভিউয়ার; দেখা = ধূসর/পাতলা রিং → ট্যাপে প্রোফাইল/মেসেজ স্ক্রিন; নিজের স্টোরি = "+" ব্যাজ + "Your story"; মেয়াদ শেষ (১২ ঘণ্টা) হলে রিংও শেষ (লোডার আগেই মুছে দেয়)।
- নোট একই লজিক মানে (`NotesStrip`): না-দেখা = রঙিন মুড রিং → ট্যাপে নোট ডায়ালগ; দেখা = ধূসর স্থির রিং → ট্যাপে সরাসরি চ্যাট। দেখা-স্টেট শুধু এই ফোনে থাকে (SharedPreferences), নোট ডকে নয়।
- ভিউয়ার (`FullScreenStoryViewer`): অ্যানিমেটেড প্রোগ্রেস বার (ছবি/টেক্সট ৫ সেকেন্ড, ভিডিওতে ৩০ সেকেন্ড ক্যাপ + completion-এ এগোয়), ট্যাপ→পরের/আগের, হোল্ড→পজ, সোয়াইপ ডাউন→বন্ধ, গানের চিপ (গান থাকলেই দেখায়) + ট্যাপে ডিটেইলস ডায়ালগ (নাম/শিল্পী/প্রোভাইডার + একই গানের অন্য স্টোরিতে জাম্প)।

### ৩. চ্যাট স্ক্রিন + শেয়ার স্ক্রিন (§৬)
- চ্যাট হেডার এখন শেয়ার্ড `FrostedTopBar` (নাম + অনলাইন + কল + মেনু), স্ট্যাটাস-বার ইনসেটসহ।
- `IncomingShareHub`: প্রিভিউ কার্ড (ছবির থাম্বনেইল / ভিডিও / ফাইল / টেক্সট), ফ্রেন্ড-অনলি পিকার + সার্চ, একাধিক চ্যাটে পাঠানোর চেকলিস্ট, "Sent to N chats" কনফার্মেশন + Done। `ForwardSheet` আগেই মাল্টি-সিলেক্ট + প্রিভিউ + কলারে "Forwarded…" Toast দিত — ওটা অপরিবর্তিত।
- বাবল `GlassCard`-এ মোড়ানো হয়নি: গ্রুপড-বাবল শেপ/থিম প্যালেট (`ChatAppearance`) ভেঙে যেত। হেডার + শেয়ার্ড কম্পোজার + মেনু দিয়ে Glass ধারাবাহিকতা আনা হয়েছে; বাবল রিওয়ার্ক বাকি থাকলে আলাদা টাস্ক হিসেবে করতে হবে।

### ৪. গ্লিচ হান্ট (§৯)
- **পিঞ্চ-জুম প্যান** (`PostGallery`, `ZoomPan`): একটাই gesture ডিটেক্টর — দুই আঙুলে শুধু জুম (প্যান নয়), এক আঙুলে প্যান শুধু জুমের পরে; প্যান জুম করা ছবির সীমায় clamp হয়, ছবি স্ক্রিনের বাইরে যেতে পারে না; scale 1-এ সোয়াইপ ছবি বদলায়।
- **কীবোর্ড** (`ChatWindowInsets`, `AdaptiveChatImage`): সব কম্পোজার এখন একটাই `composerPadding()` (nav-bar ∪ IME) ব্যবহার করে — Chat + Assistant। `KeyboardModeStack` একমাত্র window-mode মালিক; restore-এর জটিল মাস্ক-গণিত সরিয়ে ঠিক মোড ফেরত দেওয়া হয়।
- **প্রোফাইল মেনু** (`OpaqueDropdownMenu`): opaque surface, ২৬০dp, নিজস্ব স্ক্রল, ন্যাভিগেশন-বার safe area — সেটিংসের দুই মেনু + চ্যাটের টপ মেনুতে বসানো।
- **নোটিফিকেশন ডিডুপ** (`NotificationDedup` + `MyFirebaseMessagingService` + Worker): প্রতিটা পুশে স্থির `eventId` (মেসেজ/কল id; রিট্রাইতে একই id), ফোনে ১০ মিনিটের উইন্ডোতে ডিডুপ; কী-তে টাইপ থাকে বলে incoming_call আর call_cancelled গুলিয়ে যায় না। খোলা চ্যাট সাপ্রেশন/মিউট/কোয়াইট-আওয়ার আগের মতোই আছে।

## টেস্ট
- `app/src/test/java/com/ebchat/PhaseBTest.kt` — JVM ইউনিট টেস্ট (CI-তে `testDebugUnitTest` ছাড়া আলাদা করে চলে না, দেখুন CI নোট): অ্যাডমিন গেটের ৩টি কেস + রেট-লিমিট + রিং state + জুম clamp + ডিডুপ। **CI-র `validate` জব শুধু `compileReleaseKotlin` চালায় — `testDebugUnitTest` CI-তে নেই (Phase A-র স্কোপ), তাই এই টেস্টগুলো লোকালে/CI-তে আলাদা করে চালাতে হবে।**
- Rules টেস্ট (এমুলেটর ছাড়া যাচাই হয়নি — হাতে চালাতে হবে):
  1. নন-অ্যাডমিন → অ্যাডমিন: অ্যাপে সরাসরি মেসেজ যায়, `message_requests`-এ ডক বানায় না।
  2. অ্যাডমিন → অচেনা ইউজার: রিকোয়েস্ট ছাড়া মেসেজ যায়; মিনিটে ১১তম নতুন-মানুষের মেসেজ আটকায়।
  3. নন-অ্যাডমিন → নন-অ্যাডমিন অচেনা: request ডক বানায়, "Message request pending" দেখায়, accept না হওয়া পর্যন্ত মেসেজ/কল যায় না।

## অ্যাডমিন সেটআপ (ইউজারের/অ্যাডমিনের কাজ — কোডে নয়)
অ্যাডমিন বানাতে তিনটে জায়গা একসাথে করতে হবে, নইলে বাইপাস কাজ করবে না:
1. Firebase Auth Custom Claim `admin: true` (Admin SDK / Worker দিয়ে)।
2. Firestore `users/{uid}.role = "admin"` (শুধু অ্যাডমিনই লিখতে পারে)।
3. RTDB `admins/{uid} = true` (শুধু claim-ধারী লিখতে পারে)।

## যা বাকি / যাচাই হয়নি
- **রিয়েল ফোনে টেস্ট হয়নি** (Infinix-সহ কোনো ফোনে নয়) — CI গ্রিন মানেই ফোনে চলে, এটা দাবি করা যাবে না।
- `RELEASE_KEYSTORE_BASE64` সিক্রেট `convo-chat-all`-এ দেখা যায়নি (`gh secret list` খালি) — CI সম্ভবত debug-signed প্রিভিউ APK বানাবে; পুরনো সিগনেচার যাচাই Phase A-র স্কোপ।
- Firebase rules এমুলেটরে চালানো হয়নি — উপরের ৩টি কেস হাতে যাচাই করতে হবে।
- IncomingShareHub-এ একাধিক চ্যাটে ফাইল শেয়ার করলে প্রতি চ্যাটে আলাদা আপলোড হয় (আগের আচরণই); একবার আপলোড করে সব চ্যাটে পাঠানো আলাদা অপটিমাইজেশন।
- স্টোরি ভিউয়ারে ভিডিওর প্রোগ্রেস ৩০ সেকেন্ড ক্যাপে চলে (আসল duration নয়)।
- মেসেজ বাবল `GlassCard` রিওয়ার্ক করা হয়নি (উপরে দেখুন)।
- "Screenshot on = crash" আর গ্রুপ-কল হোস্ট ঘাটতি (§৯-এর বাকি দুটো) এই ফেজের স্কোপের বাইরে — CrashGuard লগ/কল-হেলথ ছাড়া ঠিক করা যায় না।
