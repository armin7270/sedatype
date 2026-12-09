package ir.tipstopnetwork.sedatype.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.MainActivity
import ir.tipstopnetwork.sedatype.speech.ErrLog
import ir.tipstopnetwork.sedatype.speech.ExitInfo
import ir.tipstopnetwork.sedatype.speech.ModeSpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechMode

/**
 * SedaType keyboard (IME) — v0.6: Samsung One UI design (Stitch
 * one_ui_1..5), on the v0.5 hardened core.
 *
 * Flat and calm: light-gray board, white borderless keys with 10dp
 * corners and a whisper of shadow, compact rows (36dp numbers,
 * 44dp letters). All panels are built ONCE and cached; switching
 * only swaps the input view, and key handlers never allocate or
 * rebuild layouts. Lifecycle callbacks never throw (fallback
 * keyboard), and all InputConnection calls are guarded.
 *
 * Text mode (ALWAYS the default on open): 4-icon toolbar (🎤 😊 ⚙
 * ⌨), fa-IR rows + Persian digits, ⌫ at the end of row 3, an emoji
 * page, and a bottom row [، 🌐 space«فارسی» نیم‌فاصله . blue
 * enter]. The symbols page opens by long-pressing [.]. The smart
 * Enter performs the editor's SEND action when defined.
 *
 * Voice panel (one_ui_5): recognized text on top, animated
 * waveform bars, ONE huge blue mic circle, and «ارسال» / «بازگشت»
 * buttons. Tapping 🎤 opens the panel AND starts listening with
 * the mode saved in the app's Settings. Dictation alone never
 * sends; sending is the explicit «ارسال» tap (pending-send state
 * machine waits for the final transcript first).
 *
 * v0.8: dictation STREAMS live for tinyasr, sherpa and Vosk packs
 * (partials appear while speaking), and ⌫ supports Gboard-style
 * hold-to-delete: accelerating repeats → word deletes → full wipe.
 */
class SedaTypeInputMethodService : InputMethodService() {

    private var engine: ModeSpeechEngine? = null
    private lateinit var palette: GboardPalette

    // Cached panels — built once per input-view creation.
    private var textKeyboardView: View? = null
    private var voicePanelView: View? = null
    private var emojiPanelView: View? = null
    private var symbolsPanelView: View? = null

    private var voiceStatus: TextView? = null
    private var voiceMicButton: Button? = null
    private var waveformView: WaveformView? = null
    @Volatile private var voiceListening = false

    // Pending-send state machine (v0.4.1, BUG: «ارسال» race).
    // Engine results are ASYNC: the final transcript can arrive
    // after «ارسال» was tapped. If send is pressed while the engine
    // is still listening/processing, we do NOT send immediately —
    // we stop the engine, wait for its final result, commit it, and
    // only then perform the send. Stale callbacks from a finished
    // session are dropped via [acceptingResults] + [voiceGeneration].
    @Volatile private var pendingSend = false
    @Volatile private var acceptingResults = false
    @Volatile private var voiceGeneration = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var enterButton: Button? = null

    // Gboard-style hold-to-delete (v0.8): tap = 1 char; hold =
    // accelerating char repeats → word deletes → full clear.
    // One shared controller; only one ⌫ is visible at a time.
    private val backspaceRepeater = BackspaceRepeater(
        mainHandler,
        onDeleteChar = { deleteOneChar() },
        onDeleteWord = { deletePrevWord() },
        onDeleteAll = { deleteAllText() }
    )

    // The view most recently handed to setInputView (v0.7). Tracked
    // so onStartInputView can skip a redundant re-attach when the
    // text keyboard is already showing (focus churn on every field
    // change was a needless source of lifecycle pressure).
    private var shownView: View? = null

    private fun showView(v: View) {
        shownView = v
        setInputView(v)
    }

