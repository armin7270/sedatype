package ir.tipstopnetwork.sedatype.ime

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.speech.PlaceholderSpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * SedaType keyboard (IME) — v0.1 skeleton.
 *
 * What works: a real Persian text keyboard (standard fa-IR layout +
 * Persian digits) that commits characters through the InputConnection,
 * backspace, enter, ZWNJ (نیم‌فاصله), and a mode switch to the voice panel.
 *
 * What is placeholder: the voice panel. Its mic button honestly shows
 * «به‌زودی» — no audio is recorded and nothing is faked. The real engine
 * (tinyasr, GPL-3.0) plugs into [SpeechEngine] in v0.2.
 */
class SedaTypeInputMethodService : InputMethodService() {

    private val speechEngine: SpeechEngine = PlaceholderSpeechEngine()
    private lateinit var palette: AuroraPalette

    override fun onCreateInputView(): View {
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        return buildTextKeyboard()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Always come up in text mode in v0.1.
        setInputView(buildTextKeyboard())
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------------ text mode

    private fun buildTextKeyboard(): View {
        val root = keyboardRoot()

        // Top toolbar: voice mode + keyboard switcher.
        val toolbar = rowLayout()
        toolbar.addView(actionKey("🎤 صوتی") { setInputView(buildVoicePanel()) }, weight = 2f)
        toolbar.addView(actionKey("⌨️") {
            // Offer the system keyboard picker so the user can switch away.
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
        }, weight = 1f)
        root.addView(toolbar)

        root.addView(keyRow(PersianKeyboardLayout.NUMBER_ROW))

        for (row in PersianKeyboardLayout.LETTER_ROWS) {
            root.addView(keyRow(row))
        }

        // Utility row: backspace, comma, ZWNJ (نیم‌فاصله), SPACE,
        // period, question mark, enter.
        val util = rowLayout()
        util.addView(actionKey("⌫") { sendBackspace() }, weight = 1.2f)
        util.addView(textKey(PersianKeyboardLayout.COMMA), weight = 1f)
        util.addView(actionKey("نیم‌فاصله") {
            commit(PersianKeyboardLayout.ZWNJ)
        }, weight = 1.4f)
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
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.setPadding(dp(20), dp(20), dp(20), dp(20))

        val mic = Button(this).apply {
            text = "🎤"
            textSize = 34f
            setTextColor(android.graphics.Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                // Brand blue -> violet gradient (DESIGN.md hero component)
                gradientType = GradientDrawable.LINEAR_GRADIENT
                colors = intArrayOf(palette.primaryContainer, palette.secondaryContainer)
            }
            setOnClickListener { onMicPressed() }
        }
        root.addView(mic, LinearLayout.LayoutParams(dp(76), dp(76)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        root.addView(TextView(this).apply {
            text = "دیکته آفلاین فارسی — به‌زودی"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "موتور tinyasr و مدل فارسی در نسخه ۰٫۲ اضافه می‌شود؛ " +
                "در این نسخه صدایی ضبط نمی‌شود."
            textSize = 12f
            setTextColor(palette.onSurfaceVariant)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })

        root.addView(actionKey("بازگشت به کیبورد متنی") {
            setInputView(buildTextKeyboard())
        }, weight = 0f)
        return root
    }

    private fun onMicPressed() {
        // Route through the SpeechEngine seam even in v0.1: the placeholder
        // reports MODEL_MISSING, and we surface that honestly to the user.
        speechEngine.startListening(object : SpeechEngine.Listener {
            override fun onPartialResult(text: String) {}
            override fun onFinalResult(text: String) {}
            override fun onError(message: String) {
                Toast.makeText(this@SedaTypeInputMethodService, message, Toast.LENGTH_SHORT).show()
            }
            override fun onStateChanged(state: SpeechEngine.State) {
                if (state == SpeechEngine.State.MODEL_MISSING) {
                    Toast.makeText(
                        this@SedaTypeInputMethodService,
                        "مدل فارسی دانلود نشده است — تشخیص گفتار از نسخه ۰٫۲",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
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
        val editorInfo = currentInputEditorInfo
        val action = editorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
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

    private fun textKey(label: String): Button = keyButton(label) { commit(label) }

    private fun actionKey(label: String, onClick: () -> Unit): Button = keyButton(label, onClick)

    private fun keyButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 17f
        isAllCaps = false
        minHeight = dp(48)
        setTextColor(palette.onSurface)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(palette.surfaceContainerHigh)
            setStroke(dp(1), palette.glassEdge)
        }
        setOnClickListener { onClick() }
    }

    /** Adds the button to a row with a LinearLayout weight. */
    private fun LinearLayout.addView(button: Button, weight: Float) {
        val lp = if (weight > 0f) {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
        } else {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        lp.marginStart = dp(3)
        lp.marginEnd = dp(3)
        addView(button, lp)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
