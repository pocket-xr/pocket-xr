package com.hayeco.flipspaces.core.pointer

import kotlin.math.abs

/**
 * Test build neckband5 (#273, a VITURE Neckband Pro in SpaceWalker mode): the Neckband Remote phone app sends finger
 * touches straight to the glasses' display, where the Space's own window dropped them, so nothing in the Space could be
 * used. One finger on the Space's window now drives the Space's pointer as a mouse would: a move moves it by the finger's
 * motion, a short tap with little motion clicks, and a hold past [holdMs] before moving drags with the button down.
 */
class TouchAsMouse(
    private val tapSlopPx: Float = 24f,
    private val tapMaxMs: Long = 350L,
    private val holdMs: Long = 500L,
) {
    private var downAt = -1L
    private var lastX = 0f
    private var lastY = 0f
    private var travel = 0f
    private var dragging = false

    /** True while a finger is down. */
    val down: Boolean get() = downAt >= 0

    fun onDown(x: Float, y: Float, timeMs: Long): List<MouseReport> {
        downAt = timeMs
        lastX = x
        lastY = y
        travel = 0f
        dragging = false
        return emptyList()
    }

    fun onMove(x: Float, y: Float, timeMs: Long): List<MouseReport> {
        if (downAt < 0) return emptyList()
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        if (dx == 0f && dy == 0f) return emptyList()
        travel += abs(dx) + abs(dy)
        val out = mutableListOf<MouseReport>()
        // A finger held still, then moved: a drag with the button held.
        if (!dragging && travel <= tapSlopPx + abs(dx) + abs(dy) && timeMs - downAt >= holdMs) {
            dragging = true
            out += MouseReport(buttons = PhysicalMouse.BUTTON_PRIMARY, timeMs = timeMs)
        }
        out += MouseReport(buttons = if (dragging) PhysicalMouse.BUTTON_PRIMARY else 0, dx = dx, dy = dy, timeMs = timeMs)
        return out
    }

    fun onUp(x: Float, y: Float, timeMs: Long): List<MouseReport> {
        if (downAt < 0) return emptyList()
        val out = onMove(x, y, timeMs).toMutableList()
        val tap = !dragging && travel <= tapSlopPx && timeMs - downAt <= tapMaxMs
        when {
            dragging -> out += MouseReport(buttons = 0, timeMs = timeMs)
            tap -> {
                out += MouseReport(buttons = PhysicalMouse.BUTTON_PRIMARY, timeMs = timeMs)
                out += MouseReport(buttons = 0, timeMs = timeMs)
            }
        }
        downAt = -1L
        dragging = false
        return out
    }

    /** The touch was taken away (ACTION_CANCEL): a held button is let go. */
    fun onCancel(timeMs: Long): List<MouseReport> {
        val held = dragging
        downAt = -1L
        dragging = false
        return if (held) listOf(MouseReport(buttons = 0, timeMs = timeMs)) else emptyList()
    }
}