    override fun onCreate() {
        super.onCreate()
        // Initialize the palette HERE, not only in onCreateInputView:
        // palette is lateinit, and if any view callback ever ran
        // before onCreateInputView the IME died with
        // UninitializedPropertyAccessException (v0.5 audit).
        palette = if (isNightMode()) GboardPalette.Dark else GboardPalette.Light
        engine = ModeSpeechEngine(this)
        // v0.7 forensics: record why the PREVIOUS process died
        // (crash / low-memory / ANR…) and mark this process's birth.
        ExitInfo.recordPreviousExits(this)
        ErrLog.log(this, "ime", "onCreate")
    }

    override fun onDestroy() {
        ErrLog.log(this, "ime", "onDestroy")
        backspaceRepeater.stop()
        engine?.release()
        engine = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        // NEVER throw (v0.5): any failure falls back to a minimal
        // plain keyboard so the user is never left with a dead IME.
        return try {
            palette = if (isNightMode()) GboardPalette.Dark else GboardPalette.Light
            textKeyboardView = null
            voicePanelView = null
            emojiPanelView = null
            symbolsPanelView = null
            enterButton = null
            shownView = null
            textKeyboard().also { shownView = it }
        } catch (e: Throwable) {
            ErrLog.log(this, "ime", "onCreateInputView fallback: $e")
            buildFallbackKeyboard().also { shownView = it }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        try {
            // The keyboard ALWAYS opens in text mode — never the voice panel.
            if (voiceListening) engine?.stopListening()
            voiceListening = false
            pendingSend = false
            acceptingResults = false
            voiceGeneration++
            // v0.7: skip the re-attach when the text keyboard is
            // already the shown view — swapping to the identical
            // view on every focus change is pure churn.
            val tk = textKeyboard()
            if (shownView !== tk) showView(tk)
            updateEnterLabel(info)
        } catch (e: Throwable) {
            ErrLog.log(this, "ime", "onStartInputView fallback: $e")
            try { showView(buildFallbackKeyboard()) } catch (_: Throwable) {}
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        backspaceRepeater.stop()
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        pendingSend = false
        acceptingResults = false
        voiceGeneration++
        // Memory discipline (v0.5): the session is over — release
        // the heavy native engines (tinyasr model, sherpa-onnx,
        // whisper, vosk) so this process stays light while typing
        // and does not get reaped by the low-memory killer. They are
        // recreated on demand at the next dictation.
        runCatching { engine?.releaseEngines() }
        super.onFinishInputView(finishingInput)
    }

    /**
     * Last-resort keyboard (v0.5): plain rows of Buttons with no
     * palette/drawables involved, used only if the real keyboard
     * fails to build. Key actions still go through the guarded
     * commit/backspace paths.
     */
    private fun buildFallbackKeyboard(): View {
        return try {
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val rows = listOf(PersianKeyboardLayout.NUMBER_ROW) +
                PersianKeyboardLayout.LETTER_ROWS
            for (rowChars in rows) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                for (ch in rowChars) {
                    val b = Button(this).apply {
                        text = ch.toString()
                        isAllCaps = false
                        setOnClickListener { commit(ch.toString()) }
                    }
                    row.addView(b, LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                root.addView(row)
            }
            val util = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val back = Button(this).apply {
                text = "⌫"
                setOnClickListener { sendBackspace() }
            }
            util.addView(back, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val space = Button(this).apply {
                text = SPACE_LABEL
                isAllCaps = false
                setOnClickListener { commit(" ") }
            }
            util.addView(space, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 3f))
            root.addView(util)
            root
        } catch (_: Throwable) {
            LinearLayout(this)
        }
    }

    /** One UI: the blue enter key shows ➜ for SEND/SEARCH editors, ↵ otherwise. */
    private fun updateEnterLabel(info: EditorInfo?) {
        val b = enterButton ?: return
        val options = info?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        b.text = if (!noEnterAction &&
            (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_SEARCH)
        ) "➜" else "↵"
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

    private fun symbolsPanel(): View =
        symbolsPanelView ?: buildSymbolsPanel().also { symbolsPanelView = it }

    // ------------------------------------------------------ symbols page (؟۱۲۳)

    private fun buildSymbolsPanel(): View {
        val root = keyboardRoot()
        root.addView(keyRow(PersianKeyboardLayout.NUMBER_ROW))
        root.addView(keyRow("؟!@#٪&*()_+-="))
        root.addView(keyRow(".,:;'\"/\\|~<>"))
        val back = rowLayout()
        back.addView(actionKey("ابج", special = true) { showView(textKeyboard()) }, weight = 1.4f)
        back.addView(actionKey(SPACE_LABEL) { commit(" ") }, weight = 3.5f)
        val del = actionKey("⌫", special = true) { sendBackspace() }
        backspaceRepeater.attachTo(del)
        back.addView(del, weight = 1.2f)
        root.addView(back)
        return root
    }

    // ------------------------------------------------------ text mode

    private fun buildTextKeyboard(): View {
        val root = keyboardRoot()

        // One UI toolbar strip: the four icons are distributed
        // EVENLY across the width — no spacer, no big empty gaps.
        val toolbar = rowLayout(dp(TOOLBAR_HEIGHT_DP))
        toolbar.addView(iconKey("🎤") { openVoicePanel() }, weight = 1f)
        toolbar.addView(iconKey("😊") { showView(emojiPanel()) }, weight = 1f)
        toolbar.addView(iconKey("⚙") { openApp() }, weight = 1f)
        toolbar.addView(iconKey("⌨") { showPicker() }, weight = 1f)
        root.addView(toolbar)

        // Number row: shorter (36dp) with smaller labels (one_ui_2).
        val numRow = rowLayout(NUMBER_ROW_HEIGHT_DP)
        for (ch in PersianKeyboardLayout.NUMBER_ROW) {
            numRow.addView(
                keyButton(ch.toString(), smallLabel = true) { commit(ch.toString()) },
                weight = 1f
            )
        }
        root.addView(numRow)
        PersianKeyboardLayout.LETTER_ROWS.forEachIndexed { index, row ->
            if (index == PersianKeyboardLayout.LETTER_ROWS.lastIndex) {
                // Third row carries ⌫ at its (visual) end (one_ui_2),
                // with hold-to-delete acceleration (v0.8).
                val r = rowLayout()
                for (ch in row) r.addView(textKey(ch.toString()), weight = 1f)
                val del = actionKey("⌫", special = true) { sendBackspace() }
                backspaceRepeater.attachTo(del)
                r.addView(del, weight = 1.3f)
                root.addView(r)
            } else {
                root.addView(keyRow(row))
            }
        }

        // Bottom row (one_ui_2, RTL add order — the enter ends up
        // at the visual left): [،] [🌐] [space «فارسی»] [نیم‌فاصله]
        // [.] [blue rounded-rect enter]. There is no ؟۱۲۳ key in
        // this design: the symbols panel opens by LONG-PRESSING [.]
        val util = rowLayout(BOTTOM_ROW_HEIGHT_DP)
        util.addView(textKey(PersianKeyboardLayout.COMMA), weight = 0.9f)
        util.addView(actionKey("🌐", special = true) { showPicker() }, weight = 0.9f)
        util.addView(actionKey(SPACE_LABEL) { commit(" ") }, weight = 3.6f)
        util.addView(actionKey("نیم‌فاصله", smallLabel = true, special = true) {
            commit(PersianKeyboardLayout.ZWNJ)
        }, weight = 1f)
        val period = textKey(PersianKeyboardLayout.PERIOD)
        period.setOnLongClickListener {
            showView(symbolsPanel())
            true
        }
        util.addView(period, weight = 0.8f)
        // Blue ROUNDED-RECTANGLE enter (one_ui_2), 56×44dp.
        val enter = Button(this).apply {
            text = "↵"
            textSize = 20f
            setTextColor(Color.WHITE)
            isAllCaps = false
            setSingleLine(true)
            includeFontPadding = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            stateListAnimator = null
            elevation = dp(1).toFloat()
            background = keyBackground(palette.accent)
            setOnClickListener { sendEnter() }
        }
        enterButton = enter
        val enterLp = LinearLayout.LayoutParams(dp(56), dp(44)).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(4)
            marginEnd = dp(2)
        }
        util.addView(enter, enterLp)

        return root
    }

    private fun showPicker() {
        runCatching {
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
        }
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
        // one_ui_1: panel on surface-container (#EEEEEE light),
        // emoji keys on surface-container-high (#E8E8E8 light).
        val root = keyboardRoot(palette.altBackground)
        val rows = listOf(
            listOf("😀", "😁", "😂", "😅", "😊", "😍", "😘", "😎"),
            listOf("👍", "🙏", "👏", "🔥", "❤️", "💯", "🎉", "✅"),
            listOf("😢", "😡", "🤔", "🙌", "💪", "🌹", "⭐", "😴")
        )
        for (emojis in rows) {
            val row = rowLayout()
            for (emoji in emojis) {
                row.addView(actionKey(emoji, alt = true) { commit(emoji) }, weight = 1f)
            }
            root.addView(row)
        }
        val back = rowLayout()
        val del = actionKey("⌫", alt = true) { sendBackspace() }
        backspaceRepeater.attachTo(del)
        back.addView(del, weight = 1f)
        back.addView(actionKey("بازگشت به کیبورد", alt = true) {
            showView(textKeyboard())
        }, weight = 4f)
        root.addView(back)
        return root
    }

    // ------------------------------------------------------ voice mode

    private fun buildVoicePanel(): View {
        // one_ui_5 layout: recognized-text area on top, waveform
        // bars, ONE huge blue mic circle, and a bottom row of two
        // buttons — white «بازگشت» + blue filled «ارسال».
        val root = keyboardRoot()
        root.setPadding(dp(12), dp(16), dp(12), dp(12))

        val status = TextView(this).apply {
            textSize = 15f
            setTextColor(palette.onSurface)
            gravity = Gravity.CENTER
            minHeight = dp(56)
            text = "…"
        }
        voiceStatus = status
        root.addView(status)

        val wave = WaveformView(this, palette.accent)
        waveformView = wave
        root.addView(wave, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(32)
        ).apply { bottomMargin = dp(14) })

        val mic = Button(this).apply {
            text = "🎤"
            textSize = 38f
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.accent)
            }
            setOnClickListener { onVoiceMicPressed() }
        }
        voiceMicButton = mic
        root.addView(mic, LinearLayout.LayoutParams(dp(96), dp(96)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        })

        val bottom = rowLayout(dp(52))
        bottom.addView(actionKey("بازگشت") {
            if (voiceListening) engine?.stopListening()
            voiceListening = false
            waveformView?.listening = false
            pendingSend = false
            acceptingResults = false
            voiceGeneration++
            showView(textKeyboard())
        }, weight = 1f)
        bottom.addView(actionKey("ارسال", accent = true) { onSendPressed() }, weight = 1f)
        root.addView(bottom)
        return root
    }

