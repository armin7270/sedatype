package ir.tipstopnetwork.sedatype.ime

import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * Gboard-style hold-to-delete controller (v0.8, revised v0.9.1).
 *
 * A plain tap deletes exactly once. Holding escalates through
 * PROGRESSIVE stages only — like Gboard:
 *  - t = 0: one char delete immediately (the tap itself),
 *  - t ≥ 350 ms: char delete repeats every 55 ms,
 *  - t ≥ 1.2 s: each tick deletes a whole WORD (90 ms ticks),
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
 * leftover click.
 */
class BackspaceRepeater(
    private val handler: Handler,
    private val onDeleteChar: () -> Unit,
    private val onDeleteWord: () -> Unit
) {

    private var downAtMs = 0L
    @Volatile private var active = false

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val elapsed = SystemClock.elapsedRealtime() - downAtMs
            if (elapsed >= WORD_STAGE_MS) {
                onDeleteWord()
                handler.postDelayed(this, WORD_TICK_MS)
            } else {
                onDeleteChar()
                handler.postDelayed(this, CHAR_TICK_MS)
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
        downAtMs = SystemClock.elapsedRealtime()
        onDeleteChar()
        handler.postDelayed(tick, INITIAL_DELAY_MS)
    }

    fun stop() {
        active = false
        handler.removeCallbacks(tick)
    }

    companion object {
        const val INITIAL_DELAY_MS = 350L
        const val CHAR_TICK_MS = 55L
        const val WORD_STAGE_MS = 1200L
        const val WORD_TICK_MS = 90L
    }
}
