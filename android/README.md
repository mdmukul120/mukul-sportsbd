# Freefall Android (permission-first early access)

এই ফোল্ডারটি `mukul-sportsbd` repository-র ভেতরে রাখা আলাদা Android app। এতে Compose-ভিত্তিক premium dashboard, TLS brain connection, text/voice-to-text request composer, screen streaming, action approval queue, foreground Stop notification এবং password-field masking আছে। এটি Freefall brain-এর WebSocket session protocol ব্যবহার করার চেষ্টা করে; Freefall upstream-এ Android client/platform আনুষ্ঠানিকভাবে নেই, তাই এটিকে **early-access integration** হিসেবে ধরুন—production-ready বা Play Store-approved release নয়।

## ব্যবহারকারীর অনুমতি ও নিরাপত্তা

- প্রতিটি session শুরুতে অ্যাপের disclosure-এ সম্মতি এবং Android-এর নিজস্ব **screen-capture confirmation** দরকার। Android-এর projection token পুনরায় ব্যবহার করা হয় না।
- Accessibility Service ব্যবহারকারী নিজে Android Settings-এ গিয়ে চালু করেন। সেবাটি স্ক্রিনে দৃশ্যমান থাকলেই কাজ করে; অ্যাপটি বন্ধ/সার্ভিস বন্ধ হলে কাজও বন্ধ হয়।
- চলমান screen share-এর জন্য foreground-service notification থাকে; Notification-এর **Stop** বোতাম বা অ্যাপের Stop বোতামে capture ও WebSocket বন্ধ হয়।
- স্ক্রিনের ছবি শুধু memory-তে থাকে, disk-এ লেখা হয় না; প্রতি ~১.৫ সেকেন্ডে JPEG হিসেবে পাঠানো হয়। দৃশ্যমান password field শনাক্ত/ঢাকা না গেলে frame পাঠানো হয় না। Android-এর `FLAG_SECURE`-protected content Android নিজেই আড়াল করে।
- **প্রতিটি action-এর জন্য আলাদা confirmation dialog** লাগে। App-control checkbox ডিফল্টে বন্ধ; বন্ধ থাকলে brain session dry-run-এ থাকে। অনুমোদন না এলে বা app foreground-এ না থাকলে command fail-closed হয়।
- Password field-এ text insert করা নিষিদ্ধ। কেবল click, scroll, type, এবং সীমিত `press` command সমর্থিত; unsupported command প্রত্যাখ্যান হয়।
- Voice button চাপলে তবেই Android `RECORD_AUDIO` runtime permission চাওয়া হয় এবং system speech recognizer খোলে। **Audio Freefall brain-এ পাঠানো হয় না**; recognized text আগে edit/preview করা যায়, তারপর ব্যবহারকারী নিজে Send চাপেন। নির্বাচিত speech-recognition service তার নিজস্ব processing policy অনুসরণ করতে পারে।

## APK build ও GitHub Actions

- প্রতিটি branch push, pull request, বা manual run-এ `.github/workflows/android-apk.yml` একটি installable, debug-signed `app-debug.apk` তৈরি করে এবং ৩০ দিনের জন্য GitHub Actions artifact হিসেবে রাখে। Run-এর **Artifacts** অংশ থেকে APK ডাউনলোড করা যায়।
- Version tag (`v*`) push করলে workflow signed release APK বানিয়ে GitHub Release-এ প্রকাশ করে। স্থায়ী app update signature বজায় রাখতে নিজের upload keystore তৈরি করে GitHub repository secrets-এ এগুলো যোগ করুন: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`। Keystore-এর offline backup রাখুন; হারালে একই app-এর update sign করা যাবে না।
- Android Studio local build: `android/` ফোল্ডারটি Open করে Gradle sync করুন, তারপর `app > Tasks > build > assembleDebug` চালান। `compileSdk 35` এবং Android SDK Platform 35 লাগবে।

## চালানো

1. Android Studio-তে `android/` ফোল্ডারটি Open করুন এবং Gradle sync শেষ হতে দিন। `compileSdk 35` এবং Android SDK Platform 35 ইনস্টল থাকতে হবে।
2. `app` module-টি একটি Android ফোনে install/run করুন।
3. Freefall brain-কে ফোন থেকে পৌঁছানো যায় এমন TLS-secured WebSocket-এ চালু রাখুন; URL দিন `wss://<আপনার-host>/v1/session` আকারে। `localhost` ফোনের নিজের ঠিকানা, কম্পিউটারের নয়। Brain-কে ইন্টারনেটে অনিরাপদভাবে প্রকাশ করবেন না; ব্যক্তিগত trusted network/VPN ও authentication-সহ TLS proxy ব্যবহার করুন।
4. Screen-sharing disclosure-এ সম্মতি দিয়ে **স্ক্রিন-অনুমতি নিয়ে সেশন চালু করুন** চাপুন; Android-এর system confirmation-এ সম্মতি দিন। Accessibility Settings থেকে **Freefall Android app-control** নিজে চালু করুন।
5. Brain session তৈরি হলে একটি অনুরোধ লিখে পাঠান। App-control checkbox আগে চালু করলেও **প্রতিটি কাজের আগে** app-এ আলাদা Allow/না dialog আসবে। Notification-এর Stop সর্বদা ব্যবহার করা যাবে।

## বর্তমান সীমাবদ্ধতা

- Sandbox-এ Android SDK/JDK/Gradle নেই; তাই এখানে APK build বা device test করা যায়নি। Android Studio দিয়ে sync/build এবং বাস্তব ফোনে permission-flow পরীক্ষা আবশ্যক।
- Freefall protocol-এর বর্তমান client তালিকায় Android platform নেই; brain/provider ভেদে command contract ও নিরাপত্তা-গেটের সাথে আরও integration work লাগতে পারে। Protocol mismatch হলে client কোনো command execute না করে session বন্ধ/deny করার জন্য ডিজাইন করা হয়েছে।
- App list / app-only capture selection, voice, playback, action history, authentication UX, and store-policy compliance এখনো যোগ করা হয়নি। Accessibility API দিয়ে সাধারণ app automation Google Play-এর প্রকাশনা-নীতিতে সীমাবদ্ধ হতে পারে; internal testing/sideload-এর বাইরে প্রকাশের আগে নীতিমালা যাচাই করতে হবে।
