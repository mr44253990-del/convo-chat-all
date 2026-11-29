# Convo Chat v7.1 — Phase F: লগইন / হোম / স্মুথনেস / প্রিমিয়াম

**ব্রাঞ্চ:** `feature/v7.1-login-home-premium` (বেস: v7 কমিট `a450326`, অরিজিনাল রেপো `convo-chat-all`)
**প্ল্যান:** `convo-chat-v71-deep-research-plan.md` §৮, §১০, §১১ Phase F

## কী করা হয়েছে

### ১. লগইন স্ক্রিন (§৮.১) — `ui/AuthScreen.kt`, `ui/PhoneAuthUi.kt`, `ui/Motion.kt`
- **Google প্রথমে:** একটাই বড় Google বোতাম (৫৬ dp, সাদা) স্ক্রিনের উপরে; তার নিচে ছোট "Email / Phone" লিংক (অ্যাডমিন যে মেথড চালু রেখেছে সেটাই দেখায়)। আগের কার্ডের ভেতরের দুটো ডুপ্লিকেট Google বোতাম সরানো হয়েছে।
- **Placeholder কি:** `google_web_client_id` এখনো placeholder থাকলে Google বোতাম disabled + ইনলাইন কারণ লেখা থাকে ("admin needs to add the Google web client ID…") — Toast-এর উপর নির্ভর নয়। `requestGoogleCredential`-এর `require` ফলব্যাক হিসেবে আছে।
- **OTP:** রিসেন্ড ৬০ সেকেন্ড কাউন্টডাউন + পেস্ট শর্টকাট আগেই ছিল; নতুন: ভুল কোডে ফিল্ড খালি হয়ে যায় (আবার টাইপ করতে সুবিধা) এবং ভুল কোডের মেসেজ আগেই পরিষ্কার ছিল ("Wrong code. Check the SMS and try again.")।
- **অ্যানিমেশন ≤ ১ সেকেন্ড:** এন্ট্রান্স ৪২০/৪৬০ ms, ট্যাব পিল ৩৬০ ms — সব ১ সেকেন্ডের নিচে। **Reduced motion** (`ui/Motion.kt`: `ANIMATOR_DURATION_SCALE == 0` পড়ে) চালু থাকলে এন্ট্রান্স snap হয়, aurora/orb/CTA গ্লো স্থির রঙে থাকে।
- **কীবোর্ড:** ফর্মের স্ক্রল Column-এ `.imePadding()` যোগ — কীবোর্ড খুললে ফর্ম কীবোর্ডের উপরে স্ক্রল হয়।
- **Firebase Unconfigured ব্যানার + অফলাইন মোড** আগেই ছিল, অপরিবর্তিত।

### ২. হোম স্ক্রিন (§৮.২) — `ui/HomeScreen.kt`
- ফোল্ডার ট্যাব (All / Unread / Personal / Groups / Archived), স্টোরি/নোট রিং স্ট্রিপ, পিনড সার্চ, টুলস ফানেল মেনু, স্ক্রলে হেডার গুটিয়ে যাওয়া — আগেই ছিল, অপরিবর্তিত।
- **নতুন: চ্যাট রো সোয়াইপ** — ডানে সোয়াইপ = Pin/Unpin (নীল), বামে সোয়াইপ = Archive/Unarchive (বেগুনি); অ্যাকশন চলে আর রো আগের জায়গায় ফিরে আসে। Mute লং-প্রেস মেনুতেই আছে। লিস্ট-লেভেলের পুরনো "সোয়াইপে ফিল্টার বদলানো" জেসচার সরানো হয়েছে — কারণ সেটা রো-সোয়াইপের সাথে সংঘর্ষ করত; ফিল্টার এখন ফোল্ডার ট্যাব দিয়ে বদলাতে হয়।
- **নতুন: অ্যানিমেটেড প্রিমিয়াম রিং** — Premium-সক্রিয় ইউজারের অ্যাভাটারে সোনালি/গোলাপি/বেগুনি অ্যানিমেটেড রিং (`ui/PremiumFeatures.kt`); স্টোরি রিং থাকলে সেটাই প্রাধান্য পায়; reduced motion-এ স্থির সোনালি রিং।
- চ্যাট রোতে stable keys (`key = { it.uid }`) আগেই ছিল।

