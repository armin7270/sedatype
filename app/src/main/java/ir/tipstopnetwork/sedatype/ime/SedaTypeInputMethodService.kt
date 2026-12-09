package ir.tipstopnetwork.sedatype.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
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

/**
 * SedaType keyboard (IME) — v0.3: Gboard-style redesign.
 *
 * Flat, fast, simple — solid colors, 5dp key corners, tight spacing,
 * no glass/blur/gradients/heavy shadows in the IME (Armin: v0.2 felt
 * a bit slow and the voice board was too complicated). All panels are
 * built ONCE and cached; switching only swaps the input view, and
 * key handlers never allocate or rebuild layouts.
 *
 * Text mode (ALWAYS the default on open): compact Gboard-like
 * toolbar, standard fa-IR rows + Persian digits, an emoji page, and
 * a bottom row with a «فارسی» space bar, ZWNJ, punctuation,
 * backspace and a smart Enter that performs the editor's SEND
 * action when the editor defines one.
 *
 * Voice panel is minimal: ONE big mic button, ONE status line, an
 * «ارسال» button and «بازگشت». Tapping the mic key in the text
 * keyboard opens this panel AND starts listening immediately, using
 * the mode saved in the app's Settings (خودکار by default) — the
 * mode selector no longer lives in the keyboard. Dictation alone
 * never sends; sending is always an explicit «ارسال» tap (which
 * then returns to the text panel, like other keyboards).
 */
class SedaTypeInputMethodService : InputMethodService() {

    private var engine: ModeSpeechEngine? = null
    private lateinit var palette: GboardPalette

    // Cached panels — built once per input-view creation.
    private var textKeyboardView: View? = null
    private var voicePanelView: View? = null
    private var emojiPanelView: View? = null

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
        palette = if (isNightMode()) GboardPalette.Dark else GboardPalette.Light
        textKeyboardView = null
        voicePanelView = null
        emojiPanelView = null
        return textKeyboard()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // The keyboard ALWAYS opens in text mode — never the voice panel.
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        setInputView(textKeyboard())
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        super.onFinishInputView(finishingInput)
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun textKeyboard(): View =
        textKeyboardView ?: buildTextKeyboard().also { textKeyboardView = it }

    private fun voicePanel(): View =
        voicePanelView ?: buildVoicePanel().also { voicePanelView = it }

    private fun emojiPanel(): View =
        emojiPanelView ?: buildEmojiPanel().also { emojiPanelView = it }

    // ------------------------------------------------------ text mode

