# বাতাস VR — QA যাচাই তালিকা (Team G)

Clean-room original app, Rakib Friend Group। এই file-এ আছে: কী যাচাই করতে হবে,
কোনটা VM-এ সম্ভব আর কোনটা আসল phone ছাড়া সম্ভব নয়, HOT 40-এ পরীক্ষার ধাপ,
আর coordinator-এর জন্য বাকি কাজ। **Phone test এখনো হয়নি — এই তালিকার phone
অংশের একটাও "pass" ধরা যাবে না যতক্ষণ না Rakib-এর HOT 40-এ সত্যিই চালানো হয়।**

## এখনকার অবস্থা (2026-12-29, QA লেখার সময়)

- `tools/check_banglish.py` চালানো হয়েছে: `app/src/main`-এর 18টি `.kt`/`.xml`
  file scan করে **2টি ERROR, 0টি WARN** (exit code 1)। দুটোই একই বিষয় —
  নিচে "খোলা সিদ্ধান্ত" দেখো। Script-এর নিজের `--self-test` 13/13 pass।
- Unit test 30টি লেখা হয়েছে, VM-এ চালিয়েও দেখা হয়েছে: **29টি pass,
  1টি skip** (GlUtils-এ pure distortion function নেই বলে — নিচে ঝুঁকি দেখো)।
  সতর্কতা: তখনো Gradle build file আসেনি বলে test চালানো হয়েছে সরাসরি
  kotlinc + JUnit দিয়ে, Android-এর ছোট stub বানিয়ে (শুধু compile-এর জন্য,
  repo-তে নেই)। **Team F-এর build এলে `./gradlew testDebugUnitTest` দিয়ে
  আবার চালিয়ে নিশ্চিত করতে হবে** — stub-চালানো আর Gradle-চালানো এক নয়।
- তখনো আসেনি: `app/build.gradle.kts`সহ সব Gradle file, `AndroidManifest.xml`,
  `res/values/` (Team F)। তাই APK build/install এই QA-তে যাচাই হয়নি।

## Coordinator-এর জন্য বাকি কাজ (Team G অন্যের file edit করে না)

1. **JUnit dependency** — `app/build.gradle.kts`-এর `dependencies { }` block-এ
   এই line-টা যোগ করতে হবে, নইলে `app/src/test/`-এর test compile হবে না:

   ```kotlin
   dependencies {
       testImplementation("junit:junit:4.13.2")
   }
   ```

   আর কিছু লাগবে না: test-গুলো pure logic, Android framework ছোঁয় না।
   `testOptions { unitTests.isReturnDefaultValues = true }` **দেওয়ার দরকার
   নেই, দেবেনও না** — ওটা থাকলে ভুল করে Android call করা test চুপচাপ pass
   হয়ে যেত, ধরা পড়ত না।
2. **খোলা সিদ্ধান্ত — English-এ app-এর নাম:** `Strings.kt`-এর EN table-এ
   `app_name` = "Batash VR" এবং `about_body`-তেও "Batash VR" আছে। Checker
   এটাকে Banglish ধরে ERROR দিচ্ছে, কারণ নির্দেশ ছিল app-এর নাম বাংলা হরফে
   "বাতাস VR" থাকবে। দুটো পথের একটা বেছে নিতে হবে:
   - (ক) EN-তেও নাম "বাতাস VR" রাখা (checker তখন পরিষ্কার pass), অথবা
   - (খ) English locale-এ "Batash" brand নাম হিসেবে মেনে নেওয়া — তখন
     Team G checker-এর allowlist-এ `batash` যোগ করে দেবে, যাতে বাকি
     Banglish ধরা বন্ধ না হয়।
   সিদ্ধান্ত না হওয়া পর্যন্ত checker exit code 1 দেবে — এটা জানা অবস্থা,
   লুকানো ব্যর্থতা নয়।
3. Build file এলে: `./gradlew testDebugUnitTest` চালিয়ে ফল এই file-এ
   হালনাগাদ করা, আর `python3 tools/check_banglish.py` আবার চালানো
   (ততক্ষণে নতুন file যোগ হয়ে থাকতে পারে)।

## কীভাবে যাচাই চালাবে

```bash
# Banglish যাচাই (app/src/main-এর .kt/.xml; ERROR থাকলে exit 1)
python3 tools/check_banglish.py
python3 tools/check_banglish.py --strict     # সন্দেহজনক (WARN) শব্দেও fail
python3 tools/check_banglish.py --self-test  # checker নিজে ঠিক আছে কিনা

# Unit test (JUnit line যোগ হওয়ার পর)
export JAVA_HOME=~/workspace/.jdk-tmp/jdk-17.0.21.1+2
./gradlew testDebugUnitTest
```

