package com.rakibfriendgroup.batashvr

import com.rakibfriendgroup.batashvr.vr.GazeInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Team G QA — GazeInput dwell logic test (ARCHITECTURE.md contract ধরে লেখা;
 * পরে Team B-র আসল GazeInput.kt এসেছে এবং contract মিলেছে — file-এ documented
 * অতিরিক্ত আচরণ: একবার fire হলে panel না ছাড়া পর্যন্ত আবার নয় (re-arm),
 * clickNow-এর পর একই hover-এ dwell আবার fire করে না, overlap-এ কেন্দ্রের
 * সবচেয়ে কাছের panel hover হয় — সেগুলোরও test নিচে আছে):
 *
 *  - register(id, dir, radiusDeg): panel-এর কেন্দ্রের দিক (normalized) + কোণ-ব্যাসার্ধ
 *  - update(forward, nowMs): dwell সম্পূর্ণ হলে panel id, নইলে null।
 *    সময় বাইরে থেকে inject করা হয় — test-এ আসল ঘড়ি লাগে না, sleep-ও নয়।
 *  - hoverId() / dwellProgress() (0..1) / clickNow() (hover থাকলে সেই id)
 *
 * ধরে নেওয়া আচরণ (contract থেকে সরাসরি আসে না, QA-BN.md-তে ঝুঁকি হিসেবে লেখা):
 *  - dwell ঠিক dwellMs পূর্ণ হলেই (>=) সম্পূর্ণ ধরা হয়,
 *  - দৃষ্টি panel থেকে সরে গেলে dwell timer শূন্য থেকে আবার শুরু হয়,
 *  - dwellProgress hover শুরুর মুহূর্তে ~0 এবং মাঝপথে ~0.5।
 */
class GazeInputTest {

    private val dwell = 1200
    private val t0 = 10_000L

    /** সামনে (-Z) দিক। */
    private fun forward() = floatArrayOf(0f, 0f, -1f)

    /** সামনে থেকে [deg] ডিগ্রি ডানে ঘোরা দিক (normalized)। */
    private fun forwardDeg(deg: Double): FloatArray {
        val rad = Math.toRadians(deg)
        return floatArrayOf(sin(rad).toFloat(), 0f, -cos(rad).toFloat())
    }

    private fun gazeWithCenterPanel(dwellMs: Int = dwell): GazeInput {
        val gaze = GazeInput(dwellMs)
        gaze.register("cinema", forward(), 15f)
        return gaze
    }

    @Test
    fun dwell_firesOnlyAfterFullDwellTime() {
        val gaze = gazeWithCenterPanel()
        assertNull(gaze.update(forward(), t0))
        assertNull(gaze.update(forward(), t0 + dwell - 1))
        assertEquals("cinema", gaze.update(forward(), t0 + dwell))
    }

    @Test
    fun dwell_respectsConstructorDwellMs_short() {
        val gaze = gazeWithCenterPanel(dwellMs = 400)
        assertNull(gaze.update(forward(), t0))
        assertNull(gaze.update(forward(), t0 + 399))
        assertEquals("cinema", gaze.update(forward(), t0 + 400))
    }

    @Test
    fun dwell_respectsConstructorDwellMs_long() {
        val gaze = gazeWithCenterPanel(dwellMs = 3000)
        assertNull(gaze.update(forward(), t0))
        // default 1200ms-এ যেন না জ্বলে — constructor-এর মানই চলবে
        assertNull(gaze.update(forward(), t0 + 1200))
        assertNull(gaze.update(forward(), t0 + 2999))
        assertEquals("cinema", gaze.update(forward(), t0 + 3000))
    }

    @Test
    fun hoverAndProgress_trackGaze() {
        val gaze = gazeWithCenterPanel()
        assertNull("update-এর আগে hover নেই", gaze.hoverId())
        assertEquals(0.0, gaze.dwellProgress().toDouble(), 0.001)

        assertNull(gaze.update(forward(), t0))
        assertEquals("cinema", gaze.hoverId())
        assertTrue(
            "hover শুরুর মুহূর্তে progress প্রায় 0: ${gaze.dwellProgress()}",
            gaze.dwellProgress() in 0f..0.1f
        )

        assertNull(gaze.update(forward(), t0 + dwell / 2))
        assertEquals(
            "মাঝপথে progress প্রায় 0.5",
            0.5, gaze.dwellProgress().toDouble(), 0.15
        )
        assertTrue(gaze.dwellProgress() in 0f..1f)
    }

