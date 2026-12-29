package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Settings
import com.rakibfriendgroup.batashvr.core.Strings
import com.rakibfriendgroup.batashvr.vr.HeadTracker
import com.rakibfriendgroup.batashvr.vr.VrRenderer
import java.util.Locale
import kotlin.math.abs

/**
 * VR home screen: fullscreen landscape GLSurfaceView (Team A-র VrRenderer),
 * head tracking (HeadTracker), gaze/tap/remote input, FPS + battery/heat HUD।
 *
 * Controls:
 *  - Tap (ছোট ছোঁয়া) = click (renderer.onTap — hover panel থাকলে সেটা activate)।
 *  - Drag = look offset (tracker.addTouchDelta) — sensor না থাকলে এটাই look,
 *    sensor থাকলেও সাময়িক offset যোগ হয়; recenter করলে offset মুছে যায়।
 *  - Gamepad/remote: DPAD_CENTER / ENTER / BUTTON_A = click,
 *    BACK / BUTTON_B / ESCAPE = বের হোন, BUTTON_X = recenter,
 *    BUTTON_Y = recenter, VOLUME_UP = recenter।
 *    (BUTTON_Y ও VOLUME_UP ইচ্ছাকৃতভাবে recenter: headset-এর ভিতরে volume
 *    বোতাম আর gamepad Y সহজে পাওয়া যায়, আর recenter সবচেয়ে দরকারি কাজ।
 *    VOLUME_DOWN স্বাভাবিক volume-ই থাকে।)
 *
 * Renderer-এর onAction ("cinema" | "settings" | "about" | "exit" | "recenter")
 * GL thread থেকে আসতে পারে, তাই UI thread-এ post করে সামলানো হয়।
 * Cinema picker: ACTION_OPEN_DOCUMENT, type সব ধরনের + EXTRA_MIME_TYPES
 * (video ও image) — এক picker-এই video/photo; ফলাফলের MIME type দেখে
 * isVideo ঠিক করে CinemaActivity চালু হয় (extras: "uri", "isVideo")।
 */
class VrActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var tracker: HeadTracker
    private lateinit var renderer: VrRenderer
    private lateinit var glView: GLSurfaceView
    private lateinit var hudView: TextView

    private val hudHandler = Handler(Looper.getMainLooper())
    private val hudTick = object : Runnable {
        override fun run() {
            updateHud()
            hudHandler.postDelayed(this, HUD_INTERVAL_MS)
        }
    }

    // Touch state (tap বনাম drag আলাদা করতে)।
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTimeMs = 0L
    private var dragging = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        settings = Prefs.load(this)
        tracker = HeadTracker(this)
        renderer = VrRenderer(this, settings, tracker) { action ->
            // Dwell click GL thread থেকে আসতে পারে — UI কাজ UI thread-এই।
            runOnUiThread { handleAction(action) }
        }

        // Fullscreen landscape। SENSOR_LANDSCAPE: ফোন যেদিকেই landscape করে
        // headset-এ ঢোকানো হোক, display rotation অনুযায়ী tracker remap করবে।
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        applyFullscreen()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, event -> onGlTouch(event) }
        }

        hudView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(24, 12, 24, 12)
            setBackgroundColor(0x66000000)
            isClickable = false
            isFocusable = false
            visibility = View.GONE
        }

        val root = FrameLayout(this).apply {
            addView(
                glView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                hudView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.START
                ).apply {
                    leftMargin = 24
                    topMargin = 24
                }
            )
        }
        setContentView(root)

        applySettingsToWindowAndTracker()

        if (!tracker.hasSensor) {
            Toast.makeText(this, Strings.t("no_sensor", settings.language), Toast.LENGTH_LONG)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        // SettingsActivity থেকে ফিরলে নতুন মান একই Settings object-এ বসাও,
        // যাতে renderer (যে এই object-টাই ধরে আছে) হালনাগাদ মান পায়।
        copySettings(Prefs.load(this), settings)
        applySettingsToWindowAndTracker()
        applyFullscreen()
        tracker.start()
        glView.onResume()
        hudHandler.removeCallbacks(hudTick)
        hudHandler.post(hudTick)
    }

    override fun onPause() {
        hudHandler.removeCallbacks(hudTick)
        glView.onPause()
        tracker.stop()
        super.onPause()
    }

    override fun onDestroy() {
        hudHandler.removeCallbacks(hudTick)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    // ------------------------------------------------------------------ input

    private fun onGlTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                downTimeMs = event.eventTime
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging &&
                    (abs(event.x - downX) > TOUCH_SLOP_PX || abs(event.y - downY) > TOUCH_SLOP_PX)
                ) {
                    dragging = true
                    lastX = event.x; lastY = event.y
                } else if (dragging) {
                    tracker.addTouchDelta(event.x - lastX, event.y - lastY)
                    lastX = event.x; lastY = event.y
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging && event.eventTime - downTimeMs < TAP_MAX_MS) {
                    renderer.onTap()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (event == null || event.repeatCount == 0) renderer.onRemoteClick()
                return true
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_ESCAPE -> {
                finish()
                return true
            }
            // BUTTON_X, BUTTON_Y ও VOLUME_UP — তিনটিই recenter (উপরে document করা)।
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (event == null || event.repeatCount == 0) doRecenter()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ----------------------------------------------------------------- action

    private fun handleAction(action: String) {
        when (action) {
            "cinema" -> openMediaPicker()
            "settings" -> startActivity(Intent(this, SettingsActivity::class.java))
            "about" -> startActivity(Intent(this, AboutActivity::class.java))
            "exit" -> finish()
            "recenter" -> doRecenter()
            // অজানা action উপেক্ষা — ভুয়া button/action নয়।
        }
    }

    private fun doRecenter() {
        tracker.recenter()
        Toast.makeText(this, Strings.t("recenter", settings.language), Toast.LENGTH_SHORT)
            .show()
    }

    private fun openMediaPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // একটাই picker: video ও photo দুটোই বাছা যাবে।
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "image/*"))
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_MEDIA)
        } catch (e: Exception) {
            Toast.makeText(this, Strings.t("media_error", settings.language), Toast.LENGTH_LONG)
                .show()
        }
    }

    @Deprecated("AndroidX ছাড়া framework ActivityResult ব্যবহার হচ্ছে")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_MEDIA || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        // পরে আবার খুলতে পারার জন্য persistable read permission ধরে রাখো।
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            // Permission persist না হলেও এই session-এ URI পড়া যাবে।
        }
        val mime = try {
            contentResolver.getType(uri)
        } catch (e: Exception) {
            null
        }
        val isVideo = when {
            mime != null -> mime.startsWith("video/")
            else -> {
                val s = uri.toString().lowercase(Locale.US)
                s.endsWith(".mp4") || s.endsWith(".mkv") || s.endsWith(".webm") ||
                    s.endsWith(".mov") || s.endsWith(".3gp") || s.endsWith(".avi")
            }
        }
        startActivity(
            Intent(this, CinemaActivity::class.java).apply {
                putExtra("uri", uri.toString())
                putExtra("isVideo", isVideo)
            }
        )
    }

    // -------------------------------------------------------------------- HUD

    /** FPS (settings অনুযায়ী) + battery temperature; 42°C+ হলে বাংলা সতর্কতা। */
    private fun updateHud() {
        val tempC = batteryTemperatureC()
        val hot = tempC != null && tempC >= HEAT_LIMIT_C
        if (!settings.fpsCounter && !hot) {
            hudView.visibility = View.GONE
            return
        }
        val sb = StringBuilder()
        if (settings.fpsCounter) {
            sb.append("FPS ").append(renderer.fps)
        }
        if (tempC != null) {
            if (sb.isNotEmpty()) sb.append("  ·  ")
            sb.append(Strings.t("battery", settings.language))
                .append(' ')
                .append(String.format(Locale.US, "%.1f", tempC))
                .append("°C")
        }
        if (hot) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(Strings.t("heat_warning", settings.language))
        }
        hudView.text = sb.toString()
        hudView.setTextColor(if (hot) 0xFFFFCC66.toInt() else Color.WHITE)
        hudView.visibility = View.VISIBLE
    }

    /** Battery temperature °C-তে; পড়া না গেলে null। */
    private fun batteryTemperatureC(): Float? {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (tenths == Int.MIN_VALUE) return null
        return tenths / 10f
    }

    // ---------------------------------------------------------------- settings

    private fun applySettingsToWindowAndTracker() {
        tracker.sensitivity = settings.sensitivity
        tracker.seatedMode = settings.seatedMode
        val lp = window.attributes
        lp.screenBrightness = settings.brightness.coerceIn(0.1f, 1.0f)
        window.attributes = lp
        if (settings.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (!settings.fpsCounter) {
            // Heat warning থাকলে HUD আবার দেখাবে updateHud; আপাতত লুকাও।
            hudView.visibility = View.GONE
        }
    }

    private fun copySettings(from: Settings, to: Settings) {
        to.language = from.language
        to.headsetPreset = from.headsetPreset
        to.ipdMm = from.ipdMm
        to.fovDeg = from.fovDeg
        to.distortionOn = from.distortionOn
        to.distortionStrength = from.distortionStrength
        to.chromaticOn = from.chromaticOn
        to.qualityScale = from.qualityScale
        to.fpsCounter = from.fpsCounter
        to.vignette = from.vignette
        to.brightness = from.brightness
        to.dwellMs = from.dwellMs
        to.sensitivity = from.sensitivity
        to.keepScreenOn = from.keepScreenOn
        to.seatedMode = from.seatedMode
    }

    private fun applyFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }

    private companion object {
        const val REQUEST_PICK_MEDIA = 1001
        const val HUD_INTERVAL_MS = 500L
        const val HEAT_LIMIT_C = 42f
        const val TOUCH_SLOP_PX = 24f
        const val TAP_MAX_MS = 500L
    }
}
