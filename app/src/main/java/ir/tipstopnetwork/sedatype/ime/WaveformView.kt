package ir.tipstopnetwork.sedatype.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/**
 * Waveform bars for the One UI voice panel (v0.6, from one_ui_5).
 *
 * Nine rounded bars in the design's height pattern. While
 * [listening] is true they pulse (scaleY 0.35 → 1, ~1.1 s period,
 * staggered phase per bar, mirroring the design's CSS wavePulse);
 * otherwise they rest at the low scale. Deliberately cheap: nine
 * round-rects redrawn on the animation frame clock only while
 * listening — no threads, no allocations in onDraw.
 */
class WaveformView(context: Context, barColor: Int) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = barColor
        style = Paint.Style.FILL
    }

    // Bar heights as fractions of the view height (design: 16/28/20/
    // 32/24/32/16/28/20 dp inside a 32dp strip).
    private val baseHeights =
        floatArrayOf(0.5f, 0.875f, 0.625f, 1f, 0.75f, 1f, 0.5f, 0.875f, 0.625f)

    @Volatile
    var listening: Boolean = false
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation() else invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val barW = 4 * density
        val gap = 6 * density
        val n = baseHeights.size
        val totalW = n * barW + (n - 1) * gap
        var x = (width - totalW) / 2f
        val midY = height / 2f
        val t = SystemClock.elapsedRealtime()
        for (i in 0 until n) {
            var scale = REST_SCALE
            if (listening) {
                // 1.1 s cycle, phase-staggered per bar.
                val phase = (t % PERIOD_MS) / PERIOD_MS.toDouble() * 2.0 * Math.PI - i * 0.9
                scale = REST_SCALE + (1f - REST_SCALE) * (0.5 + 0.5 * sin(phase)).toFloat()
            }
            val h = height * baseHeights[i] * scale
            val r = barW / 2f
            canvas.drawRoundRect(x, midY - h / 2, x + barW, midY + h / 2, r, r, paint)
            x += barW + gap
        }
        if (listening) postInvalidateOnAnimation()
    }

    private companion object {
        const val PERIOD_MS = 1100L
        const val REST_SCALE = 0.35f
    }
}
