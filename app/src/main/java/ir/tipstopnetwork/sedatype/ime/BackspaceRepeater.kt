package ir.tipstopnetwork.sedatype.ime

import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * Gboard-style hold-to-delete controller for the ⌫ key (v0.8).
 *
 * A plain tap deletes once. Holding escalates through stages:
 *  - t = 0: one char delete immediately (the tap itself),
 *  - t ≥ 350 ms: char delete repeats every 55 ms,
 *  - t ≥ 1.2 s: each tick deletes a whole WORD (90 ms ticks),
 *  - t ≥ 3.5 s: the ENTIRE editor content is deleted at once
 *    and repeating stops (nothing left to delete).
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
    private val onDeleteWord: () -> Unit,
    private val onDeleteAll: () -> Unit
) {

    private var downAtMs = 0L
    @Volatile private var active = false

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val elapsed = SystemClock.elapsedRealtime() - downAtMs
            when {
                elapsed >= DELETE_ALL_MS -> {
                    active = false
                    onDeleteAll()
                }
                elapsed >= WORD_STAGE_MS -> {
                    onDeleteWord()
                    handler.postDelayed(this, WORD_TICK_MS)
                }
                else -> {
                    onDeleteChar()
                    handler.postDelayed(this, CHAR_TICK_MS)
                }
            }
        }
    }

    /** Wire this repeater to a ⌫ button (removes its click listener). */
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
        const val DELETE_ALL_MS = 3500L
    }
}
