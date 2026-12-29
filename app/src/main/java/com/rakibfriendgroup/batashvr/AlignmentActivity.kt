package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Strings
import kotlin.math.min

/**
 * VR শুরু করার আগে ফোন বসানোর নির্দেশনা:
 * মাঝের উল্লম্ব রেখা + দুই লেন্সের বৃত্ত, তারপর "চালিয়ে যান" → VrActivity।
 */
class AlignmentActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        batashWindowColors()
        val lang = Prefs.load(this).language

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(batashDp(24), batashDp(28), batashDp(24), batashDp(24))
            layoutParams = LinearLayout.LayoutParams(
                batashContentWidth(), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }

        column.addView(
            batashText(Strings.t("alignment_title", lang), 28f, bold = true, center = true)
        )
        column.addView(batashSpacer(18))

        val guide = AlignmentGuideView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, batashDp(240)
            )
        }
        column.addView(guide)
        column.addView(batashSpacer(18))

        column.addView(
            batashText(Strings.t("alignment_body", lang), 16f, BatashUi.TEXT_SOFT)
        )
        column.addView(batashSpacer(26))

        val continueButton = batashButton(Strings.t("continue_btn", lang), primary = true) {
            startActivity(Intent(this, VrActivity::class.java))
            // Alignment স্ক্রিন stack-এ রাখা নয়: VR থেকে ফিরলে সরাসরি হোমে যাবে।
            finish()
        }
        continueButton.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = batashDp(12) }
        column.addView(continueButton)

        val backButton = batashButton(Strings.t("back", lang)) { finish() }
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

/**
 * মাঝের উল্লম্ব রেখা ও দুই লেন্সের বৃত্ত আঁকে।
 * বৃত্ত দুটির কেন্দ্র স্ক্রিনের বাম ও ডান অর্ধেকের মাঝখানে।
 */
private class AlignmentGuideView(context: Context) : View(context) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.ACCENT
        strokeWidth = 3f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.TEXT_MAIN
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }
    private val innerCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.CARD_STROKE
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.ACCENT
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.ACCENT
        style = Paint.Style.FILL
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BatashUi.CARD_STROKE
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // বাইরের ফ্রেম (ফোনের স্ক্রিন বোঝাতে)
        val inset = 6f
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, 24f, 24f, framePaint)

        // মাঝের উল্লম্ব রেখা
        canvas.drawLine(w / 2f, inset, w / 2f, h - inset, linePaint)

        // দুই লেন্সের বৃত্ত
        val radius = min(w / 4f, h / 2f) * 0.78f
        drawLens(canvas, w / 4f, h / 2f, radius)
        drawLens(canvas, w * 3f / 4f, h / 2f, radius)
    }

    private fun drawLens(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, circlePaint)
        canvas.drawCircle(cx, cy, radius * 0.62f, innerCirclePaint)
        val arm = radius * 0.34f
        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)
        canvas.drawCircle(cx, cy, 6f, dotPaint)
    }
}
