package ir.tipstopnetwork.sedatype.ime

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.MainActivity
import ir.tipstopnetwork.sedatype.speech.ErrLog
import ir.tipstopnetwork.sedatype.speech.ExitInfo
import ir.tipstopnetwork.sedatype.speech.LexiconCorrector
import ir.tipstopnetwork.sedatype.speech.ModeSpeechEngine
import ir.tipstopnetwork.sedatype.speech.PackKind
import ir.tipstopnetwork.sedatype.speech.Packs
import ir.tipstopnetwork.sedatype.speech.PersonalDictionary
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechMode
import ir.tipstopnetwork.sedatype.speech.SpeechSettings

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
 * Voice panel (one_ui_5, simplified in v0.9.1): recognized text
 * on top, animated waveform bars, and ONE huge blue mic circle —
 * the ONLY control that matters: tap to listen, tap again to stop,
 * commit the final text and AUTOMATICALLY return to the text
 * keyboard (sending is then the text keyboard's Enter, as usual).
 * The two big «ارسال»/«بازگشت» buttons are GONE (user feedback:
 * confusing). One small secondary control remains: «⌫ پاک‌کردن» deletes
 * exactly the text dictated during THIS panel visit — tracked in
 * [sessionText] — and nothing that existed before the panel opened.
 * Tapping 🎤 opens the panel AND starts listening automatically
 * with the mode saved in the app's Settings.
 *
 * v0.8: dictation STREAMS live for tinyasr, sherpa and Vosk packs
 * (partials appear while speaking). ⌫ is Gboard-style word delete
 * (v0.9.32, Armin: «کلمه کلمه پاک کنه وقتی می‌زنم روش، وقتی نگه
 * می‌دارم تندتر بشه، مثل جی‌بورد»): tap = exactly one word,
 * hold = word-by-word repeats accelerating 280→65 ms, release
 * stops at once — never a char stage, never a bulk wipe.
 */
class SedaTypeInputMethodService : InputMethodService() {

    private var engine: ModeSpeechEngine? = null
    private lateinit var palette: GboardPalette

    // v0.9.7: the theme actually baked into the cached panels.
    // Settings changes are picked up in onStartInputView by
    // comparing against KbSettings — panels rebuild only then.
    private var appliedTheme: KeyboardTheme? = null

    // v0.9.7 key popup preview (Gboard-style): ONE shared
    // PopupWindow + label, reused for every character key.
    private var keyPopup: PopupWindow? = null
    private var keyPopupLabel: TextView? = null
    private val popupDismiss = Runnable { dismissKeyPopup() }

    // v0.9.7 mic glow pulse while listening (voice panel).
    private var micPulse: android.animation.ValueAnimator? = null

    // Cached panels — built once per input-view creation.
    private var textKeyboardView: View? = null
    private var enKeyboardView: View? = null
    private var voicePanelView: View? = null
    private var emojiPanelView: View? = null
    // v0.9.27: one symbols panel PER LANGUAGE — digits follow
    // the keyboard language (FA ۱۲۳ / EN 123), so the old single
    // shared panel (always Persian digits, even from EN) is gone.
    private var faSymbolsPanelView: View? = null
    private var enSymbolsPanelView: View? = null

    // v0.9.14 (FIX C): arithmetic row heights — every panel
    // registers its rows with their unit shares plus the root's
    // vertical padding/margin accounting, so heights can be
    // recomputed exactly whenever the budget changes (see
    // registerPanelRows / applyAllPanelGeometry). panelBottomRows
    // remembers each panel's last row for the `coords:` proof.
    private class PanelRows(
        val rows: List<View>,
        val units: List<Float>,
        val topPadPx: Int,
        val bottomPadPx: Int,
        val marginPx: Int
    )
    private val panelRows = HashMap<View, PanelRows>()
    private val panelBottomRows = HashMap<View, View>()

    // ---------------------------------------------------------------
    // v0.9.3: bilingual layouts. 🌐 TAP toggles FA ↔ EN in place
    // (the last-used layout is remembered for the life of this
    // process; default FA), 🌐 LONG-PRESS opens the system IME
    // picker (its old tap behavior). EN shift: tap = one capital,
    // double-tap = caps lock (⇪).
    // ---------------------------------------------------------------
    private enum class Layout { FA, EN }
    private var currentLayout = Layout.FA
    private var enShiftState = 0 // 0 = off, 1 = one-shot, 2 = caps lock
    private var lastShiftTapAt = 0L
    private val enLetterButtons = ArrayList<Pair<Button, Char>>()
    private var enShiftButton: Button? = null
    private val enterButtons = ArrayList<Button>()

    // ---------------------------------------------------------------
    // v0.9.22: suggestion strip + autocorrect for MANUAL typing
    // (the user's typing comfort reference is Samsung Keyboard:
    // big keys, generous touch areas, no dead gaps — the strip
    // and the geometry below follow that, One UI style).
    // [suggestButtons] holds the strip slots of BOTH layouts
    // (rebuilt with the panels); [suggestWord] is the word the
    // strip currently describes. [lastAutocorrect] arms the
    // Gboard-style backspace revert; [sessionNoCorrect] holds
    // words the user explicitly un-corrected this session.
    // ---------------------------------------------------------------
    private val suggestButtons = ArrayList<Button>()
    private var suggestWord = ""
    private var suggestCandidates: List<String> = emptyList()
    private var appliedSuggest: Boolean? = null
    // v0.9.31 مرکز کنترل: digits mode + clipboard switch are
    // baked into cached panels — rebuild when they change.
    private var appliedDigits: DigitsMode? = null
    private var appliedClipboard: Boolean? = null
    private var suggestLogCount = 0
    private var enAutocorrectSkipLogged = false
    private var lastSuggestLoggedWord = ""
    private data class AutocorrectMark(val original: String, val corrected: String, val trigger: String)
    private var lastAutocorrect: AutocorrectMark? = null
    private val sessionNoCorrect = HashSet<String>()
    // Dictation language chosen by the panel the voice panel was
    // opened FROM (EN panel → English session where supported).
    private var voiceLangEn = false

    // ---------------------------------------------------------------
    // v0.9.3 re-baseline state ("user edit = segment boundary").
    //
    // Streaming engines re-apply their FULL session hypothesis on
    // every partial (setComposingText), so any text the user
    // deletes inside the composing region is RESURRECTED by the
    // next partial. To stop that: [lastAppliedPartial] remembers
    // exactly what WE last pushed into the composing region, and
    // onUpdateSelection watches for the composing region diverging
    // from it through a user edit (deletion, or the cursor moving
    // into the middle). On divergence we finishComposingText (the
    // user's edited text becomes committed), fold the edited text
    // into [sessionText], and restart the engine segment — new
    // partials then contain only newly-spoken words and append
    // after the edited text. [awaitingFreshBaseline] drops any
    // stale-segment partials until the engine's fresh-baseline
    // empty partial arrives.
    // ---------------------------------------------------------------
    private var lastAppliedPartial = ""
    private var editEpoch = 0
    private var awaitingFreshBaseline = false
    private var rebaselining = false

    // ---------------------------------------------------------------
    // v0.9.7 hybrid Shenava replacement state. handleFinal records
    // exactly what it committed ([lastFinalText]/[lastFinalLen])
    // and the [editEpoch] at that moment. A Shenava replacement
    // is applied ONLY when the epoch is unchanged AND the text
    // right before the cursor is still exactly that final —
    // otherwise the tinyasr text stays (safe no-op).
    // ---------------------------------------------------------------
    private var lastFinalText = ""
    private var lastFinalLen = 0
    private var epochAtFinal = -1
    // v0.9.33: a Shenava/combined replacement that arrived
    // BEFORE its baseline existed (cloud-polish still holding
    // the final, or the user already restarted dictation) is
    // QUEUED here instead of dropped — Armin's 0.9.31 log had
    // `hybrid-guard: skipped=noBaseline` on most passes, i.e.
    // the whole engine-combination result was being thrown
    // away. The queue is drained by handleFinal right after
    // the baseline is committed, and by
    // handleHybridProcessing(false) when listening has ended;
    // the epoch + exact-suffix guard still decides, so a
    // queued replacement can never overwrite user edits.
    private var pendingReplacement: String? = null
    private var pendingReplacementEpoch = -1
    // True when this session is buffered-Shenava (no tinyasr):
    // the LISTENING status then carries the live-writing hint.
    private var voiceHybridHint = false

    // v0.9.9 enter-finalize: Enter tapped during an active voice
    // session first runs the session's finalisation (for Shenava
    // hybrid: the offline pass + guarded replacement) and only
    // then performs the editor action — see beginEnterFinalize.
    private var enterFinalizePending = false
    private var enterFinalizeEngine = ""
    private var enterFinalizeHybridWait = false
    private var enterFinalizeReplaced = false
    private var enterFinalizeSeq = 0
    // v0.9.18: the 6 s safety net re-arms once while the
    // Shenava pass is still running (see beginEnterFinalize).
    private var enterFinalizeRearmed = false
    // v0.9.14 (FIX A): true while Shenava's offline pass for the
    // just-ended session is still running. An Enter pressed in
    // this window must WAIT for the pass (enter-finalize) instead
    // of sending the tinyasr draft immediately — the 0.9.13 log
    // showed sends landing in exactly this gap.
    private var hybridProcessing = false

    // v0.9.9 voice-delete fallback: length of the editor text
    // before the cursor captured when the voice panel opened.
    // deleteSessionWord's tracker paths are preferred; this is
    // the boundary the editor-side fallback may never cross.
    private var voiceBaseTextLen = -1

    private var voiceStatus: TextView? = null
    // v0.9.28 «حالت نجوا» indicator in the voice panel.
    private var whisperIndicator: TextView? = null
    private var voiceMicButton: Button? = null
    private var waveformView: WaveformView? = null
    @Volatile private var voiceListening = false

    // Voice-panel state (v0.9.1 single-action design). Engine
    // results are ASYNC: the final transcript arrives after the
    // mic tap that stopped listening, so [stopRequested] remembers
    // WHY we stopped — when the final lands we commit it and return
    // to the text keyboard. Stale callbacks from a finished session
    // are dropped via [acceptingResults] + [voiceGeneration].
    @Volatile private var stopRequested = false
    @Volatile private var acceptingResults = false
    @Volatile private var voiceGeneration = 0
    // Every character committed to the editor since the voice panel
    // opened (accumulated across endpoint segments and repeated
    // dictations within one panel visit). The «⌫ پاک‌کردن» control
    // deletes within exactly this length — it TRUSTS this tracker
    // (v0.9.2: the old suffix-equality check against the editor
    // silently turned deletes into no-ops whenever the editor's
    // text differed by a hair) — and never anything typed before
    // the panel opened. Main thread only (all mutations happen in
    // posted callbacks).
    private val sessionText = StringBuilder()
    private val mainHandler = Handler(Looper.getMainLooper())

    // v0.9.2 sampled ⌫ diagnostics: the first 20 repeater events
    // of each input session go to ErrLog, so a «گزارش وضعیت و
    // خطاها» screenshot shows whether presses/repeats actually
    // fired (the 0.9.1 "deletes nothing / deletes two" report was
    // impossible to verify without this).
    private var bsLogCount = 0
    private fun bsLog(tag: String, what: String) {
        if (bsLogCount >= 20) return
        bsLogCount++
        ErrLog.log(this, tag, what)
    }

    // v0.9.32 Gboard-style ⌫ (Armin's explicit order): tap =
    // exactly ONE word; hold = word-by-word repeats accelerating
    // 280→65 ms for as long as held; release stops immediately.
    // NO char stage, NO delete-all stage. One shared controller
    // for the letter/symbol/emoji ⌫ keys, and a twin for the
    // voice panel's «⌫ پاک‌کردن» so both surfaces behave alike.
    // Each repeater is the ONLY delete mechanism on its button
    // (attachTo removes the click listener), so the old
    // two-mechanism double-delete («دوتا دوتا پاک می‌کنه») cannot
    // return.
    private val backspaceRepeater = BackspaceRepeater(
        mainHandler,
        onDeleteWord = { first -> deletePrevWord("repeater", first) },
        log = { bsLog("⌫", "⌫ $it") }
    )
    private val voiceDeleteRepeater = BackspaceRepeater(
        mainHandler,
        onDeleteWord = { deleteSessionWord() },
        log = { bsLog("voice-del", "voice-del $it") }
    )

    // The view most recently handed to setInputView (v0.7). Tracked
    // so onStartInputView can skip a redundant re-attach when the
    // text keyboard is already showing (focus churn on every field
    // change was a needless source of lifecycle pressure).
    private var shownView: View? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var clipboardPanelView: View? = null

    private fun showView(v: View) {
        shownView = v
        // v0.9.29 HOTFIX — order restored to the healthy
        // 0.9.26 sequence. v0.9.27 applied geometry BEFORE
        // setInputView, but the framework REPLACES the view's
        // LayoutParams inside setInputView (MATCH_PARENT x
        // WRAP_CONTENT, gravity unspecified), throwing away
        // the explicit panel height + Gravity.BOTTOM — so the
        // voice/symbols panels stuck to the TOP of the
        // full-height input area with a huge empty space
        // below (Armin's 07:56/07:57 screenshots). Geometry
        // must be (re)applied AFTER attach, on the params the
        // framework installed.
        setInputView(v)
        updateSoftInputWindowLayoutParameters()
        applyRootGeometry(v)
        val isVoice = v === voicePanelView
        // Belt & braces (v0.9.1): the view-level flag too — it is
        // only honoured while this exact view is on screen.
        runCatching { v.keepScreenOn = isVoice }
        updateKeepScreenOn(isVoice)
    }

    // FLAG_KEEP_SCREEN_ON while the voice panel is up (v0.9.1):
    // on MIUI the screen sleeps on its normal timeout in the
    // middle of a long dictation and the session dies with it.
    // Gboard keeps the screen awake while voice typing — so do
    // we, but ONLY for the voice panel; every other panel and
    // every lifecycle exit clears the flag again. All calls are
    // guarded: a window-flag hiccup must never crash the IME.
    private var keepScreenOn = false

    // v0.9.13: LatinIME window model — the keyboard height is
    // a COMPUTED CONSTANT (see computeKeyboardHeightPx), never
    // the IME window's measured height, and NO inset/dimen
    // padding is applied to panel roots anymore. The
    // 0.9.10–0.9.12 architecture is gone: HyperOS never
    // delivered the insets callback to this IME, and the
    // expanded, bottom-anchored SoftInputWindow now seats the
    // keyboard above the navigation bar by construction, so
    // the bottom row cannot be occluded.
    private var keyboardHeightPx = 0
    private var lastVisibleFramePx = -1
    private var lastDisplayWPx = 0
    private var lastDisplayHPx = 0
    // v0.9.12 ⌫ dedupe guard state (see bkspGuard).
    private var lastBkspAtMs = 0L
    private var lastBkspPath = ""
    private var bkspDedupeLogged = false
    private fun updateKeepScreenOn(on: Boolean) {
        if (keepScreenOn == on) return // act + log on transitions only
        keepScreenOn = on
        runCatching {
            val win = window?.window
            if (on) win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        ErrLog.log(this, "ime",
            if (on) "keepScreenOn: set (voice panel)" else "keepScreenOn: cleared")
    }

    /** v0.9.7: palette comes from the user's chosen theme (default «روشن»). */
    private fun paletteFor(theme: KeyboardTheme): GboardPalette = when (theme) {
        KeyboardTheme.LIGHT -> GboardPalette.Light
        KeyboardTheme.AMOLED -> GboardPalette.Amoled
        KeyboardTheme.AURORA -> GboardPalette.Aurora
    }

    /** Drops every cached panel so the next build uses the current palette. */
    private fun resetPanels() {
        stopMicPulse()
        dismissKeyPopup()
        textKeyboardView = null
        enKeyboardView = null
        voicePanelView = null
        emojiPanelView = null
        faSymbolsPanelView = null
        enSymbolsPanelView = null
        panelRows.clear()
        panelBottomRows.clear()
        enterButtons.clear()
        suggestButtons.clear()
        suggestWord = ""
        suggestCandidates = emptyList()
        enLetterButtons.clear()
        enShiftButton = null
        voiceStatus = null
        whisperIndicator = null
        voiceMicButton = null
        waveformView = null
        lastAppliedPartial = ""
        awaitingFreshBaseline = false
        shownView = null
        updateKeepScreenOn(false)
    }

    override fun onCreate() {
        super.onCreate()
        // Initialize the palette HERE, not only in onCreateInputView:
        // palette is lateinit, and if any view callback ever ran
        // before onCreateInputView the IME died with
        // UninitializedPropertyAccessException (v0.5 audit).
        appliedTheme = KbSettings.getTheme(this)
        appliedSuggest = KbSettings.isSuggestEnabled(this)
        appliedDigits = KbSettings.getDigitsMode(this)
        appliedClipboard = KbSettings.isClipboardHistoryEnabled(this)
        palette = paletteFor(appliedTheme!!)
        engine = ModeSpeechEngine(this)
        // v0.9.15: start the lexicon load NOW. The IME never
        // called warmUp(), so the spelling pass only began
        // loading at the first final of each fresh process —
        // and that final (plus any racing it) slipped through
        // uncorrected (ایرانسر stayed ایرانسر).
        LexiconCorrector.preload(this)
        // v0.7 forensics: record why the PREVIOUS process died
        // (crash / low-memory / ANR…) and mark this process's birth.
        ExitInfo.recordPreviousExits(this)
        // v0.9.30: clipboard history — record what the user
        // copies (text only, on-device only, sensitive clips
        // skipped; see ClipboardHistory). Android 10+ only lets
        // the visible/default IME read the clip, so capture
        // also runs on input start and panel open.
        runCatching {
            val cm = getSystemService(ClipboardManager::class.java)
            clipListener = ClipboardManager.OnPrimaryClipChangedListener {
                captureClipboard()
            }
            cm?.addPrimaryClipChangedListener(clipListener)
        }
        ErrLog.log(this, "ime", "onCreate")
    }

    override fun onDestroy() {
        ErrLog.log(this, "ime", "onDestroy")
        runCatching {
            clipListener?.let {
                getSystemService(ClipboardManager::class.java)
                    ?.removePrimaryClipChangedListener(it)
            }
        }
        clipListener = null
        stopMicPulse()
        dismissKeyPopup()
        updateKeepScreenOn(false)
        backspaceRepeater.stop()
        voiceDeleteRepeater.stop()
        engine?.release()
        engine = null
        // v0.9.38: keyboard fully closed — one of the warm
        // recognizer's eviction triggers (trim/idle are others).
        runCatching {
            ir.tipstopnetwork.sedatype.speech.PackTranscribers
                .closePack(
                    ir.tipstopnetwork.sedatype.speech.Packs.ID_SHENAVA
                )
        }
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        // NEVER throw (v0.5): any failure falls back to a minimal
        // plain keyboard so the user is never left with a dead IME.
        return try {
            // v0.9.27: keep the cached panels when nothing
            // changed (the old unconditional resetPanels()
            // rebuilt every panel on each view creation) and
            // return the CURRENT layout's panel — returning the
            // FA panel unconditionally flashed Persian before
            // onStartInputView swapped to EN.
            val wantedTheme = KbSettings.getTheme(this)
            val wantedSuggest = KbSettings.isSuggestEnabled(this)
            val wantedDigits = KbSettings.getDigitsMode(this)
            val wantedClipboard = KbSettings.isClipboardHistoryEnabled(this)
            if (wantedTheme != appliedTheme || wantedSuggest != appliedSuggest ||
                wantedDigits != appliedDigits || wantedClipboard != appliedClipboard
            ) {
                appliedTheme = wantedTheme
                appliedSuggest = wantedSuggest
                appliedDigits = wantedDigits
                appliedClipboard = wantedClipboard
                palette = paletteFor(wantedTheme)
                resetPanels()
            }
            layoutPanel().also { shownView = it }
        } catch (e: Throwable) {
            ErrLog.log(this, "ime", "onCreateInputView fallback: $e")
            buildFallbackKeyboard().also { shownView = it }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // v0.9.38: keyboard is back — cancel any idle release
        // and preload tinyasr + Shenava now, in parallel with
        // typing, so the first voice pass is warm (loadMs=0).
        engine?.warmUp()
        bsLogCount = 0 // v0.9.2: ⌫ sampling budget is per input session
        suggestLogCount = 0
        enAutocorrectSkipLogged = false
        lastSuggestLoggedWord = ""
        lastAutocorrect = null
        sessionNoCorrect.clear()
        try {
            // v0.9.7: a theme change in Settings rebuilds the
            // panels once, here — never mid-session.
            val wanted = KbSettings.getTheme(this)
            // v0.9.22: toggling the suggestion strip in Settings
            // rebuilds the panels too (the strip is a real row in
            // the arithmetic height budget, not an overlay).
            val wantedSuggest = KbSettings.isSuggestEnabled(this)
            val wantedDigits = KbSettings.getDigitsMode(this)
            val wantedClipboard = KbSettings.isClipboardHistoryEnabled(this)
            if (wanted != appliedTheme || wantedSuggest != appliedSuggest ||
                wantedDigits != appliedDigits || wantedClipboard != appliedClipboard
            ) {
                appliedTheme = wanted
                appliedSuggest = wantedSuggest
                appliedDigits = wantedDigits
                appliedClipboard = wantedClipboard
                palette = paletteFor(wanted)
                resetPanels()
            }
            // The keyboard ALWAYS opens in text mode — never the voice panel.
            if (voiceListening) engine?.stopListening()
            voiceListening = false
            stopRequested = false
            acceptingResults = false
            voiceGeneration++
            lastAppliedPartial = ""
            awaitingFreshBaseline = false
            lastPartial = ""
            // v0.9.33: do NOT wipe the replacement baseline
            // while a Shenava pass is still in flight — a focus
            // change / keyboard reopen during the pass was one
            // of the noBaseline drops in Armin's 0.9.31 log.
            // The epoch + exact-suffix guard still protects
            // the editor when the replacement lands.
            if (!hybridProcessing) {
                lastFinalText = ""
                lastFinalLen = 0
                pendingReplacement = null
            }
            // v0.7: skip the re-attach when the current layout's
            // keyboard is already the shown view — swapping to the
            // identical view on every focus change is pure churn.
            // v0.9.3: the layout is the last-used one (FA/EN).
            // v0.9.30: pick up whatever was copied while the
            // keyboard was hidden (history stays current).
            captureClipboard()
            val tk = layoutPanel()
            if (shownView !== tk) showView(tk)
            // v0.9.13: recompute the height budget against the
            // (now expanded) window and re-apply the explicit
            // geometry to every cached panel, then log the
            // ground truth: imposed root height vs budget vs
            // the window's real visible frame vs display size.
            // navDimen stays as a diagnostic cross-check only.
            updateSoftInputWindowLayoutParameters()
            keyboardHeightPx = computeKeyboardHeightPx()
            applyAllPanelGeometry()
            ErrLog.log(
                this, "ime",
                "wininfo: rootH=${tk.layoutParams?.height ?: tk.height} " +
                    "budget=$keyboardHeightPx frame=$lastVisibleFramePx " +
                    "display=${lastDisplayWPx}x${lastDisplayHPx} " +
                    "navDimen=${systemNavBarHeightPx()} " +
                    "size=${KbSettings.getSize(this).id} " +
                    "suggest=${if (KbSettings.isSuggestEnabled(this)) 1 else 0} " +
                    "autocorrect=${if (KbSettings.isAutocorrectEnabled(this)) 1 else 0} " +
                    "correction=${KbSettings.getCorrectionLevel(this).id} " +
                    "whisper=${KbSettings.getWhisperSetting(this).id} " +
                    "clipboard=${if (KbSettings.isClipboardHistoryEnabled(this)) 1 else 0} " +
                    "digits=${KbSettings.getDigitsMode(this).id}"
            )
            // v0.9.14 (FIX C): decisive coordinate proof, logged
            // once per input start AFTER layout — where the root
            // and its bottom row actually sit on the physical
            // screen, against the visible frame's bottom edge.
            scheduleCoordsLog(tk)
            updateEnterLabel(info)
            updateSuggestions()
        } catch (e: Throwable) {
            ErrLog.log(this, "ime", "onStartInputView fallback: $e")
            try { showView(buildFallbackKeyboard()) } catch (_: Throwable) {}
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopMicPulse()
        dismissKeyPopup()
        updateKeepScreenOn(false)
        backspaceRepeater.stop()
        voiceDeleteRepeater.stop()
        if (voiceListening) engine?.stopListening()
        voiceListening = false
        stopRequested = false
        acceptingResults = false
        voiceGeneration++
        lastAppliedPartial = ""
        awaitingFreshBaseline = false
        lastPartial = ""
        // v0.9.38: do NOT tear the engines down the moment the
        // keyboard hides — that forced a full tinyasr + Shenava
        // reload on every reopen (loadMs up to 4788 in Armin's
        // log). Schedule an idle release instead (3 min,
        // cancelled on reopen); memory pressure evicts Shenava
        // immediately via onTrimMemory below. PSS ~180 MB has
        // room, and a warm keyboard is the whole point.
        runCatching { engine?.scheduleIdleRelease() }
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
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                // v0.9.13: explicit computed height, like every panel.
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    panelHeightPx()
                ).apply { gravity = Gravity.BOTTOM }
            }
            val rows = PersianKeyboardLayout.LETTER_ROWS.map { row ->
                row.joinToString("") { it.first }
            }
            val builtRows = ArrayList<View>()
            for (rowChars in rows) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0
                    )
                }
                for (ch in rowChars) {
                    val b = Button(this).apply {
                        text = ch.toString()
                        isAllCaps = false
                        setOnClickListener { commit(ch.toString()) }
                    }
                    row.addView(b, LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                }
                root.addView(row)
                builtRows.add(row)
            }
            val util = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0
                )
            }
            val back = Button(this).apply {
                text = "⌫"
                setOnClickListener { sendBackspace() }
            }
            util.addView(back, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            val space = Button(this).apply {
                text = SPACE_LABEL
                isAllCaps = false
                setOnClickListener { commit(" ") }
            }
            util.addView(space, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 3f))
            // v0.9.3 Enter audit: even the fallback gets an Enter.
            val enter = Button(this).apply {
                text = "→"
                setOnClickListener { sendEnter() }
            }
            util.addView(enter, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            root.addView(util)
            builtRows.add(util)
            // v0.9.14 (FIX C): arithmetic heights, like every panel.
            registerPanelRows(
                root, builtRows, List(builtRows.size) { 1f },
                topPadPx = 0, bottomPadPx = 0, marginPx = 0
            )
            root
        } catch (_: Throwable) {
            LinearLayout(this)
        }
    }

    /** One UI: the blue enter key shows ➜ for SEND/SEARCH editors, ↵ otherwise. */
    private fun updateEnterLabel(info: EditorInfo?) {
        if (enterButtons.isEmpty()) return
        val options = info?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        val label = if (!noEnterAction &&
            (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_SEARCH)
        ) "➜" else "→"
        for (b in enterButtons) b.text = label
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun textKeyboard(): View =
        textKeyboardView ?: buildTextKeyboard().also { textKeyboardView = it }

    private fun enKeyboard(): View =
        enKeyboardView ?: buildEnglishKeyboard().also { enKeyboardView = it }

    /** The text panel for the currently selected layout (v0.9.3). */
    private fun layoutPanel(): View =
        if (currentLayout == Layout.EN) enKeyboard() else textKeyboard()

    /**
     * 🌐 tap: toggle FA ↔ EN in place (v0.9.3). v0.9.27: digits
     * follow the language — the digit row (and the symbols
     * page) swap with the layout in the same tap. From the
     * symbols page the toggle lands on the OTHER language's
     * symbols page, so ۱۲۳ ↔ 123 flips without leaving symbols.
     */
    private fun toggleLayout(fromSymbols: Boolean = false) {
        currentLayout = if (currentLayout == Layout.FA) Layout.EN else Layout.FA
        ErrLog.log(
            this, "ime",
            "layout: ${currentLayout.name} digits=" +
                if (KbSettings.getDigitsMode(this)
                        .latinFor(currentLayout == Layout.EN)
                ) "latin" else "persian"
        )
        showView(if (fromSymbols) symbolsPanel() else layoutPanel())
        updateSuggestions()
    }

    /**
     * The 🌐 key (v0.9.3): TAP toggles the FA/EN layout in place;
     * LONG-PRESS opens the system IME picker — its pre-0.9.3 tap
     * behavior, moved to long-press.
     */
    private fun globeKey(fromSymbols: Boolean = false): Button {
        // v0.9.7 UX: the language switch must be UNMISSABLE —
        // full-size 20sp glyph on a regular special key face
        // (same styling/contrast as its neighbours in every
        // theme; the 0.9.3 17sp emoji read as dim decoration).
        val b = actionKey("🌐", special = true, textSizeSp = 20f) {
            toggleLayout(fromSymbols)
        }
        b.setOnLongClickListener {
            showPicker()
            true
        }
        return b
    }

    private fun voicePanel(): View =
        voicePanelView ?: buildVoicePanel().also { voicePanelView = it }

    private fun emojiPanel(): View =
        emojiPanelView ?: buildEmojiPanel().also { emojiPanelView = it }

    /** Symbols page for [english] (default: current layout). */
    private fun symbolsPanel(english: Boolean = currentLayout == Layout.EN): View =
        if (english) {
            enSymbolsPanelView
                ?: buildSymbolsPanel(english = true).also { enSymbolsPanelView = it }
        } else {
            faSymbolsPanelView
                ?: buildSymbolsPanel(english = false).also { faSymbolsPanelView = it }
        }

    // ------------------------------------------------------ symbols page (؟۱۲۳ / ?123)

    private fun buildSymbolsPanel(english: Boolean): View {
        val root = keyboardRoot()
        // v0.9.27: the symbols page speaks the CURRENT language:
        // FA gets ۱..۰ + Persian ، ؛ ؟, EN gets Latin 1..0 +
        // Latin punctuation. The old shared panel always showed
        // (and typed) Persian digits — even from the EN layout,
        // which is exactly what sites rejecting Persian digits
        // choked on. Row strings are in screen order (LTR).
        // v0.9.37: same row rhythm as the letter panel (strip +
        // digits + THREE symbol rows + bottom) — the old
        // 4-row panel split the full height between fewer rows,
        // so symbol keys and the Enter oval stretched tall
        // (Armin's 0.9.35 screenshot). Digits follow the مرکز
        // کنترل mode, Latin by default since v0.9.37.
        val strip = suggestionStrip(english = english)
        val digits = numberRow(latin = KbSettings.getDigitsMode(this).latinFor(english))
        val sym1 = keyRow(
            if (english) PersianKeyboardLayout.EN_SYMBOL_ROW_1
            else PersianKeyboardLayout.SYMBOL_ROW_1
        )
        val sym2 = keyRow(
            if (english) PersianKeyboardLayout.EN_SYMBOL_ROW_2
            else PersianKeyboardLayout.SYMBOL_ROW_2
        )
        val sym3 = keyRow(
            if (english) PersianKeyboardLayout.EN_SYMBOL_ROW_3
            else PersianKeyboardLayout.SYMBOL_ROW_3
        )
        root.addView(strip)
        root.addView(digits)
        root.addView(sym1)
        root.addView(sym2)
        root.addView(sym3)
        // Bottom row, visual left→right (v0.9.25 Gboard order):
        // [ابج/ABC] [🌐] [space] [⌫] [blue circle Enter].
        val back = fixedRow(rtl = false)
        back.addView(
            actionKey(if (english) "ABC" else "ابج", special = true) {
                showView(layoutPanel())
            },
            weight = 1.45f
        )
        back.addView(globeKey(fromSymbols = true), weight = 0.95f)
        back.addView(
            actionKey(if (english) EN_SPACE_LABEL else SPACE_LABEL) { commit(" ") },
            weight = 2.9f
        )
        back.addView(backspaceKey(special = true), weight = 1.0f)
        back.addView(enterKey("symbols"), weight = 1.55f)
        root.addView(back)
        // v0.9.14 (FIX C): arithmetic heights.
        registerPanelRows(
            root, listOf(strip, digits, sym1, sym2, sym3, back),
            listOf(0.72f, 0.78f, 1.0f, 1.0f, 1.0f, 1.12f),
            topPadPx = dp(3), bottomPadPx = 0, marginPx = 0
        )
        return root
    }

    // ------------------------------------------------------ suggestion strip (v0.9.22)

    /**
     * Samsung-style suggestion strip: three full-cell slots
     * (verbatim word / best candidate bold in the centre /
     * alternative). The buttons' touch area is the WHOLE cell —
     * no margins, no dead gaps (v0.9.22 hitbox rule, same as the
     * keys). Slots register in [suggestButtons] so both layouts'
     * strips update together.
     */
    private fun suggestionStrip(english: Boolean): View {
        // v0.9.23: ONE Samsung-style top bar — the old separate
        // toolbar row (keyboard/gear/emoji/mic spread across the
        // width) pushed the suggestion strip out of its place
        // and shrank the keys. Visual left→right:
        // [🎤] [verbatim] [best] [alternative] [⚙].
        // The mic keeps its standard Samsung top-bar place;
        // emoji lives on the bottom row, the IME picker on
        // 🌐 long-press. The bar stays even when suggestions
        // are toggled off (slots just stay blank) so the mic
        // never disappears.
        val row = fixedRow(rtl = false)
        row.addView(iconKey("🎤") { openVoicePanel(en = english) }, weight = 0.62f)
        // v0.9.30: clipboard history in the top bar (Armin's
        // ask) — last 10 copies, tap to paste, Gboard-style.
        // v0.9.31: مرکز کنترل switch can hide it entirely.
        if (KbSettings.isClipboardHistoryEnabled(this)) {
            row.addView(iconKey("📋") { openClipboardPanel() }, weight = 0.62f)
        }
        for (slot in 0..2) {
            val b = Button(this).apply {
                text = ""
                textSize = 16f
                isAllCaps = false
                setSingleLine(true)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                stateListAnimator = null
                elevation = 0f
                setPadding(dp(4), 0, dp(4), 0)
                // v0.9.24 TipsTopNetwork skin: glass suggestion
                // pills, centre candidate in brand accent. The
                // touch cell is unchanged (full slot).
                setTextColor(if (slot == 1) palette.accentText else palette.onSurface)
                // v0.9.25: the glass pill is cached in the tag
                // and only shown while the slot carries text —
                // an empty slot must not draw an empty pill
                // (user screenshot: blank chips in the strip).
                tag = suggestionPill(centre = slot == 1)
                background = null
                if (slot == 1) setTypeface(typeface, Typeface.BOLD)
                setOnClickListener { v ->
                    keyHaptic(v)
                    onSuggestionTapped(text?.toString().orEmpty())
                }
            }
            suggestButtons.add(b)
            row.addView(b, weight = 1f)
        }
        // v0.9.25 Gboard top bar: mic left, suggestion chips
        // centre, apps/settings grid at the right.
        row.addView(iconKey("⊞") { openApp() }, weight = 0.62f)
        return row
    }

    /** The word immediately before the cursor (letters + ZWNJ), or "". */
    private fun currentTypedWord(): String {
        val ic = currentInputConnection ?: return ""
        return try {
            if (!ic.getSelectedText(0).isNullOrEmpty()) return ""
            val before = ic.getTextBeforeCursor(48, 0)?.toString().orEmpty()
            var i = before.length
            while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\u200C')) i--
            before.substring(i).trimEnd('\u200C')
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * Refresh the strip from the editor state. Cheap by design
     * (personal map + confusion bucket + binary-search prefix
     * completions — no typo scan on the UI thread) and fully
     * guarded: suggestions must never break typing.
     */
    private fun updateSuggestions() {
        if (!KbSettings.isSuggestEnabled(this)) {
            // v0.9.23: the top bar stays for the mic; only the
            // suggestion slots go blank.
            suggestWord = ""
            suggestCandidates = emptyList()
            for (b in suggestButtons) {
                b.text = ""
                b.background = null
            }
            return
        }
        if (suggestButtons.isEmpty()) return
        try {
            val word = currentTypedWord()
            suggestWord = word
            suggestCandidates = when {
                word.length < 2 -> emptyList()
                currentLayout == Layout.EN ->
                    LexiconCorrector.suggestEnglish(word)
                else -> LexiconCorrector.suggest(this, word)
            }
            val slots = listOf(
                word,
                suggestCandidates.getOrElse(0) { "" },
                suggestCandidates.getOrElse(1) { "" }
            )
            // Both layouts' strips share the slot order; each
            // strip is 3 consecutive buttons in suggestButtons.
            for ((idx, b) in suggestButtons.withIndex()) {
                b.text = slots[idx % 3]
                // v0.9.25: pill only behind real text.
                b.background = if (slots[idx % 3].isEmpty()) {
                    null
                } else {
                    b.tag as? android.graphics.drawable.Drawable
                }
            }
            if (word.length >= 2 && suggestCandidates.isNotEmpty() &&
                word != lastSuggestLoggedWord && suggestLogCount < 30
            ) {
                suggestLogCount++
                lastSuggestLoggedWord = word
                ErrLog.log(
                    this, "suggest",
                    "suggest shown: layout=${currentLayout.name} $word -> ${suggestCandidates.joinToString("/")}"
                )
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Tap on a strip slot: replace the typed word with the
     * candidate and append a space (standard behaviour). Tapping
     * the verbatim slot just commits the space. A correction tap
     * (not a completion) feeds personal learning.
     */
    private fun onSuggestionTapped(candidate: String) {
        if (candidate.isEmpty()) return
        val word = currentTypedWord()
        if (word.isEmpty()) return
        // v0.9.23: on the English layout the strip is
        // completion-only — a tap may only extend the typed
        // word, never replace it with a different word.
        if (currentLayout == Layout.EN &&
            !candidate.lowercase().startsWith(word.lowercase())
        ) {
            ErrLog.log(
                this, "suggest",
                "suggest tapped ignored: layout=EN $word -> $candidate"
            )
            return
        }
        lastAutocorrect = null
        runCatching {
            val ic = currentInputConnection ?: return
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(candidate + " ", 1)
        }
        ErrLog.log(this, "suggest", "suggest tapped: $word -> $candidate")
        if (candidate != word && !candidate.startsWith(word) &&
            currentLayout == Layout.FA
        ) {
            PersonalDictionary.learnFromEdit(this, word, candidate)
        }
        updateSuggestions()
    }

    // ------------------------------------------------------ text mode

    private fun buildTextKeyboard(): View {
        val root = keyboardRoot()

        // v0.9.25 Gboard top bar: [🎤] suggestion chips [⊞]
        // (see suggestionStrip), then the separate Persian
        // digit row, three letter rows and the Gboard bottom
        // row — exact visual left→right order from the user's
        // own Gboard screenshot (his hand's habit; supersedes
        // the v0.9.23 Samsung layout).
        val strip = suggestionStrip(english = false)
        root.addView(strip)
        val digits = numberRow(
            latin = KbSettings.getDigitsMode(this).latinFor(false)
        )
        root.addView(digits)

        // Letter rows visual left→right (PersianKeyboardLayout):
        //   ض ص ث ق ف غ ع ه خ ح ج
        //   ش س ی ب ل ا ت ن م ک گ
        //   ظ ط ژ ز ر ذ د پ و چ ⌫   (grey backspace at the RIGHT)
        val letterRows = ArrayList<View>()
        PersianKeyboardLayout.LETTER_ROWS.forEachIndexed { index, row ->
            val r = fixedRow(rtl = false)
            for ((letter, hint) in row) {
                r.addView(faLetterKey(letter, hint), weight = 1f)
            }
            if (index == PersianKeyboardLayout.LETTER_ROWS.lastIndex) {
                r.addView(backspaceKey(special = true), weight = 1f)
            }
            root.addView(r)
            letterRows.add(r)
        }

        // Bottom row, visual left→right (Gboard screenshot):
        // [؟۱۲۳ grey pill] [😊/،] [🌐] [space «فارسی»] [⇆]
        // [.] [blue circle Enter]. Emoji tap opens the panel,
        // long-press commits ،; space long-press commits ZWNJ;
        // the cursor key taps = one step back, long-press fwd.
        val util = fixedRow(rtl = false)
        util.addView(symbolsKey(english = false), weight = 1.45f)
        val emoji = actionKey("😊", special = true, textSizeSp = 20f) {
            showView(emojiPanel())
        }
        emoji.setOnLongClickListener { v ->
            keyHaptic(v)
            commit(PersianKeyboardLayout.COMMA)
            true
        }
        util.addView(emoji, weight = 0.95f)
        util.addView(globeKey(), weight = 0.95f)
        val space = actionKey(SPACE_LABEL) { commit(" ") }
        space.setOnLongClickListener { v ->
            keyHaptic(v)
            commit(PersianKeyboardLayout.ZWNJ)
            true
        }
        util.addView(space, weight = 2.9f)
        val cursor = actionKey("⇆", special = true) { moveCursor(-1) }
        cursor.setOnLongClickListener { v ->
            keyHaptic(v)
            moveCursor(1)
            true
        }
        util.addView(cursor, weight = 0.9f)
        val period = textKey(PersianKeyboardLayout.PERIOD)
        period.setOnLongClickListener {
            showView(symbolsPanel(english = false))
            true
        }
        util.addView(period, weight = 0.8f)
        util.addView(enterKey("letters"), weight = 1.55f)
        root.addView(util)

        // Arithmetic heights: strip 0.72 + digits 0.78 + three
        // letter rows at 1.0 + bottom 1.12. The size presets
        // grew with the digit row's return (288/320/356dp), so
        // letter rows keep their height — no mistap shrink.
        val faRows = listOf(strip, digits) + letterRows + listOf(util)
        val faUnits = listOf(0.72f, 0.78f) +
            List(letterRows.size) { 1.0f } + listOf(1.12f)
        registerPanelRows(
            root, faRows, faUnits,
            topPadPx = dp(3), bottomPadPx = 0, marginPx = 0
        )
        return root
    }

    /**
     * One Persian letter key with its corner hint
     * (v0.9.23): tap commits the letter, long-press commits the
     * hint (digit / secondary symbol / ریال / ZWNJ). The hint is
     * a non-clickable overlay in the top corner; the button
     * underneath keeps the full-cell touch area.
     */
    private fun faLetterKey(letter: String, hint: String): View {
        val cell = FrameLayout(this)
        val b = textKey(letter)
        if (hint.isNotEmpty()) {
            b.setOnLongClickListener { v ->
                keyHaptic(v)
                commit(hint)
                true
            }
        }
        cell.addView(
            b,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        if (hint.isNotEmpty() && hint != PersianKeyboardLayout.ZWNJ) {
            val hintView = TextView(this).apply {
                text = hint
                textSize = if (hint.length > 1) 8f else 10f
                setTextColor(palette.hint)
                includeFontPadding = false
                isClickable = false
                isFocusable = false
                setPadding(0, dp(3), dp(5), 0)
            }
            cell.addView(
                hintView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
            )
        }
        return cell
    }

    /** Cursor step key (Samsung bottom row): DPAD left/right. */
    private fun moveCursor(dir: Int) {
        runCatching {
            val ic = currentInputConnection ?: return
            val code = if (dir < 0) KeyEvent.KEYCODE_DPAD_LEFT
            else KeyEvent.KEYCODE_DPAD_RIGHT
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        updateSuggestions()
    }

    /**
     * The symbols key (v0.9.25 Gboard): FA label ۱۲۳؟ renders
     * RTL exactly like the user's screenshot; EN label ?123
     * forced LTR. Grey pill face via the special key colour.
     */
    private fun symbolsKey(english: Boolean): Button {
        // v0.9.37: the pill label follows the digits mode too —
        // Latin digits (the new default) show ?123 even on the
        // FA layout; only an explicit Persian choice shows ۱۲۳؟.
        val latin = KbSettings.getDigitsMode(this).latinFor(english)
        return actionKey(
            if (latin) PersianKeyboardLayout.EN_SYMBOLS_LABEL
            else PersianKeyboardLayout.SYMBOLS_LABEL,
            special = true
        ) {
            showView(symbolsPanel(english))
        }.apply {
            if (latin) textDirection = View.TEXT_DIRECTION_LTR
        }
    }

    /**
     * The blue enter, shared by all panels (v0.9.3). v0.9.25:
     * Gboard's blue CIRCLE at the right end of the bottom row
     * (the user's habitual keyboard), arrow pointing right.
     * It still flows
     * through the same weighted layout as every other key
     * (uniform 2dp side margins, full row height), and every
     * built enter registers in [enterButtons] so the smart
     * SEND/SEARCH label reaches whichever panel is showing.
     */
    private fun enterKey(panel: String = "letters"): Button {
        val enter = Button(this).apply {
            text = "↵"
            // v0.9.3: 22sp — the bare arrow must read instantly as
            // THE Enter key on every panel.
            textSize = 22f
            setTextColor(Color.WHITE)
            isAllCaps = false
            setSingleLine(true)
            includeFontPadding = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            stateListAnimator = null
            elevation = 0f // v0.9.26 flat Gboard keys: no cast shadow
            background = accentFace(oval = true)
            setOnClickListener { v ->
                keyHaptic(v)
                sendEnter(panel)
            }
        }
        enterButtons.add(enter)
        return enter
    }

    // ------------------------------------------------------ English layout (v0.9.3)

    /**
     * EN (QWERTY) panel — same geometry as the FA panel,
     * LTR rows: Latin digit row, qwerty / asdf / ⇧ zxcvbnm, ⌫,
     * and a bottom row [123] [😊] [🌐] [space «English»] [.]
     * [blue round enter] (v0.9.11, mirroring Gboard).
     * Shift: tap = one capital, double-tap = caps lock.
     */
    private fun buildEnglishKeyboard(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            // v0.9.13: same explicit-height contract as keyboardRoot.
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                panelHeightPx()
            ).apply { gravity = Gravity.BOTTOM }
            background = boardBackground()
            setPadding(dp(3), dp(3), dp(3), 0)
        }
        // v0.9.23: same combined Samsung top bar as FA.
        val strip = suggestionStrip(english = true)
        root.addView(strip)

        val digits = numberRow(latin = KbSettings.getDigitsMode(this).latinFor(true))
        val qwerty = enLetterRow("qwertyuiop")
        val asdf = enLetterRow("asdfghjkl")
        root.addView(digits)
        root.addView(qwerty)
        root.addView(asdf)

        val r3 = fixedRow(rtl = false)
        val shift = actionKey("⇧", special = true) { cycleShift() }
        enShiftButton = shift
        r3.addView(shift, weight = 1.3f)
        for (ch in "zxcvbnm") r3.addView(enLetterKey(ch), weight = 1f)
        r3.addView(textKey(","), weight = 1f)
        val del = backspaceKey(special = true)
        r3.addView(del, weight = 1.3f)
        root.addView(r3)

        // v0.9.25 Gboard bottom row, same control places as FA:
        // [?123 grey pill] [😊/,] [🌐] [space «English»] [.]
        // [blue circle Enter].
        val util = fixedRow(rtl = false)
        util.addView(symbolsKey(english = true), weight = 1.45f)
        val emoji = actionKey("😊", special = true, textSizeSp = 20f) {
            showView(emojiPanel())
        }
        emoji.setOnLongClickListener { v ->
            keyHaptic(v)
            commit(",")
            true
        }
        util.addView(emoji, weight = 0.95f)
        util.addView(globeKey(), weight = 0.95f)
        util.addView(actionKey(EN_SPACE_LABEL) { commit(" ") }, weight = 3.4f)
        util.addView(textKey(PersianKeyboardLayout.PERIOD), weight = 0.8f)
        util.addView(enterKey("letters"), weight = 1.55f)
        root.addView(util)
        val enRows = listOf(strip, digits, qwerty, asdf, r3, util)
        val enUnits = listOf(0.72f, 0.78f, 1f, 1f, 1f, 1.12f)
        registerPanelRows(
            root, enRows, enUnits,
            topPadPx = dp(3), bottomPadPx = 0, marginPx = 0
        )
        return root
    }

    private fun enLetterRow(chars: String): View {
        val row = fixedRow(rtl = false)
        for (ch in chars) row.addView(enLetterKey(ch), weight = 1f)
        return row
    }

    private fun enLetterKey(ch: Char): Button {
        val b = keyButton(ch.toString(), smallLabel = false, popup = true) { commitEnLetter(ch) }
        enLetterButtons.add(b to ch)
        return b
    }

    private fun commitEnLetter(ch: Char) {
        commit(if (enShiftState != 0) ch.uppercase() else ch.toString())
        if (enShiftState == 1) { // one-shot shift consumes itself
            enShiftState = 0
            refreshEnShift()
        }
    }

    /** Tap: off → one-shot; quick second tap → caps lock; tap while on → off. */
    private fun cycleShift() {
        val now = android.os.SystemClock.elapsedRealtime()
        enShiftState = when {
            enShiftState == 2 -> 0
            enShiftState == 1 && now - lastShiftTapAt < DOUBLE_TAP_MS -> 2
            enShiftState == 1 -> 0
            else -> 1
        }
        lastShiftTapAt = now
        refreshEnShift()
    }

    private fun refreshEnShift() {
        val active = enShiftState != 0
        for ((b, ch) in enLetterButtons) {
            b.text = if (active) ch.uppercase() else ch.toString()
        }
        enShiftButton?.apply {
            text = if (enShiftState == 2) "⇪" else "⇧"
            background = keyBackground(if (active) palette.accent else palette.specialKey)
            setTextColor(if (active) Color.WHITE else palette.onSurface)
        }
    }

    private fun showPicker() {
        runCatching {
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showInputMethodPicker()
        }
    }

    private fun keyRow(chars: String): View {
        // v0.9.23: row strings are in visual left→right order.
        val row = fixedRow(rtl = false)
        for (ch in chars) {
            row.addView(textKey(ch.toString()), weight = 1f)
        }
        return row
    }

    /**
     * The digit row (v0.9.1): exactly ten digits and NOTHING else —
     * ten equal-weight keys on the shared 36dp row with one uniform
     * digit label size. Used by the text and symbols panels so the
     * row can never drift between panels. (The leftmost FA glyph
     * is ۰, which renders dot-like at small sizes — the uniform
     * 15sp digit size makes it read as a digit.) v0.9.3: [latin]
     * gives the EN panel its 1..0 Latin row on an LTR strip.
     */
    private fun numberRow(latin: Boolean = false): View {
        // v0.9.23: visual left→right ۱ ۲ … ۹ ۰ (complete row on
        // the symbols page; the FA letter panel has no number
        // row — digits are long-press hints there). Bigger bold
        // labels so ۰ reads as a digit, not a dot.
        val row = fixedRow(rtl = false)
        val digits = if (latin) PersianKeyboardLayout.EN_NUMBER_ROW
            else PersianKeyboardLayout.NUMBER_ROW
        for (ch in digits) {
            val b = keyButton(
                ch.toString(), smallLabel = false,
                textSizeSp = DIGIT_TEXT_SIZE_SP, popup = true
            ) { commit(ch.toString()) }
            b.setTypeface(b.typeface, Typeface.BOLD)
            row.addView(b, weight = 1f)
        }
        return row
    }

    // ------------------------------------------------------ emoji page

    private fun buildEmojiPanel(): View {
        // one_ui_1: panel on surface-container (#EEEEEE light),
        // emoji keys on surface-container-high (#E8E8E8 light).
        val root = keyboardRoot(alt = true)
        // v0.9.37: strip + FOUR emoji rows + bottom — the old
        // 3-row panel stretched every emoji key tall, the same
        // defect as the symbols page.
        val strip = suggestionStrip(english = currentLayout == Layout.EN)
        root.addView(strip)
        val rows = listOf(
            listOf("😀", "😁", "😂", "😅", "😊", "😍", "😘", "😎"),
            listOf("👍", "🙏", "👏", "🔥", "❤️", "💯", "🎉", "✅"),
            listOf("😢", "😡", "🤔", "🙌", "💪", "🌹", "⭐", "😴"),
            listOf("🤔", "🙏", "👌", "💙", "🌙", "☀️", "🍀", "🐾")
        )
        val emojiRows = ArrayList<View>()
        for (emojis in rows) {
            val row = fixedRow()
            for (emoji in emojis) {
                row.addView(
                    actionKey(emoji, alt = true, textSizeSp = EMOJI_TEXT_SIZE_SP) { commit(emoji) },
                    weight = 1f
                )
            }
            root.addView(row)
            emojiRows.add(row)
        }
        val back = fixedRow()
        back.addView(actionKey("بازگشت به کیبورد", alt = true) {
            showView(layoutPanel())
        }, weight = 3.2f)
        val del = backspaceKey(alt = true)
        back.addView(del, weight = 1f)
        // v0.9.3 Enter audit: no Enter here either — add the same
        // blue enter so sending never requires leaving the panel.
        back.addView(enterKey("symbols"), weight = 1.2f)
        root.addView(back)
        // v0.9.14 (FIX C): arithmetic heights.
        registerPanelRows(
            root, listOf(strip) + emojiRows + listOf(back),
            listOf(0.72f) + List(emojiRows.size) { 1.0f } + listOf(1.12f),
            topPadPx = dp(3), bottomPadPx = 0, marginPx = 0
        )
        return root
    }

    // ------------------------------------------------------ clipboard history (v0.9.30)

    /**
     * Record the current system clip into the history (last 10,
     * deduped, newest first). Text only; clips marked sensitive
     * by the system (passwords) are skipped. Never logs text —
     * the count only. Guarded: clipboard quirks must never
     * break typing.
     */
    private fun captureClipboard() {
        // v0.9.31: history switch OFF = nothing is recorded.
        if (!KbSettings.isClipboardHistoryEnabled(this)) return
        runCatching {
            val cm = getSystemService(ClipboardManager::class.java) ?: return
            val clip = cm.primaryClip ?: return
            val sensitive = clip.description?.extras
                ?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
            if (sensitive) return
            if (clip.itemCount == 0) return
            val text = clip.getItemAt(0)?.coerceToText(this)?.toString()
            if (!text.isNullOrBlank()) {
                val count = ClipboardHistory.add(this, text)
                ErrLog.log(this, "clipboard", "clipboard: captured items=$count")
            }
        }
    }

    private fun openClipboardPanel() {
        captureClipboard()
        val items = ClipboardHistory.items(this)
        ErrLog.log(this, "clipboard", "clipboard: open items=${items.size}")
        showView(buildClipboardPanel(items))
    }

    /**
     * Clipboard panel, rebuilt fresh on every open so the list
     * is always current. Same healthy geometry as every panel
     * (explicit height, bottom-anchored via showView): header
     * row + scrollable item chips. Tap an item = paste it
     * exactly and return to the keyboard; ✕ (or long-press)
     * deletes one item; «پاک‌کردن همه» clears the history.
     */
    private fun buildClipboardPanel(items: List<String>): View {
        clipboardPanelView?.let {
            panelRows.remove(it)
            panelBottomRows.remove(it)
        }
        val root = keyboardRoot()
        val header = fixedRow(rtl = false)
        header.addView(actionKey("بازگشت", special = true, textSizeSp = 15f) {
            showView(layoutPanel())
        }, weight = 1.0f)
        header.addView(Button(this).apply {
            text = "📋 کلیپ‌بورد"
            textSize = 16f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.onSurface)
            background = null
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            stateListAnimator = null
            elevation = 0f
        }, weight = 1.4f)
        if (items.isNotEmpty()) {
            header.addView(actionKey("پاک‌کردن همه", special = true, textSizeSp = 15f) {
                ClipboardHistory.clear(this)
                ErrLog.log(this, "clipboard", "clipboard: cleared items=0")
                openClipboardPanel()
            }, weight = 1.2f)
        }
        root.addView(header)

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        if (items.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "هنوز چیزی کپی نکرده‌اید — هر متنی کپی کنید، ۱۰ تای آخرش اینجا می‌ماند."
                textSize = 14.5f
                setTextColor(palette.onSurface)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(20), dp(12), dp(12))
            })
        }
        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
                ).apply { bottomMargin = dp(6) }
            }
            val chip = Button(this).apply {
                // One-line preview; the FULL text is pasted.
                text = item.replace('\n', ' ').trim()
                textSize = 15f
                isAllCaps = false
                setSingleLine(true)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                includeFontPadding = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                stateListAnimator = null
                elevation = 0f
                setPadding(dp(14), 0, dp(14), 0)
                setTextColor(palette.onSurface)
                background = keyBackground(palette.key)
                setOnClickListener { v ->
                    keyHaptic(v)
                    commit(item)
                    showView(layoutPanel())
                }
                setOnLongClickListener { v ->
                    keyHaptic(v)
                    val count = ClipboardHistory.remove(this@SedaTypeInputMethodService, item)
                    ErrLog.log(this@SedaTypeInputMethodService, "clipboard",
                        "clipboard: removed items=$count")
                    openClipboardPanel()
                    true
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            ))
            val del = Button(this).apply {
                text = "✕"
                textSize = 16f
                isAllCaps = false
                includeFontPadding = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                stateListAnimator = null
                elevation = 0f
                setPadding(0, 0, 0, 0)
                setTextColor(palette.onSurface)
                background = keyBackground(palette.specialKey)
                setOnClickListener { v ->
                    keyHaptic(v)
                    val count = ClipboardHistory.remove(this@SedaTypeInputMethodService, item)
                    ErrLog.log(this@SedaTypeInputMethodService, "clipboard",
                        "clipboard: removed items=$count")
                    openClipboardPanel()
                }
            }
            row.addView(del, LinearLayout.LayoutParams(
                dp(52), LinearLayout.LayoutParams.MATCH_PARENT
            ).apply { leftMargin = dp(6) })
            list.addView(row)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        root.addView(scroll)
        registerPanelRows(
            root, listOf(header, scroll),
            listOf(0.75f, 4.25f),
            topPadPx = dp(3), bottomPadPx = 0, marginPx = 0
        )
        clipboardPanelView = root
        return root
    }

    // ------------------------------------------------------ voice mode

    private fun buildVoicePanel(): View {
        // one_ui_5 layout, v0.9.1 single-action: status text on
        // top, waveform bars, ONE blue mic circle (tap = listen,
        // tap again = stop + commit + back to the text keyboard),
        // and a bottom row with the small «⌫ پاک‌کردن» pill
        // (session text, word by word). v0.9.12 adds the blue «↵»
        // send pill next to it (enter-finalize) — still no
        // separate «بازگشت».
        //
        // v0.9.11 deformation fix: the AREAS share the window by
        // proportion (status 0.85 / wave 0.5 / mic 1.6 / bottom
        // 1.0 — weights in 0.9.9–0.9.13, explicit arithmetic
        // heights since v0.9.14), but the CONTROLS inside
        // keep their intrinsic size, CENTRED in their area. The
        // 0.9.9 build handed the weights to the controls
        // themselves, so the mic stretched into a giant vertical
        // ellipse and the delete key became a full-width slab.
        val root = keyboardRoot()
        // v0.9.13: plain design padding — no nav-bar compensation
        // anywhere (the LatinIME window model makes it needless).
        root.setPadding(dp(12), dp(16), dp(12), dp(12))

        // v0.9.14 (FIX C): the areas get EXPLICIT arithmetic
        // heights (registered below) instead of weights; the
        // controls inside keep their fixed intrinsic sizes.
        val areas = ArrayList<View>()
        fun area(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }.also { areas.add(it) }

        val status = TextView(this).apply {
            textSize = 15f
            setTextColor(palette.onSurface)
            gravity = Gravity.CENTER
            minHeight = 0
            text = "…"
        }
        voiceStatus = status
        // v0.9.28: small whisper-mode indicator under the
        // status, hidden until quiet-voice listening activates.
        val whisper = TextView(this).apply {
            textSize = 12.5f
            setTextColor(palette.accent)
            gravity = Gravity.CENTER
            text = "🤫 حالت نجوا فعاله — آروم بگو، دقیق گوش می‌دم"
            visibility = View.GONE
        }
        whisperIndicator = whisper
        area().also { a ->
            a.addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            a.addView(whisper, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) })
            root.addView(a)
        }

        val wave = WaveformView(
            this, palette.accent, Color.parseColor("#22C55E"), palette.glow
        )
        waveformView = wave
        area().also { a ->
            // Fixed 36dp band, centred vertically in its area —
            // the bars no longer stretch with the window height.
            a.addView(wave, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36)
            ))
            root.addView(a)
        }

        val mic = Button(this).apply {
            text = "🎤"
            textSize = 34f
            setTextColor(Color.WHITE)
            stateListAnimator = null
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(0, 0, 0, 0)
            includeFontPadding = false
            background = micDisc(active = false)
            setOnClickListener { v ->
                keyHaptic(v)
                onVoiceMicPressed()
            }
        }
        voiceMicButton = mic
        area().also { a ->
            // Fixed 76dp circle, centred — never an ellipse.
            a.addView(mic, LinearLayout.LayoutParams(dp(76), dp(76)))
            root.addView(a)
        }

        // The bottom row (v0.9.12): TWO compact pills, centred —
        // NOT full-bleed, NOT stretched. «⌫ پاک‌کردن» uses the
        // same Gboard rhythm as the letter ⌫ (v0.9.32): tap =
        // exactly one session word, hold = accelerating
        // word-by-word — via [voiceDeleteRepeater] as its ONLY
        // mechanism (no click listener stacked on top, the
        // 0.9.11 double-delete setup). Next to it, the blue «↵»
        // pill the user
        // asked for («موقع ارسالم پردازش انجام نمیشه» — the voice
        // panel had no send key at all): it runs the SAME
        // enter-finalize path as every other panel's Enter, so the
        // Shenava-processed final text is what gets sent.
        val del = actionKey("⌫ پاک‌کردن", special = true) {}
        voiceDeleteRepeater.attachTo(del)
        ErrLog.log(this, "voice-del", "voice-del armed")
        del.setPadding(dp(20), 0, dp(20), 0)
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        bottomRow.addView(del, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)
        ))
        bottomRow.addView(enterKey("voice"), LinearLayout.LayoutParams(
            dp(52), dp(52)
        ).apply { marginStart = dp(10) })
        area().also { a ->
            a.addView(bottomRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            root.addView(a)
        }
        // v0.9.14 (FIX C): arithmetic area heights — the same
        // proportions the weights used (0.85 / 0.5 / 1.6 / 1.0),
        // inside the budget minus the root's own 16+12dp padding.
        registerPanelRows(
            root, areas, listOf(0.85f, 0.5f, 1.6f, 1.0f),
            topPadPx = dp(16), bottomPadPx = dp(12), marginPx = 0
        )
        return root
    }

    /**
     * Opens the voice panel and starts listening right away.
     * v0.9.28 LANGUAGE LOCK: [en] (opened from the EN layout)
     * no longer changes the dictation language — voice typing
     * is always Persian; only MANUAL typing follows the layout.
     */
    // v0.9.38: memory pressure evicts the warm Shenava
    // recognizer immediately (one of its three eviction
    // triggers); the next pass reloads transparently.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching {
            ir.tipstopnetwork.sedatype.speech.PackTranscribers
                .onTrimMemory(level)
        }
    }

    private fun openVoicePanel(en: Boolean = false) {
        // v0.9.38: preload on panel open (cache hit when warm).
        engine?.warmUp()
        // A new panel visit = a new dictation session: the ⌫
        // button must only ever reach text dictated from NOW on.
        sessionText.setLength(0)
        voiceBaseTextLen = runCatching {
            currentInputConnection?.getTextBeforeCursor(100_000, 0)?.length ?: -1
        }.getOrDefault(-1)
        voiceLangEn = false
        whisperIndicator?.visibility = View.GONE
        lastAppliedPartial = ""
        // v0.9.33: same baseline preservation as
        // onStartInputView — reopening the voice panel during
        // a Shenava pass must not orphan its replacement.
        if (!hybridProcessing) {
            lastFinalText = ""
            lastFinalLen = 0
            pendingReplacement = null
        }
        awaitingFreshBaseline = false
        stopRequested = false
        showView(voicePanel())
        startListeningIfPossible()
    }

    private fun startListeningIfPossible() {
        val e = engine ?: return
        if (voiceListening) return
        if (e.effectiveMode() == SpeechMode.OFFLINE && !e.isModelDownloaded()) {
            voiceStatus?.text =
                "پکیج زبان فارسی دانلود نشده — برنامه صدای من را باز کنید و از مرحله ۳ دانلود کنید"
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
        // v0.9.28 LANGUAGE LOCK: dictation is always Persian,
        // even when the voice panel was opened from the EN
        // layout (manual English typing is unaffected).
        val mode = e.effectiveMode()
        // v0.9.7: buffered-Shenava sessions (tinyasr missing) get
        // the live-writing hint as their LISTENING status.
        voiceHybridHint = mode == SpeechMode.OFFLINE &&
            SpeechSettings.getActivePack(this) == Packs.ID_SHENAVA &&
            !Packs.isReady(this, Packs.byId(Packs.ID_TINYASR))
        voiceGeneration++
        stopRequested = false
        acceptingResults = true
        whisperIndicator?.visibility = View.GONE
        e.startListening(voiceListener, false)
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
        override fun onSegmentReplacement(text: String) {
            mainHandler.post { handleSegmentReplacement(text) }
        }
        override fun onGuardRebaseline(text: String) {
            mainHandler.post { handleGuardRebaseline(text) }
        }
        override fun onHybridProcessingChanged(processing: Boolean) {
            mainHandler.post { handleHybridProcessing(processing) }
        }
        override fun onWhisperModeChanged(active: Boolean) {
            mainHandler.post {
                whisperIndicator?.visibility =
                    if (active) View.VISIBLE else View.GONE
            }
        }
    }

    /** v0.9.7: status while Shenava's offline final pass runs. */
    private fun handleHybridProcessing(processing: Boolean) {
        hybridProcessing = processing // v0.9.14 (FIX A)
        if (processing) {
            voiceStatus?.text = "در حال پردازش نهایی شنوا…"
        } else if (voiceStatus?.text?.toString() == "در حال پردازش نهایی شنوا…") {
            voiceStatus?.text = "متن وارد شد ✅"
        }
        // v0.9.33: a replacement queued while listening gets
        // its chance now that the pass is over.
        if (!processing && !voiceListening) drainPendingReplacement()
        // v0.9.9: the Shenava pass is over (replacement, if any,
        // was delivered just before this) — an Enter-finalise
        // waiting on it can now send.
        if (!processing && enterFinalizePending && enterFinalizeHybridWait) {
            completeEnterFinalize()
        }
    }

    /**
     * v0.9.7 hybrid: swap the just-committed tinyasr final for
     * Shenava's better version of the same segment — guarded by
     * the edit epoch AND an exact match of the text before the
     * cursor, so anything the user touched is never overwritten.
     */
    /** Fold editor-normalised variants for the guard compare. */
    private fun foldForGuard(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(
                when (ch) {
                    '\u200C', '\u00A0' -> ' '
                    'ي' -> 'ی'
                    'ك' -> 'ک'
                    'ة' -> 'ه'
                    'ؤ' -> 'و'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun handleSegmentReplacement(text: String) {
        // v0.9.17 (ج): the guard outcome is logged on EVERY
        // finalisation path — including mic-stop, where these
        // early returns used to drop the replacement silently.
        // v0.9.33: stillListening / noBaseline no longer DROP
        // the replacement — it is queued and re-offered when
        // the baseline lands (handleFinal) or listening ends
        // (handleHybridProcessing). The epoch + exact-suffix
        // guard below still has the final say.
        if (text.isEmpty()) return
        if (voiceListening || lastFinalLen <= 0) {
            pendingReplacement = text
            pendingReplacementEpoch = editEpoch
            ErrLog.log(
                this, "hybrid",
                "hybrid-guard: queued=" +
                    if (voiceListening) "stillListening" else "noBaseline" +
                    " lastFinalLen=$lastFinalLen textLen=${text.length}"
            )
            return
        }
        if (editEpoch != epochAtFinal) {
            // v0.9.14 (FIX A): guard outcome is always logged —
            // a silent drop here was indistinguishable from the
            // pass never running.
            // v0.9.18: the two baseline=0 branches log distinct
            // reasons — epoch (a rebaseline raced the final)
            // vs text (the editor suffix itself diverged).
            ErrLog.log(
                this, "hybrid",
                "hybrid-guard: editorMatchesBaseline=0 reason=epoch baselineCleaned=1"
            )
            lastFinalLen = 0
            return
        }
        val ic = currentInputConnection ?: return
        val before = runCatching {
            ic.getTextBeforeCursor(lastFinalLen, 0)?.toString()
        }.getOrNull()
        // v0.9.27: some editors normalise what we committed
        // (ZWNJ↔space, Arabic ي/ك/ة forms) — a same-length
        // folded-equal suffix is still OUR text, so the Shenava
        // replacement stays applicable instead of being dropped
        // as a phantom user edit (07:10:23 in Armin's log:
        // hybrid replaced=1 upstream, guard reason=text,
        // enter-finalize replaced=0). A genuinely edited suffix
        // still fails both comparisons and is never overwritten.
        val foldedMatch = before != null && before.length == lastFinalLen &&
            foldForGuard(before) == foldForGuard(lastFinalText)
        if (before != lastFinalText && !foldedMatch) {
            // v0.9.16: the user hand-edited the dictated final
            // in place — mine the edit for the personal
            // dictionary before the baseline is dropped.
            PersonalDictionary.learnFromEdit(this, lastFinalText, before ?: "")
            // v0.9.27 diagnostics (lengths + first-diff only,
            // never raw dictated text): tells a null/short read
            // apart from a real edit in the next device log.
            val firstDiff = if (before == null) -1 else {
                var i = 0
                while (i < minOf(before.length, lastFinalText.length) &&
                    before[i] == lastFinalText[i]
                ) i++
                i
            }
            ErrLog.log(
                this, "hybrid",
                "hybrid-guard: editorMatchesBaseline=0 reason=text " +
                    "beforeLen=${before?.length ?: -1} baseLen=$lastFinalLen " +
                    "firstDiff=$firstDiff baselineCleaned=1"
            )
            lastFinalLen = 0 // user moved/typed — keep the tinyasr text
            return
        }
        if (before != lastFinalText) {
            ErrLog.log(
                this, "hybrid",
                "hybrid-guard: foldedMatch=1 (editor normalised our text)"
            )
        }
        ErrLog.log(
            this, "hybrid",
            "hybrid-guard: editorMatchesBaseline=1 baselineCleaned=1"
        )
        runCatching {
            ic.deleteSurroundingText(lastFinalLen, 0)
            ic.commitText(text, 1)
        }
        if (enterFinalizePending) enterFinalizeReplaced = true
        val keep = (sessionText.length - lastFinalLen).coerceAtLeast(0)
        sessionText.setLength(keep)
        sessionText.append(text)
        lastFinalText = text
        lastFinalLen = text.length
        voiceStatus?.text = "متن وارد شد ✅"
    }

    /**
     * v0.9.33: re-offer a queued replacement once its baseline
     * exists / listening ended. Dropped (with a log line) when
     * the user edited in between — the epoch moved — because
     * the queued text no longer describes the editor suffix.
     */
    private fun drainPendingReplacement() {
        val pending = pendingReplacement ?: return
        pendingReplacement = null
        if (pendingReplacementEpoch != editEpoch) {
            ErrLog.log(
                this, "hybrid",
                "hybrid-guard: queuedDropped=epochMoved"
            )
            return
        }
        ErrLog.log(this, "hybrid", "hybrid-guard: queuedApplied=1")
        handleSegmentReplacement(pending)
    }

    /**
     * v0.9.18: a segment-wise Shenava correction landed after
     * the final was committed and rewrote that segment. Swap
     * the committed text for the corrected form AND rebaseline
     * the replacement guard to it — but only while the editor
     * still holds the OLD baseline verbatim before the cursor
     * and no edit raced us. The pending Shenava final pass
     * then stays applicable instead of being dropped by the
     * exact-match guard (the 0.9.17 enter-finalize failures).
     */
    private fun handleGuardRebaseline(text: String) {
        if (text.isEmpty() || lastFinalLen <= 0 || text == lastFinalText) return
        if (editEpoch != epochAtFinal) return
        val ic = currentInputConnection ?: return
        val before = runCatching {
            ic.getTextBeforeCursor(lastFinalLen, 0)?.toString()
        }.getOrNull()
        if (before != lastFinalText) return // user touched it — never follow
        runCatching {
            ic.deleteSurroundingText(lastFinalLen, 0)
            ic.commitText(text, 1)
        }
        val keep = (sessionText.length - lastFinalLen).coerceAtLeast(0)
        sessionText.setLength(keep)
        sessionText.append(text)
        lastFinalText = text
        lastFinalLen = text.length
        ErrLog.log(this, "hybrid", "hybrid-guard: rebaselined=1")
    }

    /** v0.9: cloud polish runs upstream of commit — show it, and remember if it applied. */
    private var polishApplied = false

    // The latest live partial (== the editor's current composing
    // text). Kept so an unexpectedly dying session can preserve
    // it as real session text instead of losing it (v0.9.1).
    private var lastPartial = ""

    private fun handlePolishing(polishing: Boolean, applied: Boolean) {
        if (polishing) {
            voiceStatus?.text = "در حال پالایش ابری…"
        } else {
            polishApplied = applied
        }
    }

    private fun handlePartial(text: String) {
        // Drop stale partials (session over / being deleted).
        if (!acceptingResults || !voiceListening) return
        if (awaitingFreshBaseline) {
            // v0.9.3: after a user edit we restarted the segment.
            // Anything non-empty still belongs to the OLD segment
            // (it would resurrect the deleted text) — drop it. The
            // engine's empty partial marks the fresh baseline.
            if (text.isNotEmpty()) return
            awaitingFreshBaseline = false
            lastPartial = ""
            lastAppliedPartial = ""
            return
        }
        lastPartial = text
        // Record BEFORE applying: the onUpdateSelection that our
        // own setComposingText triggers must recognize itself.
        lastAppliedPartial = text
        runCatching { currentInputConnection?.setComposingText(text, 1) }
        // Live partial in the status line too — user SEES it working.
        if (text.isNotBlank()) voiceStatus?.text = text.take(90)
    }

    private fun handleFinal(text: String) {
        if (!acceptingResults) return // stale callback
        lastPartial = "" // the final supersedes the composing partial
        lastAppliedPartial = ""
        awaitingFreshBaseline = false
        voiceListening = false
        stopMicPulse()
        waveformView?.listening = false
        acceptingResults = false
        voiceGeneration++ // invalidate any stragglers from this session
        // v0.9.16: if the PREVIOUS final is still sitting right
        // before the cursor but no longer matches what we
        // committed, the user hand-edited it — learn the pair(s)
        // before the baseline is overwritten.
        if (lastFinalText.isNotEmpty() && lastFinalLen > 0) {
            val prev = runCatching {
                currentInputConnection?.getTextBeforeCursor(lastFinalLen, 0)?.toString()
            }.getOrNull()
            if (prev != null && prev.length == lastFinalLen && prev != lastFinalText) {
                PersonalDictionary.learnFromEdit(this, lastFinalText, prev)
            }
        }
        // Commit, and remember the text as part of THIS panel
        // session so «⌫ پاک‌کردن» can remove it word by word later.
        runCatching { currentInputConnection?.commitText(text, 1) }
        sessionText.append(text)
        // v0.9.7: hybrid replacement bookkeeping (see field docs).
        lastFinalText = text
        lastFinalLen = text.length
        epochAtFinal = editEpoch
        voiceMicButton?.text = "🎤"
        if (stopRequested) {
            // The user tapped the mic to stop: text is in place —
            // go straight back to the layout dictation started
            // from. No choices.
            stopRequested = false
            showView(layoutPanel())
        } else {
            // The engine ended on its own (endpoint / max length):
            // stay on the panel, ready to dictate again or delete.
            voiceStatus?.text = if (polishApplied) {
                "متن وارد شد ✅ (پالایش شد ✓)"
            } else {
                "متن وارد شد ✅"
            }
        }
        polishApplied = false
        // v0.9.33: a replacement that beat this final here
        // (cloud-polish race) applies now that the baseline
        // exists — before any enter-finalize send.
        drainPendingReplacement()
        // v0.9.9: a non-hybrid session is fully finalised by its
        // final; a hybrid session still owes the Shenava pass,
        // whose completion arrives via handleHybridProcessing.
        if (enterFinalizePending && !enterFinalizeHybridWait) {
            completeEnterFinalize()
        }
    }

    private fun handleError(message: String) {
        stopMicPulse()
        waveformView?.listening = false
        if (!acceptingResults) return // stale callback
        acceptingResults = false
        voiceListening = false
        // Preserve any live partial as committed session text
        // (exactly once — landInterrupted then finds none left).
        val p = lastPartial
        lastPartial = ""
        lastAppliedPartial = ""
        awaitingFreshBaseline = false
        runCatching { currentInputConnection?.finishComposingText() }
        if (p.isNotBlank()) sessionText.append(p)
        if (stopRequested) {
            // Stopped via the mic but recognition failed: nothing
            // to commit — still honor the tap and go back.
            stopRequested = false
            voiceMicButton?.text = "🎤"
            showView(layoutPanel())
            if (enterFinalizePending) completeEnterFinalize()
            return
        }
        // Unexpected death (v0.9.1): land in the recoverable state,
        // partial text preserved — never stuck on «در حال گوش‌دادن…».
        ErrLog.log(this, "ime", "voice error: $message")
        landInterrupted()
    }

    /**
     * Graceful landing after a session dies on its own (v0.9.1):
     * the live partial is finalized into the editor and counted
     * as session text (so ⌫ پاک‌کردن can still remove it), the mic returns
     * to its start state, and the status tells the user exactly
     * how to continue.
     */
    private fun landInterrupted() {
        voiceListening = false
        stopMicPulse()
        waveformView?.listening = false
        acceptingResults = false
        voiceGeneration++
        val p = lastPartial
        lastPartial = ""
        lastAppliedPartial = ""
        awaitingFreshBaseline = false
        runCatching { currentInputConnection?.finishComposingText() }
        if (p.isNotBlank()) sessionText.append(p)
        voiceMicButton?.text = "🎤"
        voiceStatus?.text = "قطع شد — برای ادامه روی میکروفون بزن"
        if (enterFinalizePending) completeEnterFinalize()
    }

    private fun handleState(state: SpeechEngine.State) {
        if (state == SpeechEngine.State.LISTENING) {
            voiceListening = true
            polishApplied = false
            waveformView?.listening = true
            startMicPulse()
            voiceStatus?.text = if (voiceHybridHint) {
                "برای نوشتن زنده، پک tinyasr را هم دانلود کنید"
            } else {
                "در حال گوش‌دادن…"
            }
            voiceMicButton?.text = "⏹"
            return
        }
        // Session-death via state callback (v0.9.1): the engine
        // left LISTENING without a final and without the user
        // asking to stop (e.g. it fell back to READY / ERROR /
        // UNAVAILABLE mid-dictation) — recover gracefully instead
        // of leaving the panel pretending to listen.
        if (voiceListening && !stopRequested) {
            ErrLog.log(this, "ime", "voice session died via state: $state")
            landInterrupted()
        }
    }

    /**
     * The mic is the voice panel's single control (v0.9.1).
     *
     * Idle → start listening. Listening → stop: the engine's final
     * result is committed by [handleFinal], which sees
     * [stopRequested] and returns to the text keyboard. The final
     * is ASYNC, so we never switch views here — a late transcript
     * must never pop into a field after we've left (the v0.4.1
     * race). Safety net: if the engine never calls back, unlock
     * the panel after 8 s so the user is never trapped on it.
     */
    private fun onVoiceMicPressed() {
        if (enterFinalizePending) return // an Enter-finalise owns the session
        if (voiceListening) {
            stopRequested = true
            acceptingResults = true // the pending final is still ours
            engine?.stopListening()
            stopMicPulse()
            waveformView?.listening = false
            voiceStatus?.text = "در حال پردازش…"
            val gen = voiceGeneration
            mainHandler.postDelayed({
                if (stopRequested && voiceGeneration == gen) {
                    stopRequested = false
                    acceptingResults = false
                    voiceListening = false
                    voiceGeneration++
                    lastAppliedPartial = ""
                    awaitingFreshBaseline = false
                    runCatching { currentInputConnection?.finishComposingText() }
                    voiceMicButton?.text = "🎤"
                    showView(layoutPanel())
                }
            }, 8_000)
            return
        }
        startListeningIfPossible()
    }

    /**
     * «⌫ پاک‌کردن»: SURGICAL word-wise deletion of this session's
     * dictated text — ONE call removes exactly ONE word TOTAL
     * (v0.9.2):
     *  - if there is live composing text, only ITS last word goes
     *    (trimmed via setComposingText);
     *  - otherwise only the last word committed during this panel
     *    visit ([sessionText]) goes.
     * Never both in one call. The committed path TRUSTS the
     * session-length tracker and deletes unconditionally (clamped
     * to the tracked length): v0.9.1's getTextBeforeCursor suffix
     * equality check silently turned deletes into no-ops whenever
     * the editor's text differed from our copy by a single char
     * («اصلا پاک نمی‌کنه»). The only no-op left is a genuinely
     * empty session. Every action is logged (sampled) to ErrLog.
     */
    private fun deleteSessionWord() {
        // 1) Composing (not-yet-committed) text first — one word.
        val comp = lastPartial
        if (comp.isNotEmpty()) {
            val n = trailingWordLength(comp)
            val rest = comp.dropLast(n)
            lastPartial = rest
            // Keep the re-baseline tracker in sync BEFORE touching
            // the editor: this edit is OURS, so the onUpdateSelection
            // it triggers must recognize the shortened composing
            // region as self-applied, not as an external edit.
            lastAppliedPartial = rest
            runCatching {
                val ic = currentInputConnection ?: return
                ic.setComposingText(rest, 1)
                if (rest.isEmpty()) ic.finishComposingText()
            }
            bsLog("voice-del", "voice-del composing -$n")
            // But the ENGINE still holds the deleted word in its
            // hypothesis — its next full-text partial would
            // resurrect it. So while a session is live, deleting
            // from the composing region also re-baselines: [rest]
            // is locked in as committed and the segment restarts.
            if (voiceListening) rebaseline(rest)
            if (rest.isEmpty() && sessionText.isEmpty()) {
                voiceStatus?.text = "پاک شد — دوباره بگو"
            }
            return
        }
        // 2) The session's last committed word — trust the tracker.
        val sessionLen = sessionText.length
        if (sessionLen == 0) {
            // v0.9.9 fallback: tracker empty but a session is live
            // (the hybrid refactor could leave it stale) — delete
            // from the EDITOR side, bounded by the text length
            // captured when the panel opened, so pre-panel text is
            // still untouchable. Then re-baseline so the engine
            // cannot resurrect the word in its next partial (the
            // hybrid audio buffer for the discarded segment is
            // dropped by restartSegment as well).
            if (voiceListening && voiceBaseTextLen >= 0) {
                val before = runCatching {
                    currentInputConnection?.getTextBeforeCursor(100_000, 0)?.toString()
                }.getOrNull()
                if (before != null) {
                    val avail = before.length - voiceBaseTextLen
                    if (avail > 0) {
                        val n = trailingWordLength(before).coerceAtMost(avail)
                        if (n > 0) {
                            runCatching {
                                currentInputConnection?.deleteSurroundingText(n, 0)
                            }
                            bsLog("voice-del", "voice-del fallback -$n")
                            rebaseline("")
                        }
                    }
                }
            }
            return
        }
        val n = trailingWordLength(sessionText.toString()).coerceAtMost(sessionLen)
        runCatching {
            val ic = currentInputConnection ?: return
            ic.deleteSurroundingText(n, 0)
            sessionText.delete(sessionLen - n, sessionLen)
        }
        bsLog("voice-del", "voice-del committed -$n")
        // v0.9.32: a manual delete is a dictation boundary even
        // for already-committed session text — bump the epoch so
        // no pending Shenava replacement can resurrect the word,
        // and restart the segment (coalesced while a fresh
        // baseline is already awaited, so hold-repeats don't
        // thrash the engine).
        if (voiceListening) markManualDeleteBoundary()
        if (sessionText.isEmpty()) voiceStatus?.text = "پاک شد — دوباره بگو"
    }

    /**
     * v0.9.32: manual word-delete boundary for committed text.
     * The deleted word must never come back: the edit epoch
     * invalidates any pending hybrid replacement, stale partials
     * are dropped until the engine's fresh-baseline empty
     * partial, and the segment restarts so new speech appends
     * after what remains. Coalesced: while already awaiting a
     * fresh baseline, hold-repeats only delete, they do not
     * restart the engine again.
     */
    private fun markManualDeleteBoundary() {
        editEpoch++
        if (awaitingFreshBaseline) return
        awaitingFreshBaseline = true
        lastPartial = ""
        lastAppliedPartial = ""
        rebaselining = true
        engine?.restartSegment()
        rebaselining = false
        ErrLog.log(this, "ime", "manual-delete boundary: epoch=$editEpoch")
    }

    /**
     * Shared re-baseline (v0.9.3 — "user edit = segment boundary").
     * [edited] is the composing region's CURRENT content, already
     * reflecting the user's intent: it is locked in as committed
     * text (finishComposingText), folded into the session tracker
     * (so the voice-delete clamp stays exact), and the engine
     * segment restarts — its next partials contain only
     * newly-spoken words, appended after the edited text. Deleted
     * words can never reappear: the new segment's hypothesis
     * simply doesn't contain them.
     */
    private fun rebaseline(edited: String) {
        editEpoch++
        ErrLog.log(this, "ime", "edit-rebaseline: epoch=$editEpoch editedLen=${edited.length}")
        runCatching { currentInputConnection?.finishComposingText() }
        if (edited.isNotEmpty()) sessionText.append(edited)
        lastPartial = ""
        lastAppliedPartial = ""
        awaitingFreshBaseline = true
        rebaselining = true
        engine?.restartSegment()
        rebaselining = false
        voiceStatus?.text = "✏️ ویرایش شد — ادامه بده…"
    }

    /**
     * Selection watcher for the resurrection bug (v0.9.3). The
     * system reports the composing region as [candidatesStart] ..
     * [candidatesEnd]. While dictating, OUR partials always leave
     * the cursor exactly at the composing end with a length equal
     * to [lastAppliedPartial] — any other shape means the USER
     * changed the region (deleted inside it, or moved the cursor
     * into its middle). That is a segment boundary: re-baseline.
     * Editors that never report a composing region simply never
     * trigger this (previous behavior).
     */
    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd
        )
        try {
            if (rebaselining) return
            if (!voiceListening || !acceptingResults) return
            if (candidatesStart < 0 || candidatesEnd < candidatesStart) return
            if (lastAppliedPartial.isEmpty()) return
            val compLen = candidatesEnd - candidatesStart
            val cursorAtEnd = newSelStart == newSelEnd && newSelEnd == candidatesEnd
            if (cursorAtEnd && compLen == lastAppliedPartial.length) return // our own partial
            // Diverged. Read the region's actual content when the
            // cursor sits at its end; otherwise (cursor moved into
            // the middle) fall back to the extracted text, and as a
            // last resort assume the deletion came off the end.
            var edited: String? = null
            val ic = currentInputConnection
            if (ic != null && cursorAtEnd && compLen > 0) {
                edited = runCatching {
                    ic.getTextBeforeCursor(compLen, 0)?.toString()
                }.getOrNull()
                if (edited == lastAppliedPartial) return // content matches after all
            }
            if (edited == null && ic != null) {
                edited = runCatching {
                    val ex = ic.getExtractedText(
                        android.view.inputmethod.ExtractedTextRequest(), 0
                    )
                    val full = ex?.text?.toString()
                    val start = candidatesStart - (ex?.startOffset ?: 0)
                    val end = candidatesEnd - (ex?.startOffset ?: 0)
                    if (full != null && start >= 0 && end in start..full.length) {
                        full.substring(start, end)
                    } else null
                }.getOrNull()
            }
            rebaseline(edited ?: lastAppliedPartial.take(compLen.coerceAtLeast(0)))
        } catch (e: Throwable) {
            ErrLog.log(this, "ime", "onUpdateSelection guard: $e")
        }
    }

    /**
     * Length of the trailing "word unit" of [s] — the shared
     * [WordDeletion] boundary rule (v0.9.32): one word plus its
     * trailing spaces and attached punctuation; ZWNJ joins
     * Persian word parts. Never more than one word.
     */
    private fun trailingWordLength(s: String): Int =
        WordDeletion.lengthBefore(s)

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

    /**
     * Manual-typing commit (v0.9.22 autocorrect lives here —
     * dictation never passes through this path). A space or
     * punctuation trigger first runs the typed word through
     * [LexiconCorrector.correct] — the SAME confident-only
     * pipeline with every guard (PROTECTED_FORMS, TECH_TERMS,
     * ZWNJ rule, ی/ه suffix guard, inflection guard) — and only
     * a confident change is applied, logged as
     * `autocorrect a→b` and armed for backspace-revert.
     */
    private fun commit(text: String) {
        val isTrigger = text.length == 1 &&
            (text[0] == ' ' || text[0] in ".,،؟!؛:")
        // v0.9.23: autocorrect is FA-ONLY. On the English layout
        // it never runs (the Persian lexicon mangled English
        // text); the skip is logged once per session so the
        // device log proves no autocorrect happened on EN.
        if (isTrigger && KbSettings.isAutocorrectEnabled(this) &&
            currentLayout == Layout.EN && !enAutocorrectSkipLogged
        ) {
            enAutocorrectSkipLogged = true
            ErrLog.log(
                this, "autocorrect",
                "autocorrect skipped: layout=EN"
            )
        }
        if (isTrigger && KbSettings.isAutocorrectEnabled(this) &&
            currentLayout == Layout.FA && !voiceListening
        ) {
            if (maybeAutocorrect(text)) {
                updateSuggestions()
                return
            }
        }
        lastAutocorrect = null
        runCatching { currentInputConnection?.commitText(text, 1) }
        updateSuggestions()
    }

    /** Returns true when the trigger was consumed by autocorrect. */
    private fun maybeAutocorrect(trigger: String): Boolean {
        // v0.9.23 belt & braces: never on EN, never on a word
        // containing Latin letters even on the FA layout.
        if (currentLayout != Layout.FA) return false
        return try {
            val word = currentTypedWord()
            if (word.any { it in 'a'..'z' || it in 'A'..'Z' }) return false
            if (word.length < 3 || word in sessionNoCorrect) return false
            if (!LexiconCorrector.isLoaded) {
                LexiconCorrector.preload(this)
                return false
            }
            val corrected = LexiconCorrector.correct(this, word)
            if (corrected == word || corrected.isBlank()) return false
            val ic = currentInputConnection ?: return false
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(corrected + trigger, 1)
            lastAutocorrect = AutocorrectMark(word, corrected, trigger)
            ErrLog.log(this, "autocorrect", "autocorrect $word→$corrected")
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Fallback keyboard ⌫: same one-word tap as everywhere. */
    private fun sendBackspace() = deletePrevWord("click", first = true)

    /**
     * v0.9.12 dedupe guard: a delete arriving <40 ms after the
     * previous one FROM A DIFFERENT PATH is a duplicate mechanism
     * firing (touch repeater + a stray click), not a fast user —
     * the repeater's own ticks are ≥65 ms apart, and genuine taps
     * are slower still. Skips are logged once per process so the
     * diagnostics show the guard actually caught something.
     */
    private fun bkspGuard(path: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (path != lastBkspPath && lastBkspAtMs > 0 &&
            now - lastBkspAtMs < 40
        ) {
            if (!bkspDedupeLogged) {
                bkspDedupeLogged = true
                ErrLog.log(this, "bksp", "bksp dedupe")
            }
            return false
        }
        lastBkspAtMs = now
        lastBkspPath = path
        return true
    }

    /**
     * v0.9.32 ⌫ (Armin: «کلمه کلمه پاک کنه وقتی می‌زنم روش،
     * وقتی نگه می‌دارم تندتر بشه، مثل جی‌بورد»): EVERY call —
     * tap or hold tick — removes exactly ONE word via the shared
     * [WordDeletion] boundary rule (attached punctuation goes
     * with its word; ZWNJ joins Persian parts; mid-word deletes
     * back to that word's start only). Never one char, never
     * the whole text. A selection deletes as itself.
     *
     * The first tap right after a typing autocorrect still
     * reverts that correction instead (v0.9.22 Gboard behaviour,
     * verified against the editor text so a stale mark can
     * never eat unrelated text) and the word joins
     * [sessionNoCorrect]; the next tap deletes it as a word.
     * Hold ticks never revert — they only delete words.
     */
    private fun deletePrevWord(path: String, first: Boolean) {
        if (!bkspGuard(path)) return
        if (first) {
            val mark = lastAutocorrect
            if (mark != null) {
                lastAutocorrect = null
                val reverted = runCatching {
                    val ic = currentInputConnection ?: return@runCatching false
                    val tail = mark.corrected + mark.trigger
                    val before = ic.getTextBeforeCursor(tail.length, 0)?.toString()
                    if (before != tail) return@runCatching false
                    ic.deleteSurroundingText(tail.length, 0)
                    ic.commitText(mark.original, 1)
                    true
                }.getOrDefault(false)
                if (reverted) {
                    sessionNoCorrect.add(mark.original)
                    ErrLog.log(
                        this, "autocorrect",
                        "autocorrect revert: ${mark.corrected}→${mark.original}"
                    )
                    updateSuggestions()
                    return
                }
            }
        }
        var deleted = 0
        runCatching {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
                deleted = selected.length
                return@runCatching
            }
            val before = ic.getTextBeforeCursor(4096, 0)?.toString().orEmpty()
            if (before.isEmpty()) return@runCatching
            // Mid-word cursor: a word char (or ZWNJ) right after
            // the cursor means only the partial word before it
            // goes — the separator before that word stays.
            val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
            val midWord = after.isNotEmpty() &&
                (after[0].isLetterOrDigit() || after[0] == '\u200C')
            val count = WordDeletion.lengthBefore(before, midWord)
            if (count > 0) {
                ic.deleteSurroundingText(count, 0)
                deleted = count
            }
        }
        if (deleted > 0) {
            bsLog("⌫", "wordDel -$deleted first=${if (first) 1 else 0}")
            // Manual delete = new dictation boundary: deleted
            // text must not resurrect via a pending replacement
            // or a stale partial.
            if (voiceListening) markManualDeleteBoundary()
        }
        lastAutocorrect = null
        updateSuggestions()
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
            // v0.9.3: a custom editor action (EditorInfo.actionId,
            // set by apps that define their own) outranks the
            // standard imeOptions action.
            if (ei != null && ei.actionId != 0 && ic.performEditorAction(ei.actionId)) {
                return true
            }
            // v0.9.3: multi-line editors (and NO_ENTER_ACTION ones)
            // treat Enter as a plain newline — never hijack it for
            // an editor action even if one is advertised.
            val multiLine = ei != null &&
                (ei.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
            if (!multiLine && ei != null && !noEnterAction &&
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

    /**
     * Smart Enter (since v0.1): editor action if defined, else
     * newline. v0.9.9: while a voice session is active, Enter
     * first FINALISES the session (Shenava's offline pass
     * included) and only then sends — Armin should not have to
     * tap mic-stop and send as two separate steps.
     */
    private fun sendEnter(panel: String = "letters") {
        // v0.9.12: EVERY Enter press is logged with its panel and
        // whether a dictation session is live — the «موقع ارسالم
        // پردازش انجام نمیشه» report was unverifiable without it.
        // v0.9.14 (FIX A): a Shenava pass still running for the
        // just-ended session also counts as active — Enter must
        // wait for it instead of sending the raw draft.
        val sessionActive = voiceListening || stopRequested || hybridProcessing
        ErrLog.log(
            this, "ime",
            "enter: panel=$panel " +
                "sessionActive=${if (sessionActive) 1 else 0}"
        )
        if (enterFinalizePending) return // locked until finalise completes
        if (sessionActive) {
            beginEnterFinalize()
            return
        }
        performSendAction()
    }

    /** v0.9.9: stop capture and arm the post-finalisation send. */
    private fun beginEnterFinalize() {
        val mode = engine?.effectiveMode() ?: SpeechMode.OFFLINE
        val packId = SpeechSettings.getActivePack(this)
        val isShenava = mode == SpeechMode.OFFLINE && packId == Packs.ID_SHENAVA
        enterFinalizePending = true
        enterFinalizeReplaced = false
        enterFinalizeRearmed = false
        enterFinalizeHybridWait = isShenava &&
            Packs.isReady(this, Packs.byId(Packs.ID_TINYASR))
        enterFinalizeEngine = when {
            mode == SpeechMode.ONLINE -> "online"
            isShenava && enterFinalizeHybridWait -> "shenava-hybrid"
            isShenava -> "shenava"
            packId == Packs.ID_TINYASR -> "tinyasr"
            else -> "offline"
        }
        stopRequested = true
        acceptingResults = true // the pending final is still ours
        voiceStatus?.text = if (isShenava) {
            "در حال پردازش نهایی شنوا…"
        } else {
            "در حال نهایی‌سازی…"
        }
        stopMicPulse()
        waveformView?.listening = false
        engine?.stopListening()
        // 6 s safety net: proceed with whatever text is committed
        // by then (e.g. a hybrid pass that never calls back).
        // v0.9.18: if the Shenava pass is still running at the
        // deadline, wait ONE more window instead of sending the
        // uncorrected draft — the 0.9.17 log's replaced=0
        // enter-finalises included sends that raced the pass.
        val seq = ++enterFinalizeSeq
        mainHandler.postDelayed({
            if (enterFinalizePending && enterFinalizeSeq == seq) {
                if (hybridProcessing && !enterFinalizeRearmed) {
                    enterFinalizeRearmed = true
                    ErrLog.log(this, "ime", "enter-finalize: waiting hybrid pass")
                    mainHandler.postDelayed({
                        if (enterFinalizePending && enterFinalizeSeq == seq) {
                            completeEnterFinalize()
                        }
                    }, 6_000)
                } else {
                    completeEnterFinalize()
                }
            }
        }, 6_000)
    }

    /** v0.9.9: final text is in place — send exactly once. */
    private fun completeEnterFinalize() {
        if (!enterFinalizePending) return
        enterFinalizePending = false
        stopRequested = false
        ErrLog.log(
            this, "ime",
            "enter-finalize: engine=$enterFinalizeEngine " +
                "replaced=${if (enterFinalizeReplaced) 1 else 0} sent=1"
        )
        if (shownView === voicePanelView) showView(layoutPanel())
        performSendAction()
    }

    // ------------------------------------------------------ view builders

    private fun keyboardRoot(alt: Boolean = false): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            // v0.9.13: the root's height is the COMPUTED BUDGET
            // (panelHeightPx), set explicitly — never MATCH_PARENT
            // again. v0.9.14: inside this known height the rows
            // get explicit arithmetic heights (registerPanelRows),
            // which makes them deterministic on every device.
            // v0.9.27: FrameLayout params with BOTTOM gravity
            // from birth — the root is bottom-anchored on its
            // FIRST frame in the input area, no top-frame jump.
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                panelHeightPx()
            ).apply { gravity = Gravity.BOTTOM }
            background = boardBackground(alt)
            // Uniform grid (v0.9.1; v0.9.7: tightened to 3dp for
            // the height budget): 3dp frame on top/sides, and every
            // row's own 3dp bottom margin supplies the gaps.
            setPadding(dp(3), dp(3), dp(3), 0)
        }

    /**
     * v0.9.13 — LatinIME's updateSoftInputWindowLayoutParameters(),
     * translated. Expand the SoftInputWindow to full height and
     * bottom-anchor its input area (MATCH_PARENT height in
     * non-fullscreen mode). NO edge-to-edge flags are touched and
     * decorFitsSystemWindows is left at its default: the framework
     * keeps the window above the navigation bar, so the bottom
     * row cannot be occluded by construction — no inset listener,
     * no dimen padding (the whole 0.9.10–0.9.12 approach, which
     * HyperOS starved of callbacks, is deleted). Idempotent and
     * fully guarded: a window hiccup must never crash the IME.
     */
    private fun updateSoftInputWindowLayoutParameters() {
        runCatching {
            val win = window?.window ?: return
            val attrs = win.attributes
            if (attrs.height != WindowManager.LayoutParams.MATCH_PARENT) {
                attrs.height = WindowManager.LayoutParams.MATCH_PARENT
                win.attributes = attrs
            }
            val inputArea = win.findViewById<View>(android.R.id.inputArea)
                ?: return
            val lp = inputArea.layoutParams ?: return
            val target = if (isFullscreenMode()) {
                ViewGroup.LayoutParams.WRAP_CONTENT
            } else {
                ViewGroup.LayoutParams.MATCH_PARENT
            }
            var changed = false
            if (lp.height != target) { lp.height = target; changed = true }
            if (lp is FrameLayout.LayoutParams &&
                lp.gravity != Gravity.BOTTOM
            ) {
                lp.gravity = Gravity.BOTTOM
                changed = true
            }
            if (changed) inputArea.layoutParams = lp
        }
    }

    /**
     * v0.9.13 — the keyboard height budget (FlorisBoard fractions,
     * LatinIME numbers): clamp(245dp, min 0.618 × displayWidth,
     * max 0.46 × displayHeight) from currentWindowMetrics, then a
     * safety clamp against the IME window's REAL visible display
     * frame on this device. 245dp ≈ LatinIME's 205.6dp keyboard
     * + its 40dp suggestion strip; SedaType's toolbar plays the
     * strip role and is INSIDE the budget. The rows inside split
     * it by explicit arithmetic heights (v0.9.14: toolbar 0.85,
     * digits 0.75, letters 1.0 each, bottom 1.05 shares).
     */
    private fun computeKeyboardHeightPx(): Int {
        val bounds = runCatching {
            getSystemService(WindowManager::class.java)
                ?.currentWindowMetrics?.bounds
        }.getOrNull()
        val w = bounds?.width() ?: resources.displayMetrics.widthPixels
        val h = bounds?.height() ?: resources.displayMetrics.heightPixels
        lastDisplayWPx = w
        lastDisplayHPx = h
        // v0.9.22: Samsung-class budget from the size setting
        // (کوچک 252 / متوسط 280 / بزرگ 315dp total). The old
        // fixed 245dp was LatinIME's FIVE-row height stretched
        // over SedaType's six rows — keys too small, mistaps.
        var budget = dp(KbSettings.getSize(this).heightDp)
        val minH = (0.618f * w).toInt()
        val maxH = (0.46f * h).toInt()
        if (maxH > 0) budget = minOf(budget, maxH)
        if (minH > 0) budget = maxOf(budget, minH)
        // Reality cross-check: never taller than the window's
        // own visible frame (system bars excluded by the API).
        val frameH = runCatching {
            val rect = Rect()
            window?.window?.decorView?.getWindowVisibleDisplayFrame(rect)
            rect.height()
        }.getOrDefault(0)
        lastVisibleFramePx = frameH
        if (frameH in 1 until budget) budget = frameH
        return budget.coerceAtLeast(dp(120))
    }

    /** The current panel height — computed on first use, then cached. */
    private fun panelHeightPx(): Int {
        if (keyboardHeightPx <= 0) {
            keyboardHeightPx = computeKeyboardHeightPx()
        }
        return keyboardHeightPx
    }

    /**
     * v0.9.13: pin a panel root to the computed height,
     * bottom-anchored inside the input area (the parent converts
     * the LayoutParams on attach, so gravity is only set when it
     * is a FrameLayout's). Width MATCH_PARENT, height EXPLICIT.
     */
    private fun applyRootGeometry(v: View) {
        runCatching {
            val lp = v.layoutParams ?: return
            val h = panelHeightPx()
            var changed = false
            if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                changed = true
            }
            if (lp.height != h) { lp.height = h; changed = true }
            if (lp is FrameLayout.LayoutParams &&
                lp.gravity != Gravity.BOTTOM
            ) {
                lp.gravity = Gravity.BOTTOM
                changed = true
            }
            if (changed) v.layoutParams = lp
        }
    }

    /** Re-apply the explicit geometry to every cached panel. */
    private fun applyAllPanelGeometry() {
        for (v in listOfNotNull(
            textKeyboardView, enKeyboardView, faSymbolsPanelView,
            enSymbolsPanelView, emojiPanelView, voicePanelView
        )) {
            applyRootGeometry(v)
            applyPanelRowHeights(v)
        }
        shownView?.let {
            applyRootGeometry(it)
            applyPanelRowHeights(it)
        }
    }

    /**
     * v0.9.14 (FIX C) — split [contentPx] by unit shares with an
     * EXACT total: every row but the last is floored from its
     * share, the last row absorbs the rounding remainder. This
     * replaces the 0.9.9–0.9.13 weight distribution (a weighted
     * LinearLayout measures against whatever height the parent
     * hands it — on HyperOS that measurement chain is exactly
     * what kept going wrong).
     */
    private fun arithmeticHeights(units: List<Float>, contentPx: Int): List<Int> {
        val total = units.sum()
        val out = IntArray(units.size)
        var used = 0
        for (i in units.indices) {
            if (i == units.lastIndex) {
                out[i] = (contentPx - used).coerceAtLeast(0)
            } else {
                out[i] = (contentPx * (units[i] / total)).toInt()
                used += out[i]
            }
        }
        return out.toList()
    }

    /**
     * v0.9.14 (FIX C): register a panel's rows for arithmetic
     * sizing and apply the current budget immediately.
     * [topPadPx]/[bottomPadPx] are the root's own vertical
     * padding; [marginPx] is each row's bottom margin — the
     * rows' heights are what remains of the budget after both.
     */
    private fun registerPanelRows(
        root: View,
        rows: List<View>,
        units: List<Float>,
        topPadPx: Int,
        bottomPadPx: Int,
        marginPx: Int
    ) {
        panelRows[root] = PanelRows(rows, units, topPadPx, bottomPadPx, marginPx)
        rows.lastOrNull()?.let { panelBottomRows[root] = it }
        applyPanelRowHeights(root)
    }

    /** Recompute one panel's row heights from the current budget. */
    private fun applyPanelRowHeights(root: View) {
        val pr = panelRows[root] ?: return
        runCatching {
            val content = panelHeightPx() - pr.topPadPx - pr.bottomPadPx -
                pr.rows.size * pr.marginPx
            val heights = arithmeticHeights(pr.units, content)
            for (i in pr.rows.indices) {
                val row = pr.rows[i]
                val lp = row.layoutParams as? LinearLayout.LayoutParams
                    ?: continue
                if (lp.height != heights[i] || lp.weight != 0f) {
                    lp.height = heights[i]
                    lp.weight = 0f
                    row.layoutParams = lp
                }
            }
        }
    }

    /**
     * v0.9.14 (FIX C): a row with an EXPLICIT pixel height
     * (assigned by applyPanelRowHeights from the panel's unit
     * shares). Keys inside keep MATCH_PARENT height, so they
     * fill the row exactly.
     */
    private fun fixedRow(rtl: Boolean = true): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            // v0.9.22 hitbox rule: NO bottom margin — the row's
            // full height is touchable; the visual gap is an
            // inset inside each key's background (keyBackground).
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }

    // v0.9.27: ONE pending coords listener at a time. The old
    // code added a fresh one-shot listener on EVERY
    // onStartInputView; focus churn stacked them up and they
    // all fired together while the root was detached/hidden,
    // logging rootTop=0 four times in one second (07:23:41 in
    // Armin's log) — getLocationOnScreen() of a detached view
    // is (0,0), which read as the keyboard jumping to the top
    // of the screen. Now: previous listener is dropped, a
    // detached/unpositioned root retries briefly instead of
    // logging zeros, and only real coordinates are logged.
    private var coordsListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var coordsRoot: View? = null

    private fun scheduleCoordsLog(root: View, attempt: Int = 0) {
        coordsListener?.let { old ->
            runCatching {
                coordsRoot?.viewTreeObserver?.removeOnGlobalLayoutListener(old)
            }
        }
        coordsRoot = root
        val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                runCatching {
                    root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                }
                if (coordsListener === this) coordsListener = null
                if (!logCoords(root) && attempt < 3 && shownView === root) {
                    mainHandler.postDelayed(
                        { if (shownView === root) scheduleCoordsLog(root, attempt + 1) },
                        250L
                    )
                }
            }
        }
        coordsListener = listener
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        // A detached root may never fire global-layout; nudge a
        // direct check shortly after attach would have happened.
        if (!root.isAttachedToWindow) {
            mainHandler.postDelayed({
                if (coordsListener === listener && root.isAttachedToWindow) {
                    runCatching {
                        root.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                    }
                    coordsListener = null
                    if (!logCoords(root) && attempt < 3 && shownView === root) {
                        scheduleCoordsLog(root, attempt + 1)
                    }
                }
            }, 250L)
        }
    }

    /**
     * v0.9.14 (FIX C): where the panel root and its bottom row
     * sit on screen. Returns false (logging nothing) when the
     * root is detached or not yet positioned — v0.9.27, so a
     * rootTop=0 artifact never reaches the log again.
     */
    private fun logCoords(root: View): Boolean {
        if (!root.isAttachedToWindow || root.height <= 0) return false
        return runCatching {
            val rootLoc = IntArray(2)
            root.getLocationOnScreen(rootLoc)
            if (rootLoc[1] <= 0 && lastDisplayHPx > root.height) {
                return@runCatching false
            }
            var brTop = -1
            var brBottom = -1
            panelBottomRows[root]?.let { br ->
                val brLoc = IntArray(2)
                br.getLocationOnScreen(brLoc)
                brTop = brLoc[1]
                brBottom = brLoc[1] + br.height
            }
            val rect = Rect()
            window?.window?.decorView?.getWindowVisibleDisplayFrame(rect)
            val density = resources.displayMetrics.density
            val rowHeightsDp = panelRows[root]?.rows
                ?.joinToString("/") { (it.height / density).toInt().toString() }
                ?: "-"
            ErrLog.log(
                this, "ime",
                "coords: rootTop=${rootLoc[1]} " +
                    "rootBottom=${rootLoc[1] + root.height} " +
                    "rootH=${root.height} rootHdp=${(root.height / density).toInt()} " +
                    "rowsDp=$rowHeightsDp size=${KbSettings.getSize(this).id} " +
                    "bottomRowTop=$brTop bottomRowBottom=$brBottom " +
                    "screenH=$lastDisplayHPx frameBottom=${rect.bottom} " +
                    "skin=gboardflat26 layout=gboard25 theme=${appliedTheme?.id} " +
                    "digits=" + KbSettings.getDigitsMode(this).id +
                    " digitsLatin=" + if (KbSettings.getDigitsMode(this)
                        .latinFor(currentLayout == Layout.EN)
                    ) "1" else "0"
            )
            true
        }.getOrDefault(false)
    }

    /**
     * v0.9.13 — LatinIME-style onComputeInsets: report the REAL
     * visible top, measured from the laid-out panel root, and
     * restrict the touchable region to the keyboard rect, so host
     * apps resize around the keyboard correctly and touches
     * above it pass through to the app underneath.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        runCatching {
            val v = shownView ?: return
            if (v.width <= 0 || v.height <= 0) return
            val loc = IntArray(2)
            v.getLocationInWindow(loc)
            val top = loc[1].coerceAtLeast(0)
            outInsets.contentTopInsets = top
            outInsets.visibleTopInsets = top
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(
                loc[0], top, loc[0] + v.width, top + v.height
            )
        }
    }

    /**
     * System navigation-bar height from the android dimen
     * (0 if absent). v0.9.13: DIAGNOSTIC CROSS-CHECK ONLY —
     * logged in `wininfo:`; it drives no padding anymore.
     */
    private fun systemNavBarHeightPx(): Int {
        val id = resources.getIdentifier(
            "navigation_bar_height", "dimen", "android"
        )
        return if (id > 0) {
            runCatching { resources.getDimensionPixelSize(id) }
                .getOrDefault(0)
        } else 0
    }

    // v0.9.14 (FIX C): the weight-based rowLayout() helper is
    // deleted — all rows are built with fixedRow() and sized
    // arithmetically from the budget (see registerPanelRows).

    private fun textKey(label: String): Button =
        keyButton(label, smallLabel = false, popup = true) { commit(label) }

    private fun iconKey(label: String, onClick: () -> Unit): Button =
        keyButton(
            label, smallLabel = false, special = true, flat = true,
            textSizeSp = TOOLBAR_ICON_SIZE_SP, onClick = onClick
        ).apply {
            // v0.9.24: mic/gear sit in a round glass chip.
            setTextColor(palette.accentText)
            background = glassChip()
        }

    private fun actionKey(
        label: String,
        smallLabel: Boolean = false,
        special: Boolean = false,
        accent: Boolean = false,
        alt: Boolean = false,
        textSizeSp: Float? = null,
        onClick: () -> Unit
    ): Button = keyButton(
        label, smallLabel, special, accent, flat = false, alt = alt,
        textSizeSp = textSizeSp, onClick = onClick
    )

    /**
     * A ⌫ key whose ONLY delete mechanism is [backspaceRepeater]
     * (v0.9.2). Built with a no-op click action and the repeater
     * attached immediately, so no construction path can leave a
     * second, click-based delete behind — the pre-0.9.2 sites
     * passed `{ sendBackspace() }` as the click action and relied
     * on attachTo nulling it out afterwards, one reordering away
     * from a double-delete.
     */
    private fun backspaceKey(special: Boolean = false, alt: Boolean = false): Button {
        val b = actionKey("⌫", special = special, alt = alt) {}
        backspaceRepeater.attachTo(b)
        return b
    }

    /**
     * One key face (v0.6; v0.9.7 polish): flat color, 7dp
     * corners (v0.9.11), plus a PRESSED state that shifts the colour —
     * darker on light faces, lighter on dark ones — so every tap
     * is visible. Aurora keys also carry the subtle 1dp glowing
     * brand-blue stroke (palette.stroke; transparent elsewhere).
     */
    private fun scaled(color: Int, f: Float): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) * f).toInt().coerceIn(0, 255),
        (Color.green(color) * f).toInt().coerceIn(0, 255),
        (Color.blue(color) * f).toInt().coerceIn(0, 255)
    )

    /** Blend [color] toward [toward] by [f] (0..1), keeping alpha. */
    private fun blend(color: Int, toward: Int, f: Float): Int = Color.argb(
        Color.alpha(color),
        (Color.red(color) + (Color.red(toward) - Color.red(color)) * f).toInt(),
        (Color.green(color) + (Color.green(toward) - Color.green(color)) * f).toInt(),
        (Color.blue(color) + (Color.blue(toward) - Color.blue(color)) * f).toInt()
    )

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun luminance(color: Int): Double =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) +
            0.114 * Color.blue(color)) / 255.0

    /**
     * v0.9.24 TipsTopNetwork skin — the board itself: a deep
     * brand-navy gradient with a soft accent halo glowing from
     * the top centre (the VPN app's hero-disc feel), cached as
     * one LayerDrawable per panel. Light theme stays clean:
     * near-white blue-tinted gradient, whisper of halo.
     */
    private fun boardBackground(alt: Boolean = false): LayerDrawable {
        // v0.9.26: flat board, Gboard-style. The radial halo arc
        // over the top of the board is gone; only a near-flat
        // vertical tint remains (light: very light grey).
        val base = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(palette.bgTop, if (alt) palette.altBackground else palette.bgBottom)
        )
        return LayerDrawable(arrayOf(base))
    }

    /** Round glass chip behind the top-bar mic / gear icons. */
    private fun glassChip(): InsetDrawable {
        // v0.9.26: flat chip — solid face, hairline edge only.
        val chip = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.key)
            setStroke(1, withAlpha(palette.stroke, 36))
        }
        return InsetDrawable(chip, dp(3), dp(3), dp(3), dp(3))
    }

    /** Glass pill behind a suggestion slot; centre = accent-tinted. */
    private fun suggestionPill(centre: Boolean): InsetDrawable {
        // v0.9.26: flat pill — solid tint, hairline edge.
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(if (centre) withAlpha(palette.accent, 30) else palette.key)
            setStroke(1, if (centre) withAlpha(palette.accent, 70) else withAlpha(palette.stroke, 36))
        }
        return InsetDrawable(pill, dp(3), dp(4), dp(3), dp(4))
    }

    /**
     * v0.9.26 FLAT key (user: «خیلی برآمده‌است، شبیه جی‌بورد
     * کن»): the raised keycap is gone — no glow rim, no darker
     * side-wall, no glass sheen. What remains is Gboard's own
     * recipe: an almost-flat solid face with a 1dp soft shadow
     * peeking out at the bottom edge. Built ONCE per panel
     * (panels are cached), touch area stays the full cell
     * (visual gap lives in the 2dp inset, see [insetFace]).
     * Pressed: face sits 1dp lower and the shadow fades, on
     * top of the colour shift — the tap stays unmistakable.
     * [glowColor] is kept in the signature for callers but no
     * longer drawn.
     */
    private fun keycap(
        base: GradientDrawable, color: Int, pressed: Boolean,
        cornerDp: Int, glowColor: Int = palette.glow
    ): LayerDrawable {
        val dark = luminance(color) <= 0.55
        val shadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerDp).toFloat()
            setColor(Color.argb(
                when {
                    pressed -> if (dark) 18 else 8
                    dark -> 40
                    else -> 20
                }, 15, 23, 42
            ))
        }
        val layers = LayerDrawable(arrayOf(shadow, base))
        // Shadow peeks 1dp below the face; pressed, the face
        // drops onto it.
        layers.setLayerInset(0, dp(1), dp(1), dp(1), 0)
        layers.setLayerInset(1, 0, 0, 0, if (pressed) 0 else dp(1))
        return layers
    }

    private fun keyFace(color: Int, pressed: Boolean = false): LayerDrawable {
        val dark = luminance(color) <= 0.55
        val face = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            // v0.9.26: Gboard corner radius (was a pillowy 13dp).
            cornerRadius = dp(8).toFloat()
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            // Near-flat: a whisper of top light, no glass sheen.
            colors = intArrayOf(
                blend(color, Color.WHITE, if (dark) 0.05f else 0.0f),
                color,
                scaled(color, if (dark) 0.98f else 0.995f)
            )
            // Hairline edge only (1px, faint) — Gboard keys have
            // no visible blue border.
            setStroke(1, withAlpha(palette.stroke, 30))
        }
        return keycap(face, color, pressed, cornerDp = 8)
    }

    private fun shifted(color: Int): Int {
        val lum = luminance(color)
        val f = if (lum > 0.55) 0.88f else 1.18f // darken light faces, lighten dark ones
        return scaled(color, f)
    }

    /**
     * v0.9.22: the key FACE is inset 2dp inside the button, so
     * the visual Samsung gap survives while the touch area is
     * the full cell — bigger hitbox than the visible key, zero
     * dead space between keys.
     */
    private fun insetFace(face: Drawable): InsetDrawable =
        InsetDrawable(face, dp(2), dp(2), dp(2), dp(2))

    private fun keyBackground(color: Int): StateListDrawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_pressed),
            insetFace(keyFace(shifted(color), pressed = true))
        )
        addState(intArrayOf(), insetFace(keyFace(color)))
    }

    /**
     * v0.9.24 voice mic as the VPN app's connect disc: a big
     * glass disc inside a luminous ring with a soft halo.
     * Idle = brand blue; recording = green (the app's
     * connected/active colour, used nowhere else as decor).
     * Touch area (76dp) is unchanged.
     */
    private fun micDisc(active: Boolean): StateListDrawable {
        val ringColor = if (active) Color.parseColor("#22C55E") else palette.accent
        fun disc(pressed: Boolean): LayerDrawable {
            // v0.9.26: flat disc — no halo, hairline ring, solid
            // core. Idle brand blue; recording green.
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(1, withAlpha(ringColor, if (pressed) 140 else 90))
            }
            val core = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                val base = if (luminance(palette.background) > 0.55) {
                    Color.parseColor("#FFFFFF")
                } else {
                    Color.parseColor("#2A3854")
                }
                setColor(if (active) blend(base, ringColor, 0.16f) else base)
                setStroke(1, withAlpha(ringColor, 60))
            }
            val layers = LayerDrawable(arrayOf(ring, core))
            layers.setLayerInset(0, dp(3), dp(3), dp(3), dp(3))
            layers.setLayerInset(1, dp(6), dp(6), dp(6), dp(6))
            return layers
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), disc(true))
            addState(intArrayOf(), disc(false))
        }
    }

    /**
     * Accent face for Enter / mic (v0.9.24): brand gradient in
     * EVERY theme now, stronger glow than letter keys — Enter
     * and the mic are the keyboard's hero buttons, like the
     * VPN app's connect disc. The oval mic gets a halo + ring
     * around its gradient core; touch area is untouched.
     */
    private fun accentFace(oval: Boolean = false, pill: Boolean = false): StateListDrawable {
        // v0.9.26: flat brand-blue face (Gboard's solid blue
        // Enter circle) — no gradient sheen, no glow, no white
        // rim. Brand colour stays; pressed state darkens.
        fun face(shift: Boolean): GradientDrawable = GradientDrawable().apply {
            shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!oval) cornerRadius = (if (pill) dp(999) else dp(8)).toFloat()
            setColor(if (shift) shifted(palette.accent) else palette.accent)
        }
        if (oval) {
            fun micFace(pressed: Boolean): LayerDrawable {
                val ring = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(1, withAlpha(palette.accent, if (pressed) 110 else 60))
                }
                val layers = LayerDrawable(arrayOf(ring, face(pressed)))
                layers.setLayerInset(0, dp(4), dp(4), dp(4), dp(4))
                layers.setLayerInset(1, dp(7), dp(7), dp(7), dp(7))
                return layers
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), micFace(true))
                addState(intArrayOf(), micFace(false))
            }
        }
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                insetFace(keycap(face(true), shifted(palette.accent), true, if (pill) 999 else 8))
            )
            addState(
                intArrayOf(),
                insetFace(keycap(face(false), palette.accent, false, if (pill) 999 else 8))
            )
        }
    }

    /** v0.9.7: one soft tick per key press, honouring the Settings toggle + system haptics. */
    private fun keyHaptic(v: View) {
        if (!KbSettings.isHapticsEnabled(this)) return
        runCatching {
            v.performHapticFeedback(
                HapticFeedbackConstants.KEYBOARD_TAP,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
        }
    }

    // ------------------------------------------------ key popup preview (v0.9.7)

    private fun showKeyPopup(anchor: Button) {
        val ch = anchor.text?.toString().orEmpty()
        if (ch.isEmpty()) return
        runCatching {
            val label = keyPopupLabel ?: TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 22f
                includeFontPadding = false
                setPadding(dp(4), dp(2), dp(4), dp(6))
            }.also { keyPopupLabel = it }
            label.text = ch
            label.setTextColor(palette.onSurface)
            label.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(palette.key)
                setStroke(1, withAlpha(palette.stroke, 36))
            }
            val w = maxOf(anchor.width, dp(40))
            val h = maxOf(anchor.height, dp(44))
            val popup = keyPopup ?: PopupWindow(label, w, h).also { keyPopup = it }
            popup.width = w; popup.height = h
            popup.isClippingEnabled = false
            mainHandler.removeCallbacks(popupDismiss)
            if (popup.isShowing) popup.dismiss()
            popup.showAsDropDown(anchor, (anchor.width - w) / 2, -(anchor.height + h + dp(2)))
            mainHandler.postDelayed(popupDismiss, 110)
        }
    }

    private fun dismissKeyPopup() {
        runCatching { if (keyPopup?.isShowing == true) keyPopup?.dismiss() }
    }

    // ------------------------------------------------ mic glow pulse (v0.9.7)

    private fun startMicPulse() {
        val mic = voiceMicButton ?: return
        // v0.9.24: recording = green disc ring (app's connected
        // state colour); idle returns to brand blue in stop.
        mic.background = micDisc(active = true)
        micPulse?.cancel()
        micPulse = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                mic.scaleX = 1f + 0.05f * t
                mic.scaleY = 1f + 0.05f * t
                mic.alpha = 0.92f + 0.08f * t
            }
            start()
        }
    }

    private fun stopMicPulse() {
        voiceMicButton?.background = micDisc(active = false)
        micPulse?.cancel()
        micPulse = null
        voiceMicButton?.let { it.scaleX = 1f; it.scaleY = 1f; it.alpha = 1f }
    }

    private fun keyButton(
        label: String,
        smallLabel: Boolean,
        special: Boolean = false,
        accent: Boolean = false,
        flat: Boolean = false,
        alt: Boolean = false,
        textSizeSp: Float? = null,
        popup: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        // v0.9.1: one consistent label scale — 17sp letters/symbols,
        // 15sp digits, 20sp toolbar icons/emoji, 12sp only for the
        // long «نیم‌فاصله» word key. Explicit size wins when given.
        textSize = textSizeSp ?: if (smallLabel) 12f else 17f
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
        elevation = 0f // v0.9.26 flat: depth is a 1dp drawn shadow only
        setPadding(dp(2), 0, dp(2), 0)
        setTextColor(
            when {
                accent -> Color.WHITE
                else -> palette.onSurface
            }
        )
        background = when {
            accent -> accentFace()
            flat -> null // toolbar icons sit directly on the surface
            alt -> keyBackground(palette.altKey)
            special -> keyBackground(palette.specialKey)
            else -> keyBackground(palette.key)
        }
        setOnClickListener { v ->
            keyHaptic(v)
            onClick()
        }
        // v0.9.7 popup preview: character keys only, shown on
        // ACTION_DOWN and dismissed ~110 ms later. Returning
        // false keeps the normal click flow untouched.
        if (popup) {
            setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN) showKeyPopup(v as Button)
                false
            }
        }
    }

    /** Adds a view to a row with a weight; row height comes from the row itself. */
    private fun LinearLayout.addView(child: View, weight: Float) {
        // v0.9.22: zero cell margins — every key's touch area is
        // its full cell, so a touch near a border lands on the
        // nearest key, never in a dead gap (Samsung feel).
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight)
        addView(child, lp)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        // One UI geometry (one_ui_2), v0.9.7 grid: letter rows
        // 40dp, digit row 32dp, bottom/utility rows 44dp, toolbar
        // 40dp, 3dp gaps everywhere, 10dp key radius, one
        // elevation for all keys.
        // v0.9.7 P0 height budget: the v0.9.6 stack (48 toolbar +
        // 36 digits + 4×44 letters + 48 bottom + 4dp gaps = 340dp)
        // exceeded the IME window on the user's Redmi/HyperOS and
        // the WHOLE BOTTOM ROW was clipped out of view — no space,
        // no 🌐, no Enter. New stack: 40 + 32 + 4×40 + 44 = 276dp
        // of rows + 7×3dp gaps + 3dp top padding = 300dp total.
        const val KEY_HEIGHT_DP = 40
        const val NUMBER_ROW_HEIGHT_DP = 32
        const val TOOLBAR_HEIGHT_DP = 40
        const val BOTTOM_ROW_HEIGHT_DP = 44
        const val DIGIT_TEXT_SIZE_SP = 18f
        const val TOOLBAR_ICON_SIZE_SP = 20f
        const val EMOJI_TEXT_SIZE_SP = 20f
        const val SPACE_LABEL = "فارسی"
        // v0.9.3 EN layout
        const val EN_SPACE_LABEL = "English"
        const val DOUBLE_TAP_MS = 400L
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
    val accent: Int,
    // v0.9.7: key stroke and the accent gradient's end colour.
    val stroke: Int = Color.TRANSPARENT,
    val accentEnd: Int = accent,
    // v0.9.24 TipsTopNetwork skin tokens: board gradient, halo,
    // key glow rim, readable accent text, corner-hint colour.
    val bgTop: Int = background,
    val bgBottom: Int = background,
    val boardGlow: Int = Color.TRANSPARENT,
    val glow: Int = Color.TRANSPARENT,
    val accentText: Int = accent,
    val hint: Int = statusText
) {
    companion object {
        /**
         * «روشن» — clean light glass (v0.9.24): near-white
         * blue-tinted board, white glass keys, whisper-blue
         * glow; readability first, effect second.
         */
        // v0.9.35 UI skill light tokens: bg #F6F8FB, surface
        // #FFFFFF, text #0E1A2B, muted #5B718C, accent #2196F3.
        val Light = GboardPalette(
            background = Color.parseColor("#F6F8FB"),
            key = Color.parseColor("#FFFFFFFF"),
            keyBorder = Color.parseColor("#140E1A2B"),
            specialKey = Color.parseColor("#E8EEF7"),
            altBackground = Color.parseColor("#F6F8FB"),
            altKey = Color.parseColor("#E8EEF7"),
            onSurface = Color.parseColor("#0E1A2B"),
            statusText = Color.parseColor("#5B718C"),
            accent = Color.parseColor("#2196F3"),
            stroke = Color.parseColor("#332196F3"),
            accentEnd = Color.parseColor("#29A8F5"),
            bgTop = Color.parseColor("#F6F8FB"),
            bgBottom = Color.parseColor("#F6F8FB"),
            boardGlow = Color.TRANSPARENT,
            glow = Color.TRANSPARENT,
            accentText = Color.parseColor("#1565C0"),
            hint = Color.parseColor("#8296AE")
        )
        // v0.9.35 UI skill dark tokens: bg #0B1220, surface
        // #131C2E solid, text #E8EEF7, muted #8CA3BF.
        val Dark = GboardPalette(
            background = Color.parseColor("#0B1220"),
            key = Color.parseColor("#131C2E"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#CC0F1726"),
            altBackground = Color.parseColor("#0B1220"),
            altKey = Color.parseColor("#E61A2638"),
            onSurface = Color.parseColor("#E8EEF7"),
            statusText = Color.parseColor("#8CA3BF"),
            accent = Color.parseColor("#2196F3"),
            stroke = Color.parseColor("#402196F3"),
            accentEnd = Color.parseColor("#00C2F3"),
            bgTop = Color.parseColor("#101B30"),
            bgBottom = Color.parseColor("#0B1220"),
            boardGlow = Color.TRANSPARENT,
            glow = Color.TRANSPARENT,
            accentText = Color.parseColor("#64B5F6"),
            hint = Color.parseColor("#6E87A8")
        )
        /**
         * «تیره AMOLED» (v0.9.24): brand dark #0B1220 melting
         * into true black, glass surface keys (#131C2E) with a
         * luminous blue rim — the VPN app's dark tokens.
         */
        val Amoled = GboardPalette(
            background = Color.parseColor("#000000"),
            key = Color.parseColor("#D9131C2E"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#CC0F1726"),
            altBackground = Color.parseColor("#05080F"),
            altKey = Color.parseColor("#E61A2638"),
            onSurface = Color.parseColor("#E8EEF7"),
            statusText = Color.parseColor("#8CA3BF"),
            accent = Color.parseColor("#2196F3"),
            stroke = Color.parseColor("#382196F3"),
            accentEnd = Color.parseColor("#00C2F3"),
            bgTop = Color.parseColor("#0B1220"),
            bgBottom = Color.parseColor("#000000"),
            boardGlow = Color.TRANSPARENT,
            glow = Color.TRANSPARENT,
            accentText = Color.parseColor("#64B5F6"),
            hint = Color.parseColor("#6E87A8")
        )
        /**
         * «شفق قطبی» Aurora (v0.9.24) — full TipsTopNetwork:
         * deep brand navy, translucent glass-navy keys, strong
         * blue glow rims, blue→cyan hero gradient.
         */
        val Aurora = GboardPalette(
            background = Color.parseColor("#0B1220"),
            key = Color.parseColor("#CC1B3358"),
            keyBorder = Color.TRANSPARENT,
            specialKey = Color.parseColor("#B3142A4A"),
            altBackground = Color.parseColor("#0D1E3D"),
            altKey = Color.parseColor("#CC1E3A63"),
            onSurface = Color.parseColor("#EAF2FF"),
            statusText = Color.parseColor("#A9C6E8"),
            accent = Color.parseColor("#2196F3"),
            stroke = Color.parseColor("#402196F3"),
            accentEnd = Color.parseColor("#00DAF3"),
            bgTop = Color.parseColor("#10254D"),
            bgBottom = Color.parseColor("#0B1220"),
            boardGlow = Color.TRANSPARENT,
            glow = Color.TRANSPARENT,
            accentText = Color.parseColor("#7FD4FF"),
            hint = Color.parseColor("#84AEDD")
        )
    }
}
