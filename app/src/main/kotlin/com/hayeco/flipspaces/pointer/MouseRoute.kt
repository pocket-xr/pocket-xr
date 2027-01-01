package com.hayeco.flipspaces.pointer

import android.os.Handler
import android.os.Looper
import com.hayeco.flipspaces.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewTreeObserver
import com.hayeco.flipspaces.core.pointer.MouseReport
import com.hayeco.flipspaces.core.pointer.PhysicalMouse
import com.hayeco.flipspaces.core.pointer.PointerSignal
import com.hayeco.flipspaces.spatial.SpaceSession

/**
 * A Bluetooth or USB mouse, on the phone or a Beam Pro, while the Space is up ([PhysicalMouse] maps it). Before this
 * nothing in the Space read a mouse: Android drew its own arrow on whichever display it was on, the Space's GL view
 * dropped its events, and on the phone a click on the trackpad's pad was taken as a finger's tap.
 *
 * Where the mouse's events land depends on the phone: on the display Android's arrow is on, so on the Space's window
 * (the glasses) or the trackpad's (the phone). Both feed this one route. A view [attach]ed here hides Android's arrow
 * over it and, while its window has focus, captures the pointer ([View.requestPointerCapture]), so the mouse's raw
 * motion comes to Pocket XR's pointer alone and Android's arrow never fights it or wanders off to another display.
 * Without focus (a window's app took it) the events still come uncaptured, with Android's relative motion.
 *
 * Main thread.
 */
object MouseRoute {
    private const val TAG = "FlipSpaces/Mouse"

    private val main = Handler(Looper.getMainLooper())
    private val mouse = PhysicalMouse()
    private var logged = false

    /** The views [attach]ed: the Space's GL view and the trackpad's key sink. */
    private val views = mutableListOf<java.lang.ref.WeakReference<View>>()

    private val wheelTick = object : Runnable {
        override fun run() {
            mouse.tick(android.os.SystemClock.uptimeMillis()).forEach(::submit)
            if (mouse.scrolling) main.postDelayed(this, mouse.wheelIdleMs)
        }
    }

    /** A mouse's event (captured or not); not one from a touchscreen, a stylus or a touchpad. */
    fun isMouse(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)

    /** Takes [event] into the Space's pointer when it is a mouse's and the Space is up; true when taken. */
    fun onMotion(event: MotionEvent): Boolean {
        if (!SpaceSession.routesToSpace || !isMouse(event)) return false
        val captured = event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
        // Captured, x and y are the motion; otherwise Android's relative axes carry it beside the arrow's place.
        val dx = if (captured) event.x else event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
        val dy = if (captured) event.y else event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
        val scroll = event.actionMasked == MotionEvent.ACTION_SCROLL
        val report = MouseReport(
            buttons = event.buttonState,
            dx = if (scroll) 0f else dx,
            dy = if (scroll) 0f else dy,
            wheelV = if (scroll) event.getAxisValue(MotionEvent.AXIS_VSCROLL) else 0f,
            wheelH = if (scroll) event.getAxisValue(MotionEvent.AXIS_HSCROLL) else 0f,
            timeMs = event.eventTime,
        )
        if (!logged) {
            logged = true
            Log.i(TAG, "a mouse reached the Space (${if (captured) "captured" else "not captured"}): it moves the Space's pointer")
        }
        used = true
        // A mouse connected after the window took focus: the first event it sends uncaptured asks for the capture.
        if (!captured) views.mapNotNull { it.get() }.forEach(::capture)
        mouse.speed = SpaceSession.padCursorSpeed
        val signals = mouse.report(report)
        // Set before the press reaches the Space, which reads it on its own thread as it takes the press.
        holding = mouse.pressed
        signals.forEach(::submit)
        if (mouse.scrolling) {
            main.removeCallbacks(wheelTick)
            main.postDelayed(wheelTick, mouse.wheelIdleMs)
        }
        return true
    }

    /** Test build neckband5 (#273): one finger on the Space's own window, as a mouse ([TouchAsMouse]). */
    private val touch = com.hayeco.flipspaces.core.pointer.TouchAsMouse()
    private val touchLogged = mutableSetOf<String>()
    private var touchLines = 0
    private const val MAX_TOUCH_LINES = 400

