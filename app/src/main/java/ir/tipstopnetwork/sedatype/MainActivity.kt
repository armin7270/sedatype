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
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.speech.ErrLog
import ir.tipstopnetwork.sedatype.speech.PackDef
import ir.tipstopnetwork.sedatype.speech.Packs
import ir.tipstopnetwork.sedatype.speech.SpeechMode
import ir.tipstopnetwork.sedatype.speech.SpeechSettings
import ir.tipstopnetwork.sedatype.speech.speechModeLabel
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * Home / Setup screen.
 *
 * v0.4: step 3 became a full Pack Manager («پکیج‌های آفلاین») listing
 * every downloadable engine pack (tinyasr, lombalo, Shenava-Koochik,
 * Nemotron, givia Whisper, Nava, Vosk) with download/delete/select,
 * plus the ensemble (ROVER) card. Mode selector stays in Settings.
 */
class MainActivity : Activity() {

    private lateinit var palette: AuroraPalette

    private lateinit var step1Status: TextView
    private lateinit var step2Status: TextView
    private lateinit var micStatus: TextView
    private lateinit var micButton: Button
    private lateinit var packProgress: ProgressBar
    private lateinit var packPercent: TextView
    private lateinit var storageText: TextView
    private lateinit var ensembleCounter: TextView
    private lateinit var ensembleSwitch: Switch
    private lateinit var ensembleNote: TextView
    private lateinit var modeButtons: Map<SpeechMode, Button>
    private lateinit var modeDescription: TextView
    private lateinit var diagStatus: TextView
    private lateinit var diagErrors: TextView

    private class PackViews(val status: TextView, val download: Button, val delete: Button, val select: Button)
    private val packViews = HashMap<String, PackViews>()

    /** Persistent per-row download errors (survive refreshAll until the next attempt). */
    private val packErrors = HashMap<String, String>()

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

