package com.hayeco.flipspaces.pcscreen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View

/**
 * Full-window non-clickable radial progress ring drawn directly at the pinch/hold point during
 * the `0.8s` right-click hold gesture. Stays invisible during the first `280 ms` so quick taps,
 * Android XR air-pinch clicks, and drag starts never flash the ring.
 */
internal class PcScreenRightClickRingView(context: Context) : View(context) {
    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(RING_STROKE_DP)
        color = 0x880B1120.toInt()
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(RING_STROKE_DP)
        strokeCap = Paint.Cap.ROUND
        color = 0xFF38BDF8.toInt()
    }
    private val armedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(RING_STROKE_DP + 0.5f)
        color = 0xFFF59E0B.toInt()
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(RING_STROKE_DP + 5f)
        color = 0x40F59E0B
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFEF3C7.toInt()
    }
    private val arcRect = RectF()

    private var active = false
    private var armed = false
    private var centerX = 0f
    private var centerY = 0f
    private var startMs = 0L
    private var durationMs = PcScreenLongPress.HOLD_MS

    private val tickRunnable = Runnable {
        if (!active) return@Runnable
        invalidate()
        if (!armed) scheduleNextTick()
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun updateState(active: Boolean, armed: Boolean, x: Float, y: Float, durationMs: Long) {
        removeCallbacks(tickRunnable)
        if (!active) {
            clear()
            return
        }
        val wasActive = this.active
        this.active = true
        this.armed = armed
        this.centerX = x
        this.centerY = y
        this.durationMs = durationMs.coerceAtLeast(REVEAL_DELAY_MS + 1L)
        if (!wasActive || (!armed && startMs == 0L)) {
            startMs = SystemClock.uptimeMillis()
        }
        visibility = VISIBLE
        if (armed) {
            invalidate()
        } else {
            scheduleNextTick()
            invalidate()
        }
    }

    fun clear() {
        removeCallbacks(tickRunnable)
        active = false
        armed = false
        startMs = 0L
        visibility = GONE
        invalidate()
    }

    private fun scheduleNextTick() {
        removeCallbacks(tickRunnable)
        val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
        if (elapsed < REVEAL_DELAY_MS) {
            postDelayed(tickRunnable, REVEAL_DELAY_MS - elapsed)
        } else if (elapsed < durationMs) {
            postOnAnimation(tickRunnable)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!active || width <= 0 || height <= 0 || !centerX.isFinite() || !centerY.isFinite()) return
        val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
        val progress = computeProgress(elapsed, durationMs, armed)
        if (!armed && progress <= 0f) return

        val stroke = dp(RING_STROKE_DP)
        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke
        armedPaint.strokeWidth = dp(RING_STROKE_DP + 0.5f)
        haloPaint.strokeWidth = dp(RING_STROKE_DP + 5f)
        val radius = dp(RING_DIAMETER_DP) * 0.5f
        val margin = radius + dp(RING_STROKE_DP + 4f)
        val cx = centerX.coerceIn(margin, (width - margin).coerceAtLeast(margin))
        val cy = centerY.coerceIn(margin, (height - margin).coerceAtLeast(margin))
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        if (armed) {
            canvas.drawCircle(cx, cy, radius, haloPaint)
            canvas.drawCircle(cx, cy, radius, armedPaint)
            canvas.drawCircle(cx, cy, dp(3.5f), dotPaint)
        } else {
            canvas.drawCircle(cx, cy, radius, trackPaint)
            canvas.drawArc(arcRect, -90f, progress * 360f, false, progressPaint)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        super.onDetachedFromWindow()
    }

    companion object {
        internal const val REVEAL_DELAY_MS = 280L
        internal const val RING_DIAMETER_DP = 44f
        internal const val RING_STROKE_DP = 3.5f

        /** Pure JVM-testable radial sweep progress (`0f` before reveal delay, `0f..1f` sweep, `1f` once armed). */
        internal fun computeProgress(
            elapsedMs: Long,
            durationMs: Long,
            armed: Boolean,
            revealDelayMs: Long = REVEAL_DELAY_MS,
        ): Float {
            if (armed) return 1f
            if (elapsedMs < revealDelayMs || durationMs <= revealDelayMs) return 0f
            return ((elapsedMs - revealDelayMs).toFloat() / (durationMs - revealDelayMs).toFloat()).coerceIn(0f, 1f)
        }
    }
}