    @Test
    fun lookingAway_clearsHoverAndResetsDwell() {
        val gaze = gazeWithCenterPanel()
        assertNull(gaze.update(forward(), t0))
        assertNull(gaze.update(forward(), t0 + 1000)) // dwell-এর কাছাকাছি

        // দৃষ্টি সরিয়ে নাও (90° ডানে — panel-এর বাইরে)
        assertNull(gaze.update(forwardDeg(90.0), t0 + 1100))
        assertNull(gaze.hoverId())
        assertEquals(0.0, gaze.dwellProgress().toDouble(), 0.001)

        // ফিরে তাকালে পুরো dwell আবার লাগবে — আগের 1000ms জমা থাকবে না
        val back = t0 + 1200
        assertNull(gaze.update(forward(), back))
        assertNull(gaze.update(forward(), back + dwell - 1))
        assertEquals("cinema", gaze.update(forward(), back + dwell))
    }

    @Test
    fun outsideRadius_neverHoversOrFires() {
        val gaze = GazeInput(dwell)
        gaze.register("cinema", forward(), 10f) // ব্যাসার্ধ মাত্র 10°
        // 30° দূরে তাকিয়ে অনেকক্ষণ থাকলেও কিছু হবে না
        assertNull(gaze.update(forwardDeg(30.0), t0))
        assertNull(gaze.hoverId())
        assertNull(gaze.update(forwardDeg(30.0), t0 + dwell * 3))
        assertNull(gaze.hoverId())
        assertEquals(0.0, gaze.dwellProgress().toDouble(), 0.001)
    }

    @Test
    fun insideRadius_hovers() {
        val gaze = GazeInput(dwell)
        gaze.register("cinema", forward(), 10f)
        assertNull(gaze.update(forwardDeg(5.0), t0)) // ব্যাসার্ধের ভিতরে
        assertEquals("cinema", gaze.hoverId())
        assertEquals("cinema", gaze.update(forwardDeg(5.0), t0 + dwell))
    }

    @Test
    fun clickNow_returnsHoveredPanelOnly() {
        val gaze = gazeWithCenterPanel()
        assertNull("hover ছাড়া click-এ কিছু নয়", gaze.clickNow())
        assertNull(gaze.update(forward(), t0))
        assertEquals("cinema", gaze.clickNow())
        // দৃষ্টি সরালে click-ও আর ওই panel দেবে না
        assertNull(gaze.update(forwardDeg(90.0), t0 + 100))
        assertNull(gaze.clickNow())
    }

    @Test
    fun multiplePanels_firesTheOneLookedAt() {
        val gaze = GazeInput(dwell)
        gaze.register("settings", forwardDeg(-30.0), 15f)
        gaze.register("cinema", forwardDeg(30.0), 15f)
        assertNull(gaze.update(forwardDeg(30.0), t0))
        assertEquals("cinema", gaze.hoverId())
        assertEquals("cinema", gaze.update(forwardDeg(30.0), t0 + dwell))
    }

    @Test
    fun dwell_firesOnceUntilPanelIsLeft() {
        val gaze = gazeWithCenterPanel()
        assertNull(gaze.update(forward(), t0))
        assertEquals("cinema", gaze.update(forward(), t0 + dwell))
        // একই panel-এ তাকিয়ে থাকলে বারবার fire হবে না
        assertNull(gaze.update(forward(), t0 + dwell * 2))
        assertNull(gaze.update(forward(), t0 + dwell * 3))
        // panel ছেড়ে ফিরে এলে আবার dwell-এ fire হবে (re-arm)
        assertNull(gaze.update(forwardDeg(90.0), t0 + dwell * 3 + 100))
        val back = t0 + dwell * 3 + 200
        assertNull(gaze.update(forward(), back))
        assertEquals("cinema", gaze.update(forward(), back + dwell))
    }

    @Test
    fun clickNow_preventsDoubleDwellFire() {
        val gaze = gazeWithCenterPanel()
        assertNull(gaze.update(forward(), t0))
        assertEquals("cinema", gaze.clickNow())
        // tap-এর পর একই hover-এ dwell পূর্ণ হলেও দ্বিতীয় action নয়
        assertNull(gaze.update(forward(), t0 + dwell))
        assertNull(gaze.update(forward(), t0 + dwell * 2))
    }

    @Test
    fun overlappingPanels_closestCenterWins() {
        val gaze = GazeInput(dwell)
        gaze.register("settings", forwardDeg(-10.0), 20f)
        gaze.register("cinema", forwardDeg(10.0), 20f)
        // 8° ডানে তাকালে দুটো panel-এর radius-এর ভিতরেই আছি, কিন্তু
        // cinema-র কেন্দ্র কাছে — সেটাই hover হবে
        assertNull(gaze.update(forwardDeg(8.0), t0))
        assertEquals("cinema", gaze.hoverId())
    }

    @Test
    fun noPanelsRegistered_nothingHappens() {
        val gaze = GazeInput(dwell)
        assertNull(gaze.update(forward(), t0))
        assertNull(gaze.update(forward(), t0 + dwell * 2))
        assertNull(gaze.hoverId())
        assertNull(gaze.clickNow())
        assertEquals(0.0, gaze.dwellProgress().toDouble(), 0.001)
    }
}