    private fun buildTextKeyboard(): View {
        val root = keyboardRoot()

        // Compact Gboard-style toolbar: mic, spacer, settings, switcher.
        val toolbar = rowLayout(dp(TOOLBAR_HEIGHT_DP))
        toolbar.addView(iconKey("🎤") { openVoicePanel() }, weight = 1f)
        toolbar.addView(spacer(), weight = 5f)
        toolbar.addView(iconKey("⚙") { openApp() }, weight = 1f)
        toolbar.addView(iconKey("⌨") {
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
        }, weight = 1f)
        root.addView(toolbar)

        root.addView(keyRow(PersianKeyboardLayout.NUMBER_ROW))
        for (row in PersianKeyboardLayout.LETTER_ROWS) {
            root.addView(keyRow(row))
        }

        // Bottom row, Gboard style.
        val util = rowLayout()
        util.addView(actionKey("⌫", special = true) { sendBackspace() }, weight = 1.2f)
        util.addView(textKey(PersianKeyboardLayout.COMMA), weight = 1f)
        util.addView(actionKey("نیم‌فاصله", smallLabel = true) {
            commit(PersianKeyboardLayout.ZWNJ)
        }, weight = 1.5f)
        util.addView(actionKey(SPACE_LABEL) { commit(" ") }, weight = 3.5f)
        util.addView(textKey(PersianKeyboardLayout.PERIOD), weight = 1f)
        util.addView(textKey(PersianKeyboardLayout.QUESTION), weight = 1f)
        util.addView(actionKey("😊", special = true) { setInputView(emojiPanel()) }, weight = 1f)
        util.addView(actionKey("↵", special = true) { sendEnter() }, weight = 1.2f)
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

    // ------------------------------------------------------ emoji page

    private fun buildEmojiPanel(): View {
        val root = keyboardRoot()
        val rows = listOf(
            listOf("😀", "😁", "😂", "😅", "😊", "😍", "😘", "😎"),
            listOf("👍", "🙏", "👏", "🔥", "❤️", "💯", "🎉", "✅"),
            listOf("😢", "😡", "🤔", "🙌", "💪", "🌹", "⭐", "😴")
        )
        for (emojis in rows) {
            val row = rowLayout()
            for (emoji in emojis) {
                row.addView(actionKey(emoji) { commit(emoji) }, weight = 1f)
            }
            root.addView(row)
        }
        val back = rowLayout()
        back.addView(actionKey("⌫", special = true) { sendBackspace() }, weight = 1f)
        back.addView(actionKey("بازگشت به کیبورد") { setInputView(textKeyboard()) }, weight = 4f)
        root.addView(back)
        return root
    }

    // ------------------------------------------------------ voice mode

    private fun buildVoicePanel(): View {
        val root = keyboardRoot()
        root.setPadding(dp(10), dp(14), dp(10), dp(12))

        val mic = Button(this).apply {
            text = "🎤"
            textSize = 34f
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.accent)
            }
            setOnClickListener { onVoiceMicPressed() }
        }
        voiceMicButton = mic
        root.addView(mic, LinearLayout.LayoutParams(dp(80), dp(80)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        })