Unit test যা যা ধরে (`app/src/test/java/com/rakibfriendgroup/batashvr/`):

| File | যাচাই |
|---|---|
| `PrefsTest.kt` (8টি) | Settings-এর সব default মান ও সীমা; 4টি headset preset-এর IPD/FOV/distortion মান হুবহু; preset বদলালে অন্য setting অক্ষত; অজানা preset-এ generic |
| `StringsTest.kt` (6টি) | আবশ্যিক 61টি key-তেই bn ও en লেখা আছে; bn-তে বাংলা হরফ (U+0980–U+09FF) আছে; en-তে বাংলা হরফ নেই (অনুবাদ বাদ পড়লে ধরা পড়ে); bn ≠ en; app নাম "বাতাস VR"; bn/en table-এর key-তালিকা এক |
| `GazeInputTest.kt` (13টি) | Dwell ঠিক সময়ে fire, আগে নয়; constructor-এর dwellMs মানা হয়; hover/progress; দৃষ্টি সরালে timer reset; radius-এর বাইরে কখনো নয়; clickNow; একবার fire হলে panel না ছাড়া পর্যন্ত আবার নয়; tap-এর পর double fire নয়; overlap-এ কাছের panel |
| `GlUtilsTest.kt` (3টি, 1টি skip) | Distortion shader string-এ contract uniform (`uTexture`, `uStrength`, `uChromatic`, `uVignette`, `uEyeCenter`) ও `texture2D`/`gl_FragColor` আছে; `floatBuffer` ঠিকমতো copy করে; pure distortion function থাকলে তার পরীক্ষা (এখন নেই — skip) |

## VM-এ যাচাই সম্ভব বনাম phone ছাড়া নয় (সৎ হিসাব)

| বিষয় | VM-এ | Phone-এ | মন্তব্য |
|---|---|---|---|
| Banglish / বাংলা হরফ | ✅ checker + StringsTest | চোখে দেখা | Checker তালিকা-ভিত্তিক; নতুন Banglish শব্দ তালিকায় না থাকলে মিস হতে পারে |
| Settings default/preset মান | ✅ PrefsTest | — | মান ঠিক আছে কিনা শুধু |
| Settings save হয়ে থাকে (persist) | ❌ | ✅ | `Prefs.load/save`-এর Context লাগে; unit test-এ ছোঁয়া হয়নি |
| Gaze dwell logic | ✅ GazeInputTest (সময় inject করে) | আসল মাথা ঘুরিয়ে | Logic ঠিক, অনুভূতি phone-এ |
| Distortion shader string | ✅ uniform/গঠন | আসল বাঁক ঠিক কিনা | Shader compile হয় কিনা, বাঁক চোখে মেলে কিনা — GL/phone ছাড়া নয়। VM-এ GPU নেই |
| Stereo (দুই চোখ), IPD/FOV | ❌ | ✅ | দ্বিগুণ ছবি/মাথাব্যথা শুধু headset-এ বোঝা যায় |
| Head tracking, drift, recenter | ❌ | ✅ | Sensor-এর আচরণ phone-ভেদে আলাদা; HOT 40-তে software gyro থাকতে পারে, drift বেশি হতে পারে |
| Cinema video/photo/SBS/360 | ❌ | ✅ | MediaPlayer, SurfaceTexture, আসল file — সব phone-এ |
| Gamepad/remote key | ❌ | ✅ | আসল device ছাড়া নয় |
| Heat/battery HUD, গরম হওয়া | ❌ | ✅ | 10–15 মিনিট চালিয়ে দেখতে হবে |
| FPS / মসৃণতা | ❌ | ✅ | VM-এর FPS phone-এর FPS নয়; 60fps দাবি করা যাবে না |
| Icon, label, install | আংশিক (file আছে কিনা) | ✅ | Launcher-এ কেমন দেখায় phone-এ |

## যাচাই checklist

