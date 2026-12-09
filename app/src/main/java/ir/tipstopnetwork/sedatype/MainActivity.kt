package ir.tipstopnetwork.sedatype

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.speech.ModelStore
import ir.tipstopnetwork.sedatype.speech.SpeechMode
import ir.tipstopnetwork.sedatype.speech.SpeechSettings
import ir.tipstopnetwork.sedatype.speech.speechModeLabel
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * Home / Setup screen (Stitch: «خانه و راه‌اندازی», dark + light).
 *
 * v0.3: mode selector moved here under a «تنظیمات» header (it is no
 * longer in the keyboard). Real statuses everywhere —
 *  steps 1-2 from system IME settings, step 3 = the actual tinyasr
 *  en-fa Persian pack download (progress, delete, re-download),
 *  a speech-mode selector (خودکار / آفلاین / آنلاین), a microphone
 *  permission card, and a button that opens the system settings for
 *  the system recognizer's own Persian pack.
 */
class MainActivity : Activity() {

    private lateinit var palette: AuroraPalette

    private lateinit var step1Status: TextView
    private lateinit var step2Status: TextView
    private lateinit var step3Status: TextView
    private lateinit var downloadProgress: ProgressBar
    private lateinit var downloadPercent: TextView
    private lateinit var downloadButton: Button
    private lateinit var deleteModelButton: Button
    private lateinit var micStatus: TextView
    private lateinit var micButton: Button
    private lateinit var lombaloStatus: TextView
    private lateinit var lombaloButton: Button
    private lateinit var lombaloDeleteButton: Button
    private lateinit var faModelButtons: Map<String, Button>
    private lateinit var modeButtons: Map<SpeechMode, Button>
    private lateinit var modeDescription: TextView

