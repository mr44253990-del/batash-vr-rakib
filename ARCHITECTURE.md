# বাতাস VR — Architecture Contract (coordinator, সব টিমের জন্য বাধ্যতামূলক)

Clean-room original app। P-Tanjim/batash-vr-এর কোনো code/asset/design copy নয়।
Package: `com.rakibfriendgroup.batashvr` · Kotlin + OpenGL ES 2.0 · কোনো AndroidX/external dependency নয় (শুধু Kotlin stdlib + Android framework) · minSdk 26, target/compile 34 · JDK 17 (`~/workspace/.jdk-tmp/jdk-17.0.21.1+2`) · SDK `~/Android/Sdk`।

## File ownership (নিজের file ছাড়া অন্যের file edit নয়)
- Team A optics/rendering: `vr/VrRenderer.kt`, `vr/GlUtils.kt`, `vr/Scene.kt`
- Team B tracking/input: `vr/HeadTracker.kt`, `vr/GazeInput.kt`, `VrActivity.kt`
- Team C UI/বাংলা/settings: `MainActivity.kt`, `SettingsActivity.kt`, `AboutActivity.kt`, `AlignmentActivity.kt`, `core/Prefs.kt`, `core/Strings.kt`
- Team D cinema/media: `CinemaActivity.kt`, `vr/MediaScreen.kt`, `vr/CinemaRenderer.kt`
- Team E icon/branding: `res/mipmap-*/`, `res/drawable/ic_launcher_foreground.xml` (যদি vector হয়) / PNG, `res/drawable/logo.png`, `tools/make_icon.py`, `tools/make_preview.py`
- Team F build/GitHub: `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `res/values/styles.xml`, `res/values/strings.xml`, gradle wrapper, SDK setup, মূল APK inspect + fork
- Team G QA: `app/src/test/...`, `tools/check_banglish.py`, `QA-BN.md`
- Coordinator: integration, DELIVERY-BN.md, README.md, final build/push/release

সব Kotlin file: `app/src/main/java/com/rakibfriendgroup/batashvr/` (+ `core/`, `vr/` subpackage)।

## core/Prefs.kt contract (Team C লিখবে, সবাই ব্যবহার করবে)
```kotlin
package com.rakibfriendgroup.batashvr.core
data class Settings(
  var language: String = "bn",          // "bn" | "en"
  var headsetPreset: String = "vrbox",  // "vrbox"|"cardboard"|"shinecon"|"generic"
  var ipdMm: Float = 64f,               // 50..80
  var fovDeg: Float = 90f,              // 60..120
  var distortionOn: Boolean = true,
  var distortionStrength: Float = 0.22f,// 0..0.5
  var chromaticOn: Boolean = true,
  var qualityScale: Float = 0.85f,      // 0.5..1.0
  var fpsCounter: Boolean = true,
  var vignette: Boolean = true,
  var brightness: Float = 0.9f,         // 0.1..1.0
  var dwellMs: Int = 1200,              // 400..3000
  var sensitivity: Float = 1.0f,        // 0.5..1.8
  var keepScreenOn: Boolean = true,
  var seatedMode: Boolean = true
)
object Prefs {
  fun load(ctx: android.content.Context): Settings
  fun save(ctx: android.content.Context, s: Settings)
  fun applyPreset(s: Settings, preset: String)  // preset অনুযায়ী ipd/fov/distortionStrength বসায়
}
```
Preset মান: vrbox ipd64 fov90 k0.22 · cardboard ipd63 fov85 k0.28 · shinecon ipd64 fov95 k0.18 · generic ipd64 fov80 k0.15।

## core/Strings.kt contract (Team C)
```kotlin
object Strings { fun t(key: String, lang: String): String }
```
সব UI লেখা এখান থেকে; default বাংলা হরফ; English toggle। Banglish (Roman হরফে বাংলা) একটাও নয়। Technical term (VR, FPS, IPD, FOV) English চলবে।
অন্তত এই key গুলো: app_name, tagline, start_vr, cinema, settings, about, exit, back, home, language, headset_preset, ipd, fov, distortion, distortion_strength, chromatic, quality, fps_counter, vignette, brightness, dwell, sensitivity, keep_screen_on, seated, recenter, clock, date, choose_video, choose_photo, play_pause_hint, sbs, photo360, alignment_title, alignment_body, continue_btn, developer, version, heat_warning, battery, loading, no_sensor, tap_to_click, gaze_hint, controls_hint, about_body, preset_vrbox, preset_cardboard, preset_shinecon, preset_generic, on, off, reset_settings, saved, media_error, pick_media_first, vr_home, panel_clock, panel_cinema, panel_settings, panel_about, panel_exit।
অন্য টিমের নতুন key লাগলে নিজের file-এ hardcode না করে coordinator-কে report-এ জানাও; তবে compile আটকালে Strings.kt-তে key যোগ করা যাবে (শুধু যোগ, বদল নয়) — report-এ উল্লেখ করবে।

## vr/HeadTracker.kt contract (Team B)
```kotlin
package com.rakibfriendgroup.batashvr.vr
class HeadTracker(ctx: android.content.Context) {
  var sensitivity: Float; var seatedMode: Boolean
  val hasSensor: Boolean
  fun start(); fun stop(); fun recenter()
  fun addTouchDelta(dxPx: Float, dyPx: Float)   // sensor fallback / drag look
  fun getViewMatrix(out: FloatArray)            // 16 float, column-major, camera view matrix (identity = সামনে -Z)
  fun getForward(out: FloatArray)               // 3 float normalized forward vector
}
```
TYPE_GAME_ROTATION_VECTOR primary, TYPE_ROTATION_VECTOR fallback, না থাকলে touch-only। Landscape remap ঠিকমতো। Recenter = বর্তমান yaw শূন্য ধরা। Smoothing হালকা (lerp), latency বাড়ানো যাবে না।

## vr/GazeInput.kt contract (Team B)
```kotlin
class GazeInput(private val dwellMs: Int) {
  // panels: id -> center direction (normalized FloatArray 3) + angular radius deg
  fun register(id: String, dir: FloatArray, radiusDeg: Float)
  fun update(forward: FloatArray, nowMs: Long): String?  // dwell সম্পূর্ণ হলে panel id, নইলে null
  fun hoverId(): String?; fun dwellProgress(): Float  // 0..1
  fun clickNow(): String?  // tap/remote click: hover থাকলে সেই id
}
```

## vr/VrRenderer.kt + Scene.kt contract (Team A)
```kotlin
class VrRenderer(
  private val ctx: android.content.Context,
  private val settings: com.rakibfriendgroup.batashvr.core.Settings,
  private val tracker: HeadTracker,
  private val onAction: (String) -> Unit   // "cinema"|"settings"|"about"|"exit"|"recenter"
) : android.opengl.GLSurfaceView.Renderer {
  fun onTap(); fun onRemoteClick(); fun onRecenter()
  @Volatile var fps: Int  // মাপা FPS
}
```
- Side-by-side stereo: বাম/ডান viewport, IPD থেকে eye offset, FOV projection।
- Scene (Scene.kt): procedural আকাশ gradient, মাটির grid, বাতাসের কণা (moving points), floating panel ৫টা: ঘড়ি (live time/date texture), সিনেমা, সেটিংস, সম্পর্কে, বের হোন + recenter panel ছোট। Panel texture Bitmap+Canvas দিয়ে Bengali text (Strings থেকে), rounded rect, icon glyph আঁকা।
- Gaze cursor মাঝখানে (ring + dwell progress arc), hover panel highlight।
- Distortion: scene FBO-তে render (qualityScale), তারপর fullscreen quad-এ barrel distortion shader + chromatic aberration (toggle) + vignette (toggle)। distortionOn=false হলে সোজা blit।
- Panel অবস্থান: সামনে arc-এ, gaze দিয়ে পৌঁছানো যায় এমন কোণে। GazeInput register এখানেই।
- Clock texture প্রতি সেকেন্ডে update (GL thread-এ নিরাপদভাবে)।
- কোনো allocation প্রতি frame-এ নয় (pre-allocate)।

## vr/MediaScreen.kt + CinemaRenderer.kt contract (Team D)
```kotlin
class CinemaRenderer(ctx, settings, tracker, mediaUri: android.net.Uri, isVideo: Boolean, onExit: () -> Unit) : GLSurfaceView.Renderer {
  fun togglePlayPause(); fun toggleSbs(); fun toggle360(); fun release()
  @Volatile var fps: Int
}
```
- Video: MediaPlayer + SurfaceTexture (GL_TEXTURE_EXTERNAL_OES), বড় curved/flat screen সামনে, stereo দুই চোখে।
- Photo: Bitmap texture (বড় ছবি downsample), flat screen; 360 toggle-এ equirect sphere ভিতর থেকে।
- SBS toggle: texture-এর বাম/ডান অর্ধেক প্রতি চোখে।
- একই distortion pipeline (Team A-র GlUtils shader helper ব্যবহার করো — GlUtils-এ `object GlUtils` থাকবে: compileProgram, createTexture(Bitmap), distortion fragment shader string `DISTORTION_FS`, fullscreen quad helper; Team A এই API দেবে, Team D ধরে নিয়ে লিখবে)।
- Error হলে onExit + toast (Activity সামলাবে)।

## Activity গুলো
- MainActivity (Team C): 2D Bengali home — logo, app নাম, tagline, বোতাম: VR শুরু (AlignmentActivity হয়ে VrActivity), সিনেমা (picker: video/photo → CinemaActivity intent extras uri/type), সেটিংস, সম্পর্কে। Developer credit footer।
- AlignmentActivity (Team C): center line + lens alignment guide + নির্দেশনা, "চালিয়ে যান" → VrActivity।
- SettingsActivity (Team C): সব Settings field-এর control (slider/switch/preset বোতাম), সঙ্গে সঙ্গে save, ভাষা বদলালে UI refresh। Reset বোতাম।
- AboutActivity (Team C): logo, নাম, version, Md Rakibul, Rakib Friend Group, controls নির্দেশনা।
- VrActivity (Team B): fullscreen landscape GLSurfaceView (VrRenderer), FPS overlay (settings অনুযায়ী), battery/heat HUD সতর্কতা, brightness + keep-screen-on প্রয়োগ, tap=click, drag=look fallback, gamepad/remote key (A/Enter=click, B/Esc=back, X=recenter, Y=home panel-এ ফেরা/মেনু), volume key দিয়ে recenter-ও। onAction: cinema→picker intent (MainActivity-র মতো), settings→SettingsActivity, about→AboutActivity, exit→finish।
- CinemaActivity (Team D): extras থেকে uri/type, GLSurfaceView+CinemaRenderer, tap=play/pause, key: A/Enter play-pause, B/Esc back, X SBS, Y 360, FPS overlay, heat সতর্কতা।

Intent extras: CinemaActivity: "uri" (String), "isVideo" (Boolean)। Picker: ACTION_OPEN_DOCUMENT, type video/* বা image/*, persistable permission নাও।

## Manifest (Team F)
Activities: .MainActivity (LAUNCHER), .AlignmentActivity, .SettingsActivity, .AboutActivity, .VrActivity, .CinemaActivity। VR/Cinema landscape, configChanges orientation|screenSize|keyboardHidden। uses-feature glEsVersion 0x00020000 required, sensor features required=false। কোনো dangerous permission নয়। App label "বাতাস VR", icon @mipmap/ic_launcher, roundIcon @mipmap/ic_launcher_round।

## সততার নিয়ম
Fake/decorative button নয় — যা wire হয়নি তা UI-তে নয়। 60fps দাবি নয়। Phone test হয়নি। প্রতিটা টিম শেষে report: কোন file লিখলে, কী wire হলো, কী বাকি/ঝুঁকি।
