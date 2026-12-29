package com.rakibfriendgroup.batashvr

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.rakibfriendgroup.batashvr.core.Prefs
import com.rakibfriendgroup.batashvr.core.Settings
import com.rakibfriendgroup.batashvr.core.Strings
import java.util.Locale
import kotlin.math.roundToInt

/**
 * সেটিংস স্ক্রিন: Settings-এর প্রতিটা field-এর সত্যি control।
 * প্রতিটা বদল সঙ্গে সঙ্গে Prefs.save() দিয়ে সংরক্ষিত হয়।
 */
class SettingsActivity : Activity() {

    private lateinit var settings: Settings
    private var savedLabel: TextView? = null

    private val lang: String get() = settings.language

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        batashWindowColors()
        settings = Prefs.load(this)
        buildUi()
    }

    private fun saveAndMark() {
        Prefs.save(this, settings)
        savedLabel?.text = "✓ ${Strings.t("saved", lang)}"
    }

    private fun buildUi() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(batashDp(24), batashDp(28), batashDp(24), batashDp(28))
            layoutParams = LinearLayout.LayoutParams(
                batashContentWidth(), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }

        column.addView(batashText(Strings.t("settings", lang), 30f, bold = true))
        savedLabel = batashText("", 14f, BatashUi.ACCENT).apply {
            minHeight = batashDp(22)
        }
        column.addView(savedLabel)
        column.addView(batashSpacer(10))

        column.addView(languageCard())
        column.addView(presetCard())
        column.addView(slidersCard())
        column.addView(switchesCard())

        val resetButton = batashButton(Strings.t("reset_settings", lang)) {
            // ভাষা রেখে বাকি সব default মানে ফেরানো হয়, যাতে স্ক্রিন হঠাৎ ভাষা না বদলায়।
            settings = Settings(language = lang)
            Prefs.save(this, settings)
            buildUi()
            saveAndMark()
        }
        resetButton.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = batashDp(12) }
        column.addView(resetButton)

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

    // ---------- কার্ড ও সারি helper ----------

    private fun card(): LinearLayout {
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = batashDp(18).toFloat()
            setColor(Color.argb(190, 10, 45, 58))
            setStroke(batashDp(1), BatashUi.CARD_STROKE)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape
            setPadding(batashDp(18), batashDp(16), batashDp(18), batashDp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = batashDp(16) }
        }
    }

    private fun sectionTitle(key: String): TextView =
        batashText(Strings.t(key, lang), 19f, BatashUi.ACCENT, bold = true).apply {
            setPadding(0, 0, 0, batashDp(12))
        }

    private fun choiceButton(text: String, selected: Boolean, onClick: () -> Unit): Button {
        val button = batashButton(text, primary = selected, onClick = onClick)
        button.textSize = 17f
        button.layoutParams = LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply {
            marginStart = batashDp(4)
            marginEnd = batashDp(4)
            bottomMargin = batashDp(8)
        }
        return button
    }

    // ---------- ভাষা ----------

    private fun languageCard(): LinearLayout {
        val card = card()
        card.addView(sectionTitle("language"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(choiceButton("বাংলা", lang == "bn") { setLanguage("bn") })
        row.addView(choiceButton("English", lang == "en") { setLanguage("en") })
        card.addView(row)
        return card
    }

    private fun setLanguage(newLang: String) {
        if (settings.language == newLang) return
        settings.language = newLang
        Prefs.save(this, settings)
        buildUi() // পুরো স্ক্রিন নতুন ভাষায় আবার আঁকা হয়
        saveAndMark()
    }

    // ---------- হেডসেট preset ----------

    private fun presetCard(): LinearLayout {
        val card = card()
        card.addView(sectionTitle("headset_preset"))

        val presets = listOf(
            "vrbox" to "preset_vrbox",
            "cardboard" to "preset_cardboard",
            "shinecon" to "preset_shinecon",
            "generic" to "preset_generic"
        )
        var row: LinearLayout? = null
        presets.forEachIndexed { index, (preset, labelKey) ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                card.addView(row)
            }
            row?.addView(
                choiceButton(Strings.t(labelKey, lang), settings.headsetPreset == preset) {
                    Prefs.applyPreset(settings, preset)
                    Prefs.save(this, settings)
                    buildUi() // IPD/FOV/distortion slider নতুন মানে refresh হয়
                    saveAndMark()
                }
            )
        }
        return card
    }

    // ---------- Slider গুলো ----------

    private fun slidersCard(): LinearLayout {
        val card = card()

        addSlider(
            card, "ipd",
            max = 30,
            initial = (settings.ipdMm - 50f).roundToInt(),
            format = { p -> "${50 + p} mm" }
        ) { p -> settings.ipdMm = (50 + p).toFloat() }

        addSlider(
            card, "fov",
            max = 60,
            initial = (settings.fovDeg - 60f).roundToInt(),
            format = { p -> "${60 + p}°" }
        ) { p -> settings.fovDeg = (60 + p).toFloat() }

        addSlider(
            card, "distortion_strength",
            max = 50,
            initial = (settings.distortionStrength * 100f).roundToInt(),
            format = { p -> String.format(Locale.US, "%.2f", p / 100f) }
        ) { p -> settings.distortionStrength = p / 100f }

        addSlider(
            card, "quality",
            max = 50,
            initial = ((settings.qualityScale - 0.5f) * 100f).roundToInt(),
            format = { p -> "${50 + p}%" }
        ) { p -> settings.qualityScale = 0.5f + p / 100f }

        addSlider(
            card, "brightness",
            max = 90,
            initial = ((settings.brightness - 0.1f) * 100f).roundToInt(),
            format = { p -> "${10 + p}%" }
        ) { p -> settings.brightness = 0.1f + p / 100f }

        addSlider(
            card, "dwell",
            max = 26,
            initial = (settings.dwellMs - 400) / 100,
            format = { p -> "${400 + p * 100} ms" }
        ) { p -> settings.dwellMs = 400 + p * 100 }

        addSlider(
            card, "sensitivity",
            max = 26,
            initial = ((settings.sensitivity - 0.5f) / 0.05f).roundToInt(),
            format = { p -> String.format(Locale.US, "×%.2f", 0.5f + p * 0.05f) }
        ) { p -> settings.sensitivity = 0.5f + p * 0.05f }

        return card
    }

    private fun addSlider(
        parent: LinearLayout,
        labelKey: String,
        max: Int,
        initial: Int,
        format: (Int) -> String,
        onChange: (Int) -> Unit
    ) {
        val valueLabel = batashText(
            batashLocalDigits(format(initial.coerceIn(0, max)), lang),
            16f, BatashUi.ACCENT, bold = true
        )
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            batashText(Strings.t(labelKey, lang), 17f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
        )
        header.addView(valueLabel)
        parent.addView(header)

        val seekBar = SeekBar(this).apply {
            this.max = max
            progress = initial.coerceIn(0, max)
            minimumHeight = batashDp(48)
            progressTintList = ColorStateList.valueOf(BatashUi.ACCENT)
            thumbTintList = ColorStateList.valueOf(BatashUi.ACCENT)
            setPadding(batashDp(8), batashDp(10), batashDp(8), batashDp(14))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    valueLabel.text = batashLocalDigits(format(progress), lang)
                    if (fromUser) {
                        onChange(progress)
                        saveAndMark()
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        parent.addView(seekBar)
    }

    // ---------- Switch গুলো ----------

    private fun switchesCard(): LinearLayout {
        val card = card()

        addSwitch(card, "distortion", settings.distortionOn) { settings.distortionOn = it }
        addSwitch(card, "chromatic", settings.chromaticOn) { settings.chromaticOn = it }
        addSwitch(card, "fps_counter", settings.fpsCounter) { settings.fpsCounter = it }
        addSwitch(card, "vignette", settings.vignette) { settings.vignette = it }
        addSwitch(card, "keep_screen_on", settings.keepScreenOn) { settings.keepScreenOn = it }
        addSwitch(card, "seated", settings.seatedMode) { settings.seatedMode = it }

        return card
    }

    private fun addSwitch(
        parent: LinearLayout,
        labelKey: String,
        initial: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        val toggle = Switch(this).apply {
            isChecked = initial
            showText = false
            thumbTintList = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(BatashUi.ACCENT, BatashUi.TEXT_MUTED)
            )
            trackTintList = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(BatashUi.ACCENT_DARK, BatashUi.CARD_STROKE)
            )
            setOnCheckedChangeListener { _, checked ->
                onChange(checked)
                saveAndMark()
            }
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = batashDp(56)
            setPadding(0, batashDp(4), 0, batashDp(4))
            // পুরো সারিতে ছুঁলেই switch বদলায় — বড় touch target।
            setOnClickListener { toggle.isChecked = !toggle.isChecked }
        }
        row.addView(
            batashText(Strings.t(labelKey, lang), 17f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
        )
        row.addView(toggle)
        parent.addView(row)
    }
}
