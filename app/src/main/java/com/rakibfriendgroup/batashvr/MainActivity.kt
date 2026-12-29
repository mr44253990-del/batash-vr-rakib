package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Strings

/**
 * Team C-র shared UI রঙ ও helper (Main/Settings/About/Alignment সবাই ব্যবহার করে)।
 * Programmatic UI — কোনো XML layout নয়, AndroidX নয়।
 */
internal object BatashUi {
    val BG_TOP: Int = Color.parseColor("#062A4D")      // গভীর নীল
    val BG_MID: Int = Color.parseColor("#075E63")      // নীল-সবুজ
    val BG_BOTTOM: Int = Color.parseColor("#0B3D2E")   // গভীর সবুজ
    val ACCENT: Int = Color.parseColor("#2EE6A8")      // বাতাসের সবুজ ঝলক
    val ACCENT_DARK: Int = Color.parseColor("#0E9F6E")
    val TEXT_MAIN: Int = Color.parseColor("#F4FBF8")
    val TEXT_SOFT: Int = Color.parseColor("#C7E8DC")
    val TEXT_MUTED: Int = Color.parseColor("#8FB8AC")
    val CARD: Int = Color.parseColor("#123F4A")
    val CARD_STROKE: Int = Color.parseColor("#2A6B74")
}

internal fun Context.batashDp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

/** গভীর নীল থেকে সবুজে যাওয়া diagonal gradient পটভূমি। */
internal fun batashBackground(): GradientDrawable =
    GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(BatashUi.BG_TOP, BatashUi.BG_MID, BatashUi.BG_BOTTOM)
    )

internal fun Activity.batashWindowColors() {
    window.statusBarColor = BatashUi.BG_TOP
    window.navigationBarColor = BatashUi.BG_BOTTOM
}

/** বড় পর্দায় (landscape) content যেন বেশি ছড়িয়ে না যায় — মাঝখানে সর্বোচ্চ প্রস্থ। */
internal fun Context.batashContentWidth(): Int {
    val screenWidth = resources.displayMetrics.widthPixels
    val maxWidth = batashDp(560)
    return if (screenWidth > maxWidth) maxWidth else ViewGroup.LayoutParams.MATCH_PARENT
}

internal fun Context.batashText(
    text: String,
    sizeSp: Float,
    color: Int = BatashUi.TEXT_MAIN,
    bold: Boolean = false,
    center: Boolean = false
): TextView = TextView(this).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
    if (center) gravity = Gravity.CENTER
    setLineSpacing(0f, 1.15f)
}

/** বড় touch target-সহ গোল-কোণ বোতাম। primary হলে সবুজ, নইলে গাঢ় কার্ড রঙ। */
internal fun Context.batashButton(
    text: String,
    primary: Boolean = false,
    onClick: () -> Unit
): Button {
    val shape = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = batashDp(16).toFloat()
        if (primary) {
            colors = intArrayOf(BatashUi.ACCENT_DARK, BatashUi.ACCENT)
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
        } else {
            setColor(BatashUi.CARD)
            setStroke(batashDp(1), BatashUi.CARD_STROKE)
        }
    }
    val ripple = RippleDrawable(
        ColorStateList.valueOf(Color.argb(70, 255, 255, 255)), shape, null
    )
    return Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 19f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.parseColor("#04331F") else BatashUi.TEXT_MAIN)
        background = ripple
        minHeight = batashDp(60)
        minimumHeight = batashDp(60)
        setPadding(batashDp(20), batashDp(14), batashDp(20), batashDp(14))
        setOnClickListener { onClick() }
    }
}

/** বাংলা ভাষায় সংখ্যা বাংলা হরফে দেখানো (যেমন ৬৪)। */
internal fun batashLocalDigits(text: String, lang: String): String {
    if (lang != "bn") return text
    val bengaliDigits = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
    return buildString(text.length) {
        for (ch in text) append(if (ch in '0'..'9') bengaliDigits[ch - '0'] else ch)
    }
}