    @Volatile private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------------------- UI

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(palette.background)
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "صداتایپ"
            textSize = 32f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
        })
        root.addView(TextView(this).apply {
            text = "تایپ صوتی فارسی — آفلاین (روی دستگاه) یا آنلاین (سیستم)"
            textSize = 14f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(4), 0, dp(20))
        })

        step1Status = TextView(this)
        step2Status = TextView(this)
        step3Status = TextView(this)
        micStatus = TextView(this)

        root.addView(stepCard(
            title = "۱) فعال‌کردن کیبورد صداتایپ",
            statusView = step1Status,
            buttonText = "بازکردن تنظیمات کیبورد",
            onClick = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        ))
        root.addView(stepCard(
            title = "۲) انتخاب صداتایپ به‌عنوان کیبورد پیش‌فرض",
            statusView = step2Status,
            buttonText = "انتخاب کیبورد",
            onClick = { showInputMethodPicker() }
        ))

        // Step 3 — the Persian language pack (tinyasr en-fa).
        val card3 = cardContainer()
        card3.addView(cardTitle("۳) دانلود پکیج زبان فارسی (آفلاین)"))
        step3Status.apply { textSize = 13f; setPadding(0, dp(6), 0, dp(8)) }
        card3.addView(step3Status)
        card3.addView(TextView(this).apply {
            text = "مدل tinyasr فارسی + انگلیسی — ۲۸٫۷ مگابایت (از مخزن رسمی tinyasr در گیت‌هاب)"
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, 0, 0, dp(8))
        })
        downloadProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            .apply {
                max = 100
                progress = 0
                visibility = View.GONE
            }
        card3.addView(downloadProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })
        downloadPercent = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.tertiary)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        card3.addView(downloadPercent)
        val dlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        downloadButton = pillButton("دانلود پکیج زبان فارسی") { startModelDownload() }
        dlRow.addView(downloadButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(8) })
        deleteModelButton = pillButton("حذف مدل") {
            ModelStore.delete(this@MainActivity)
            refreshAll()
            Toast.makeText(this@MainActivity, "مدل حذف شد", Toast.LENGTH_SHORT).show()
        }
        dlRow.addView(deleteModelButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ))
        card3.addView(dlRow)
        card3.addView(TextView(this).apply {
            text = "برای حالت آنلاین: پک فارسیِ تشخیص گفتار سیستم را خودِ اندروید/گوگل مدیریت می‌کند:"
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(12), 0, dp(6))
        })
        card3.addView(pillButton("دانلود پک فارسیِ تشخیص گفتار سیستم") {
            openSystemVoiceSettings()
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // Optional higher-accuracy pack: lombalo (TZF3, same format).
        card3.addView(TextView(this).apply {
            text = "مدل دقیق‌تر فارسی (lombalo — آزمایشی)"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
            setPadding(0, dp(16), 0, dp(4))
        })
        card3.addView(TextView(this).apply {
            text = "نسخه ریزتنظیم‌شده روی گفتار فارسی (۳۴٫۶ مگابایت)؛ خطای گزارش‌شده " +
                "سازنده‌اش روی داده آزمایشی Neyshekar: ‏۴٫۹۹٪ در برابر ۱۰٫۹۶٪ مدل استاندارد. " +
                "اگر دانلودش کنید می‌توانید از همین‌جا بین دو مدل جابه‌جا شوید."
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, 0, 0, dp(8))
        })
        lombaloStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        }
        card3.addView(lombaloStatus)
        val lombaloRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        lombaloButton = pillButton("دانلود مدل دقیق‌تر") { startLombaloDownload() }
        lombaloRow.addView(lombaloButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(8) })
        lombaloDeleteButton = pillButton("حذف مدل دقیق‌تر") {
            ModelStore.deleteLombalo(this@MainActivity)
            refreshAll()
            Toast.makeText(this@MainActivity, "مدل دقیق‌تر حذف شد", Toast.LENGTH_SHORT).show()
        }
        lombaloRow.addView(lombaloDeleteButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ))
        card3.addView(lombaloRow)
        val faRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, 0)
        }
        val faCreated = mutableMapOf<String, Button>()
        for ((id, label) in listOf(
            ir.tipstopnetwork.sedatype.speech.SpeechSettings.FA_MODEL_STOCK to "مدل استاندارد",
            ir.tipstopnetwork.sedatype.speech.SpeechSettings.FA_MODEL_LOMBALO to "مدل دقیق‌تر"
        )) {
            val b = pillButton(label) {
                ir.tipstopnetwork.sedatype.speech.SpeechSettings.setFaModel(
                    this@MainActivity, id
                )
                refreshAll()
            }
            faCreated[id] = b
            faRow.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        faModelButtons = faCreated
        card3.addView(faRow)
        root.addView(card3)

        // Microphone permission card.
        val micCard = cardContainer()
        micCard.addView(cardTitle("مجوز میکروفون"))
        micStatus.apply { textSize = 13f; setPadding(0, dp(6), 0, dp(10)) }
        micCard.addView(micStatus)
        micButton = pillButton("درخواست مجوز میکروفون") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        micCard.addView(micButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(micCard)

        // ---- Settings section: the speech-mode selector lives ONLY
        // here in the app (v0.3) — the keyboard reads it silently.
        root.addView(TextView(this).apply {
            text = "تنظیمات"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
            setPadding(0, dp(8), 0, dp(10))
        })
        val modeCard = cardContainer()
        modeCard.addView(cardTitle("حالت تشخیص گفتار"))
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, dp(8))
        }
        val created = mutableMapOf<SpeechMode, Button>()
        for (mode in SpeechMode.entries) {
            val b = pillButton(speechModeLabel(mode)) {
                SpeechSettings.setMode(this@MainActivity, mode)
                refreshModeUi()
            }
            created[mode] = b
            modeRow.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        modeButtons = created
        modeCard.addView(modeRow)
        modeDescription = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
        }
        modeCard.addView(modeDescription)
        root.addView(modeCard)

        // Hero: open the dictation test screen.
        val dictation = Button(this).apply {
            text = "🎤  تست دیکته"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            background = roundedFill(palette.primaryContainer, 999)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, DictationActivity::class.java))
            }
        }
        root.addView(dictation, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(8) })

        root.addView(TextView(this).apply {
            text = "نسخه ۰٫۳ — کیبورد به سبک Gboard؛ انتخاب حالت آفلاین/آنلاین فقط از همین بخش تنظیمات؛ " +
                "صدای شما در حالت آفلاین هرگز از دستگاه خارج نمی‌شود."
            textSize = 12f
            setTextColor(palette.outline)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(palette.background)
            addView(root)
        })
    }

    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        background = roundedFill(palette.surfaceContainerLow, 24, palette.glassEdge)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun cardTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(palette.onSurface)
    }

    private fun stepCard(
        title: String,
        statusView: TextView,
        buttonText: String,
        onClick: () -> Unit
    ): View {
        val card = cardContainer()
        card.addView(cardTitle(title))
        statusView.apply { textSize = 13f; setPadding(0, dp(6), 0, dp(10)) }
        card.addView(statusView)
        card.addView(pillButton(buttonText, onClick), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return card
    }

    private fun pillButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setSingleLine(true)
        maxLines = 1
        setTextColor(palette.primary)
        background = roundedFill(palette.surfaceContainerHigh, 999, palette.glassEdge)
        setOnClickListener { onClick() }
    }

    // --------------------------------------------------------- actions

    private fun startModelDownload() {
        if (downloading) return
        downloading = true
        downloadProgress.visibility = View.VISIBLE
        downloadPercent.visibility = View.VISIBLE
        downloadProgress.progress = 0
        downloadButton.isEnabled = false
        Thread {
            val result = ModelStore.download(this) { pct ->
                runOnUiThread {
                    downloadProgress.progress = pct
                    downloadPercent.text = "در حال دانلود پکیج فارسی… $pct٪"
                }
            }
            runOnUiThread {
                downloading = false
                downloadButton.isEnabled = true
                downloadProgress.visibility = View.GONE
                downloadPercent.visibility = View.GONE
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, "پکیج زبان فارسی آماده است ✅", Toast.LENGTH_LONG).show()
                    },
                    onFailure = { e ->
                        Toast.makeText(
                            this, "دانلود ناموفق: ${e.message}", Toast.LENGTH_LONG
                        ).show()
                    }
                )
                refreshAll()
            }
        }.start()
    }

    private fun startLombaloDownload() {
        if (downloading) return
        downloading = true
        downloadProgress.visibility = View.VISIBLE
        downloadPercent.visibility = View.VISIBLE
        downloadProgress.progress = 0
        lombaloButton.isEnabled = false
        Thread {
            val result = ModelStore.downloadLombalo(this) { pct ->
                runOnUiThread {
                    downloadProgress.progress = pct
                    downloadPercent.text = "در حال دانلود مدل دقیق‌تر… $pct٪"
                }
            }
            runOnUiThread {
                downloading = false
                lombaloButton.isEnabled = true
                downloadProgress.visibility = View.GONE
                downloadPercent.visibility = View.GONE
                result.fold(
                    onSuccess = {
                        Toast.makeText(
                            this, "مدل دقیق‌تر آماده است ✅ — از دکمه «مدل دقیق‌تر» فعالش کنید",
                            Toast.LENGTH_LONG
                        ).show()
                    },
                    onFailure = { e ->
                        Toast.makeText(
                            this, "دانلود ناموفق: ${e.message}", Toast.LENGTH_LONG
                        ).show()
                    }
                )
                refreshAll()
            }
        }.start()
    }

    private fun openSystemVoiceSettings() {
        // Honest label: this opens the SYSTEM voice-input settings; the
        // system/Google fa-IR pack is downloaded there, not by SedaType.
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e2: ActivityNotFoundException) {
                Toast.makeText(this, "تنظیمات سیستم باز نشد", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) refreshAll()
    }

    // --------------------------------------------------------- status

    private fun refreshAll() {
        if (!::step1Status.isInitialized) return

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val myId = "$packageName/.ime.SedaTypeInputMethodService"
        val enabled = imm.enabledInputMethodList.any { it.id == myId }
        val isDefault = Settings.Secure.getString(
            contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
        ) == myId

        setStatus(step1Status, enabled, "فعال است ✅", "هنوز فعال نشده")
        setStatus(step2Status, isDefault, "کیبورد پیش‌فرض است ✅", "هنوز انتخاب نشده")

        val hasModel = ModelStore.isDownloaded(this)
        if (hasModel) {
            val mb = ModelStore.downloadedSize(this) / (1024.0 * 1024.0)
            setStatus(
                step3Status, true,
                "پکیج فارسی روی دستگاه است ✅ (%.1f مگابایت)".format(mb),
                ""
            )
        } else {
            setStatus(step3Status, false, "", "پکیج دانلود نشده — برای دیکته آفلاین لازم است")
        }
        downloadButton.text = if (hasModel) "دانلود مجدد پکیج" else "دانلود پکیج زبان فارسی"
        deleteModelButton.visibility = if (hasModel) View.VISIBLE else View.GONE

        val hasLombalo = ModelStore.isLombaloDownloaded(this)
        if (hasLombalo) {
            val mb = ModelStore.lombaloFile(this).length() / (1024.0 * 1024.0)
            setStatus(
                lombaloStatus, true,
                "مدل دقیق‌تر روی دستگاه است ✅ (%.1f مگابایت)".format(mb), ""
            )
        } else {
            setStatus(lombaloStatus, false, "", "مدل دقیق‌تر دانلود نشده (اختیاری)")
        }
        lombaloButton.text = if (hasLombalo) "دانلود مجدد مدل دقیق‌تر" else "دانلود مدل دقیق‌تر"
        lombaloDeleteButton.visibility = if (hasLombalo) View.VISIBLE else View.GONE
        if (::faModelButtons.isInitialized) {
            val activeFa = ir.tipstopnetwork.sedatype.speech.SpeechSettings.getFaModel(this)
            for ((id, button) in faModelButtons) {
                val selected = id == activeFa
                button.background = roundedFill(
                    if (selected) palette.primaryContainer else palette.surfaceContainerHigh,
                    999, palette.glassEdge
                )
                button.setTextColor(
                    if (selected) android.graphics.Color.WHITE else palette.primary
                )
                button.isEnabled =
                    id == ir.tipstopnetwork.sedatype.speech.SpeechSettings.FA_MODEL_STOCK ||
                        hasLombalo
            }
        }

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        setStatus(micStatus, micGranted, "مجوز داده شده ✅", "هنوز داده نشده — برای دیکته لازم است")
        micButton.visibility = if (micGranted) View.GONE else View.VISIBLE

        refreshModeUi()
    }

    private fun refreshModeUi() {
        if (!::modeButtons.isInitialized) return
        val current = SpeechSettings.getMode(this)
        for ((mode, button) in modeButtons) {
            val selected = mode == current
            button.background = roundedFill(
                if (selected) palette.primaryContainer else palette.surfaceContainerHigh,
                999, palette.glassEdge
            )
            button.setTextColor(
                if (selected) android.graphics.Color.WHITE else palette.primary
            )
        }
        modeDescription.text = when (current) {
            SpeechMode.OFFLINE ->
                "آفلاین: همه‌چیز روی دستگاه با tinyasr — بدون اینترنت، کاملاً خصوصی."
            SpeechMode.ONLINE ->
                "آنلاین: تشخیص گفتار سیستم اندروید (fa-IR) — معمولاً دقیق‌تر، ولی نیازمند اینترنت و صدا به سرویس سیستم می‌رود."
            SpeechMode.AUTO ->
                "خودکار: اگر پکیج فارسی دانلود شده باشد آفلاین کار می‌کند؛ وگرنه اگر اینترنت و سرویس سیستم باشد، آنلاین."
        }
    }

    private fun setStatus(view: TextView, done: Boolean, doneText: String, todoText: String) {
        view.text = if (done) doneText else todoText
        view.setTextColor(if (done) palette.tertiary else palette.onSurfaceVariant)
    }

    private fun showInputMethodPicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    // --------------------------------------------------------- helpers

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedFill(color: Int, cornerDp: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private companion object { const val REQ_MIC = 102 }
}
