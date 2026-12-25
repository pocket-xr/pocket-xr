package com.hayeco.flipspaces.pcscreen

import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.hypot

/**
 * 0.8-second hold-to-right-click state machine for PC screens (touch and Android XR hand-ray pinch).
 *
 * Defers the initial left-button press until the user either lifts early (quick left click), moves past [slopPx]
 * (flushes left press and drags normally), or holds for [holdMs] (completes the radial progress ring, arms
 * right-click, and emits a right click on release). Hardware mice and secondary clicks bypass this entirely so
 * desktop mouse behavior is unchanged.
 */
internal class PcScreenLongPress(
    private val holdMs: Long = HOLD_MS,
    private val scheduleDelayed: ((Long, Runnable) -> Unit)? = null,
    private val cancelDelayed: ((Runnable) -> Unit)? = null,
    private val onArmed: ((Boolean) -> Unit)? = null,
    private val onVisual: ((active: Boolean, armed: Boolean, x: Float, y: Float, durationMs: Long) -> Unit)? = null,
    private val onPlaceCursor: (x: Int, y: Int, w: Int, h: Int) -> Unit,
    private val onButton: (action: Byte, button: Byte) -> Unit,
    private val pressAction: Byte,
    private val releaseAction: Byte,
    private val leftButton: Byte,
    private val rightButton: Byte,
) {
    @Volatile var slopPx: Float = DEFAULT_SLOP_PX

    data class DownPoint(
        val pointerId: Int,
        val viewX: Float,
        val viewY: Float,
        val picX: Int,
        val picY: Int,
        val picW: Int,
        val picH: Int,
        val downTimeMs: Long,
    )

    private var pending: DownPoint? = null
    private var token = 0
    private var pendingTask: Runnable? = null
    private var armed = false
    private var visualActive = false

    /** The button of a click that is down on the computer until [CLICK_HOLD_MS] is over, and the task that lifts it. */
    private var clickButton: Byte = 0
    private var clickLift: Runnable? = null

    /** A click is still held down on the computer: the pointer must not move now, or the click becomes a small drag. */
    val isClicking: Boolean
        get() = clickButton != 0.toByte()

    val isPending: Boolean
        get() = pending != null

    val pendingPointerId: Int
        get() = pending?.pointerId ?: MotionEvent.INVALID_POINTER_ID

    /**
     * Begins tracking a primary touch press. Does not emit a button press yet; wait for [onMove], [flushLeftDown],
     * [onUp], or [cancel].
     */
    fun onDown(point: DownPoint) {
        cancel()
        pending = point
        val scheduler = scheduleDelayed ?: return
        val currentToken = ++token
        visualActive = true
        onVisual?.invoke(true, false, point.viewX, point.viewY, holdMs)
        val task = Runnable {
            val cur = pending
            if (currentToken != token || cur == null) return@Runnable
            armed = true
            onArmed?.invoke(true)
            onVisual?.invoke(true, true, cur.viewX, cur.viewY, holdMs)
        }
        pendingTask = task
        scheduler(holdMs, task)
    }

    /**
     * Handles a move while a press is pending.
     * Returns true if the move stayed inside [slopPx] and was consumed; false if the user moved past [slopPx]
     * (after flushing the deferred left press at the original down point) or nothing is pending.
     */
    fun onMove(viewX: Float, viewY: Float): Boolean {
        val p = pending ?: return false
        val limit = if (armed) slopPx * POST_ARM_SLOP_MULTIPLIER else slopPx
        if (hypot(viewX - p.viewX, viewY - p.viewY) <= limit) return true
        flushLeftDown()
        return false
    }

    /** Flushes any pending press as a left-button press at its original down point (e.g., drag or extra finger). */
    fun flushLeftDown(): Boolean {
        val p = pending ?: return false
        cancelTimerAndVisual()
        pending = null
        onPlaceCursor(p.picX, p.picY, p.picW, p.picH)
        onButton(pressAction, leftButton)
        return true
    }

    /**
     * Handles release of the pending press.
     * Returns true if this helper handled the release (either dropped due to [canceled], emitted a right click,
     * or emitted a quick left click); false if nothing was pending.
     */
    fun onUp(eventTimeMs: Long, canceled: Boolean): Boolean {
        val p = pending ?: return false
        val triggerRightClick = !canceled && (
            armed || (scheduleDelayed == null && eventTimeMs - p.downTimeMs >= holdMs)
            )
        cancelTimerAndVisual()
        pending = null
        if (canceled) return true
        onPlaceCursor(p.picX, p.picY, p.picW, p.picH)
        click(if (triggerRightClick) rightButton else leftButton)
        return true
    }

    /**
     * Press now, release [CLICK_HOLD_MS] later: games and other programs that only look at the buttons once a frame
     * miss a press and release that arrive together. Without a scheduler both go at once.
     */
    private fun click(button: Byte) {
        finishClick()
        onButton(pressAction, button)
        val scheduler = scheduleDelayed
        if (scheduler == null) {
            onButton(releaseAction, button)
            return
        }
        clickButton = button
        val lift = Runnable { finishClick() }
        clickLift = lift
        scheduler(CLICK_HOLD_MS, lift)
    }

    /** Lifts a click's button now if it is still down: before the next press, and when the stream stops. */
    fun finishClick() {
        val button = clickButton
        if (button == 0.toByte()) return
        clickButton = 0
        clickLift?.let { cancelDelayed?.invoke(it) }
        clickLift = null
        onButton(releaseAction, button)
    }

    /** Drops a pending press if the pointer lifted as a secondary pointer before becoming active. */
    fun onPointerUp(pointerId: Int): Boolean {
        val p = pending ?: return false
        if (p.pointerId != pointerId) return false
        cancel()
        return true
    }

    /** Disarms any pending hold and hides the radial ring. Clicks nothing, but lifts a click still held down. */
    fun cancel() {
        finishClick()
        cancelTimerAndVisual()
        pending = null
    }

    private fun cancelTimerAndVisual() {
        token++
        val task = pendingTask
        pendingTask = null
        if (task != null) cancelDelayed?.invoke(task)
        if (visualActive) {
            visualActive = false
            onVisual?.invoke(false, false, 0f, 0f, 0L)
        }
        if (armed) {
            armed = false
            onArmed?.invoke(false)
        }
    }

    companion object {
        const val HOLD_MS = 800L

        /** How long a click's button stays down on the computer: several frames at 60 Hz, still a quick click. */
        const val CLICK_HOLD_MS = 80L
        const val DEFAULT_SLOP_PX = 28f
        const val XR_SLOP_DP = 32f
        const val POST_ARM_SLOP_MULTIPLIER = 2.5f

        /** Touch/pinch hold slop in pixels: wider on Android XR (`32 dp`) to absorb 3D hand-ray sway without delaying text selection. */
        fun defaultSlopPx(isAndroidXr: Boolean, density: Float, scaledTouchSlop: Int): Float {
            val base = if (isAndroidXr) XR_SLOP_DP * density else DEFAULT_SLOP_PX
            return maxOf(base, scaledTouchSlop * 2f)
        }

        private const val NON_PRIMARY_BUTTONS =
            MotionEvent.BUTTON_SECONDARY or
                MotionEvent.BUTTON_TERTIARY or
                MotionEvent.BUTTON_BACK or
                MotionEvent.BUTTON_FORWARD

        /** True when [event] comes from a real mouse/stylus or a non-primary button and should bypass hold-to-right-click. */
        fun shouldBypass(event: MotionEvent): Boolean {
            if ((event.buttonState and NON_PRIMARY_BUTTONS) != 0) return true
            if ((event.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE) return true
            var hasFingerTool = false
            for (i in 0 until event.pointerCount) {
                val tool = event.getToolType(i)
                if (tool == MotionEvent.TOOL_TYPE_MOUSE ||
                    tool == MotionEvent.TOOL_TYPE_STYLUS ||
                    tool == MotionEvent.TOOL_TYPE_ERASER
                ) {
                    return true
                }
                if (tool == MotionEvent.TOOL_TYPE_FINGER) hasFingerTool = true
            }
            val isMouseSource = (event.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
            val isTouchSource = (event.source and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN
            return !hasFingerTool && isMouseSource && !isTouchSource && event.buttonState != 0
        }
    }
}