        val status = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.statusText)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
            text = "…"
        }
        voiceStatus = status
        root.addView(status)

        val sendRow = rowLayout(dp(52))
        sendRow.addView(actionKey("ارسال", accent = true) { onSendPressed() }, weight = 1f)
        root.addView(sendRow)
        val backRow = rowLayout()
        backRow.addView(actionKey("بازگشت به کیبورد متنی") {
            if (voiceListening) engine?.stopListening()
            voiceListening = false
            setInputView(textKeyboard())
        }, weight = 1f)
        root.addView(backRow)
        return root
    }

    /** Opens the voice panel and starts listening right away. */
    private fun openVoicePanel() {
        setInputView(voicePanel())
        startListeningIfPossible()
    }

    private fun startListeningIfPossible() {
        val e = engine ?: return
        if (voiceListening) return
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
        if (e.effectiveMode() == SpeechMode.ONLINE && !e.isOnlineAvailable()) {
            voiceStatus?.text = "تشخیص گفتار آنلاین سیستم روی این دستگاه در دسترس نیست"
            return
        }
        e.startListening(voiceListener)
    }

    private val voiceListener = object : SpeechEngine.Listener {
        override fun onPartialResult(text: String) {
            currentInputConnection?.setComposingText(text, 1)
            // Live partial in the status line too — user SEES it working.
            if (text.isNotBlank()) voiceStatus?.text = text.take(90)
        }
        override fun onFinalResult(text: String) {
            voiceListening = false
            currentInputConnection?.commitText(text, 1)
            // Stay in the voice panel — sending is a separate, explicit tap.
            voiceStatus?.text = "متن وارد شد ✅ — برای فرستادن، «ارسال» را بزنید"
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
    }

    private fun onVoiceMicPressed() {
        if (voiceListening) {
            engine?.stopListening()
            voiceStatus?.text = "در حال پردازش…"
            return
        }
        startListeningIfPossible()
    }

    /**
     * «ارسال» — commit any pending (composing) text, trigger the
     * editor's send action, then return to the text panel.
     */
    private fun onSendPressed() {
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        currentInputConnection?.finishComposingText()
        performSendAction()
        setInputView(textKeyboard())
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

    /**
     * Performs the editor's IME action (SEND/SEARCH/DONE/…) when the
     * editor defines one and does not forbid it via
     * IME_FLAG_NO_ENTER_ACTION; falls back to a raw ENTER key event
     * when there is no action or the editor refuses it.
     * Returns true if an action was performed.
     */
    private fun performSendAction(): Boolean {
        val ic = currentInputConnection ?: return false
        val ei = currentInputEditorInfo
        val options = ei?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (ei != null && !noEnterAction &&
            action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED &&
            ic.performEditorAction(action)
        ) {
            return true
        }
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        return false
    }

    /** Smart Enter (since v0.1): editor action if defined, else newline. */
    private fun sendEnter() {
        performSendAction()
    }

    // ------------------------------------------------------ view builders

    private fun keyboardRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        setPadding(dp(4), dp(6), dp(4), dp(6))
    }

    private fun rowLayout(heightDp: Int = KEY_HEIGHT_DP): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp)
            ).apply { bottomMargin = dp(4) }
        }

    private fun spacer(): View = View(this)

    private fun textKey(label: String): Button = keyButton(label, smallLabel = false) { commit(label) }

    private fun iconKey(label: String, onClick: () -> Unit): Button =
        keyButton(label, smallLabel = false, special = true, flat = true, onClick = onClick)

    private fun actionKey(
        label: String,
        smallLabel: Boolean = false,
        special: Boolean = false,
        accent: Boolean = false,
        onClick: () -> Unit
    ): Button = keyButton(label, smallLabel, special, accent, flat = false, onClick = onClick)

    private fun keyBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(5).toFloat()
        setColor(color)
        if (palette.keyBorder != Color.TRANSPARENT) setStroke(dp(1), palette.keyBorder)
    }

    private fun keyButton(
        label: String,
        smallLabel: Boolean,
        special: Boolean = false,
        accent: Boolean = false,
        flat: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = if (smallLabel) 12f else 17f
        isAllCaps = false
        setSingleLine(true)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        stateListAnimator = null // no elevation animation — instant taps
        setPadding(dp(2), 0, dp(2), 0)
        setTextColor(
            when {
                accent -> Color.WHITE
                else -> palette.onSurface
            }
        )
        background = when {
            accent -> keyBackground(palette.accent)
            flat -> null // toolbar icons sit directly on the surface
            special -> keyBackground(palette.specialKey)
            else -> keyBackground(palette.key)
        }
        setOnClickListener { onClick() }
    }

    /** Adds a view to a row with a weight; row height comes from the row itself. */
    private fun LinearLayout.addView(child: View, weight: Float) {
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)
        lp.marginStart = dp(2)
        lp.marginEnd = dp(2)
        addView(child, lp)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val KEY_HEIGHT_DP = 48
        const val TOOLBAR_HEIGHT_DP = 40
        const val SPACE_LABEL = "فارسی"
    }
}

/** Flat Gboard-style colors for the IME — deliberately NOT the Aurora glass theme. */
private data class GboardPalette(
    val background: Int,
    val key: Int,
    val keyBorder: Int,
    val specialKey: Int,
    val onSurface: Int,
    val statusText: Int,
    val accent: Int
) {
    companion object {
        val Light = GboardPalette(
            background = Color.parseColor("#FFFFFF"),
            key = Color.parseColor("#FFFFFF"),
            keyBorder = Color.parseColor("#DADCE0"),
            specialKey = Color.parseColor("#DADCE0"),
            onSurface = Color.parseColor("#202124"),
            statusText = Color.parseColor("#5F6368"),
            accent = Color.parseColor("#1A73E8")
        )
        val Dark = GboardPalette(
            background = Color.parseColor("#202124"),
            key = Color.parseColor("#3C4043"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#2D2E30"),
            onSurface = Color.parseColor("#E8EAED"),
            statusText = Color.parseColor("#9AA0A6"),
            accent = Color.parseColor("#1A73E8")
        )
    }
}