### বাংলা UI ও ভাষা
- [ ] App খুললেই সব লেখা বাংলা হরফে; কোথাও Roman হরফে বাংলা (Banglish) নেই
- [ ] `python3 tools/check_banglish.py` পরিষ্কার (উপরের খোলা সিদ্ধান্ত মেটার পর)
- [ ] Settings থেকে English করলে সব screen-এর লেখা English হয়, একটাও বাংলা থেকে যায় না
- [ ] আবার বাংলা করলে সব ফিরে আসে; app বন্ধ করে খুললেও ভাষা মনে থাকে
- [ ] VR-এর ভিতরের panel-গুলোতেও বাংলা লেখা ঠিকমতো দেখায় (ভাঙা হরফ/বাক্স নয়)
- [ ] ঘড়ি panel-এ আসল সময়/তারিখ, প্রতি সেকেন্ডে বদলায়

### Settings
- [ ] প্রতিটি slider/switch বদলালে সঙ্গে সঙ্গে কাজ করে (VR-এ ঢুকে প্রভাব দেখা যায়)
- [ ] App পুরো বন্ধ করে (recent থেকে সরিয়ে) আবার খুললে সব setting আগের মতো থাকে
- [ ] Headset preset বদলালে IPD/FOV/distortion মান preset অনুযায়ী বসে
- [ ] Reset বোতামে সব default-এ ফিরে যায়
- [ ] Slider সীমার বাইরে যায় না (IPD 50–80, FOV 60–120, dwell 400–3000 ইত্যাদি)
- [ ] Brightness বদলালে VR screen-এর উজ্জ্বলতা বদলায়; keep-screen-on থাকলে screen নিভে যায় না

### VR home, stereo, distortion
- [ ] দুই চোখে আলাদা ছবি, মাঝখানে ভাগ স্পষ্ট; headset-এ বসালে একটা ছবি হয়ে মেলে, দ্বিগুণ দেখায় না
- [ ] IPD slider বদলালে দুই ছবির দূরত্ব বদলায়; নিজের চোখে আরামদায়ক জায়গা পাওয়া যায়
- [ ] Distortion চালু/বন্ধে পার্থক্য বোঝা যায়; চালু থাকলে ধারের লাইন কম বাঁকা লাগে
- [ ] Distortion strength বাড়ালে বাঁক বাড়ে; chromatic চালু থাকলে ধারে রঙের ছটা কমে
- [ ] Vignette চালু/বন্ধ কাজ করে; quality scale কমালে ছবি নরম হয় কিন্তু FPS বাড়ে কিনা দেখা
- [ ] 5টি panel (ঘড়ি, সিনেমা, সেটিংস, সম্পর্কে, বের হোন) + recenter panel সব দেখা যায়, কোনোটা কাটা নয়
- [ ] FPS counter চালু থাকলে সংখ্যা দেখায় ও বদলায়; বন্ধ করলে যায়

### Head tracking, recenter, gaze
- [ ] মাথা ঘোরালে দৃশ্য মসৃণভাবে ঘোরে, উল্টো দিকে নয়, কাঁপে না
- [ ] 1 মিনিট স্থির ধরে রাখলে দৃশ্য নিজে নিজে সরে যায় কিনা (drift) — কতটা, লিখে রাখো
- [ ] Recenter (panel / X key / volume key) চাপলে সামনের দিক মাঝখানে ফিরে আসে
- [ ] Panel-এর দিকে তাকিয়ে থাকলে cursor ring ভরে ও dwell শেষে panel খোলে
- [ ] মাঝপথে দৃষ্টি সরালে ring খালি হয়ে যায়, ভুল করে খুলে যায় না
- [ ] একবার খোলার পর একই panel-এ তাকিয়ে থাকলেই বারবার খোলে না
- [ ] Screen-এ tap করলে hover করা panel সঙ্গে সঙ্গে খোলে, তারপর dwell-এ আবার খোলে না
- [ ] Settings-এ dwell সময় কমালে/বাড়ালে gaze বাছাই দ্রুত/ধীর হয়
- [ ] Sensitivity বদলালে মাথা ঘোরানোর প্রতিক্রিয়া বদলায়; seated mode চালু/বন্ধে পার্থক্য বোঝা যায়
- [ ] Sensor না থাকলে (বা বন্ধ থাকলে) আঙুল টেনে চারপাশে দেখা যায়, "no_sensor" বার্তা আসে

