package ir.tipstopnetwork.sedatype

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.ime.KbSettings
import ir.tipstopnetwork.sedatype.ime.WhisperSetting
import ir.tipstopnetwork.sedatype.speech.ModeSpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * Full-screen dictation test screen — Armin's primary v0.2 test path.
 * Tap mic -> speak Persian -> live partial text -> final text with
 * copy / clear / retry actions. Works with the mode-aware engine
 * (offline tinyasr or online system recognizer).
 */
class DictationActivity : Activity() {

    private lateinit var palette: AuroraPalette
    private var engine: ModeSpeechEngine? = null

    private lateinit var modeLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var transcript: TextView
    private lateinit var micButton: Button
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        engine = ModeSpeechEngine(this)
        // Warm the offline model up NOW (background) so the first
        // dictation does not pay the model-load cost.
        engine?.warmUp()
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        if (::modeLabel.isInitialized) refreshModeLabel()
    }

    override fun onDestroy() {
        engine?.release()
        engine = null
        super.onDestroy()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(palette.background)
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "دیکته فارسی"
            textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
        })
        modeLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.tertiary)
            setPadding(0, dp(4), 0, dp(16))
        }
        root.addView(modeLabel)

        transcript = TextView(this).apply {
            text = ""
            hint = "متن تشخیص‌داده‌شده اینجا نمایش داده می‌شود…"
            textSize = 18f
            setTextColor(palette.onSurface)
            setTextIsSelectable(true)
            background = roundedFill(palette.surfaceContainerLow, 24, palette.glassEdge)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            minHeight = dp(160)
        }
        root.addView(transcript, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        statusLabel = TextView(this).apply {
            text = "برای شروع، دکمه میکروفون را بزنید"
            textSize = 14f
            setTextColor(palette.onSurfaceVariant)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(10))
        }
        root.addView(statusLabel)

        micButton = Button(this).apply {
            text = "🎤  شروع دیکته"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            background = roundedFill(palette.primaryContainer, 999)
            setOnClickListener { onMicTapped() }
        }
        root.addView(micButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(60)
        ))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(14), 0, 0)
        }
        actions.addView(actionButton("کپی", 1f) {
            val text = transcript.text.toString()
            if (text.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("sedatype", text))
                Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show()
            }
        })
        actions.addView(actionButton("پاک کردن", 1f) {
            transcript.text = ""
            statusLabel.text = "برای شروع، دکمه میکروفون را بزنید"
        })
        actions.addView(actionButton("تلاش مجدد", 1f) {
            transcript.text = ""
            onMicTapped()
        })
        root.addView(actions)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(palette.background)
            addView(root)
        })
        refreshModeLabel()
    }

    private fun actionButton(label: String, weight: Float, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(palette.primary)
            background = roundedFill(palette.surfaceContainerHigh, 999, palette.glassEdge)
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
                .apply { marginStart = dp(4); marginEnd = dp(4) }
        }

    private var whisperActiveNow = false

    private fun refreshModeLabel() {
        val e = engine ?: return
        // v0.9.31: the test screen shows the control-center
        // state that will govern this dictation, so Armin can
        // change a switch and immediately see the result here.
        val level = KbSettings.getCorrectionLevel(this)
        val whisper = KbSettings.getWhisperSetting(this)
        modeLabel.text = "حالت فعال: ${e.effectiveModeLabel()}\n" +
            "سطح تصحیح دیکته: ${level.labelFa} · " +
            "حالت نجوا: ${whisper.labelFa}" +
            (if (whisperActiveNow) " (فعال 🤫)" else "") +
            " · قفل زبان: فارسی"
    }

    private fun onMicTapped() {
        val e = engine ?: return
        if (listening) {
            e.stopListening()
            statusLabel.text = "در حال پردازش…"
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            statusLabel.text = "مجوز میکروفون لازم است — در پنجره سیستم اجازه دهید"
            return
        }
        refreshModeLabel()
        e.startListening(object : SpeechEngine.Listener {
            var polishApplied = false
            override fun onPartialResult(text: String) {
                runOnUiThread { transcript.text = text }
            }
            override fun onWhisperModeChanged(active: Boolean) {
                runOnUiThread {
                    whisperActiveNow = active
                    refreshModeLabel()
                }
            }
            override fun onPolishingChanged(polishing: Boolean, applied: Boolean) {
                runOnUiThread {
                    if (polishing) {
                        statusLabel.text = "در حال پالایش ابری…"
                    } else {
                        polishApplied = applied
                    }
                }
            }
            override fun onFinalResult(text: String) {
                runOnUiThread {
                    listening = false
                    transcript.text = text
                    statusLabel.text = if (polishApplied) {
                        "تمام شد ✅ (پالایش شد ✓) — می‌توانید کپی کنید یا دوباره تلاش کنید"
                    } else {
                        "تمام شد ✅ — می‌توانید کپی کنید یا دوباره تلاش کنید"
                    }
                    polishApplied = false
                    micButton.text = "🎤  شروع دیکته"
                }
            }
            override fun onError(message: String) {
                runOnUiThread {
                    listening = false
                    statusLabel.text = message
                    micButton.text = "🎤  شروع دیکته"
                }
            }
            override fun onStateChanged(state: SpeechEngine.State) {
                runOnUiThread {
                    if (state == SpeechEngine.State.LISTENING) {
                        listening = true
                        statusLabel.text = "در حال گوش‌دادن… صحبت کنید، برای پایان دوباره بزنید"
                        micButton.text = "⏹  پایان و تشخیص"
                    }
                }
            }
        })
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                onMicTapped()
            } else {
                statusLabel.text = "مجوز میکروفون داده نشد — دیکته بدون آن ممکن نیست"
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedFill(color: Int, cornerDp: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private companion object { const val REQ_MIC = 101 }
}