    /**
     * Test build neckband5 (#273, SpaceWalker mode on a VITURE neckband: the Neckband Remote app's finger touches reached
     * the Space's window on the glasses' display and were dropped). A touchscreen's finger there moves the Space's pointer
     * and a tap clicks. True when taken.
     */
    fun onSpaceTouch(event: MotionEvent, displayId: Int?, windowWidth: Int = 0, windowHeight: Int = 0): Boolean {
        if (!SpaceSession.routesToSpace || isMouse(event)) return false
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) && !event.isFromSource(InputDevice.SOURCE_TOUCHPAD)) return false
        val device = event.device?.name ?: "device ${event.deviceId}"
        if (touchLogged.size < 8 && touchLogged.add(device)) {
            Log.i(TAG, "a touch on the Space's own window (display $displayId, source 0x${Integer.toHexString(event.source)}, tool ${event.getToolType(0)}, from $device): it moves the Space's pointer, a tap clicks")
        }
        // Test build neckband6 (#273): every touch's down, up and cancel, to see which taps click (at most 400 lines a run).
        val action = event.actionMasked
        val logged = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        if (logged && touchLines <= MAX_TOUCH_LINES) touchLines++
        // Test build neckband7 (#273): a down first puts the pointer where the finger is ([WindowTouchAim]), so a tap clicks there.
        if (action == MotionEvent.ACTION_DOWN) aimAtTouch(event.x, event.y, windowWidth, windowHeight)?.let(::submit)
        val reports = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touch.onDown(event.x, event.y, event.eventTime)
            MotionEvent.ACTION_MOVE -> touch.onMove(event.x, event.y, event.eventTime)
            MotionEvent.ACTION_UP -> touch.onUp(event.x, event.y, event.eventTime)
            MotionEvent.ACTION_CANCEL -> touch.onCancel(event.eventTime)
            else -> emptyList()
        }
        if (logged && touchLines <= MAX_TOUCH_LINES) {
            val did = reports.joinToString(", ") { r -> if (r.dx != 0f || r.dy != 0f) "move" else if (r.buttons != 0) "press" else "let go" }.ifEmpty { "nothing" }
            Log.i(TAG, "Space window touch ${MotionEvent.actionToString(action)} at %.0f, %.0f on display $displayId from device ${event.deviceId}, %d ms after its down: %s".format(event.x, event.y, event.eventTime - event.downTime, did) +
                if (touchLines == MAX_TOUCH_LINES) " (no more of these lines this run)" else "")
        }
        if (reports.isEmpty()) return true
        // Not [used]: a finger is no mouse, so the hands are not set aside for it.
        mouse.speed = SpaceSession.padCursorSpeed
        for (r in reports) {
            val signals = mouse.report(r)
            holding = mouse.pressed
            signals.forEach(::submit)
        }
        return true
    }

    /** The Space's pointer held at a touch's place ([WindowTouchAim]); null before the Space has drawn a frame. */
    private fun aimAtTouch(x: Float, y: Float, windowWidth: Int, windowHeight: Int): PointerSignal? {
        val view = SpaceSession.aim?.viewport ?: return null
        val p = com.hayeco.flipspaces.core.pointer.WindowTouchAim.aim(x, y, windowWidth, windowHeight, view.inputWidth, view.inputHeight) ?: return null
        return PointerSignal.MoveTo(p.x, p.y, held = true)
    }

    private var hoverLines = 0
    private var hoverCount = 0L
    private var hoverKind = ""
    private const val MAX_HOVER_LINES = 200

    /**
     * Test build neckband7 (#273): neckband6 showed no move between a remote tap's down and up, and no mouse either, so
     * whether the Neckband Remote's arrow sends hover events to the Space's window is not known. Any that are not a
     * mouse's are logged (at most [MAX_HOVER_LINES] a run), and a touchscreen's or touchpad's hover moves the Space's
     * pointer to the same place, so the pointer follows the remote's arrow if they come. True when taken.
     */
    fun onSpaceHover(event: MotionEvent, view: View): Boolean {
        if (!SpaceSession.routesToSpace || isMouse(event)) return false
        // neckband8: the first 20, then only when the source, tool, device or display changes, or every 120th, so a whole run
        // shows which remote mode sends what.
        hoverCount++
        val kind = "${view.display?.displayId}/${event.source}/${event.getToolType(0)}/${event.deviceId}"
        val worth = hoverCount <= 20 || kind != hoverKind || hoverCount % 120 == 0L
        hoverKind = kind
        if (worth && hoverLines < MAX_HOVER_LINES) {
            hoverLines++
            Log.i(TAG, "Space window generic motion ${MotionEvent.actionToString(event.actionMasked)} at %.0f, %.0f on display ${view.display?.displayId}, source 0x${Integer.toHexString(event.source)}, tool ${event.getToolType(0)}, from ${event.device?.name ?: "device ${event.deviceId}"} (hover $hoverCount)".format(event.x, event.y) +
                if (hoverLines == MAX_HOVER_LINES) " (no more of these lines this run)" else "")
        }
        // Test build neckband8 (#273): on SpaceWalker's glasses display every hover came as a mouse source with a finger
        // tool (0x2002, tool 1), which [isMouse] leaves out, so the pointer only jumped on each tap and was unseen between.
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) && !event.isFromSource(InputDevice.SOURCE_TOUCHPAD) &&
            !event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        if (event.actionMasked != MotionEvent.ACTION_HOVER_MOVE && event.actionMasked != MotionEvent.ACTION_HOVER_ENTER) return false
        aimAtTouch(event.x, event.y, view.width, view.height)?.let(::submit)
        return true
    }

    /** The mouse let go of mid gesture (the Space closed, the capture lost): a held press is cancelled. */
    fun cancel() {
        main.removeCallbacks(wheelTick)
        mouse.cancel().forEach(::submit)
        holding = false
    }

    /**
     * The mouse's left button is down over the Space: a click or a drag is under way. The Space gives a window's display
     * top focus only once it is up ([com.hayeco.flipspaces.spatial.SpaceRenderer]): that focus takes Android's focus from
     * the Space's window, which ends the pointer capture, and the press would be cancelled halfway. Any thread.
     */
    @Volatile var holding = false
        private set

    private fun submit(signal: PointerSignal) {
        if (SpaceSession.routesToSpace) SpaceSession.submit(signal)
    }

    /** A mouse has reached the Space since it last went away ([leads]). */
    @Volatile private var used = false

    /**
     * The mouse leads the Space's pointer ([com.hayeco.flipspaces.core.spatial.SpatialPointer.mouseLeads]): it has moved
     * or clicked, and it is still connected. Once it goes it leads again only from its next event. Any thread.
     */
    fun leads(): Boolean {
        if (!used) return false
        if (!mouseConnected()) used = false
        return used
    }

    /** A mouse is connected: an external, non virtual input device that is a mouse. */
    fun mouseConnected(): Boolean = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id)
        d != null && !d.isVirtual && d.supportsSource(InputDevice.SOURCE_MOUSE) && !d.supportsSource(InputDevice.SOURCE_TOUCHPAD)
    }

    /**
     * [view] takes the mouse: its events go to [onMotion], Android's arrow is hidden over it, and while the Space is up
     * and [view]'s window has focus the pointer is captured. [view] is made focusable, since captured events go to
     * the focused view.
     */
    fun attach(view: View, touchMoves: Boolean = false) {
        views.removeAll { it.get() == null || it.get() === view }
        views += java.lang.ref.WeakReference(view)
        view.pointerIcon = PointerIcon.getSystemIcon(view.context, PointerIcon.TYPE_NULL)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setOnCapturedPointerListener { _, e -> onMotion(e) }
        view.setOnGenericMotionListener { v, e -> onMotion(e) || (touchMoves && onSpaceHover(e, v)) }
        view.setOnTouchListener { v, e -> onMotion(e) || (touchMoves && onSpaceTouch(e, v.display?.displayId, v.width, v.height)) }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { has -> if (has) capture(view) else cancelIfHeld() }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnWindowFocusChangeListener(focus)
                if (v.hasWindowFocus()) capture(v)
            }

            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            }
        })
        if (view.isAttachedToWindow) view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
    }

    /** Captures the pointer for [view] when the Space is up, a mouse is connected and [view]'s window has focus. */
    fun capture(view: View) {
        if (!SpaceSession.routesToSpace || !view.hasWindowFocus() || view.hasPointerCapture() || !mouseConnected()) return
        view.requestFocus()
        view.requestPointerCapture()
        Log.i(TAG, "pointer captured for the Space on display ${view.display?.displayId}: Android's own arrow is hidden while the mouse moves Pocket XR's pointer")
    }

    /** Gives the pointer back to Android (the Space closed). */
    fun release(view: View) {
        if (view.hasPointerCapture()) view.releasePointerCapture()
        cancelIfHeld()
    }

    private fun cancelIfHeld() {
        if (mouse.pressed || mouse.scrolling) cancel()
    }
}