### Cinema (video / photo / SBS / 360)
- [ ] Main screen থেকে video বেছে নিলে বড় পর্দায় stereo-তে চলে; শব্দ আসে
- [ ] Tap-এ play/pause হয়; শেষ হলে আচরণ ঠিক (আটকে থাকে না, crash নয়)
- [ ] Photo বেছে নিলে পর্দায় দেখায়; খুব বড় ছবিতেও crash/আটকানো নয়
- [ ] SBS toggle: দুই ভাগের (side-by-side) video/photo-তে প্রতি চোখে ঠিক অর্ধেক যায়, 3D ভাব আসে
- [ ] 360 toggle: equirect ছবিতে মাথা ঘুরিয়ে চারদিকে দেখা যায়, সেলাইয়ের জায়গা (seam) চোখে পড়ে কিনা
- [ ] Cinema-তেও distortion/stereo ঠিক; মাথা ঘোরালে পর্দা জায়গায় থাকে
- [ ] ভুল/নষ্ট file দিলে বাংলা error বার্তা আসে, app crash করে না
- [ ] File বাছাইয়ের permission একবার দিলে পরে আবার চায় কিনা (persistable permission)
- [ ] Cinema থেকে back/B key-তে ঠিকমতো ফিরে আসে, video-র শব্দ বন্ধ হয়

### Gamepad / remote / key
- [ ] A বা Enter = বাছাই, B বা Esc = ফিরে যাওয়া, X = recenter, Y = home/menu
- [ ] Cinema-তে A/Enter = play-pause, X = SBS, Y = 360
- [ ] Volume key দিয়ে recenter হয় (VR-এ)
- [ ] কোনো key-তেই app crash করে না বা আটকে যায় না

### Heat, battery, দীর্ঘ ব্যবহার
- [ ] Battery/heat HUD সতর্কতা দেখায়; ফোন গরম হলে সতর্কবার্তা আসে কিনা
- [ ] 10–15 মিনিট একটানা চালালে crash, অতিরিক্ত গরম, বা FPS হঠাৎ পড়ে যাওয়া হয় কিনা
- [ ] শুরু ও শেষের battery % লিখে রাখো (কতটা খরচ হলো)
- [ ] VR থেকে বের হয়ে আবার ঢুকলে সব ঠিক থাকে; home button চেপে ফিরে এলেও crash নয়
- [ ] ফোন ঘোরালে (portrait/landscape) VR screen ভাঙে না

### Alignment ও প্রথম অভিজ্ঞতা
- [ ] "VR শুরু করুন" চাপলে alignment screen আসে, মাঝের রেখা ও বৃত্ত বোঝা যায়
- [ ] "চালিয়ে যান" চাপলে VR home খোলে; alignment থেকে back যাওয়া যায়
- [ ] Launcher-এ icon ও নাম "বাতাস VR" ঠিকমতো দেখায়
- [ ] About screen-এ Md Rakibul ও Rakib Friend Group-এর credit আছে

## HOT 40-এ পরীক্ষার ধাপ (Rakib-এর জন্য)

আগে নিরাপত্তা: **বসে ব্যবহার করো**, চারপাশে খালি জায়গা রাখো, প্রতি
20–30 মিনিটে বিরতি নাও, ফোন বেশি গরম হলে থামো। মাথা ঘুরলে/বমি ভাব হলে
সঙ্গে সঙ্গে headset খুলে ফেলো।

1. APK install করে খোলো। প্রথম screen-এর screenshot নাও — বাংলা লেখা,
   logo, বোতাম ঠিক আছে কিনা।
2. Settings-এ যাও: ভাষা English করে দেখো, আবার বাংলা করো। একটা slider
   বদলে app বন্ধ করে আবার খুলে দেখো মান মনে আছে কিনা।
3. "VR শুরু করুন" → alignment screen দেখে ফোন VR Box-এ বসাও → "চালিয়ে যান"।
4. VR home-এ: দুই চোখে ছবি মিলছে কিনা, panel-গুলো পড়া যায় কিনা, ঘড়িতে
   ঠিক সময় কিনা। FPS কত দেখাচ্ছে লিখে রাখো।
5. মাথা ধীরে ডানে-বামে, উপরে-নিচে ঘোরাও। দৃশ্য মসৃণ কিনা, পিছিয়ে
   থাকে কিনা (latency), কাঁপে কিনা।
6. একটা panel-এর দিকে তাকিয়ে থাকো — ring ভরে খোলে কিনা। মাঝপথে দৃষ্টি
   সরিয়ে দেখো ভুল করে খোলে কিনা। Screen-এ tap করেও বেছে দেখো।
7. Recenter panel-এ gaze দিয়ে (বা volume key চেপে) দৃশ্য মাঝখানে ফেরাও।
8. Settings panel থেকে settings-এ যাও, IPD ও distortion strength একটু
   বদলে VR-এ ফিরে পার্থক্য দেখো। কোন মানটা চোখে আরামদায়ক লিখে রাখো।