    /** Opens the voice panel and starts listening right away. */
    private fun openVoicePanel() {
        showView(voicePanel())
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
        voiceGeneration++
        pendingSend = false
        acceptingResults = true
        e.startListening(voiceListener)
    }

    // Engine callbacks arrive on ASR WORKER threads (tinyasr,
    // buffered packs). The old code touched TextViews/Buttons from
    // those threads — mutating a View off the main thread can throw
    // CalledFromWrongThreadException and kill the IME mid-dictation
    // (v0.5 audit: prime suspect for the reported crashes). Every
    // callback is therefore posted to the main thread first; the
    // generation/accepting checks run there, in order.
    private val voiceListener = object : SpeechEngine.Listener {
        override fun onPartialResult(text: String) {
            mainHandler.post { handlePartial(text) }
        }
        override fun onPolishingChanged(polishing: Boolean, applied: Boolean) {
            mainHandler.post { handlePolishing(polishing, applied) }
        }
        override fun onFinalResult(text: String) {
            mainHandler.post { handleFinal(text) }
        }
        override fun onError(message: String) {
            mainHandler.post { handleError(message) }
        }
        override fun onStateChanged(state: SpeechEngine.State) {
            mainHandler.post { handleState(state) }
        }
    }

    /** v0.9: cloud polish runs upstream of commit — show it, and remember if it applied. */
    private var polishApplied = false

