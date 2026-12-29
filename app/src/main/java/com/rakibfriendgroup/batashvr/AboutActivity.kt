package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Strings

/**
 * সম্পর্কে স্ক্রিন: logo, নাম, সংস্করণ, developer, controls ও সতর্কতা।
 */
class AboutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        batashWindowColors()
        val lang = Prefs.load(this).language

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(batashDp(28), batashDp(36), batashDp(28), batashDp(28))
            layoutParams = LinearLayout.LayoutParams(
                batashContentWidth(), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }

        column.addView(batashLogo(120))
        column.addView(batashSpacer(14))
        column.addView(batashText(Strings.t("app_name", lang), 34f, bold = true, center = true))
        column.addView(batashSpacer(6))
        column.addView(
            batashText(
                "${Strings.t("version", lang)} 1.0.0",
                15f, BatashUi.TEXT_SOFT, center = true
            )
        )
        column.addView(batashSpacer(10))
        column.addView(
            batashText(
                "${Strings.t("developer", lang)}: Md Rakibul\nRakib Friend Group",
                16f, BatashUi.TEXT_MAIN, bold = true, center = true
            )
        )
        column.addView(batashSpacer(24))

        // অ্যাপ পরিচিতি + controls নির্দেশনা (about_body-তেই দুটোই আছে)
        column.addView(batashText(Strings.t("about_body", lang), 16f, BatashUi.TEXT_SOFT))
        column.addView(batashSpacer(18))
        column.addView(batashText(Strings.t("controls_hint", lang), 16f, BatashUi.TEXT_SOFT))
        column.addView(batashSpacer(18))
        // সতর্কতা: বসে ব্যবহার, বিরতি, চোখের বিশ্রাম
        column.addView(batashText(Strings.t("heat_warning", lang), 16f, BatashUi.ACCENT))
        column.addView(batashSpacer(28))

        val backButton = batashButton(Strings.t("back", lang), primary = true) { finish() }
        backButton.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        column.addView(backButton)

        val scroll = ScrollView(this).apply {
            background = batashBackground()
            isFillViewport = true
            addView(column)
        }
        setContentView(scroll)
    }
}
