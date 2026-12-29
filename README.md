# বাতাস VR

![Preview — আসল in-game ছবি নয়](preview.png)

VR Box ও Cardboard headset-এর জন্য বাংলা ভাষায় সহজ VR অভিজ্ঞতা। সাধারণ Android phone headset-এ ঢুকিয়ে ভার্চুয়াল হোম, বড় পর্দার সিনেমা আর 360° ছবি উপভোগ করুন।

**Developer:** Md Rakibul · **Team:** Rakib Friend Group

## বৈশিষ্ট্য

- **সব জায়গায় বাংলা হরফ** — Banglish নয়; settings-এ English-ও আছে
- **VR হোম** — আকাশ, মাটির grid, বাতাসের কণা আর ভাসমান panel (ঘড়ি, সিনেমা, সেটিংস, সম্পর্কে, বের হোন, recenter)
- **Gaze cursor + dwell click** — বোতামের দিকে তাকিয়ে থাকলেই click; screen tap, Bluetooth remote/gamepad-ও চলে
- **সিনেমা** — নিজের video/photo বড় পর্দায়, SBS 3D toggle, 360° photo sphere
- **Head tracking** — rotation-vector sensor fusion, recenter, sensitivity, seated mode; sensor না থাকলে touch-drag fallback
- **Optics** — side-by-side stereo, barrel lens distortion correction, chromatic aberration correction, IPD, FOV, headset preset (VR Box/Cardboard/Shinecon/Generic), phone alignment guide
- **Settings সব সত্যি কাজ করে** — ভাষা, preset, IPD, FOV, distortion on/off+strength, chromatic, quality/resolution scale, FPS counter, comfort vignette, brightness, dwell time, sensitivity, keep-screen-on, seated mode
- **সতর্কতা HUD** — FPS, battery temperature, 42°C+ হলে গরমের সতর্কতা

## ব্যবহার

1. APK install করুন (Android 8.0+)
2. "VR শুরু" চাপুন, alignment guide দেখে phone VR Box-এ বসান
3. মাথা ঘুরিয়ে চারদিকে দেখুন; বোতামে তাকিয়ে থাকলে click হবে
4. Remote/gamepad: A/Enter = click, B = ফিরে যান, X = recenter
5. সিনেমায় tap = play/pause, X = SBS 3D, Y = 360° (ছবিতে)

বসে ব্যবহার করুন, মাঝে মাঝে বিরতি নিন। মাথা ঘুরলে বা অস্বস্তি হলে headset খুলে বিশ্রাম নিন।

## সৎ সীমাবদ্ধতা

- Phone-এ এখনো test হয়নি — FPS, tracking-এর দিক, distortion-এর পরিমাণ আসল VR Box-এ চোখে দেখে যাচাই বাকি। 60 fps-এর দাবি করা হচ্ছে না।
- Camera দিয়ে head tracking এই version-এ নেই (roadmap-এ আছে)।
- 360° শুধু ছবিতে; video-তে SBS আছে, top-bottom 3D নেই।

## Build

Gradle: `./gradlew :app:assembleRelease` (JDK 17, Android SDK 34)।
Gradle ছাড়া manual pipeline: `tools/build_apk.sh`।
Test: `./gradlew :app:testDebugUnitTest` · Banglish যাচাই: `python3 tools/check_banglish.py`

## License

© Md Rakibul, Rakib Friend Group. সব স্বত্ব সংরক্ষিত।