internal fun Context.batashLogo(sizeDp: Int): ImageView = ImageView(this).apply {
    setImageResource(R.drawable.logo)
    contentDescription = Strings.t("app_name", Prefs.load(this@batashLogo).language)
    scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = LinearLayout.LayoutParams(batashDp(sizeDp), batashDp(sizeDp))
}

internal fun Context.batashSpacer(heightDp: Int): View = View(this).apply {
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, batashDp(heightDp)
    )
}

/**
 * বাতাস VR-এর 2D হোম স্ক্রিন।
 * বোতাম: VR শুরু → AlignmentActivity, সিনেমা → picker, সেটিংস, সম্পর্কে।
 */
class MainActivity : Activity() {

    private var lang: String = "bn"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        batashWindowColors()
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        // সেটিংস থেকে ভাষা বদলে এলে হোম স্ক্রিন নতুন ভাষায় দেখাও।
        val current = Prefs.load(this).language
        if (current != lang) buildUi()
    }

    private fun buildUi() {
        lang = Prefs.load(this).language

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(batashDp(28), batashDp(36), batashDp(28), batashDp(28))
            layoutParams = LinearLayout.LayoutParams(
                batashContentWidth(), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }

        column.addView(batashLogo(132))
        column.addView(batashSpacer(14))
        column.addView(batashText(Strings.t("app_name", lang), 40f, bold = true, center = true))
        column.addView(batashSpacer(6))
        column.addView(
            batashText(Strings.t("tagline", lang), 16f, BatashUi.TEXT_SOFT, center = true)
        )
        column.addView(batashSpacer(32))

        fun addButton(text: String, primary: Boolean = false, onClick: () -> Unit) {
            val button = batashButton(text, primary, onClick)
            button.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = batashDp(14) }
            column.addView(button)
        }

        addButton(Strings.t("start_vr", lang), primary = true) {
            startActivity(Intent(this, AlignmentActivity::class.java))
        }
        addButton(Strings.t("cinema", lang)) { showCinemaPicker() }
        addButton(Strings.t("settings", lang)) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        addButton(Strings.t("about", lang)) {
            startActivity(Intent(this, AboutActivity::class.java))
        }

        column.addView(batashSpacer(18))
        column.addView(
            batashText(
                "Md Rakibul · Rakib Friend Group", 14f, BatashUi.TEXT_MUTED, center = true
            )
        )

        val scroll = ScrollView(this).apply {
            background = batashBackground()
            isFillViewport = true
            addView(column)
        }
        setContentView(scroll)
    }

    private fun showCinemaPicker() {
        val items = arrayOf(
            Strings.t("choose_video", lang),
            Strings.t("choose_photo", lang)
        )
        AlertDialog.Builder(this)
            .setTitle(Strings.t("cinema", lang))
            .setItems(items) { _, which ->
                if (which == 0) openDocument("video/*", REQUEST_VIDEO)
                else openDocument("image/*", REQUEST_PHOTO)
            }
            .setNegativeButton(Strings.t("back", lang), null)
            .show()
    }

    private fun openDocument(mimeType: String, requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, requestCode)
    }

    @Deprecated("Framework picker; result handled here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VIDEO && requestCode != REQUEST_PHOTO) return

        val uri: Uri? = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            Toast.makeText(
                this, Strings.t("pick_media_first", lang), Toast.LENGTH_SHORT
            ).show()
            return
        }

        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            // Persistable permission না মিললেও এই session-এ পড়া যাবে; এগিয়ে যাও।
        }

        val intent = Intent(this, CinemaActivity::class.java).apply {
            putExtra("uri", uri.toString())
            putExtra("isVideo", requestCode == REQUEST_VIDEO)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    private companion object {
        const val REQUEST_VIDEO = 1001
        const val REQUEST_PHOTO = 1002
    }
}
