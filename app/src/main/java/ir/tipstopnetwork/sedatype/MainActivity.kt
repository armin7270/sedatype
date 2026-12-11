package ir.tipstopnetwork.sedatype

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.ime.KbSettings
import ir.tipstopnetwork.sedatype.ime.KeyboardSize
import ir.tipstopnetwork.sedatype.ime.KeyboardTheme
import ir.tipstopnetwork.sedatype.ime.WhisperSetting
import ir.tipstopnetwork.sedatype.speech.ErrLog
import ir.tipstopnetwork.sedatype.speech.ContributionClient
import ir.tipstopnetwork.sedatype.speech.LexiconCorrector
import ir.tipstopnetwork.sedatype.speech.ExitInfo
import ir.tipstopnetwork.sedatype.speech.PersonalDictionary
import ir.tipstopnetwork.sedatype.speech.PackDef
import ir.tipstopnetwork.sedatype.speech.Packs
import ir.tipstopnetwork.sedatype.speech.SpeechMode
import ir.tipstopnetwork.sedatype.speech.SpeechSettings
import ir.tipstopnetwork.sedatype.speech.speechModeLabel
import ir.tipstopnetwork.sedatype.update.UpdateChecker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * Home / Setup screen.
 *
 * v0.4: step 3 became a full Pack Manager («پکیج‌های آفلاین») listing
 * every downloadable engine pack with download/delete/select.
 * Mode selector stays in Settings. (The ROVER ensemble card was
 * removed in v0.8 — dictation is single-engine and live now.)
 *
 * v0.7: Liquid Glass redesign of THIS screen only (keyboard keeps
 * the One UI look) — a deep-blue → blue → violet gradient canvas,
 * translucent glass cards with bright specular edges, fully rounded
 * pill buttons (primary = blue→violet gradient), and per-pack-row
 * live progress bars with speed + ETA while downloading.
 */
class MainActivity : Activity() {

    /** v0.9.9: lexicon status row, refreshed on resume. */
    private var lexiconStatusView: TextView? = null

    private lateinit var palette: AuroraPalette

    private lateinit var step1Status: TextView
    private lateinit var step2Status: TextView
    private lateinit var micStatus: TextView
    private lateinit var micButton: Button
    private lateinit var packProgress: ProgressBar
    private lateinit var packPercent: TextView
    private lateinit var storageText: TextView
    private lateinit var modeButtons: Map<SpeechMode, Button>
    private lateinit var modeDescription: TextView
    // v0.9.7: keyboard theme chips + haptics toggle.
    private lateinit var themeButtons: Map<KeyboardTheme, Button>
    private lateinit var hapticsToggle: Button
    // v0.9.22: suggestion strip + autocorrect toggles, keyboard size.
    private lateinit var suggestToggle: Button
    private lateinit var autocorrectToggle: Button
    private lateinit var speechCorrectToggle: Button
    private lateinit var whisperToggle: Button
    private var sizeButtons: Map<KeyboardSize, Button> = emptyMap()
    private lateinit var polishToggle: Button
    private lateinit var polishStatus: TextView
    private lateinit var polishKeyInput: EditText
    // v0.9.16: personal dictionary + anonymous contribution.
    private lateinit var personalList: LinearLayout
    private lateinit var personalClearButton: Button
    private var personalClearArmed = false
    private lateinit var contribToggle: Button
    private lateinit var contribStatus: TextView
    private lateinit var contribEndpointInput: EditText
    private lateinit var diagStatus: TextView
    private lateinit var diagErrors: TextView

    /** v0.9.10: report text waiting for the save-file picker. */
    private var pendingLogText: String? = null

    // v0.9.4: Shenava one-tap download card on Home (hidden once ready).
    private lateinit var shenavaCard: LinearLayout
    private lateinit var shenavaBar: ProgressBar
    private lateinit var shenavaStatus: TextView

    private class PackViews(
        val status: TextView,
        val bar: ProgressBar,
        val download: Button,
        val delete: Button,
        val select: Button
    )
    private val packViews = HashMap<String, PackViews>()

    /** Persistent per-row download errors (survive refreshAll until the next attempt). */
    private val packErrors = HashMap<String, String>()

    @Volatile private var downloading = false
    @Volatile private var downloadingId: String? = null

    /** Rolling (timeMs, bytesDone) samples for the live speed meter. */
    private val dlSamples = ArrayList<Pair<Long, Long>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        // v0.7 forensics: why did the previous process die?
        ExitInfo.recordPreviousExits(this)
        buildUi()
        // v0.9: silent update check, at most once per app start.
        UpdateChecker.checkOnStart(this)
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        // v0.9.9: lexicon may have finished loading meanwhile.
        lexiconStatusView?.text = lexiconStatusText()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------- glass styling

    private fun glassCard(radiusDp: Int = 24, soft: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(if (soft) GLASS_FILL_SOFT else GLASS_FILL)
            setStroke(dp(1), GLASS_EDGE)
        }

    private fun glassPill(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(999).toFloat()
        setColor(GLASS_FILL)
        setStroke(dp(1), GLASS_EDGE)
    }

