package ir.tipstopnetwork.sedatype.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.MainActivity
import ir.tipstopnetwork.sedatype.speech.ModeSpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechMode
import ir.tipstopnetwork.sedatype.speech.SpeechSettings
import ir.tipstopnetwork.sedatype.speech.speechModeLabel
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * SedaType keyboard (IME) — v0.2.
 *
 * Text mode (ALWAYS the default on open): standard fa-IR layout +
 * Persian digits, backspace, enter, ZWNJ (نیم‌فاصله). All keys share
 * one uniform height and single-line labels (v0.1 bug fix: the
 * نیم‌فاصله key overflowed its row and wrapped to two lines).
 *
 * Voice panel: mode selector (خودکار/آفلاین/آنلاین) + visible active
 * mode, and real recognition through [ModeSpeechEngine] — offline
 * tinyasr or the online system recognizer. Final text is committed
 * into the editor; partials show as composing text. Missing model /
 * missing mic permission produce explicit states, never silent fails.
 */
class SedaTypeInputMethodService : InputMethodService() {

    private var engine: ModeSpeechEngine? = null
    private lateinit var palette: AuroraPalette

    private var voiceStatus: TextView? = null
    private var voiceMicButton: Button? = null
    @Volatile private var voiceListening = false

    override fun onCreate() {
        super.onCreate()
        engine = ModeSpeechEngine(this)
    }

    override fun onDestroy() {
        engine?.release()
        engine = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        return buildTextKeyboard()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // The keyboard ALWAYS opens in text mode — never the voice panel.
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        setInputView(buildTextKeyboard())
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        super.onFinishInputView(finishingInput)
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------------ text mode

    private fun buildTextKeyboard(): View {
        val root = keyboardRoot()

        val toolbar = rowLayout()
        toolbar.addView(actionKey("🎤 صوتی") { setInputView(buildVoicePanel()) }, weight = 2f)
        toolbar.addView(actionKey("⌨️") {
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
        }, weight = 1f)
        root.addView(toolbar)

        root.addView(keyRow(PersianKeyboardLayout.NUMBER_ROW))
        for (row in PersianKeyboardLayout.LETTER_ROWS) {
            root.addView(keyRow(row))
        }

        val util = rowLayout()
        util.addView(actionKey("⌫") { sendBackspace() }, weight = 1.2f)
        util.addView(textKey(PersianKeyboardLayout.COMMA), weight = 1f)
        util.addView(actionKey("نیم‌فاصله", smallLabel = true) {
            commit(PersianKeyboardLayout.ZWNJ)
        }, weight = 1.5f)
        util.addView(actionKey(PersianKeyboardLayout.SPACE_LABEL) {
            commit(" ")
        }, weight = 3f)
        util.addView(textKey(PersianKeyboardLayout.PERIOD), weight = 1f)
        util.addView(textKey(PersianKeyboardLayout.QUESTION), weight = 1f)
        util.addView(actionKey("↵") { sendEnter() }, weight = 1.2f)
        root.addView(util)

        return root
    }

    private fun keyRow(chars: String): View {
        val row = rowLayout()
        for (ch in chars) {
            row.addView(textKey(ch.toString()), weight = 1f)
        }
        return row
    }

    // ------------------------------------------------------ voice mode

    private fun buildVoicePanel(): View {
        val root = keyboardRoot()
        root.setPadding(dp(12), dp(12), dp(12), dp(12))
        val e = engine ?: ModeSpeechEngine(this).also { engine = it }

        // Mode selector — same three modes as the app, persisted.
        val current = SpeechSettings.getMode(this)
        val modeRow = rowLayout()
        for (mode in SpeechMode.entries) {
            val selected = mode == current
            val b = Button(this).apply {
                text = speechModeLabel(mode)
                textSize = 13f
                isAllCaps = false
                setSingleLine(true)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(
                    if (selected) android.graphics.Color.WHITE else palette.onSurface
                )
                background = keyBackground(
                    if (selected) palette.primaryContainer else palette.surfaceContainerHigh
                )
                setOnClickListener {
                    SpeechSettings.setMode(this@SedaTypeInputMethodService, mode)
                    setInputView(buildVoicePanel())
                }
            }
            val lp = LinearLayout.LayoutParams(0, dp(KEY_HEIGHT_DP), 1f).apply {
                marginStart = dp(3); marginEnd = dp(3)
            }
            modeRow.addView(b, lp)
        }
        root.addView(modeRow)

        // Active engine, always visible.
        root.addView(TextView(this).apply {
            text = "حالت فعال: ${e.effectiveModeLabel()}"
            textSize = 13f
            setTextColor(palette.tertiary)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(8))
        })

        val mic = Button(this).apply {
            text = "🎤"
            textSize = 32f
            setTextColor(android.graphics.Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.LINEAR_GRADIENT
                colors = intArrayOf(palette.primaryContainer, palette.secondaryContainer)
            }
            setOnClickListener { onVoiceMicPressed() }
        }
        voiceMicButton = mic
        root.addView(mic, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(8)
        })