### ৩. স্মুথনেস (§৮.৩)
- Lazy list stable keys ✓, Coil ক্যাশ ✓ (memory ১৫%, disk ১০%) — এবার `MainActivity`-তে Coil সেটআপ `runCatching`-এ মোড়া (লঞ্চে কাস্টম লোডার ফেল করলে ডিফল্ট লোডার চলবে, ক্র্যাশ নয়)।
- ExoPlayer pool সর্বোচ্চ ২ — এই ব্রাঞ্চে Reels স্ক্রিন নেই (Phase C-র ব্রাঞ্চে আছে), তাই এখানে যাচাই/বদল করা হয়নি।
- ভারী কাজ main thread-এ নয় — নতুন কোডে কোনো main-thread ব্লকিং কাজ যোগ করা হয়নি (Firestore/IO কল আগের মতোই ব্যাকগ্রাউন্ডে)।
- **মাপা হয়নি:** কোল্ড স্টার্ট / স্ক্রল FPS রিয়েল ফোন ছাড়া মাপা যায় না — কোনো সংখ্যা দাবি করা হচ্ছে না। Baseline Profile / R8 এই ফেজে ছোঁয়া হয়নি।

### ৪. প্রিমিয়াম (§৮.৪) — `ui/PremiumScreen.kt`, `ui/PremiumFeatures.kt`, `data/Models.kt`, `ui/ChatViewModel.kt`, `ui/UserProfileScreen.kt`
- **প্রিমিয়াম পেজ ১ স্ক্রিনে:** নতুন "এক নজরে" কার্ড — কী পাবে + দাম (৳, BDT, `FlagshipConfig` থেকে) + ১৪ দিনের ফ্রি ট্রায়াল — হিরোর ঠিক নিচে।
- **ট্রায়াল কার্ড:** ট্রায়াল চলছে (আর কত দিন), ট্রায়াল শেষ, নাকি সাইনআপে আপনা-আপনি চালু হবে — তিন অবস্থাই স্পষ্ট লেখা; FAQ-তেও ট্রায়ালের প্রশ্ন যোগ হয়েছে। (ট্রায়াল সাইনআপেই দেওয়া হয় — `signup_trial`, ১৪ দিন — আগের নিয়ম, বদলানো হয়নি।)
- **নতুন পার্ক (আসল, ফেক নয়):**
  - অ্যানিমেটেড প্রোফাইল রিং (এই ফেজে করা),
  - প্রোফাইল মিউজিক — Premium মেম্বার অডিও লাইব্রেরি থেকে গান বেছে প্রোফাইলে বসাতে পারে; `User.profileMusicUrl/Title/Artist` + `ChatViewModel.setProfileMusic/clearProfileMusic` (Premium-গেটেড, নিজের ডকেই লেখে — Firestore rules-এ ওই ফিল্ডগুলো owner-update-এ বাধা নেই); প্রোফাইলে আসল `PostMusicPlayer` দিয়ে বাজে,
  - স্টোরি স্পটলাইট (২৪ ঘণ্টা হাইলাইট, সপ্তাহে ১ বার — আগেই Premium-গেটেড ছিল, এখন পার্ক তালিকায় দেখায়),
  - কাস্টম চ্যাট থিম (Premium থিম আগেই গেটেড ছিল)।