        // ---- Step 3: Pack Manager --------------------------------
        val packsCard = cardContainer()
        packsCard.addView(cardTitle("۳) پکیج‌های آفلاین"))
        packsCard.addView(TextView(this).apply {
            text = "هر پک یک موتور تشخیص گفتار کامل است که روی دستگاه دانلود و اجرا می‌شود. " +
                "عددهای خطا از منابع سازنده‌هاست و روی مجموعه‌های آزمایشی متفاوت اندازه‌گیری شده‌اند؛ " +
                "مقایسه دقیق فقط با تست خودتان ممکن است."
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(6), 0, dp(10))
        })
        packProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
            .apply { max = 100; progress = 0; visibility = View.GONE }
        packsCard.addView(packProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) })
        packPercent = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.tertiary)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        packsCard.addView(packPercent)

        for (def in Packs.ALL) {
            packsCard.addView(packRow(def))
        }

        storageText = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(10), 0, dp(8))
        }
        packsCard.addView(storageText)
        packsCard.addView(TextView(this).apply {
            text = "برای حالت آنلاین: پک فارسیِ تشخیص گفتار سیستم را خودِ اندروید/گوگل مدیریت می‌کند:"
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(4), 0, dp(6))
        })
        packsCard.addView(pillButton("دانلود پک فارسیِ تشخیص گفتار سیستم") {
            openSystemVoiceSettings()
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(packsCard)

        // ---- Ensemble card ---------------------------------------
        val ensCard = cardContainer()
        ensCard.addView(cardTitle("🧠 حالت ترکیبی موتورها"))
        ensCard.addView(TextView(this).apply {
            text = "همه موتورهای دانلودشده به یک صدا گوش می‌دهند و روی متن رأی‌گیری می‌شود " +
                "(روش ROVER) تا خطا کمتر شود. کندتر، ولی دقیق‌تر."
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(6), 0, dp(8))
        })
        ensembleCounter = TextView(this).apply { textSize = 13f; setPadding(0, 0, 0, dp(8)) }
        ensCard.addView(ensembleCounter)
        ensembleSwitch = Switch(this).apply {
            text = "فعال‌کردن حالت ترکیبی"
            textSize = 14f
            setTextColor(palette.onSurface)
            setOnCheckedChangeListener { _, isChecked ->
                SpeechSettings.setEnsemble(this@MainActivity, isChecked)
                refreshAll()
            }
        }
        ensCard.addView(ensembleSwitch)
        ensembleNote = TextView(this).apply {
            textSize = 12f
            setTextColor(palette.tertiary)
            setPadding(0, dp(6), 0, 0)
        }
        ensCard.addView(ensembleNote)
        root.addView(ensCard)

        // ---- Microphone permission card --------------------------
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

        // ---- Settings: speech mode -------------------------------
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

        // ---- Diagnostics (v0.5) ----------------------------------
        val diagCard = cardContainer()
        diagCard.addView(cardTitle("گزارش وضعیت و خطاها"))
        diagStatus = TextView(this).apply {
            textSize = 12.5f
            setTextColor(palette.onSurface)
            setPadding(0, dp(6), 0, dp(6))
        }
        diagCard.addView(diagStatus)
        diagErrors = TextView(this).apply {
            textSize = 11f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, 0, 0, dp(10))
        }
        diagCard.addView(diagErrors)
        diagCard.addView(pillButton("اشتراک‌گذاری گزارش") { shareDiagnostics() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        root.addView(diagCard)

        // Hero: dictation test screen.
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
            text = "نسخه ۰٫۶ — هفت پک آفلاین قابل دانلود + حالت ترکیبی موتورها؛ " +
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

    private fun packRow(def: PackDef): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = roundedFill(palette.surfaceContainer, 16, palette.glassEdge)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        box.addView(TextView(this).apply {
            text = def.nameFa
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
        })
        box.addView(TextView(this).apply {
            val mb = def.shownBytes / (1024.0 * 1024.0)
            text = "موتور: ${def.familyFa} — حجم: %.0f مگابایت — مجوز: ${def.licenseFa}\n${def.noteFa}".format(mb)
            textSize = 11.5f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(3), 0, dp(6))
        })
        if (def.id == Packs.ID_NEMOTRON) {
            box.addView(TextView(this).apply {
                text = "مدل Nemotron تحت مجوز OpenMDW-1.1 است؛ برای استفاده تجاری شرایط آن را بخوانید."
                textSize = 11f
                setTextColor(palette.tertiary)
                setPadding(0, 0, 0, dp(6))
            })
        }
        val status = TextView(this).apply { textSize = 12f; setPadding(0, 0, 0, dp(6)) }
        box.addView(status)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dl = pillButton("دانلود") { startPackDownload(def) }
        val del = pillButton("حذف") {
            Packs.delete(this@MainActivity, def)
            packErrors.remove(def.id)
            refreshAll()
            Toast.makeText(this@MainActivity, "پک حذف شد", Toast.LENGTH_SHORT).show()
        }
        val sel = pillButton("انتخاب به‌عنوان موتور آفلاین") {
            SpeechSettings.setActivePack(this@MainActivity, def.id)
            refreshAll()
        }
        for (b in listOf(dl, del, sel)) {
            row.addView(b, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        box.addView(row)
        packViews[def.id] = PackViews(status, dl, del, sel)
        return box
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
        title: String, statusView: TextView, buttonText: String, onClick: () -> Unit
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

    private fun startPackDownload(def: PackDef) {
        if (downloading) {
            // v0.4.1: never fail silently — the user must KNOW a
            // download is already running.
            Toast.makeText(
                this, "در حال دانلود پک دیگری است — صبر کنید تا تمام شود",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        downloading = true
        packErrors.remove(def.id)
        packProgress.visibility = View.VISIBLE
        packPercent.visibility = View.VISIBLE
        packProgress.progress = 0
        // Per-row live status + lock the other rows' buttons.
        val rowStatus = packViews[def.id]?.status
        rowStatus?.setTextColor(palette.tertiary)
        rowStatus?.text = "در حال دانلود… ۰٪"
        for ((id, v) in packViews) if (id != def.id) v.download.isEnabled = false
        Thread {
            val result = Packs.download(this, def) { pct ->
                runOnUiThread {
                    packProgress.progress = pct
                    packPercent.text = "در حال دانلود «${def.nameFa}»… $pct٪"
                    rowStatus?.text = "در حال دانلود… $pct٪"
                }
            }
            runOnUiThread {
                downloading = false
                packProgress.visibility = View.GONE
                packPercent.visibility = View.GONE
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, "پک «${def.nameFa}» آماده است ✅", Toast.LENGTH_LONG).show()
                    },
                    onFailure = { e ->
                        // Persistent red error ON THE ROW, not just a toast.
                        packErrors[def.id] =
                            "دانلود ناموفق: ${e.message} — برای تلاش دوباره دکمه دانلود را بزنید"
                        // v0.5 diagnostics: record it (pack + reason).
                        ErrLog.log(this, "download", "${def.id}: ${e.message}")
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

        val activeId = SpeechSettings.getActivePack(this)
        var readyCount = 0
        for (def in Packs.ALL) {
            val v = packViews[def.id] ?: continue
            val ready = Packs.isReady(this, def)
            if (ready) readyCount++
            val active = def.id == activeId
            val err = packErrors[def.id]
            if (!ready && err != null && !downloading) {
                v.status.text = err
                v.status.setTextColor(android.graphics.Color.parseColor("#B3261E"))
            } else {
                setStatus(
                    v.status, ready,
                    when {
                        active -> "دانلود شده ✅ — موتور آفلاین فعال"
                        Packs.usedMirror(def.id) -> "دانلود شده ✅ (آینه)"
                        else -> "دانلود شده ✅"
                    },
                    "دانلود نشده"
                )
            }
            v.download.text = if (ready) "دانلود مجدد" else "دانلود"
            v.download.isEnabled = !downloading
            v.delete.visibility = if (ready) View.VISIBLE else View.GONE
            v.select.visibility = if (ready && !active) View.VISIBLE else View.GONE
        }
        val totalMb = Packs.totalDiskSize(this) / (1024.0 * 1024.0)
        storageText.text = "فضای اشغال‌شده توسط پک‌ها: %.0f مگابایت".format(totalMb)

        ensembleCounter.text =
            "$readyCount از ${Packs.ALL.size} پک دانلود شده — برای ترکیب حداقل ۲ پک لازم است"
        val ensOn = SpeechSettings.isEnsemble(this)
        if (ensembleSwitch.isChecked != ensOn) ensembleSwitch.isChecked = ensOn
        ensembleNote.text = when {
            ensOn && readyCount >= 2 -> "حالت ترکیبی فعال است: دیکته با همه پک‌های دانلودشده انجام و رأی‌گیری می‌شود."
            ensOn -> "حالت ترکیبی روشن است ولی پک کافی نیست؛ فعلاً موتور تکی فعال کار می‌کند."
            else -> ""
        }
        ensembleNote.visibility = if (ensembleNote.text.isEmpty()) View.GONE else View.VISIBLE

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        setStatus(micStatus, micGranted, "مجوز داده شده ✅", "هنوز داده نشده — برای دیکته لازم است")
        micButton.visibility = if (micGranted) View.GONE else View.VISIBLE

        refreshModeUi()
        refreshDiagnostics()
    }

    // ----------------------------------------------------- diagnostics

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
            "پک‌های آماده: ${if (readyNames.isEmpty()) "هیچ‌کدام" else readyNames}\n" +
            "حالت ترکیبی: ${if (SpeechSettings.isEnsemble(this)) "روشن" else "خاموش"}"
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
                putExtra(Intent.EXTRA_SUBJECT, "گزارش صداتایپ")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, "اشتراک‌گذاری گزارش"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "برنامه‌ای برای اشتراک‌گذاری پیدا نشد", Toast.LENGTH_SHORT).show()
        }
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
            button.setTextColor(if (selected) android.graphics.Color.WHITE else palette.primary)
        }
        modeDescription.text = when (current) {
            SpeechMode.OFFLINE ->
                "آفلاین: موتور انتخاب‌شده در بخش پکیج‌ها (یا حالت ترکیبی) روی دستگاه کار می‌کند — بدون اینترنت، کاملاً خصوصی."
            SpeechMode.ONLINE ->
                "آنلاین: تشخیص گفتار سیستم اندروید (fa-IR) — معمولاً دقیق‌تر، ولی نیازمند اینترنت و صدا به سرویس سیستم می‌رود."
            SpeechMode.AUTO ->
                "خودکار: اگر پک آفلاین آماده باشد از آن استفاده می‌شود؛ وگرنه اگر اینترنت و سرویس سیستم باشد، آنلاین."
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