    private fun handlePolishing(polishing: Boolean, applied: Boolean) {
        if (polishing) {
            voiceStatus?.text = "در حال پالایش ابری…"
        } else {
            polishApplied = applied
        }
    }

    private fun handlePartial(text: String) {
        // Drop stale partials and anything arriving while a
        // pending send is being finalized.
        if (!acceptingResults || pendingSend || !voiceListening) return
        runCatching { currentInputConnection?.setComposingText(text, 1) }
        // Live partial in the status line too — user SEES it working.
        if (text.isNotBlank()) voiceStatus?.text = text.take(90)
    }

    private fun handleFinal(text: String) {
        if (!acceptingResults && !pendingSend) return // stale callback
        voiceListening = false
        waveformView?.listening = false
        val send = pendingSend
        pendingSend = false
        acceptingResults = false
        voiceGeneration++ // invalidate any stragglers from this session
        runCatching { currentInputConnection?.commitText(text, 1) }
        if (send) {
            completeSend()
        } else {
            // Stay in the voice panel — sending is a separate, explicit tap.
            voiceStatus?.text = if (polishApplied) {
                "متن وارد شد ✅ (پالایش شد ✓) — برای فرستادن، «ارسال» را بزنید"
            } else {
                "متن وارد شد ✅ — برای فرستادن، «ارسال» را بزنید"
            }
            voiceMicButton?.text = "🎤"
        }
        polishApplied = false
    }

