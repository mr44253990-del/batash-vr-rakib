package com.rakibfriendgroup.batashvr.vr

import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Gaze (চোখের দৃষ্টি) দিয়ে panel বাছাই + dwell click — clean-room original।
 *
 * ব্যবহার (Team A renderer):
 *  - register(id, dir, radiusDeg) দিয়ে প্রতিটি panel-এর কেন্দ্রের দিক (normalized
 *    direction, world space) ও কৌণিক ব্যাসার্ধ নথিভুক্ত করো। একই id আবার
 *    register করলে দিক/radius হালনাগাদ হয়, চলমান dwell timer নষ্ট হয় না।
 *  - প্রতি frame-এ update(forward, nowMs) ডাকো। Forward কোনো panel-এর radius-এর
 *    ভিতরে থাকলে সেটা hover; একটানা dwellMs ধরে hover থাকলে একবারই panel id
 *    ফেরত আসে (dwell click)।
 *  - Dwell fire হওয়ার পর forward ওই panel ছেড়ে না যাওয়া পর্যন্ত আবার fire হবে
 *    না (re-arm)। অন্য panel-এ সরাসরি গেলে সেই panel-এর dwell নতুন করে শুরু হয়।
 *  - hoverId() / dwellProgress() দিয়ে cursor ring ও panel highlight আঁকো।
 *  - clickNow(): tap / remote click — hover থাকলে সেই id সঙ্গে সঙ্গে ফেরত দেয়
 *    এবং dwell-কে fired ধরে নেয়, যাতে একই hover-এ dwell আবার fire করে
 *    double action না ঘটায়।
 *
 * একাধিক panel overlap করলে যার কেন্দ্র forward-এর সবচেয়ে কাছে (সবচেয়ে বড়
 * dot product) সেটাই hover হয়।
 *
 * Thread-safety: update/hoverId/dwellProgress GL thread থেকে, clickNow UI
 * thread থেকে আসতে পারে — সব method synchronized। update-এ allocation নেই।
 */
class GazeInput(private val dwellMs: Int) {

    private class Panel(
        var dirX: Float,
        var dirY: Float,
        var dirZ: Float,
        var cosRadius: Float
    )

    private val panels = LinkedHashMap<String, Panel>()

    private var hover: String? = null
    private var hoverSinceMs: Long = 0L
    private var progress: Float = 0f
    /** যে panel-এ dwell/click ইতিমধ্যে fire হয়েছে; ছেড়ে গেলে re-arm হয়। */
    private var firedId: String? = null

    /**
     * Panel নথিভুক্ত/হালনাগাদ করো। [dir] normalized না হলেও চলবে (ভিতরে
     * normalize হয়); শূন্য vector হলে উপেক্ষা করা হয়। [radiusDeg] 0..90-তে clamp হয়।
     */
    @Synchronized
    fun register(id: String, dir: FloatArray, radiusDeg: Float) {
        if (dir.size < 3) return
        val len = sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
        if (len < 1e-6f) return
        val cosR = cos(radiusDeg.coerceIn(0f, 90f) * DEG_TO_RAD)
        val existing = panels[id]
        if (existing != null) {
            existing.dirX = dir[0] / len
            existing.dirY = dir[1] / len
            existing.dirZ = dir[2] / len
            existing.cosRadius = cosR
        } else {
            panels[id] = Panel(dir[0] / len, dir[1] / len, dir[2] / len, cosR)
        }
    }

    /** সব panel মুছে ফেলো (scene বদলালে)। Hover/dwell state-ও reset হয়। */
    @Synchronized
    fun clear() {
        panels.clear()
        hover = null
        firedId = null
        progress = 0f
    }

    /**
     * প্রতি frame-এ ডাকো। Dwell সম্পূর্ণ হলে panel id ফেরত দেয় (একবারই),
     * নইলে null। [forward] normalized না হলেও চলবে। [nowMs] monotonic
     * (যেমন SystemClock.uptimeMillis) হওয়া উচিত।
     */
    @Synchronized
    fun update(forward: FloatArray, nowMs: Long): String? {
        if (forward.size < 3) return null
        val len = sqrt(forward[0] * forward[0] + forward[1] * forward[1] + forward[2] * forward[2])
        if (len < 1e-6f) {
            hover = null
            firedId = null
            progress = 0f
            return null
        }
        val fx = forward[0] / len
        val fy = forward[1] / len
        val fz = forward[2] / len

        // Radius-এর ভিতরে থাকা panel গুলোর মধ্যে কেন্দ্রের সবচেয়ে কাছেরটা hover।
        var bestId: String? = null
        var bestDot = -2f
        for ((id, panel) in panels) {
            val dot = fx * panel.dirX + fy * panel.dirY + fz * panel.dirZ
            if (dot >= panel.cosRadius && dot > bestDot) {
                bestDot = dot
                bestId = id
            }
        }

        if (bestId == null) {
            // কোনো panel-এ নেই: hover শেষ, re-arm।
            hover = null
            firedId = null
            progress = 0f
            return null
        }

        if (bestId != hover) {
            // নতুন panel-এ ঢুকলাম: dwell নতুন করে শুরু; আগের fired panel
            // ছেড়ে এসেছি বলে re-arm হয়ে গেছে।
            hover = bestId
            hoverSinceMs = nowMs
            progress = 0f
            if (firedId != bestId) firedId = null
        }

        if (firedId == bestId) {
            // ইতিমধ্যে fire হয়েছে; panel না ছাড়া পর্যন্ত আবার নয়।
            progress = 1f
            return null
        }

        if (dwellMs <= 0) {
            firedId = bestId
            progress = 1f
            return bestId
        }

        var elapsed = nowMs - hoverSinceMs
        if (elapsed < 0L) {
            // ঘড়ি পিছিয়ে গেছে (monotonic না হলে): timer আবার শুরু।
            hoverSinceMs = nowMs
            elapsed = 0L
        }
        progress = (elapsed.toFloat() / dwellMs.toFloat()).coerceIn(0f, 1f)
        if (elapsed >= dwellMs) {
            firedId = bestId
            progress = 1f
            return bestId
        }
        return null
    }

    /** বর্তমানে hover করা panel-এর id, না থাকলে null। */
    @Synchronized
    fun hoverId(): String? = hover

    /** Dwell অগ্রগতি 0..1 (fire হয়ে গেলে ও hover থাকলে 1)। */
    @Synchronized
    fun dwellProgress(): Float = progress

    /**
     * Tap / remote click: hover থাকলে সেই panel id ফেরত দেয়, নইলে null।
     * একই hover-এ পরে dwell যাতে আবার fire না করে, fired ধরে নেওয়া হয়।
     */
    @Synchronized
    fun clickNow(): String? {
        val id = hover ?: return null
        firedId = id
        progress = 1f
        return id
    }

    private companion object {
        const val DEG_TO_RAD = 0.017453292f
    }
}
