package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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
import com.rakibfriendgroup.batashvr.vr.CinemaRenderer
import com.rakibfriendgroup.batashvr.vr.HeadTracker
import java.util.Locale
import kotlin.math.abs

/**
 * সিনেমা screen: intent extras "uri" (String) ও "isVideo" (Boolean) থেকে
 * media নিয়ে fullscreen landscape GLSurfaceView-তে [CinemaRenderer] চালায়।
 *
 * Controls:
 *  - Tap = video play/pause, drag = look (tracker.addTouchDelta)।
 *  - Gamepad/remote: A / Enter / DPAD_CENTER = play-pause,
 *    B / Back / Esc = ফিরে যান, X = SBS toggle, Y = ৩৬০° toggle (ছবিতে)।
 *  - Volume বোতাম স্বাভাবিক volume-ই থাকে।
 *
 * FPS overlay settings অনুযায়ী; battery 42°C বা বেশি হলে heat সতর্কতা।
 * Brightness ও keep-screen-on settings থেকে প্রয়োগ হয়। onPause-এ
 * MediaPlayer/SurfaceTexture মুক্ত হয় (renderer.release), resume-এ
 * অবস্থান থেকে আবার তৈরি হয়; onDestroy-তে চূড়ান্ত release।
 */
class CinemaActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var tracker: HeadTracker
    private lateinit var renderer: CinemaRenderer
    private lateinit var glView: GLSurfaceView
    private lateinit var hudView: TextView
    private var isVideo: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var setupDone: Boolean = false
    private var firstResume: Boolean = true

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
        val uriString = intent?.getStringExtra("uri")
        isVideo = intent?.getBooleanExtra("isVideo", false) ?: false
        if (uriString.isNullOrBlank()) {
            Toast.makeText(
                this, Strings.t("media_error", settings.language), Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }

        tracker = HeadTracker(this)
        renderer = CinemaRenderer(
            this, settings, tracker, Uri.parse(uriString), isVideo
        ) {
            // Renderer error main thread-এ জানায়; তবু UI কাজ এখানেই নিশ্চিত করো।
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this,
                        Strings.t("media_error", settings.language),
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
            }
        }

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        applyFullscreen()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            // Context preserve নয়: pause-এ context ধ্বংস, resume-এ renderer
            // সব GL resource ও media নতুন করে তৈরি করে (অবস্থান মনে থাকে)।
            preserveEGLContextOnPause = false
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
            setBackgroundColor(Color.BLACK)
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
        setupDone = true

        if (isVideo) {
            audioFocusRequest = AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN
            )
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    ) {
                        renderer.pausePlayback()
                    }
                }
                .build()
        }

        applySettingsToWindowAndTracker()
        Toast.makeText(
            this,
            Strings.t("cinema_controls_hint", settings.language),
            Toast.LENGTH_LONG
        ).show()
        if (!tracker.hasSensor) {
            Toast.makeText(
                this, Strings.t("no_sensor", settings.language), Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!setupDone) return
        // Settings বদলে থাকলে একই Settings object-এ বসাও, যাতে renderer
        // (যে এই object-টাই ধরে আছে) হালনাগাদ মান পায়।
        copySettings(Prefs.load(this), settings)
        applySettingsToWindowAndTracker()
        applyFullscreen()
        tracker.start()
        if (firstResume) {
            firstResume = false
            tracker.recenter()
        }
        glView.onResume()
        audioFocusRequest?.let { request ->
            (getSystemService(AUDIO_SERVICE) as? AudioManager)
                ?.requestAudioFocus(request)
        }
        hudHandler.removeCallbacks(hudTick)
        hudHandler.post(hudTick)
    }

    override fun onPause() {
        hudHandler.removeCallbacks(hudTick)
        audioFocusRequest?.let { request ->
            (getSystemService(AUDIO_SERVICE) as? AudioManager)
                ?.abandonAudioFocusRequest(request)
        }
        if (setupDone) {
            // MediaPlayer + SurfaceTexture মুক্ত; অবস্থান/চলছিল কিনা renderer
            // মনে রাখে, resume-এ সেখান থেকে আবার তৈরি হয়।
            renderer.release()
            glView.onPause()
            tracker.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        hudHandler.removeCallbacks(hudTick)
        if (setupDone) {
            renderer.markDestroyed()
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && setupDone) applyFullscreen()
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
                    (abs(event.x - downX) > TOUCH_SLOP_PX ||
                        abs(event.y - downY) > TOUCH_SLOP_PX)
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
                    renderer.togglePlayPause()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (!setupDone) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (event == null || event.repeatCount == 0) {
                    renderer.togglePlayPause()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> {
                finish()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_X -> {
                if (event == null || event.repeatCount == 0) {
                    renderer.toggleSbs()
                    showToggleToast("sbs", renderer.sbsEnabled)
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_Y -> {
                if (event == null || event.repeatCount == 0) {
                    if (!isVideo) {
                        renderer.toggle360()
                        showToggleToast("photo360", renderer.mode360Enabled)
                    }
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showToggleToast(key: String, enabled: Boolean) {
        val text = Strings.t(key, settings.language) + ": " +
            Strings.t(if (enabled) "on" else "off", settings.language)
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    // -------------------------------------------------------------------- HUD

    /** FPS (settings অনুযায়ী) + battery temperature; 42°C+ হলে সতর্কতা। */
    private fun updateHud() {
        if (!setupDone) return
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
                controller.hide(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
                )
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
        const val HUD_INTERVAL_MS = 500L
        const val HEAT_LIMIT_C = 42f
        const val TOUCH_SLOP_PX = 24f
        const val TAP_MAX_MS = 500L
    }
}