    private fun handleError(message: String) {
        waveformView?.listening = false
        if (pendingSend) {
            // Even on error, honor the send: whatever text is
            // already in the field gets sent.
            pendingSend = false
            acceptingResults = false
            voiceListening = false
            voiceGeneration++
            completeSend()
            return
        }
        if (!acceptingResults) return // stale callback
        acceptingResults = false
        voiceListening = false
        runCatching { currentInputConnection?.finishComposingText() }
        voiceStatus?.text = message
        voiceMicButton?.text = "🎤"
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun handleState(state: SpeechEngine.State) {
        if (state == SpeechEngine.State.LISTENING) {
            voiceListening = true
            polishApplied = false
            waveformView?.listening = true
            voiceStatus?.text = "در حال گوش‌دادن…"
            voiceMicButton?.text = "⏹"
        }
    }

    /** Shared tail of a send: drop composing remnants, fire the editor action, back to text panel. */
    private fun completeSend() {
        runCatching { currentInputConnection?.finishComposingText() }
        performSendAction()
        voiceMicButton?.text = "🎤"
        showView(textKeyboard())
    }

    private fun onVoiceMicPressed() {
        if (voiceListening) {
            engine?.stopListening()
            waveformView?.listening = false
            voiceStatus?.text = "در حال پردازش…"
            return
        }
        startListeningIfPossible()
    }

    /**
     * «ارسال» (v0.4.1 state machine).
     *
     * If the engine is still LISTENING or PROCESSING (voiceListening
     * stays true until the final/error callback), do NOT send yet:
     * the final transcript hasn't been committed, and sending now
     * both loses it and lets it pop back into the cleared field when
     * it arrives late (the exact reported bug). Instead: mark
     * pendingSend, stop the engine, and let onFinalResult/onError
     * complete the send. Otherwise send immediately.
     */
    private fun onSendPressed() {
        if (voiceListening) {
            pendingSend = true
            acceptingResults = true
            engine?.stopListening()
            voiceStatus?.text = "در حال ارسال…"
            // Safety net: if the engine never calls back, send
            // whatever is in the field after 20 s.
            val gen = voiceGeneration
            mainHandler.postDelayed({
                if (pendingSend && voiceGeneration == gen) {
                    pendingSend = false
                    acceptingResults = false
                    voiceListening = false
                    voiceGeneration++
                    completeSend()
                }
            }, 20_000)
            return
        }
        runCatching { currentInputConnection?.finishComposingText() }
        performSendAction()
        showView(textKeyboard())
    }

    private fun openApp() {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    // ------------------------------------------------------ key plumbing
    // Every InputConnection call is guarded (v0.5): some editors ship
    // broken InputConnections that throw on getSelectedText /
    // commitText / performEditorAction. An unhandled throw here
    // kills the IME process — the keyboard vanishes mid-typing and
    // Android takes seconds to restart it, exactly the reported
    // "keyboard closes by itself" symptom. Typing must never throw.

    private fun commit(text: String) {
        runCatching { currentInputConnection?.commitText(text, 1) }
    }

    private fun sendBackspace() = deleteOneChar()

    private fun deleteOneChar() {
        runCatching {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (selected.isNullOrEmpty()) {
                ic.deleteSurroundingText(1, 0)
            } else {
                ic.commitText("", 1)
            }
        }
    }

    /**
     * Word-stage delete (v0.8): remove the word before the cursor,
     * together with any whitespace between it and the cursor. Word
     * characters are letters/digits plus ZWNJ, which JOINS word
     * parts in Persian (می‌رود is one word). A lone punctuation
     * char deletes as a single char.
     */
    private fun deletePrevWord() {
        runCatching {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
                return
            }
            val before = ic.getTextBeforeCursor(256, 0)?.toString().orEmpty()
            if (before.isEmpty()) return
            var i = before.length
            while (i > 0 && before[i - 1].isWhitespace()) i--
            while (i > 0 && (before[i - 1].isLetterOrDigit() || before[i - 1] == '\u200C')) i--
            var count = before.length - i
            if (count == 0) count = 1
            ic.deleteSurroundingText(count, 0)
        }
    }

    /**
     * Final hold stage (v0.8): wipe the WHOLE editor content.
     * ExtractedText tells us exactly how much text sits before and
     * after the cursor; editors that don't serve it get a clamped
     * bulk delete instead.
     */
    private fun deleteAllText() {
        runCatching {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) ic.commitText("", 1)
            val et = ic.getExtractedText(ExtractedTextRequest(), 0)
            val text = et?.text
            if (et != null && text != null) {
                val beforeLen = et.startOffset + et.selectionStart
                val afterLen = text.length - (et.startOffset + et.selectionEnd)
                if (beforeLen > 0 || afterLen > 0) {
                    ic.deleteSurroundingText(
                        beforeLen.coerceAtLeast(0), afterLen.coerceAtLeast(0)
                    )
                }
            } else {
                ic.deleteSurroundingText(1_000_000, 1_000_000)
            }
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
        return try {
            val ic = currentInputConnection ?: return false
            val ei = currentInputEditorInfo
            val options = ei?.imeOptions ?: 0
            val action = options and EditorInfo.IME_MASK_ACTION
            val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            if (ei != null && !noEnterAction &&
                action != EditorInfo.IME_ACTION_NONE &&
                action != EditorInfo.IME_ACTION_UNSPECIFIED
            ) {
                if (ic.performEditorAction(action)) {
                    // After a successful SEND/SEARCH, drop any composing
                    // remnants so nothing lingers in the field (v0.4.1).
                    if (action == EditorInfo.IME_ACTION_SEND ||
                        action == EditorInfo.IME_ACTION_SEARCH
                    ) {
                        runCatching { ic.finishComposingText() }
                    }
                    return true
                }
                // A SEND action was attempted: never fall back to a raw
                // ENTER afterwards (it could insert a newline or re-send).
                if (action == EditorInfo.IME_ACTION_SEND) return true
            }
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            false
        } catch (_: Throwable) {
            false // a broken editor must never kill the IME (v0.5)
        }
    }

    /** Smart Enter (since v0.1): editor action if defined, else newline. */
    private fun sendEnter() {
        performSendAction()
    }

    // ------------------------------------------------------ view builders

    private fun keyboardRoot(bg: Int = palette.background): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(bg)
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

    private fun textKey(label: String): Button = keyButton(label, smallLabel = false) { commit(label) }

    private fun iconKey(label: String, onClick: () -> Unit): Button =
        keyButton(label, smallLabel = false, special = true, flat = true, onClick = onClick)
            .apply { setTextColor(palette.statusText) }

    private fun actionKey(
        label: String,
        smallLabel: Boolean = false,
        special: Boolean = false,
        accent: Boolean = false,
        alt: Boolean = false,
        onClick: () -> Unit
    ): Button = keyButton(label, smallLabel, special, accent, flat = false, alt = alt, onClick = onClick)

    /** Borderless One UI key face: flat color, 10dp corners, NO stroke (v0.6). */
    private fun keyBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(color)
    }