9. Cinema: নিজের একটা video চালাও (tap-এ pause/play), একটা photo দেখো।
   SBS video/photo থাকলে SBS toggle, 360 photo থাকলে 360 toggle পরীক্ষা করো।
10. Gamepad/remote থাকলে A/B/X/Y key পরীক্ষা করো।
11. একটানা 10–15 মিনিট চালাও। শুরুর ও শেষের battery %, ফোন কতটা গরম
    হলো, FPS কমল কিনা, crash হলো কিনা — লিখে রাখো।
12. "বের হোন" দিয়ে বের হও, আবার ঢোকো। সব ঠিক থাকলে তবেই "চলে" বলা যাবে।

রিপোর্টে যা জানালে সবচেয়ে কাজে লাগবে: FPS সংখ্যা, ছবি দ্বিগুণ দেখায়
কিনা, drift কতটা, কোন panel/key কাজ করেনি, crash হলে ঠিক কোন ধাপে,
আর সম্ভব হলে screenshot/video।

## ঝুঁকি ও সীমাবদ্ধতা (সৎভাবে)

- **Phone test হয়নি।** Stereo, distortion-এর আসল বাঁক, tracking, cinema,
  gamepad, heat — কোনোটাই প্রমাণিত নয়। VM-এ GPU/sensor নেই বলে এগুলো
  এখানে যাচাই সম্ভবও নয়।
- **Distortion math unit test-এ যাচাই হয়নি।** GlUtils-এ pure distortion
  function নেই, হিসাব shader-এর ভিতরে; test শুধু shader string-এর গঠন
  দেখে। Shader compile হয় কিনা ও বাঁক ঠিক কিনা phone-এই জানা যাবে।
  Team A চাইলে `distortRadius(r, k)` জাতীয় pure function বের করে দিলে
  skip হওয়া test-টা নিজে থেকে চালু হয়ে যাবে।
- **Settings persist unit test-এ নেই** (`load/save`-এর Context লাগে)।
  Phone checklist-এ রাখা আছে; চাইলে পরে instrumented test যোগ করা যায়।
- **HeadTracker-এর গণিত unit test-এ নেই** — sensor/Android-নির্ভর।
  Recenter/drift-এর আসল আচরণ phone-এই যাচাই হবে।
- **Checker তালিকা-ভিত্তিক।** তালিকায় নেই এমন Banglish শব্দ মিস হতে পারে;
  WARN শব্দ (jan, din, mon জাতীয়) মানুষকে দেখতে হবে। Hyphen-ওয়ালা ছোট
  হরফের identifier string (thread-এর নাম ইত্যাদি) ইচ্ছে করে বাদ দেওয়া হয়,
  তাই "shuru-korun" জাতীয় লেখা ধরা পড়বে না — UI লেখায় ফাঁকা জায়গা থাকলেই
  ধরা পড়বে। Comment-ও scan হয়, identifier (variable/package নাম) হয় না।
- **StringsTest-এর ব্যতিক্রম:** preset brand নাম (VR Box/Cardboard/Shinecon)
  bn-তেও Latin হরফে থাকে বলে বাংলা-হরফ পরীক্ষা থেকে বাদ। নতুন key যোগ হলে
  bn/en table-এর key মিলিয়ে দেখা test-টা ধরে ফেলবে, তবে Strings-এর ভিতরের
  table refactor করে সরিয়ে দিলে ওই একটা test skip হয়ে যাবে (fail নয়) —
  তখন নতুন key-র জন্য REQUIRED_KEYS হাতে হালনাগাদ করতে হবে।
- **GazeInput test contract ধরে লেখা হয়েছিল**, পরে আসল file এসেছে এবং
  মিলেছে (dwell ঠিক `>= dwellMs`-এ fire, দৃষ্টি সরালে reset, progress
  0 থেকে 1)। Team B আচরণ বদলালে test-ও বদলাতে হবে।
- **Gradle দিয়ে test এখনো চালানো হয়নি** (build file আসেনি)। VM-এ
  kotlinc+stub দিয়ে 29 pass / 1 skip পাওয়া গেছে; Gradle-এ আবার চালানো বাকি।
- HOT 40-এর gyro software-ভিত্তিক হতে পারে — drift ও কাঁপুনি অন্য ফোনের
  চেয়ে বেশি হতে পারে; সেটা app-এর দোষ নাও হতে পারে, রিপোর্টে আলাদা করে
  লিখতে হবে।