        val status = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.onSurfaceVariant)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
            text = voiceHintText(e)
        }
        voiceStatus = status
        root.addView(status)

        root.addView(actionKey("بازگشت به کیبورد متنی") {
            if (voiceListening) engine?.stopListening()
            voiceListening = false
            setInputView(buildTextKeyboard())
        }, weight = 0f)
        return root
    }

    private fun voiceHintText(e: ModeSpeechEngine): String = when {
        e.effectiveMode() == SpeechMode.OFFLINE && !e.isModelDownloaded() ->
            "پکیج زبان فارسی دانلود نشده — برنامه صداتایپ را باز کنید و از مرحله ۳ دانلود کنید"
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED ->
            "مجوز میکروفون لازم است — برنامه صداتایپ را باز کنید و مجوز بدهید"
        e.effectiveMode() == SpeechMode.ONLINE && !e.isOnlineAvailable() ->
            "تشخیص گفتار آنلاین سیستم روی این دستگاه در دسترس نیست"
        else -> "برای دیکته، میکروفون را بزنید و صحبت کنید؛ دوباره بزنید تا متن وارد شود"
    }

    private fun onVoiceMicPressed() {
        val e = engine ?: return
        if (voiceListening) {
            e.stopListening()
            voiceStatus?.text = "در حال پردازش…"
            return
        }
        if (e.effectiveMode() == SpeechMode.OFFLINE && !e.isModelDownloaded()) {
            voiceStatus?.text =
                "پکیج زبان فارسی دانلود نشده — برنامه صداتایپ را باز کنید و از مرحله ۳ دانلود کنید"
            openApp()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            voiceStatus?.text = "مجوز میکروفون لازم است — برنامه را باز کنید و مجوز بدهید"
            openApp()
            return
        }
        e.startListening(object : SpeechEngine.Listener {
            override fun onPartialResult(text: String) {
                currentInputConnection?.setComposingText(text, 1)
            }
            override fun onFinalResult(text: String) {
                voiceListening = false
                currentInputConnection?.commitText(text, 1)
                voiceStatus?.text = "متن وارد شد ✅"
                voiceMicButton?.text = "🎤"
            }
            override fun onError(message: String) {
                voiceListening = false
                currentInputConnection?.finishComposingText()
                voiceStatus?.text = message
                voiceMicButton?.text = "🎤"
                Toast.makeText(this@SedaTypeInputMethodService, message, Toast.LENGTH_SHORT).show()
            }
            override fun onStateChanged(state: SpeechEngine.State) {
                if (state == SpeechEngine.State.LISTENING) {
                    voiceListening = true
                    voiceStatus?.text = "در حال گوش‌دادن…"
                    voiceMicButton?.text = "⏹"
                }
            }
        })
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    // ------------------------------------------------------ key plumbing

    private fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    private fun sendBackspace() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (selected.isNullOrEmpty()) {
            ic.deleteSurroundingText(1, 0)
        } else {
            ic.commitText("", 1)
        }
    }

    private fun sendEnter() {
        val ic = currentInputConnection ?: return
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
        if (action != null && action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED
        ) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    // ------------------------------------------------------ view builders

    private fun keyboardRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        setPadding(dp(6), dp(8), dp(6), dp(8))
    }

    private fun rowLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }
    }

    private fun textKey(label: String): Button = keyButton(label, smallLabel = false) { commit(label) }

    private fun actionKey(
        label: String,
        smallLabel: Boolean = false,
        onClick: () -> Unit
    ): Button = keyButton(label, smallLabel, onClick)

    private fun keyBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(12).toFloat()
        setColor(color)
        setStroke(dp(1), palette.glassEdge)
    }

    private fun keyButton(label: String, smallLabel: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            // Uniform, single-line keys — the v0.2 layout fix.
            textSize = if (smallLabel) 12.5f else 17f
            isAllCaps = false
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(2), 0, dp(2), 0)
            setTextColor(palette.onSurface)
            background = keyBackground(palette.surfaceContainerHigh)
            setOnClickListener { onClick() }
        }

    /** Adds the button to a row with a weight and the uniform key height. */
    private fun LinearLayout.addView(button: Button, weight: Float) {
        val lp = if (weight > 0f) {
            LinearLayout.LayoutParams(0, dp(KEY_HEIGHT_DP), weight)
        } else {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(KEY_HEIGHT_DP)
            )
        }
        lp.marginStart = dp(3)
        lp.marginEnd = dp(3)
        addView(button, lp)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object { const val KEY_HEIGHT_DP = 52 }
}