    private fun keyButton(
        label: String,
        smallLabel: Boolean,
        special: Boolean = false,
        accent: Boolean = false,
        flat: Boolean = false,
        alt: Boolean = false,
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
        // Subtle static shadow only (Gboard keys have no borders);
        // toolbar icons (flat) get none.
        elevation = if (flat) 0f else dp(1).toFloat()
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
            alt -> keyBackground(palette.altKey)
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
        // One UI geometry (one_ui_2): letter/bottom rows 44dp,
        // number row 36dp, slim toolbar.
        const val KEY_HEIGHT_DP = 44
        const val NUMBER_ROW_HEIGHT_DP = 36
        const val TOOLBAR_HEIGHT_DP = 36
        const val BOTTOM_ROW_HEIGHT_DP = 48
        const val SPACE_LABEL = "فارسی"
    }
}

/**
 * Samsung One UI colors for the IME (v0.6) — tokens extracted from
 * the Stitch one_ui_2 (light) / one_ui_4 (dark) designs:
 * board #F3F3F3 / #1A1C1C, keys #FFFFFF / #2F3131, accent
 * (primary-container) #2196F3, text #1A1C1C / #F1F1F1, secondary
 * text #404752 / #BFC7D4. Flat, borderless, no glass.
 */
private data class GboardPalette(
    val background: Int,
    val key: Int,
    val keyBorder: Int,
    val specialKey: Int,
    val altBackground: Int,
    val altKey: Int,
    val onSurface: Int,
    val statusText: Int,
    val accent: Int
) {
    companion object {
        val Light = GboardPalette(
            background = Color.parseColor("#F3F3F3"),
            key = Color.parseColor("#FFFFFF"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#FFFFFF"),
            altBackground = Color.parseColor("#EEEEEE"),
            altKey = Color.parseColor("#E8E8E8"),
            onSurface = Color.parseColor("#1A1C1C"),
            statusText = Color.parseColor("#404752"),
            accent = Color.parseColor("#2196F3")
        )
        val Dark = GboardPalette(
            background = Color.parseColor("#1A1C1C"),
            key = Color.parseColor("#2F3131"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#2F3131"),
            altBackground = Color.parseColor("#1A1C1C"),
            altKey = Color.parseColor("#2F3131"),
            onSurface = Color.parseColor("#F1F1F1"),
            statusText = Color.parseColor("#BFC7D4"),
            accent = Color.parseColor("#2196F3")
        )
    }
}
