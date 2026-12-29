package com.rakibfriendgroup.batashvr

import com.rakibfriendgroup.batashvr.core.Strings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Team G QA — Strings contract test (ARCHITECTURE.md):
 *  - আবশ্যিক সব key-তে bn ও en দুটো লেখাই আছে (key নিজে ফেরত আসা = লেখা নেই),
 *  - bn লেখায় বাংলা হরফ (U+0980..U+09FF) আছে,
 *  - en লেখায় বাংলা হরফ নেই (থাকলে বুঝতে হবে en অনুবাদ নেই, bn fallback চলছে)।
 *
 * ব্যতিক্রম: headset preset-এর brand নাম (VR Box / Cardboard / Shinecon) দুই
 * ভাষাতেই Latin হরফে থাকে — ওগুলো proper name, Banglish নয়।
 */
class StringsTest {

    companion object {
        /** ARCHITECTURE.md-এ আবশ্যিক বলে দেওয়া key-গুলো। */
        val REQUIRED_KEYS = listOf(
            "app_name", "tagline", "start_vr", "cinema", "settings", "about",
            "exit", "back", "home", "language", "headset_preset", "ipd", "fov",
            "distortion", "distortion_strength", "chromatic", "quality",
            "fps_counter", "vignette", "brightness", "dwell", "sensitivity",
            "keep_screen_on", "seated", "recenter", "clock", "date",
            "choose_video", "choose_photo", "play_pause_hint", "sbs",
            "photo360", "alignment_title", "alignment_body", "continue_btn",
            "developer", "version", "heat_warning", "battery", "loading",
            "no_sensor", "tap_to_click", "gaze_hint", "controls_hint",
            "about_body", "preset_vrbox", "preset_cardboard", "preset_shinecon",
            "preset_generic", "on", "off", "reset_settings", "saved",
            "media_error", "pick_media_first", "vr_home", "panel_clock",
            "panel_cinema", "panel_settings", "panel_about", "panel_exit"
        )

        /** Brand/proper নাম — bn-তেও Latin হরফ বৈধ, bn == en বৈধ। */
        val BRAND_KEYS = setOf("preset_vrbox", "preset_cardboard", "preset_shinecon", "app_name")
        // App-এর নাম "বাতাস VR" দুই ভাষাতেই বাংলা হরফে (Rakib-এর নির্দেশ: সব জায়গায় বাংলা, Banglish নয়)
        val BN_IN_EN_KEYS = setOf("app_name", "about_body")

        fun hasBengaliScript(text: String): Boolean =
            text.any { it.code in 0x0980..0x09FF }
    }

    @Test
    fun allRequiredKeys_haveBengaliText() {
        for (key in REQUIRED_KEYS) {
            val bn = Strings.t(key, "bn")
            assertTrue("bn লেখা ফাঁকা: $key", bn.isNotBlank())
            assertNotEquals("bn লেখা নেই (key ফেরত এসেছে): $key", key, bn)
        }
    }

    @Test
    fun allRequiredKeys_haveEnglishText() {
        for (key in REQUIRED_KEYS) {
            val en = Strings.t(key, "en")
            assertTrue("en লেখা ফাঁকা: $key", en.isNotBlank())
            assertNotEquals("en লেখা নেই (key ফেরত এসেছে): $key", key, en)
            if (key !in BN_IN_EN_KEYS) {
                assertTrue(
                    "en লেখায় বাংলা হরফ — en অনুবাদ নেই, bn fallback চলছে: $key = $en",
                    !hasBengaliScript(en)
                )
            }
        }
    }

    @Test
    fun bengaliText_usesBengaliScript() {
        for (key in REQUIRED_KEYS) {
            if (key in BRAND_KEYS) continue
            val bn = Strings.t(key, "bn")
            assertTrue(
                "bn লেখায় বাংলা হরফ নেই (Banglish সন্দেহ): $key = $bn",
                hasBengaliScript(bn)
            )
        }
    }

    @Test
    fun bengaliAndEnglish_differ() {
        for (key in REQUIRED_KEYS) {
            if (key in BRAND_KEYS) continue
            assertNotEquals(
                "bn ও en একই লেখা — একটা অনুবাদ বাদ পড়েছে: $key",
                Strings.t(key, "bn"), Strings.t(key, "en")
            )
        }
    }

    @Test
    fun appName_isBengaliScript() {
        // App-এর নাম বাংলা হরফে "বাতাস VR" — Roman হরফে নয়।
        assertEquals("বাতাস VR", Strings.t("app_name", "bn"))
    }

    /**
     * Strings-এর ভিতরে bn/en table (Map) থাকলে তাদের key-তালিকা হুবহু এক
     * হতে হবে এবং আবশ্যিক key সব থাকতে হবে — নতুন key যোগ হলে এক ভাষায়
     * যোগ করে অন্য ভাষায় ভুলে যাওয়া এখানে ধরা পড়বে।
     * Table বাইরে থেকে দেখা না গেলে (refactor হলে) test skip হবে, fail নয় —
     * তখন উপরের REQUIRED_KEYS test-গুলোই ভরসা (QA-BN.md-তে ঝুঁকি লেখা আছে)।
     */
    @Test
    fun languageTables_haveSameKeys() {
        val maps = Strings::class.java.declaredFields
            .filter { Map::class.java.isAssignableFrom(it.type) }
            .mapNotNull { field ->
                field.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                field.get(Strings) as? Map<String, String>
            }
            .filter { it.isNotEmpty() }
        assumeTrue(
            "Strings-এর ভিতরে bn/en table পাওয়া যায়নি — এই test skip",
            maps.size >= 2
        )
        val first = maps.first().keys
        for (map in maps.drop(1)) {
            assertEquals(
                "bn/en table-এর key মিলছে না। শুধু একটায় আছে: " +
                    ((first - map.keys) + (map.keys - first)),
                first, map.keys
            )
        }
        assertTrue(
            "table-এ আবশ্যিক key বাদ: ${REQUIRED_KEYS - first}",
            first.containsAll(REQUIRED_KEYS)
        )
    }
}
