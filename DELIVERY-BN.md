# বাতাস VR v1.0.0 — Delivery Report

**তারিখ:** 29 December 2026 · **Developer:** Md Rakibul · **Team:** Rakib Friend Group
**GitHub:** https://github.com/mr44253990-del/batash-vr-rakib
**Release:** https://github.com/mr44253990-del/batash-vr-rakib/releases/tag/v1.0.0
**Commit:** 2ab550d

## কী বানানো হলো

Rakib Friend Group-এর সম্পূর্ণ original (clean-room) Android VR app "বাতাস VR" — নিজেদের code, design ও asset। P-Tanjim/batash-vr-এর কোনো code/asset copy নয়; ওই app-এর license বদলানো version প্রকাশে author-এর permission বাধ্যতামূলক করেছে বলে বৈধ পথে নতুন app বানানো হয়েছে।

- Package: `com.rakibfriendgroup.batashvr` · Kotlin + OpenGL ES 2.0 · কোনো external dependency নয়
- Android 8.0+ (minSdk 26, target 34) · APK মাত্র **1.24 MB**

## Feature তালিকা (সব সত্যি wire করা, fake button নেই)

- **বাংলা হরফ সব জায়গায়** default, settings-এ English toggle; Banglish checker দিয়ে যাচাই (0 ERROR)
- **VR হোম scene:** procedural আকাশ, মাটির grid, ৩৫০ বাতাসের কণা, ৬টা floating panel — ঘড়ি (live সময়/তারিখ, বাংলা অঙ্ক), সিনেমা, সেটিংস, সম্পর্কে, বের হোন, recenter
- **Gaze cursor + dwell click** (progress arc, hover highlight), screen tap click, Bluetooth remote/gamepad (A/Enter click, B back, X recenter, Y/VOLUME_UP recenter)
- **সিনেমা:** local video (MediaPlayer, বড় পর্দা, tap play/pause), photo, SBS 3D toggle, 360° photo sphere, EXIF orientation, audio focus
- **Head tracking:** game-rotation-vector/rotation-vector sensor fusion, yaw recenter, sensitivity, seated mode (pitch soft-limit), sensor না থাকলে touch-drag fallback
- **Optics:** side-by-side stereo, barrel lens distortion shader, chromatic aberration correction, comfort vignette, IPD, FOV, headset preset (VR Box/Cardboard/Shinecon/Generic), alignment guide screen
- **HUD:** FPS counter, battery temperature, 42°C+ গরমের সতর্কতা
- **নতুন original icon/logo:** adaptive icon সব density-তে, splash/in-app logo (VR headset + বাতাস motif)

## Settings (সব wired + persist)

ভাষা, headset preset, IPD (50–80 mm), FOV (60–120°), distortion on/off + strength, chromatic aberration, quality/resolution scale, FPS counter, comfort vignette, brightness, dwell time, sensitivity, keep-screen-on, seated mode, reset।

## Build/test ফল

- **Signed release APK:** `batash-vr-v1.0.0.apk`, 1,238,670 bytes, SHA-256 `9f6d22a1a10e20cb1306f126879f3a6195c8a7542722d3cdf4c7f800ca6a4aeb`
- Certificate: CN=Md Rakibul, O=Rakib Friend Group, C=BD (apksigner verify পাস); keystore backup repo-র বাইরে `~/workspace/batash-vr-keystore-backup/`, password report/chat-এ নেই
- APK-র ভিতরে যাচাই: label "বাতাস VR", adaptive icon, dex-এ বাংলা string (সিনেমা/সেটিংস/VR শুরু) ও Md Rakibul/Rakib Friend Group আছে
- **Unit test 30/30 পাস** (Prefs, Strings, GazeInput, GlUtils)
- Banglish checker: 18 file scan, **0 ERROR**
- Build পদ্ধতি: এই VM-এ Gradle daemon চলেনি বলে manual pipeline (`tools/build_apk.sh`: aapt2+kotlinc+d8+zipalign+apksigner) দিয়ে signed APK; repo-তে Gradle build + GitHub Actions workflow আছে — **CI সফল** (run 52445385820: unit test + assembleRelease + Banglish check সব পাস)
- d8-এর Kotlin metadata warning এসেছে (পুরনো d8 বনাম Kotlin 2.2) — build সফল, তবু phone-এ চালিয়ে যাচাই দরকার
- **Phone test হয়নি** — FPS/tracking/distortion কোনোটাই আসল phone-এ মাপা নয়, 60 fps দাবি নেই

## Honest score (VR Box-ready)

**~55–60%** (আগের audit-এ মূল app ছিল ~45%)। আমাদেরটা optics/settings/বাংলা/input fallback-এ এগিয়ে, কিন্তু camera head tracking, hand tracking, floating app windows, 360 video এখনো নেই, আর phone test ছাড়া comfort প্রমাণিত নয়।

## যা বাকি ও কেন

1. **মূল repo-র APK inspect + fork এই round-এ হয়নি** — audit-এর বাকি যাচাই অসম্পূর্ণ; author-কে permission request পাঠানো হয়নি (খসড়া audit report-এ আছে)
2. Camera head tracking (gyro ছাড়া phone-এর জন্য) — roadmap v1.1
3. Hand tracking, floating windows, 360 video, top-bottom 3D — roadmap
4. Per-lens center offset calibration, dwell setting VR চলাকালীন সঙ্গে সঙ্গে প্রয়োগ
5. Video rotation metadata (portrait তোলা video পাশ ফিরতে পারে)

## HOT 40 test checklist (Rakib-এর জন্য)

1. APK install হয় কিনা, icon ও নাম "বাতাস VR" দেখায় কিনা
2. VR শুরু → alignment guide → headset-এ ঢুকিয়ে panel গুলো এক ছবি হয়ে মেলে কিনা (double image হলে IPD/preset বদলাও)
3. মাথা ঘোরালে scene ঠিক দিকে, ঠিক পরিমাণে ঘোরে কিনা; উল্টো ঘুরলে জানাও
4. Gaze dwell দিয়ে সিনেমা/সেটিংস panel click হয় কিনা; tap click হয় কিনা
5. Recenter (panel/X বোতাম) কাজ করে কিনা
6. FPS কত দেখায়, ১০ মিনিটে কতটা গরম হয় (HUD temperature), battery কত % কমে
7. সিনেমায় নিজের video/photo চলে কিনা, SBS/360 ঠিক দেখায় কিনা
8. Settings বদলে app বন্ধ করে আবার খুললে মান থাকে কিনা; English toggle কাজ করে কিনা
9. Distortion off/on-এ ছবির বাঁক কেমন; চোখে strain হয় কিনা
10. Crash হলে কোন screen-এ, কী করার সময় — screenshot/video পাঠাও