    private fun primaryGradient(): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor("#2196F3"), Color.parseColor("#7B2FF7"))
        ).apply { cornerRadius = dp(999).toFloat() }

    /** Rounded track (white alpha) + blue→violet gradient fill. */
    private fun glassProgressDrawable(): Drawable {
        val track = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(Color.argb(64, 255, 255, 255))
        }
        val fill = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#7B2FF7"))
        ).apply { cornerRadius = dp(999).toFloat() }
        val clip = ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL)
        val layers = LayerDrawable(arrayOf(track, clip))
        layers.setId(0, android.R.id.background)
        layers.setId(1, android.R.id.progress)
        layers.setAutoMirrored(true)
        return layers
    }

    // ------------------------------------------------------------- UI

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "صدای من"
            textSize = 32f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(TXT)
        })
        root.addView(TextView(this).apply {
            text = "تایپ صوتی فارسی — آفلاین (روی دستگاه) یا آنلاین (سیستم)"
            textSize = 14f
            setTextColor(TXT_SUB)
            setPadding(0, dp(4), 0, dp(20))
        })

        step1Status = TextView(this)
        step2Status = TextView(this)
        micStatus = TextView(this)

        root.addView(stepCard(
            title = "۱) فعال‌کردن کیبورد صدای من",
            statusView = step1Status,
            buttonText = "بازکردن تنظیمات کیبورد",
            onClick = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        ))
        root.addView(stepCard(
            title = "۲) انتخاب صدای من به‌عنوان کیبورد پیش‌فرض",
            statusView = step2Status,
            buttonText = "انتخاب کیبورد",
            onClick = { showInputMethodPicker() }
        ))

        // ---- Shenava recommended-pack card (v0.9.4) --------------
        shenavaCard = cardContainer()
        shenavaCard.addView(cardTitle("⭐ پک پیشنهادی: شنوا کوچیک"))
        shenavaCard.addView(TextView(this).apply {
            text = "برای بهترین دقت و املای آفلاین، پک شنوا (۱۳۶ مگابایت) را دانلود کنید. " +
                "استریمی و سریع است و بعد از دانلود، اگر خودتان پک دیگری را دستی انتخاب نکرده باشید، " +
                "به‌صورت خودکار فعال می‌شود."
            textSize = 12.5f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(10))
        })
        shenavaBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            .apply {
                max = 100; progress = 0; visibility = View.GONE
                progressDrawable = glassProgressDrawable()
                minimumHeight = 0
            }
        shenavaCard.addView(shenavaBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(10)
        ).apply { bottomMargin = dp(4) })
        shenavaStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(TXT)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        shenavaCard.addView(shenavaStatus)
        shenavaCard.addView(pillButton("دانلود شنوا", primary = true) {
            startPackDownload(Packs.byId(Packs.ID_SHENAVA))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(shenavaCard)

        // ---- Step 3: Pack Manager --------------------------------
        val packsCard = cardContainer()
        packsCard.addView(cardTitle("۳) پکیج‌های آفلاین"))
        packsCard.addView(TextView(this).apply {
            text = "هر پک یک موتور تشخیص گفتار کامل است که روی دستگاه دانلود و اجرا می‌شود. " +
                "عددهای خطا از منابع سازنده‌هاست و روی مجموعه‌های آزمایشی متفاوت اندازه‌گیری شده‌اند؛ " +
                "مقایسه دقیق فقط با تست خودتان ممکن است."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(10))
        })
        packProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            .apply {
                max = 100; progress = 0; visibility = View.GONE
                progressDrawable = glassProgressDrawable()
                minimumHeight = 0
            }
        packsCard.addView(packProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(10)
        ).apply { bottomMargin = dp(4) })
        packPercent = TextView(this).apply {
            textSize = 12f
            setTextColor(TXT)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        packsCard.addView(packPercent)

        for (def in Packs.ALL) {
            packsCard.addView(packRow(def))
        }

        storageText = TextView(this).apply {
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(10), 0, dp(8))
        }
        packsCard.addView(storageText)
        packsCard.addView(TextView(this).apply {
            text = "برای حالت آنلاین: پک فارسیِ تشخیص گفتار سیستم را خودِ اندروید/گوگل مدیریت می‌کند:"
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(4), 0, dp(6))
        })
        packsCard.addView(pillButton("دانلود پک فارسیِ تشخیص گفتار سیستم") {
            openSystemVoiceSettings()
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(packsCard)

        // ---- Microphone permission card --------------------------
        val micCard = cardContainer()
        micCard.addView(cardTitle("مجوز میکروفون"))
        micStatus.apply {
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
        }
        micCard.addView(micStatus)
        micButton = pillButton("درخواست مجوز میکروفون") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        micCard.addView(micButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(micCard)

        // ---- Settings: speech mode -------------------------------
        root.addView(TextView(this).apply {
            text = "تنظیمات"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(TXT)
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
            setTextColor(TXT_SUB)
        }
        modeCard.addView(modeDescription)
        root.addView(modeCard)

        // ---- Keyboard theme + haptics (v0.9.7) -------------------
        val kbCard = cardContainer()
        kbCard.addView(cardTitle("تم کیبورد"))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, dp(8))
        }
        val createdThemes = mutableMapOf<KeyboardTheme, Button>()
        for (theme in KeyboardTheme.entries) {
            val b = pillButton(theme.labelFa) {
                KbSettings.setTheme(this@MainActivity, theme)
                refreshThemeUi()
            }
            createdThemes[theme] = b
            themeRow.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        themeButtons = createdThemes
        kbCard.addView(themeRow)
        hapticsToggle = pillButton("لرزش کلیدها: روشن") {
            KbSettings.setHapticsEnabled(
                this@MainActivity, !KbSettings.isHapticsEnabled(this@MainActivity)
            )
            refreshThemeUi()
        }
        kbCard.addView(hapticsToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        // ---- v0.9.22: typing comfort (Samsung-style) -------------
        kbCard.addView(TextView(this).apply {
            text = "تایپ دستی: نوار پیشنهاد بالای کیبورد و تصحیح خودکار هنگام فاصله؛ " +
                "ارتفاع کیبورد هم قابل تنظیم است (پیش‌فرض «متوسط» با کلیدهای درشت‌تر)."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(2), 0, dp(10))
        })
        val typingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        suggestToggle = pillButton("پیشنهاد کلمه: روشن") {
            KbSettings.setSuggestEnabled(
                this@MainActivity, !KbSettings.isSuggestEnabled(this@MainActivity)
            )
            refreshThemeUi()
        }
        autocorrectToggle = pillButton("تصحیح خودکار: روشن") {
            KbSettings.setAutocorrectEnabled(
                this@MainActivity, !KbSettings.isAutocorrectEnabled(this@MainActivity)
            )
            refreshThemeUi()
        }
        typingRow.addView(suggestToggle, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        typingRow.addView(autocorrectToggle, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        kbCard.addView(typingRow)
        // v0.9.25: speech spelling correction switch — default
        // ON in its new conservative mode; OFF keeps raw ASR.
        speechCorrectToggle = pillButton("تصحیح املایی گفتار: روشن") {
            KbSettings.setSpeechCorrectEnabled(
                this@MainActivity,
                !KbSettings.isSpeechCorrectEnabled(this@MainActivity)
            )
            refreshThemeUi()
        }
        kbCard.addView(speechCorrectToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        // v0.9.29 «حالت نجوا»: simple, clearly visible on/off
        // switch (Armin's explicit ask). Default OFF so normal
        // dictation is exactly the healthy 0.9.26 path; ON
        // forces the sensitive quiet-voice listening. Dictation
        // is always Persian (language lock), whatever the layout.
        whisperToggle = pillButton("حالت نجوا: خاموش") {
            val next = when (KbSettings.getWhisperSetting(this@MainActivity)) {
                WhisperSetting.ON -> WhisperSetting.OFF
                else -> WhisperSetting.ON
            }
            KbSettings.setWhisperSetting(this@MainActivity, next)
            refreshThemeUi()
        }
        kbCard.addView(whisperToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        kbCard.addView(TextView(this).apply {
            text = "حالت نجوا برای وقتی آروم حرف می‌زنید (مثلاً شب): روشنش کنید تا صدا تقویت شود و کیبورد دقیق‌تر گوش بدهد و کلمه‌ای جا نیفتد. پیش‌فرض خاموش است تا دیکته عادی مثل قبل سالم کار کند. تایپ صوتی همیشه فارسی است."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(2))
        })
        kbCard.addView(TextView(this).apply {
            text = "ارتفاع کیبورد"
            textSize = 12.5f
            setTextColor(TXT)
            setPadding(0, dp(12), 0, dp(6))
        })
        val sizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val createdSizes = mutableMapOf<KeyboardSize, Button>()
        for (size in KeyboardSize.entries) {
            val b = pillButton(size.labelFa) {
                KbSettings.setSize(this@MainActivity, size)
                refreshThemeUi()
            }
            createdSizes[size] = b
            sizeRow.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        sizeButtons = createdSizes
        kbCard.addView(sizeRow)
        root.addView(kbCard)

        // ---- Cloud polish (v0.9) ---------------------------------
        val polishCard = cardContainer()
        polishCard.addView(cardTitle("پالایش ابری املا و نگارش"))
        polishCard.addView(TextView(this).apply {
            text = "متن نهایی دیکته آفلاین، وقتی اینترنت وصل است، با هوش مصنوعی اصلاح املایی و " +
                "نگارشی می‌شود؛ نیازمند کلید شخصی Google AI Studio است و از ایران به VPN نیاز دارد. " +
                "فقط متن (نه صدا) ارسال می‌شود و کلید فقط روی همین دستگاه می‌ماند."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(10))
        })
        polishStatus = TextView(this).apply {
            textSize = 12.5f
            setTextColor(TXT)
            setPadding(0, 0, 0, dp(8))
        }
        polishCard.addView(polishStatus)
        polishToggle = pillButton("پالایش ابری: خاموش") {
            val now = !SpeechSettings.isPolishEnabled(this@MainActivity)
            SpeechSettings.setPolishEnabled(this@MainActivity, now)
            refreshPolishUi()
        }
        polishCard.addView(polishToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        polishKeyInput = EditText(this).apply {
            hint = "کلید Google AI Studio"
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(TXT)
            setHintTextColor(TXT_FAINT)
            background = glassCard(radiusDp = 16, soft = true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        polishCard.addView(polishKeyInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        val polishBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        polishBtnRow.addView(pillButton("ذخیره کلید") {
            val k = polishKeyInput.text.toString().trim()
            if (k.isEmpty()) {
                Toast.makeText(this@MainActivity, "اول کلید را وارد کنید", Toast.LENGTH_SHORT).show()
            } else {
                SpeechSettings.setGeminiKey(this@MainActivity, k)
                polishKeyInput.text.clear()
                Toast.makeText(this@MainActivity, "کلید ذخیره شد ✅", Toast.LENGTH_SHORT).show()
                refreshPolishUi()
            }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        polishBtnRow.addView(pillButton("حذف کلید") {
            SpeechSettings.clearGeminiKey(this@MainActivity)
            polishKeyInput.text.clear()
            Toast.makeText(this@MainActivity, "کلید حذف شد", Toast.LENGTH_SHORT).show()
            refreshPolishUi()
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        polishCard.addView(polishBtnRow)
        root.addView(polishCard)

        // ---- Personal dictionary (v0.9.16) -----------------------
        val personalCard = cardContainer()
        personalCard.addView(cardTitle("فرهنگ لغت شخصی"))
        personalCard.addView(TextView(this).apply {
            text = "وقتی متن دیکته‌شده را با دست اصلاح می‌کنید، صدای من آن اصلاح را یاد می‌گیرد؛ " +
                "از دومین بار، همان واژه از ابتدا درست نوشته می‌شود. این فرهنگ لغت فقط روی " +
                "همین گوشی می‌ماند و هیچ‌وقت بدون اجازه شما جایی ارسال نمی‌شود."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(10))
        })
        personalList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        personalCard.addView(personalList)
        personalClearButton = pillButton("پاک‌کردن همه آموخته‌ها") {
            if (!personalClearArmed) {
                personalClearArmed = true
                personalClearButton.text = "برای تأیید، دوباره بزنید"
                personalClearButton.postDelayed({
                    personalClearArmed = false
                    personalClearButton.text = "پاک‌کردن همه آموخته‌ها"
                }, 3000)
            } else {
                personalClearArmed = false
                PersonalDictionary.clearAll(this@MainActivity)
                Toast.makeText(this@MainActivity, "فرهنگ لغت شخصی پاک شد", Toast.LENGTH_SHORT).show()
                refreshPersonalUi()
            }
        }
        personalCard.addView(personalClearButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        root.addView(personalCard)

        // ---- Anonymous contribution (v0.9.16) --------------------
        val contribCard = cardContainer()
        contribCard.addView(cardTitle("مشارکت ناشناس در بهبود املا"))
        contribCard.addView(TextView(this).apply {
            text = "کاملاً اختیاری است و به‌صورت پیش‌فرض خاموش می‌ماند. اگر روشنش کنید، فقط " +
                "جفت‌واژه‌های یادگرفته‌شده (غلط و درست) همراه با تعدادشان ارسال می‌شود تا املای " +
                "برنامه برای همه بهتر شود؛ هرگز جمله، متن کامل، نام مخاطب یا شناسه دستگاه ارسال " +
                "نمی‌شود و جفت‌های دارای عدد یا رشته‌های طولانی به‌طور خودکار حذف می‌شوند."
            textSize = 12f
            setTextColor(TXT_SUB)
            setPadding(0, dp(6), 0, dp(10))
        })
        contribStatus = TextView(this).apply {
            textSize = 12.5f
            setTextColor(TXT)
            setPadding(0, 0, 0, dp(8))
        }
        contribCard.addView(contribStatus)
        contribToggle = pillButton("مشارکت ناشناس: خاموش") {
            val now = !SpeechSettings.isContribEnabled(this@MainActivity)
            SpeechSettings.setContribEnabled(this@MainActivity, now)
            refreshContribUi()
            if (now) {
                Toast.makeText(this@MainActivity, "مشارکت ناشناس روشن شد — سپاس 🙏", Toast.LENGTH_SHORT).show()
                ContributionClient.flush(this@MainActivity)
            }
        }
        contribCard.addView(contribToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        contribEndpointInput = EditText(this).apply {
            hint = ContributionClient.DEFAULT_ENDPOINT
            textSize = 11f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(TXT)
            setHintTextColor(TXT_FAINT)
            background = glassCard(radiusDp = 16, soft = true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        contribCard.addView(contribEndpointInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        val contribBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        contribBtnRow.addView(pillButton("ذخیره نشانی") {
            SpeechSettings.setContribEndpoint(
                this@MainActivity, contribEndpointInput.text.toString()
            )
            contribEndpointInput.text.clear()
            Toast.makeText(this@MainActivity, "نشانی ذخیره شد ✅", Toast.LENGTH_SHORT).show()
            refreshContribUi()
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        contribBtnRow.addView(pillButton("ارسال آموخته‌ها") {
            if (!SpeechSettings.isContribEnabled(this@MainActivity)) {
                Toast.makeText(
                    this@MainActivity,
                    "اول مشارکت ناشناس را روشن کنید",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                ContributionClient.flush(this@MainActivity) { ok, sent ->
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            if (ok) {
                                if (sent > 0) "ارسال شد ✅ ($sent جفت)" else "چیز جدیدی برای ارسال نیست"
                            } else {
                                "ارسال ناموفق بود — اینترنت یا نشانی را بررسی کنید"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) })
        contribCard.addView(contribBtnRow)
        root.addView(contribCard)

        // ---- Diagnostics (v0.5) ----------------------------------
        val diagCard = cardContainer()
        diagCard.addView(cardTitle("گزارش وضعیت و خطاها"))
        diagStatus = TextView(this).apply {
            textSize = 12.5f
            setTextColor(TXT)
            setPadding(0, dp(6), 0, dp(6))
        }
        diagCard.addView(diagStatus)
        diagErrors = TextView(this).apply {
            textSize = 11f
            setTextColor(TXT_SUB)
            setPadding(0, 0, 0, dp(10))
        }
        diagCard.addView(diagErrors)
        // v0.9.10: share alone was painful (user feedback) — the
        // same row now also offers one-tap clipboard copy and
        // save-to-file, no extra apps involved.
        val diagBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun diagBtnParams() = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(3); marginEnd = dp(3) }
        diagBtnRow.addView(
            pillButton("اشتراک‌گذاری") { shareDiagnostics() }, diagBtnParams())
        diagBtnRow.addView(
            pillButton("کپی گزارش") { copyDiagnostics() }, diagBtnParams())
        diagBtnRow.addView(
            pillButton("ذخیره در فایل") { saveDiagnostics() }, diagBtnParams())
        diagCard.addView(diagBtnRow)
        root.addView(diagCard)

        // Hero: dictation test screen.
        val dictation = Button(this).apply {
            text = "🎤  تست دیکته"
            textSize = 18f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            stateListAnimator = null
            background = primaryGradient()
            setOnClickListener {
                startActivity(Intent(this@MainActivity, DictationActivity::class.java))
            }
        }
        root.addView(dictation, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(8) })

        root.addView(pillButton("بررسی به‌روزرسانی") { UpdateChecker.checkManual(this) },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) })

        // v0.9.9: internal lexicon status.
        LexiconCorrector.preload(this)
        root.addView(TextView(this).apply {
            lexiconStatusView = this
            text = lexiconStatusText()
            textSize = 12f
            setTextColor(TXT_FAINT)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })

        root.addView(TextView(this).apply {
            text = "صدای من — نسخه ۰٫۹٫۲۹ — هات‌فیکس: دیکته و جای پنل صدا/نمادها به حالت سالم برگشت؛ «حالت نجوا» حالا یک سوییچ روشن/خاموش ساده در تنظیمات است و پیش‌فرض خاموش است. " +
                "اعداد هم تابع زبان‌اند: فارسی ۱۲۳ و انگلیسی 123. " +
                "دیکته و موتور نیم‌فاصله عصبی سر جایشان است و صدای شما در حالت آفلاین هرگز از دستگاه خارج نمی‌شود."
            textSize = 12f
            setTextColor(TXT_FAINT)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })

        // Liquid Glass canvas: deep blue → brand blue → violet.
        val canvas = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#0B2A6B"),
                Color.parseColor("#2196F3"),
                Color.parseColor("#7B2FF7")
            )
        )
        setContentView(ScrollView(this).apply {
            background = canvas
            addView(root)
        })
    }

    private fun packRow(def: PackDef): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = glassCard(radiusDp = 20, soft = true)
            elevation = dp(2).toFloat()
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        if (def.id == Packs.ID_SHENAVA) {
            // v0.9.4: name + «پیش‌فرض پیشنهادی» badge on one row.
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            nameRow.addView(TextView(this@MainActivity).apply {
                text = def.nameFa
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(TXT)
            })
            nameRow.addView(TextView(this@MainActivity).apply {
                text = "پیش‌فرض پیشنهادی"
                textSize = 10.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = primaryGradient()
                setPadding(dp(8), dp(2), dp(8), dp(2))
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
            box.addView(nameRow)
        } else {
            box.addView(TextView(this).apply {
                text = def.nameFa
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(TXT)
            })
        }
        box.addView(TextView(this).apply {
            val mb = def.shownBytes / (1024.0 * 1024.0)
            text = "موتور: ${def.familyFa} — حجم: %.0f مگابایت — مجوز: ${def.licenseFa}\n${def.noteFa}".format(mb)
            textSize = 11.5f
            setTextColor(TXT_SUB)
            setPadding(0, dp(3), 0, dp(6))
        })
        if (def.id == Packs.ID_NEMOTRON) {
            box.addView(TextView(this).apply {
                text = "مدل Nemotron تحت مجوز OpenMDW-1.1 است؛ برای استفاده تجاری شرایط آن را بخوانید."
                textSize = 11f
                setTextColor(Color.parseColor("#FFD54F"))
                setPadding(0, 0, 0, dp(6))
            })
        }
        val status = TextView(this).apply { textSize = 12f; setPadding(0, 0, 0, dp(6)) }
        box.addView(status)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressDrawable = glassProgressDrawable()
            minimumHeight = 0
        }
        box.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(10)
        ).apply { bottomMargin = dp(8) })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dl = pillButton("دانلود", primary = true) { startPackDownload(def) }
        val del = pillButton("حذف") {
            Packs.delete(this@MainActivity, def)
            packErrors.remove(def.id)
            refreshAll()
            Toast.makeText(this@MainActivity, "پک حذف شد", Toast.LENGTH_SHORT).show()
        }
        val sel = pillButton("انتخاب به‌عنوان موتور آفلاین") {
            SpeechSettings.setActivePack(this@MainActivity, def.id)
            // v0.9.4: an explicit tap here is a MANUAL choice — the
            // Shenava auto-activation must never override it later.
            SpeechSettings.setActivePackManuallyChosen(this@MainActivity, true)
            refreshAll()
        }
        for (b in listOf(dl, del, sel)) {
            row.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        box.addView(row)
        packViews[def.id] = PackViews(status, bar, dl, del, sel)
        return box
    }

    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        background = glassCard(radiusDp = 24)
        elevation = dp(3).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun cardTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(TXT)
    }

    private fun stepCard(
        title: String, statusView: TextView, buttonText: String, onClick: () -> Unit
    ): View {
        val card = cardContainer()
        card.addView(cardTitle(title))
        statusView.apply { textSize = 13f; setPadding(0, dp(6), 0, dp(10)) }
        card.addView(statusView)
        card.addView(pillButton(buttonText, onClick = onClick), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        return card
    }

    private fun pillButton(
        label: String, primary: Boolean = false, onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setSingleLine(true)
        maxLines = 1
        stateListAnimator = null
        elevation = dp(2).toFloat()
        if (primary) {
            background = primaryGradient()
            setTypeface(typeface, Typeface.BOLD)
        } else {
            background = glassPill()
        }
        setTextColor(Color.WHITE)
        setOnClickListener { onClick() }
    }

    // --------------------------------------------------------- actions

    /** « — ۲۱۰ کیلوبایت/ثانیه — حدود ۱۲ دقیقه مانده» suffix, or "" while speed is unknown. */
    private fun speedSuffix(bytesDone: Long, totalBytes: Long): String {
        val now = SystemClock.elapsedRealtime()
        synchronized(dlSamples) {
            dlSamples.add(now to bytesDone)
            while (dlSamples.size > 2 && now - dlSamples[0].first > 6_000) {
                dlSamples.removeAt(0)
            }
            if (dlSamples.size < 2) return ""
            val (t0, b0) = dlSamples[0]
            val dtSec = (now - t0) / 1000.0
            if (dtSec < 0.5) return ""
            val speed = (bytesDone - b0) / dtSec // bytes per second
            if (speed <= 0) return ""
            val speedStr = if (speed >= 1024 * 1024) {
                "%.1f مگابایت/ثانیه".format(speed / (1024 * 1024))
            } else {
                "%.0f کیلوبایت/ثانیه".format(speed / 1024)
            }
            val remaining = totalBytes - bytesDone
            val etaStr = if (remaining > 0) {
                val etaSec = (remaining / speed).toLong()
                if (etaSec >= 60) " — حدود ${etaSec / 60} دقیقه مانده"
                else " — حدود $etaSec ثانیه مانده"
            } else ""
            return " — $speedStr$etaStr"
        }
    }

    private fun startPackDownload(def: PackDef) {
        if (downloading) {
            // Never fail silently — the user must KNOW a download
            // is already running.
            Toast.makeText(
                this, "در حال دانلود پک دیگری است — صبر کنید تا تمام شود",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        downloading = true
        downloadingId = def.id
        packErrors.remove(def.id)
        synchronized(dlSamples) { dlSamples.clear() }
        packProgress.visibility = View.VISIBLE
        packPercent.visibility = View.VISIBLE
        packProgress.progress = 0
        // Per-row live progress: bar + status, other rows locked.
        val views = packViews[def.id]
        views?.bar?.visibility = View.VISIBLE
        views?.bar?.progress = (Packs.partialFraction(this, def) * 100).toInt()
        views?.status?.setTextColor(TXT)
        views?.status?.text = "در حال دانلود… ۰٪"
        // v0.9.4: the Home Shenava card mirrors the same download.
        if (def.id == Packs.ID_SHENAVA && ::shenavaBar.isInitialized) {
            shenavaBar.visibility = View.VISIBLE
            shenavaBar.progress = views?.bar?.progress ?: 0
            shenavaStatus.visibility = View.VISIBLE
            shenavaStatus.text = "در حال دانلود… ۰٪"
        }
        for ((id, v) in packViews) if (id != def.id) v.download.isEnabled = false
        Thread {
            val result = Packs.download(this, def) { pct, bytes ->
                runOnUiThread {
                    packProgress.progress = pct
                    packPercent.text = "در حال دانلود «${def.nameFa}»… $pct٪"
                    val v = packViews[def.id]
                    v?.bar?.progress = pct
                    v?.status?.text = "در حال دانلود… $pct٪" + speedSuffix(bytes, def.shownBytes)
                    if (def.id == Packs.ID_SHENAVA && ::shenavaBar.isInitialized) {
                        shenavaBar.progress = pct
                        shenavaStatus.text =
                            "در حال دانلود… $pct٪" + speedSuffix(bytes, def.shownBytes)
                    }
                }
            }
            runOnUiThread {
                downloading = false
                downloadingId = null
                packProgress.visibility = View.GONE
                packPercent.visibility = View.GONE
                if (::shenavaBar.isInitialized) {
                    shenavaBar.visibility = View.GONE
                    shenavaStatus.visibility = View.GONE
                }
                result.fold(
                    onSuccess = {
                        // v0.9.4: Shenava auto-activation — only when
                        // tinyasr-standard is active AND the user has
                        // never manually chosen a pack himself.
                        val msg = if (def.id == Packs.ID_SHENAVA &&
                            SpeechSettings.getActivePack(this@MainActivity) != Packs.ID_SHENAVA
                        ) {
                            if (SpeechSettings.getActivePack(this@MainActivity) == Packs.ID_TINYASR &&
                                !SpeechSettings.isActivePackManuallyChosen(this@MainActivity)
                            ) {
                                SpeechSettings.setActivePack(this@MainActivity, Packs.ID_SHENAVA)
                                ErrLog.log(
                                    this@MainActivity, "packs",
                                    "شنوا پس از دانلود به‌صورت خودکار فعال شد"
                                )
                                "شنوا فعال شد ✅"
                            } else {
                                "شنوا دانلود شد — از مدیر پک‌ها فعالش کنید"
                            }
                        } else {
                            "پک «${def.nameFa}» آماده است ✅"
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    },
                    onFailure = { e ->
                        // Persistent red error ON THE ROW, not just a toast.
                        packErrors[def.id] =
                            "دانلود ناموفق: ${e.message} — برای تلاش دوباره دکمه دانلود را بزنید"
                        Toast.makeText(this, "دانلود ناموفق: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                )
                refreshAll()
            }
        }.start()
    }

    private fun openSystemVoiceSettings() {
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

        // v0.9.4: the Home Shenava card only exists until the pack
        // is downloaded; afterwards the Pack Manager row is enough.
        if (::shenavaCard.isInitialized) {
            val shenavaReady = Packs.isReady(this, Packs.byId(Packs.ID_SHENAVA))
            shenavaCard.visibility = if (shenavaReady) View.GONE else View.VISIBLE
        }

        val activeId = SpeechSettings.getActivePack(this)
        for (def in Packs.ALL) {
            val v = packViews[def.id] ?: continue
            val ready = Packs.isReady(this, def)
            val active = def.id == activeId
            val err = packErrors[def.id]
            val isDownloadingThis = downloading && downloadingId == def.id
            if (isDownloadingThis) {
                // Live callbacks own this row's bar + status.
            } else if (ready) {
                v.bar.visibility = View.GONE
                setStatus(
                    v.status, true,
                    when {
                        def.id == Packs.ID_ZWNJ -> "دانلود شده ✅ — پاس نیم‌فاصلهٔ عصبی فعال است"
                        active -> "دانلود شده ✅ — موتور آفلاین فعال"
                        Packs.usedMirror(def.id) -> "دانلود شده ✅ (آینه)"
                        else -> "دانلود شده ✅"
                    },
                    ""
                )
            } else {
                val frac = Packs.partialFraction(this, def)
                if (frac > 0f) {
                    v.bar.visibility = View.VISIBLE
                    v.bar.progress = (frac * 100).toInt()
                } else {
                    v.bar.visibility = View.GONE
                }
                when {
                    err != null && !downloading -> {
                        v.status.text = err
                        v.status.setTextColor(ERR_RED)
                    }
                    frac > 0f -> {
                        v.status.text =
                            "دانلود ناتمام: ${(frac * 100).toInt()}٪ دانلود شده — برای ادامه دکمه دانلود را بزنید"
                        v.status.setTextColor(TXT)
                    }
                    else -> setStatus(v.status, false, "", "دانلود نشده")
                }
            }
            v.download.text = if (ready) "دانلود مجدد" else "دانلود"
            v.download.isEnabled = !downloading
            v.delete.visibility = if (ready) View.VISIBLE else View.GONE
            // v0.9.19: the neural ZWNJ pack is a post-processing
            // pass, not an ASR engine — it can never become the
            // active pack, so it gets no select button.
            v.select.visibility =
                if (ready && !active && def.id != Packs.ID_ZWNJ) View.VISIBLE else View.GONE
        }
        val totalMb = Packs.totalDiskSize(this) / (1024.0 * 1024.0)
        storageText.text = "فضای اشغال‌شده توسط پک‌ها: %.0f مگابایت".format(totalMb)

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        setStatus(micStatus, micGranted, "مجوز داده شده ✅", "هنوز داده نشده — برای دیکته لازم است")
        micButton.visibility = if (micGranted) View.GONE else View.VISIBLE

        refreshModeUi()
        refreshThemeUi()
        refreshPolishUi()
        refreshPersonalUi()
        refreshContribUi()
        refreshDiagnostics()
    }

    // ------------------------------------------------ keyboard theme (v0.9.7)

    private fun refreshThemeUi() {
        if (!::themeButtons.isInitialized) return
        val current = KbSettings.getTheme(this)
        for ((theme, button) in themeButtons) {
            val selected = theme == current
            button.background = if (selected) primaryGradient() else glassPill()
            button.setTextColor(Color.WHITE)
            button.setTypeface(
                button.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL
            )
        }
        val haptics = KbSettings.isHapticsEnabled(this)
        hapticsToggle.text = if (haptics) "لرزش کلیدها: روشن" else "لرزش کلیدها: خاموش"
        hapticsToggle.background = if (haptics) primaryGradient() else glassPill()
        hapticsToggle.setTypeface(
            hapticsToggle.typeface, if (haptics) Typeface.BOLD else Typeface.NORMAL
        )
        // v0.9.22 typing toggles + size chips.
        val suggest = KbSettings.isSuggestEnabled(this)
        suggestToggle.text = if (suggest) "پیشنهاد کلمه: روشن" else "پیشنهاد کلمه: خاموش"
        suggestToggle.background = if (suggest) primaryGradient() else glassPill()
        val autocorrect = KbSettings.isAutocorrectEnabled(this)
        autocorrectToggle.text =
            if (autocorrect) "تصحیح خودکار: روشن" else "تصحیح خودکار: خاموش"
        autocorrectToggle.background =
            if (autocorrect) primaryGradient() else glassPill()
        if (::speechCorrectToggle.isInitialized) {
            val speechCorrect = KbSettings.isSpeechCorrectEnabled(this)
            speechCorrectToggle.text = if (speechCorrect) {
                "تصحیح املایی گفتار: روشن"
            } else {
                "تصحیح املایی گفتار: خاموش"
            }
            speechCorrectToggle.background =
                if (speechCorrect) primaryGradient() else glassPill()
        }
        if (::whisperToggle.isInitialized) {
            val whisper = KbSettings.getWhisperSetting(this)
            whisperToggle.text = "حالت نجوا: ${whisper.labelFa}"
            whisperToggle.background =
                if (whisper == WhisperSetting.ON) primaryGradient()
                else glassPill()
        }
        val currentSize = KbSettings.getSize(this)
        for ((size, b) in sizeButtons) {
            val active = size == currentSize
            b.background = if (active) primaryGradient() else glassPill()
            b.setTypeface(b.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    // ----------------------------------------------------- polish (v0.9)

    private fun refreshPolishUi() {
        if (!::polishToggle.isInitialized) return
        val enabled = SpeechSettings.isPolishEnabled(this)
        val key = SpeechSettings.getGeminiKey(this)
        polishToggle.text = if (enabled) "پالایش ابری: روشن" else "پالایش ابری: خاموش"
        polishToggle.background = if (enabled) primaryGradient() else glassPill()
        polishToggle.setTypeface(
            polishToggle.typeface, if (enabled) Typeface.BOLD else Typeface.NORMAL
        )
        polishStatus.text = when {
            key == null -> "کلید وارد نشده است — پالایش انجام نمی‌شود"
            else -> {
                val masked = "…" + key.takeLast(4)
                if (enabled) "کلید ذخیره شده است ($masked) — پالایش روشن است ✅"
                else "کلید ذخیره شده است ($masked) — پالایش خاموش است"
            }
        }
    }

    // --------------------------------- personal dict (v0.9.16)

    private fun refreshPersonalUi() {
        if (!::personalList.isInitialized) return
        personalList.removeAllViews()
        val pairs = PersonalDictionary.allPairs(this)
        if (pairs.isEmpty()) {
            personalList.addView(TextView(this).apply {
                text = "هنوز چیزی یاد گرفته نشده است؛ کافی است یک متن دیکته‌شده را با دست اصلاح کنید."
                textSize = 12f
                setTextColor(TXT_FAINT)
                setPadding(0, dp(2), 0, dp(4))
            })
            return
        }
        for (pair in pairs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(TextView(this).apply {
                text = "«${pair.wrong}» ← «${pair.right}» · ${pair.count} بار" +
                    if (pair.count >= PersonalDictionary.APPLY_MIN_COUNT) " · فعال ✅" else " · در حال یادگیری"
                textSize = 13f
                setTextColor(TXT)
            }, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ))
            row.addView(pillButton("حذف") {
                PersonalDictionary.removePair(this@MainActivity, pair.wrong)
                refreshPersonalUi()
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            personalList.addView(row)
        }
    }

    // --------------------------------- contribution (v0.9.16)

    private fun refreshContribUi() {
        if (!::contribToggle.isInitialized) return
        val enabled = SpeechSettings.isContribEnabled(this)
        contribToggle.text = if (enabled) "مشارکت ناشناس: روشن" else "مشارکت ناشناس: خاموش"
        contribToggle.background = if (enabled) primaryGradient() else glassPill()
        contribToggle.setTypeface(
            contribToggle.typeface, if (enabled) Typeface.BOLD else Typeface.NORMAL
        )
        val endpoint = SpeechSettings.getContribEndpoint(this)
        contribStatus.text = if (enabled) {
            "روشن است — نشانی گیرنده: $endpoint"
        } else {
            "خاموش است — نشانی گیرنده: $endpoint"
        }
    }

    // ----------------------------------------------------- diagnostics

    /** v0.9.9: «فرهنگ لغت داخلی: فعال — N واژه» once loaded. */
    private fun lexiconStatusText(): String =
        if (LexiconCorrector.isLoaded) {
            "فرهنگ لغت داخلی: فعال — ${LexiconCorrector.entryCount} واژه"
        } else {
            "فرهنگ لغت داخلی: فعال — در حال بارگذاری…"
        }

    private fun appVersionText(): String = try {
        @Suppress("DEPRECATION")
        val pi = packageManager.getPackageInfo(packageName, 0)
        "${pi.versionName} (کد ${pi.versionCode})"
    } catch (_: Exception) { "نامشخص" }

    private fun diagHeaderText(): String {
        val activeId = SpeechSettings.getActivePack(this)
        val readyNames = Packs.readyPacks(this).joinToString("، ") { it.nameFa }
        return "نسخه برنامه: ${appVersionText()}\n" +
            "موتور آفلاین فعال: ${Packs.byId(activeId).nameFa}\n" +
            "پک‌های آماده: ${if (readyNames.isEmpty()) "هیچ‌کدام" else readyNames}"
    }

    private fun refreshDiagnostics() {
        if (!::diagStatus.isInitialized) return
        try {
            diagStatus.text = diagHeaderText()
            val entries = ErrLog.recent(this, 20)
            diagErrors.text = if (entries.isEmpty()) {
                "آخرین رویدادها: خطایی ثبت نشده است ✅"
            } else {
                "آخرین رویدادها:\n" + entries.joinToString("\n")
            }
        } catch (_: Exception) { /* diagnostics must never break the screen */ }
    }

    private fun shareDiagnostics() {
        try {
            val text = ErrLog.fullText(this, diagHeaderText())
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "گزارش صدای من")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, "اشتراک‌گذاری گزارش"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "برنامه‌ای برای اشتراک‌گذاری پیدا نشد", Toast.LENGTH_SHORT).show()
        }
    }

    /** v0.9.10: the FULL report (header + log) onto the clipboard. */
    private fun copyDiagnostics() {
        try {
            val text = ErrLog.fullText(this, diagHeaderText())
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("گزارش صدای من", text))
            Toast.makeText(this, "گزارش کپی شد", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "کپی گزارش ناموفق بود", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * v0.9.10: save the same report via the system document
     * picker (ACTION_CREATE_DOCUMENT) — no storage permission
     * needed; the actual write happens in onActivityResult.
     */
    private fun saveDiagnostics() {
        try {
            pendingLogText = ErrLog.fullText(this, diagHeaderText())
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "sedatype-log-$stamp.txt")
            }
            startActivityForResult(intent, REQ_SAVE_LOG)
        } catch (e: Exception) {
            pendingLogText = null
            Toast.makeText(this, "ذخیره گزارش ناموفق بود", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("system picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SAVE_LOG) return
        val text = pendingLogText
        pendingLogText = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || text == null) {
            Toast.makeText(this, "ذخیره گزارش انجام نشد", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("no output stream")
            Toast.makeText(this, "گزارش ذخیره شد", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "ذخیره گزارش ناموفق بود", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshModeUi() {
        if (!::modeButtons.isInitialized) return
        val current = SpeechSettings.getMode(this)
        for ((mode, button) in modeButtons) {
            val selected = mode == current
            button.background = if (selected) primaryGradient() else glassPill()
            button.setTextColor(Color.WHITE)
            button.setTypeface(
                button.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL
            )
        }
        modeDescription.text = when (current) {
            SpeechMode.OFFLINE ->
                "آفلاین: موتور انتخاب‌شده در بخش پکیج‌ها روی دستگاه و به‌صورت زنده کار می‌کند — بدون اینترنت، کاملاً خصوصی."
            SpeechMode.ONLINE ->
                "آنلاین: تشخیص گفتار سیستم اندروید (fa-IR) — معمولاً دقیق‌تر، ولی نیازمند اینترنت و صدا به سرویس سیستم می‌رود."
            SpeechMode.AUTO ->
                "خودکار: اگر پک آفلاین آماده باشد از آن استفاده می‌شود؛ وگرنه اگر اینترنت و سرویس سیستم باشد، آنلاین."
        }
    }

    private fun setStatus(view: TextView, done: Boolean, doneText: String, todoText: String) {
        view.text = if (done) doneText else todoText
        view.setTextColor(if (done) DONE_GREEN else TXT_SUB)
    }

    private fun showInputMethodPicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQ_MIC = 102
        const val REQ_SAVE_LOG = 4102

        // Liquid Glass scheme (v0.7) — theme-independent: this
        // screen always renders glass over the blue→violet canvas.
        val GLASS_FILL: Int = Color.argb(56, 255, 255, 255)
        val GLASS_FILL_SOFT: Int = Color.argb(36, 255, 255, 255)
        val GLASS_EDGE: Int = Color.argb(140, 255, 255, 255)
        val TXT: Int = Color.WHITE
        val TXT_SUB: Int = Color.argb(178, 255, 255, 255)
        val TXT_FAINT: Int = Color.argb(150, 255, 255, 255)
        val DONE_GREEN: Int = Color.parseColor("#7EE787")
        val ERR_RED: Int = Color.parseColor("#FFB4AB")
    }
}
