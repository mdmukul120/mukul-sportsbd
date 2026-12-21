# Freefall Android — Grok/Gemini direct API build

এই repo-র `android/` ফোল্ডারে Android app আছে। Freefall desktop brain বা `ws://127.0.0.1:8765` এখন দরকার নেই: অ্যাপটি বেছে নেওয়া Grok (xAI) বা Gemini (Google) API-তে সরাসরি request পাঠায়। API key ব্যবহারকারী অ্যাপের ভেতরে দেন।

## API key ও local storage

- Dashboard-এ **Grok · xAI** অথবা **Gemini · Google** বেছে model ID ও নিজস্ব API key লিখে **Key সেভ করুন** চাপুন। দুই provider-এর key আলাদা করে সেভ করা যায়।
- Key plain text হিসেবে preferences-এ লেখা হয় না: AES-GCM দিয়ে encrypt হয়, আর encryption key Android Keystore-এ থাকে। Key কোনো log-এ লেখা হয় না; xAI key Authorization header-এ এবং Google key `x-goog-api-key` header-এ পাঠানো হয়—URL বা source code-এ নয়। App data clear/uninstall করলে local credentials-ও মুছে যায়। Rooted/compromised device-এ কোনো local secret-ই সম্পূর্ণ নিরাপদ বলে নিশ্চয়তা দেওয়া যায় না।
- API key আপনার নিজস্ব account-এর—API ব্যবহারে provider-এর billing/usage rules অনুযায়ী খরচ হতে পারে। Model ID edit করা যায়; default `grok-4` ও `gemini-2.5-flash` আপনার account-এ চালু না থাকলে provider-এর active vision model ID লিখুন।

## Permission ও screen privacy

- প্রতিটি session-এর জন্য dashboard disclosure এবং Android-এর system **screen-share confirmation** লাগে। Task না পাঠানো পর্যন্ত screenshot API-তে যায় না; image শুধু memory-তে থাকে, disk-এ save হয় না।
- Password field mask করা না গেলে screenshot request পাঠানো হয় না। Android-এর `FLAG_SECURE` content Android নিজে আড়াল করে।
- Accessibility Service Settings-এ user-কে নিজে চালু করতে হবে। App ছোট allow-list-এর action-ই বোঝে (tap, type, scroll, Back, Home); **প্রতিটি action-এর আগে** Activity বা notification থেকে Allow/Deny লাগে। Action permission default off, তখন শুধু dry-run plan দেখায়। Password field-এ text লেখা ব্লক।
- Foreground notification-এ **Ask AI** inline reply দিয়ে target app সামনে রেখেই task পাঠানো যায়; shade বন্ধ হলে নতুন frame capture করে model-এ পাঠানো হয়। Notification-এর Stop বোতাম, Android screen-share revoke, Accessibility বন্ধ, বা app swipe—সবক্ষেত্রেই session থামে।
- Voice বোতাম চাপলে কেবল তখনই Android `RECORD_AUDIO` permission চাওয়া হয়। System speech-recognition service audio process করতে পারে; audio Grok/Gemini-তে পাঠানো হয় না। Recognized text আগে review করা যায়; Send চাপলে শুধু text এবং consent দেওয়া বর্তমান screenshot নির্বাচিত AI provider-এ যায়।

## APK build ও GitHub Actions

- প্রতিটি branch push, pull request বা manual run-এ `.github/workflows/android-apk.yml` installable, debug-signed `app-debug.apk` তৈরি করে ৩০ দিনের GitHub Actions artifact হিসেবে রাখে। Run-এর **Artifacts** অংশ থেকে পাওয়া যায়।
- `v*` tag push করলে signed release APK GitHub Release-এ প্রকাশ হয়। স্থায়ী update signature-এর জন্য repository Actions secrets-এ `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` যোগ করতে হবে। Upload keystore-এর offline backup রাখুন।
- Android Studio-তে `android/` খুলে Gradle sync/build করতে Android SDK Platform 35, JDK 17 লাগবে.

## Current limitations

- Freefall upstream Android client protocol use করা হচ্ছে না; model planning এখন direct API prompt/JSON contract-এ হয়। Android UI/control layer নিজেই approved action-গুলো চালায়।
- এটি early-access personal-use build; বাস্তব Android phone-এ vendor/API, screenshot ও accessibility flow পরীক্ষা করুন। Play Store-এ Accessibility API ব্যবহারের নিয়ম প্রকাশের আগে যাচাই করতে হবে।
