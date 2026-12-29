package com.rakibfriendgroup.batashvr

import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Team G QA — Settings default মান ও Prefs.applyPreset-এর pure-logic test।
 * Android framework ছোঁয়া হয় না (load/save-এর Context লাগে, সেটা phone-এ যাচাই হবে)।
 * মানগুলো ARCHITECTURE.md-এর contract থেকে নেওয়া।
 */
class PrefsTest {

    @Test
    fun defaults_matchContract() {
        val s = Settings()
        assertEquals("bn", s.language)
        assertEquals("vrbox", s.headsetPreset)
        assertEquals(64.0, s.ipdMm.toDouble(), 0.001)
        assertEquals(90.0, s.fovDeg.toDouble(), 0.001)
        assertTrue(s.distortionOn)
        assertEquals(0.22, s.distortionStrength.toDouble(), 0.001)
        assertTrue(s.chromaticOn)
        assertEquals(0.85, s.qualityScale.toDouble(), 0.001)
        assertTrue(s.fpsCounter)
        assertTrue(s.vignette)
        assertEquals(0.9, s.brightness.toDouble(), 0.001)
        assertEquals(1200, s.dwellMs)
        assertEquals(1.0, s.sensitivity.toDouble(), 0.001)
        assertTrue(s.keepScreenOn)
        assertTrue(s.seatedMode)
    }

    @Test
    fun defaults_withinContractRanges() {
        val s = Settings()
        assertTrue("ipdMm 50..80", s.ipdMm in 50f..80f)
        assertTrue("fovDeg 60..120", s.fovDeg in 60f..120f)
        assertTrue("distortionStrength 0..0.5", s.distortionStrength in 0f..0.5f)
        assertTrue("qualityScale 0.5..1.0", s.qualityScale in 0.5f..1.0f)
        assertTrue("brightness 0.1..1.0", s.brightness in 0.1f..1.0f)
        assertTrue("dwellMs 400..3000", s.dwellMs in 400..3000)
        assertTrue("sensitivity 0.5..1.8", s.sensitivity in 0.5f..1.8f)
        assertTrue(s.language == "bn" || s.language == "en")
        assertTrue(
            s.headsetPreset in setOf("vrbox", "cardboard", "shinecon", "generic")
        )
    }

    private fun assertPreset(preset: String, ipd: Double, fov: Double, k: Double) {
        // আগের মান ইচ্ছে করে অন্য রেখে দেখি preset সত্যিই বসায় কিনা
        val s = Settings(ipdMm = 55f, fovDeg = 70f, distortionStrength = 0.4f)
        Prefs.applyPreset(s, preset)
        assertEquals("preset নাম", preset, s.headsetPreset)
        assertEquals("$preset ipd", ipd, s.ipdMm.toDouble(), 0.001)
        assertEquals("$preset fov", fov, s.fovDeg.toDouble(), 0.001)
        assertEquals("$preset distortion k", k, s.distortionStrength.toDouble(), 0.001)
        // preset মানও contract সীমার ভিতরে থাকতে হবে
        assertTrue(s.ipdMm in 50f..80f)
        assertTrue(s.fovDeg in 60f..120f)
        assertTrue(s.distortionStrength in 0f..0.5f)
    }

    @Test
    fun preset_vrbox() = assertPreset("vrbox", 64.0, 90.0, 0.22)

    @Test
    fun preset_cardboard() = assertPreset("cardboard", 63.0, 85.0, 0.28)

    @Test
    fun preset_shinecon() = assertPreset("shinecon", 64.0, 95.0, 0.18)

    @Test
    fun preset_generic() = assertPreset("generic", 64.0, 80.0, 0.15)

    @Test
    fun applyPreset_doesNotTouchOtherSettings() {
        val s = Settings(
            language = "en",
            distortionOn = false,
            chromaticOn = false,
            qualityScale = 0.6f,
            fpsCounter = false,
            vignette = false,
            brightness = 0.5f,
            dwellMs = 800,
            sensitivity = 1.4f,
            keepScreenOn = false,
            seatedMode = false
        )
        Prefs.applyPreset(s, "cardboard")
        assertEquals("en", s.language)
        assertEquals(false, s.distortionOn)
        assertEquals(false, s.chromaticOn)
        assertEquals(0.6, s.qualityScale.toDouble(), 0.001)
        assertEquals(false, s.fpsCounter)
        assertEquals(false, s.vignette)
        assertEquals(0.5, s.brightness.toDouble(), 0.001)
        assertEquals(800, s.dwellMs)
        assertEquals(1.4, s.sensitivity.toDouble(), 0.001)
        assertEquals(false, s.keepScreenOn)
        assertEquals(false, s.seatedMode)
    }

    @Test
    fun applyPreset_unknownFallsBackToGeneric() {
        // Prefs.kt-এর documented আচরণ: অজানা preset হলে generic মান বসে,
        // crash নয়, সীমার বাইরের মানও নয়।
        val s = Settings()
        Prefs.applyPreset(s, "no-such-headset")
        assertEquals("generic", s.headsetPreset)
        assertEquals(64.0, s.ipdMm.toDouble(), 0.001)
        assertEquals(80.0, s.fovDeg.toDouble(), 0.001)
        assertEquals(0.15, s.distortionStrength.toDouble(), 0.001)
    }
}
