package com.rakibfriendgroup.batashvr.core

import android.content.Context

/**
 * বাতাস VR-এর সব সেটিংস। ARCHITECTURE.md-এর contract হুবহু মানা হয়েছে।
 */
data class Settings(
    var language: String = "bn",           // "bn" | "en"
    var headsetPreset: String = "vrbox",   // "vrbox" | "cardboard" | "shinecon" | "generic"
    var ipdMm: Float = 64f,                // 50..80
    var fovDeg: Float = 90f,               // 60..120
    var distortionOn: Boolean = true,
    var distortionStrength: Float = 0.22f, // 0..0.5
    var chromaticOn: Boolean = true,
    var qualityScale: Float = 0.85f,       // 0.5..1.0
    var fpsCounter: Boolean = true,
    var vignette: Boolean = true,
    var brightness: Float = 0.9f,          // 0.1..1.0
    var dwellMs: Int = 1200,               // 400..3000
    var sensitivity: Float = 1.0f,         // 0.5..1.8
    var keepScreenOn: Boolean = true,
    var seatedMode: Boolean = true
)

object Prefs {

    private const val PREFS_NAME = "batashvr"

    private const val KEY_LANGUAGE = "language"
    private const val KEY_HEADSET_PRESET = "headsetPreset"
    private const val KEY_IPD_MM = "ipdMm"
    private const val KEY_FOV_DEG = "fovDeg"
    private const val KEY_DISTORTION_ON = "distortionOn"
    private const val KEY_DISTORTION_STRENGTH = "distortionStrength"
    private const val KEY_CHROMATIC_ON = "chromaticOn"
    private const val KEY_QUALITY_SCALE = "qualityScale"
    private const val KEY_FPS_COUNTER = "fpsCounter"
    private const val KEY_VIGNETTE = "vignette"
    private const val KEY_BRIGHTNESS = "brightness"
    private const val KEY_DWELL_MS = "dwellMs"
    private const val KEY_SENSITIVITY = "sensitivity"
    private const val KEY_KEEP_SCREEN_ON = "keepScreenOn"
    private const val KEY_SEATED_MODE = "seatedMode"

    private val KNOWN_PRESETS = setOf("vrbox", "cardboard", "shinecon", "generic")

    fun load(ctx: Context): Settings {
        val defaults = Settings()
        val p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val language = p.getString(KEY_LANGUAGE, defaults.language) ?: defaults.language
        val preset = p.getString(KEY_HEADSET_PRESET, defaults.headsetPreset)
            ?: defaults.headsetPreset

        return Settings(
            language = if (language == "en") "en" else "bn",
            headsetPreset = if (preset in KNOWN_PRESETS) preset else defaults.headsetPreset,
            ipdMm = p.getFloat(KEY_IPD_MM, defaults.ipdMm).coerceIn(50f, 80f),
            fovDeg = p.getFloat(KEY_FOV_DEG, defaults.fovDeg).coerceIn(60f, 120f),
            distortionOn = p.getBoolean(KEY_DISTORTION_ON, defaults.distortionOn),
            distortionStrength = p.getFloat(
                KEY_DISTORTION_STRENGTH, defaults.distortionStrength
            ).coerceIn(0f, 0.5f),
            chromaticOn = p.getBoolean(KEY_CHROMATIC_ON, defaults.chromaticOn),
            qualityScale = p.getFloat(KEY_QUALITY_SCALE, defaults.qualityScale)
                .coerceIn(0.5f, 1.0f),
            fpsCounter = p.getBoolean(KEY_FPS_COUNTER, defaults.fpsCounter),
            vignette = p.getBoolean(KEY_VIGNETTE, defaults.vignette),
            brightness = p.getFloat(KEY_BRIGHTNESS, defaults.brightness).coerceIn(0.1f, 1.0f),
            dwellMs = p.getInt(KEY_DWELL_MS, defaults.dwellMs).coerceIn(400, 3000),
            sensitivity = p.getFloat(KEY_SENSITIVITY, defaults.sensitivity).coerceIn(0.5f, 1.8f),
            keepScreenOn = p.getBoolean(KEY_KEEP_SCREEN_ON, defaults.keepScreenOn),
            seatedMode = p.getBoolean(KEY_SEATED_MODE, defaults.seatedMode)
        )
    }

    fun save(ctx: Context, s: Settings) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, if (s.language == "en") "en" else "bn")
            .putString(
                KEY_HEADSET_PRESET,
                if (s.headsetPreset in KNOWN_PRESETS) s.headsetPreset else "vrbox"
            )
            .putFloat(KEY_IPD_MM, s.ipdMm.coerceIn(50f, 80f))
            .putFloat(KEY_FOV_DEG, s.fovDeg.coerceIn(60f, 120f))
            .putBoolean(KEY_DISTORTION_ON, s.distortionOn)
            .putFloat(KEY_DISTORTION_STRENGTH, s.distortionStrength.coerceIn(0f, 0.5f))
            .putBoolean(KEY_CHROMATIC_ON, s.chromaticOn)
            .putFloat(KEY_QUALITY_SCALE, s.qualityScale.coerceIn(0.5f, 1.0f))
            .putBoolean(KEY_FPS_COUNTER, s.fpsCounter)
            .putBoolean(KEY_VIGNETTE, s.vignette)
            .putFloat(KEY_BRIGHTNESS, s.brightness.coerceIn(0.1f, 1.0f))
            .putInt(KEY_DWELL_MS, s.dwellMs.coerceIn(400, 3000))
            .putFloat(KEY_SENSITIVITY, s.sensitivity.coerceIn(0.5f, 1.8f))
            .putBoolean(KEY_KEEP_SCREEN_ON, s.keepScreenOn)
            .putBoolean(KEY_SEATED_MODE, s.seatedMode)
            .apply()
    }

    /**
     * Headset preset অনুযায়ী IPD, FOV ও distortion strength বসায়।
     * অজানা preset হলে "generic" মান বসে।
     */
    fun applyPreset(s: Settings, preset: String) {
        when (preset) {
            "vrbox" -> {
                s.headsetPreset = "vrbox"
                s.ipdMm = 64f
                s.fovDeg = 90f
                s.distortionStrength = 0.22f
            }
            "cardboard" -> {
                s.headsetPreset = "cardboard"
                s.ipdMm = 63f
                s.fovDeg = 85f
                s.distortionStrength = 0.28f
            }
            "shinecon" -> {
                s.headsetPreset = "shinecon"
                s.ipdMm = 64f
                s.fovDeg = 95f
                s.distortionStrength = 0.18f
            }
            else -> {
                s.headsetPreset = "generic"
                s.ipdMm = 64f
                s.fovDeg = 80f
                s.distortionStrength = 0.15f
            }
        }
    }
}