- **প্রোমো থ্রটল:** Premium upsell ডায়ালগ এখন ৩ দিনে ১ বারের বেশি নয় — "Not now" বা "View Premium" দুটোই দেখা হিসেবে গোনে (`PremiumUpsell`, `convo_premium_upsell` prefs-এ `last_shown_<uid>`)। আগের "Skip forever" বোতাম তুলে দেওয়া হয়েছে।
- **ম্যানুয়াল ভেরিফিকেশন:** পেমেন্ট কার্ডে স্পষ্ট লেখা — Stripe বাংলাদেশে চলে না, তাই bKash/Nagad/Rocket-এ ম্যানুয়াল Send Money + Admin TrxID যাচাই করে Premium চালু করেন। দাম BDT-তে, `FlagshipConfig` থেকে আসে (কোডে হার্ডকোড নয়)।

## যা ইচ্ছা করে করা হয়নি / বাকি (সৎ তালিকা)
- **HD ভিডিও রিলস + অফলাইন রিলস সেভ, অ্যাড-ফ্রি রিলস:** এই ব্রাঞ্চে Reels কোড নেই — Phase C (`feature/v7.1-reels`) মার্জ হলে Premium গেটিং যোগ করতে হবে। পার্ক তালিকায় এগুলো "আছে" বলে লেখা হয়নি।
- **বড় ফাইল আপলোড অগ্রাধিকার:** স্টোরেজ রাউটার Phase E-র ব্রাঞ্চে (`feature/v7.1-storage`) — মার্জ হলে Premium-প্রায়োরিটি রাউটিং যোগ করতে হবে।
- **ভয়েস-টু-টেক্সট আনলিমিটেড + AI Studio আনলিমিটেড:** কোডে ফ্রি ইউজারের জন্য কোনো দৈনিক ক্যাপ পাওয়া যায়নি — তাই কৃত্রিম ক্যাপ বসিয়ে "আনলিমিটেড" বলে বিক্রি করা হয়নি। পার্কে "AI অগ্রাধিকার" (আগেরটাই) রাখা হয়েছে।
- **কোল্ড স্টার্ট / স্ক্রল মাপা হয়নি** — রিয়েল ফোন (Infinix) টেস্ট বাকি। CI গ্রিন মানেই ফোনে চলে — এটা দাবি করা যাবে না।
- **লগইন/হোমের Phase A কাজ (F1/F2/F3 গার্ড, CrashGuard, সিগনেচার)** এই ফেজের স্কোপের বাইরে — Phase A ব্লকড ছিল; এই ব্রাঞ্চে শুধু Coil গার্ডটুকু করা হয়েছে।
- **§১০ অতিরিক্ত আইডিয়া** (চ্যানেল, ভিডিও নোট, কল লিংক, উইজেট, স্মার্ট রিমাইন্ডার ইত্যাদি) — এই ফেজে করা হয়নি; শুধু §১০-এর "স্টোরি হাইলাইট" অংশটি Premium স্পটলাইট হিসেবে আগেই ছিল বলে তালিকায় আনা হয়েছে।

## বদলানো ফাইল
- নতুন: `app/src/main/java/com/ebchat/ui/Motion.kt`, `app/src/main/java/com/ebchat/ui/PremiumFeatures.kt`, `docs/V71-PHASE-F.md`
- বদল: `app/src/main/java/com/ebchat/ui/AuthScreen.kt`, `app/src/main/java/com/ebchat/ui/PhoneAuthUi.kt`, `app/src/main/java/com/ebchat/ui/HomeScreen.kt`, `app/src/main/java/com/ebchat/ui/PremiumScreen.kt`, `app/src/main/java/com/ebchat/ui/UserProfileScreen.kt`, `app/src/main/java/com/ebchat/ui/ChatViewModel.kt`, `app/src/main/java/com/ebchat/data/Models.kt`, `app/src/main/java/com/ebchat/MainActivity.kt`
- সিক্রেট/কি কোথাও লেখা হয়নি; নকল ডেটা/ফেক কাউন্ট যোগ করা হয়নি।
