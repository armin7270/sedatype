package ir.tipstopnetwork.sedatype.ime

import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * Gboard-style hold-to-delete controller (v0.8, revised v0.9.1/0.9.2).
 *
 * A plain tap deletes exactly once. Holding escalates through
 * PROGRESSIVE stages only — like Gboard:
 *  - t = 0: one delete immediately (the tap itself),
 *  - t ≥ initialDelayMs: delete repeats every charTickMs,
 *  - t ≥ wordStageMs: each tick deletes a whole WORD (wordTickMs),
 *    and keeps deleting word-by-word for as long as held.
 *
 * There is deliberately NO delete-all stage: the user explicitly
 * rejected the old "hold 3.5 s → wipe everything" behaviour
 * (v0.9.1 — «با نگه‌داشتن کل متن پاک نشه، پله‌پله بره جلو»).
 * No tick ever deletes more than one word.
 *
 * Releasing, cancelling, or the view detaching stops everything.
 * Pure Handler scheduling on the main looper — no threads.
 *
 * Attaching REPLACES the view's click listener: the touch handler
 * consumes DOWN/UP itself, so a tap can never double-delete via a
 * leftover click. Nothing fires on ACTION_UP.
 *
 * v0.9.2: timings are constructor parameters so other delete
 * controls can repeat at their own pace — reusing a fast char-stage
 * tick for whole-WORD deletes made a single press eat two words and
 * a short hold eat a sentence («دوتا دوتا پاک می‌کنه»).
 * An optional [log] hook reports "down" and the first "stage=word"
 * transition of each press (the service samples these into ErrLog).
 *
 * v0.9.12: the defaults (the main ⌫ key's rhythm) are gentler
 * still — 400 ms before the first repeat, one char every 65 ms,
 * word stage only after 1.4 s of holding, one word every 110 ms —
 * after the user reported the 350/55/1200/90 rhythm still felt
 * too fast and deleted two-at-a-time while typing.
 */
class BackspaceRepeater(
    private val handler: Handler,
    private val onDeleteChar: () -> Unit,
    private val onDeleteWord: () -> Unit,
    private val initialDelayMs: Long = INITIAL_DELAY_MS,
    private val charTickMs: Long = CHAR_TICK_MS,
    private val wordStageMs: Long = WORD_STAGE_MS,
    private val wordTickMs: Long = WORD_TICK_MS,
    private val log: ((String) -> Unit)? = null
) {

    private var downAtMs = 0L
    @Volatile private var active = false
    private var wordStageLogged = false

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val elapsed = SystemClock.elapsedRealtime() - downAtMs
            if (elapsed >= wordStageMs) {
                if (!wordStageLogged) {
                    wordStageLogged = true
                    log?.invoke("stage=word")
                }
                onDeleteWord()
                handler.postDelayed(this, wordTickMs)
            } else {
                onDeleteChar()
                handler.postDelayed(this, charTickMs)
            }
        }
    }

    /** Wire this repeater to a delete button (removes its click listener). */
    fun attachTo(view: View) {
        view.setOnClickListener(null)
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    start()
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stop()
                    v.isPressed = false
                    true
                }
                else -> false
            }
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                stop()
            }
        })
    }

    private fun start() {
        stop()
        active = true
        wordStageLogged = false
        downAtMs = SystemClock.elapsedRealtime()
        log?.invoke("down")
        onDeleteChar()
        handler.postDelayed(tick, initialDelayMs)
    }

    fun stop() {
        active = false
        handler.removeCallbacks(tick)
    }

    companion object {
        const val INITIAL_DELAY_MS = 400L
        const val CHAR_TICK_MS = 65L
        const val WORD_STAGE_MS = 1400L
        const val WORD_TICK_MS = 110L
    }
}
