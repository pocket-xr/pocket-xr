package com.hayeco.flipspaces.pcscreen

import android.view.InputDevice
import android.view.MotionEvent
import com.limelight.nvstream.input.MouseButtonPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PcScreenLongPressTest {
    private data class RecordedClick(val action: Byte, val button: Byte)
    private data class RecordedPos(val x: Int, val y: Int, val w: Int, val h: Int)
    private data class RecordedVisual(val active: Boolean, val armed: Boolean, val x: Float, val y: Float, val durationMs: Long)

    private class Harness(
        val withScheduler: Boolean = true,
        var relativeMouse: Boolean = false,
    ) {
        val positions = mutableListOf<RecordedPos>()
        val clicks = mutableListOf<RecordedClick>()
        val armedStates = mutableListOf<Boolean>()
        val visuals = mutableListOf<RecordedVisual>()
        var scheduledDelay: Long? = null
        var pendingTask: Runnable? = null

        val helper = PcScreenLongPress(
            scheduleDelayed = if (withScheduler) {
                { delay, task ->
                    scheduledDelay = delay
                    pendingTask = task
                }
            } else {
                null
            },
            cancelDelayed = if (withScheduler) {
                { task ->
                    if (pendingTask === task) pendingTask = null
                }
            } else {
                null
            },
            onArmed = { armedStates += it },
            onVisual = { active, armed, x, y, duration -> visuals += RecordedVisual(active, armed, x, y, duration) },
            onPlaceCursor = { x, y, w, h ->
                if (!relativeMouse) positions += RecordedPos(x, y, w, h)
            },
            onButton = { a, b -> clicks += RecordedClick(a, b) },
            pressAction = MouseButtonPacket.PRESS_EVENT,
            releaseAction = MouseButtonPacket.RELEASE_EVENT,
            leftButton = MouseButtonPacket.BUTTON_LEFT,
            rightButton = MouseButtonPacket.BUTTON_RIGHT,
        )

        /** The click's button is still down here; its lift is the task that waits now. */
        fun liftClick() {
            assertEquals(MouseButtonPacket.PRESS_EVENT, clicks.last().action)
            assertTrue(helper.isClicking)
            assertEquals(PcScreenLongPress.CLICK_HOLD_MS, scheduledDelay)
            pendingTask!!.also { pendingTask = null }.run()
            assertFalse(helper.isClicking)
        }
    }

    private fun down(pointerId: Int = 3, x: Float = 400f, y: Float = 300f, timeMs: Long = 1000L) =
        PcScreenLongPress.DownPoint(
            pointerId = pointerId,
            viewX = x,
            viewY = y,
            picX = 640,
            picY = 360,
            picW = 1920,
            picH = 1080,
            downTimeMs = timeMs,
        )

    private fun motionEvent(
        toolType: Int,
        source: Int,
        buttonState: Int = 0,
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = 100f
                y = 100f
            },
        )
        return MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 1, props, coords, 0, buttonState, 1f, 1f, 0, 0, source, 0)
    }

    @Test
    fun holding800MsWithinSlopDrivesRadialRingAndEmitsRightClickOnRelease() {
        val h = Harness()
        h.helper.onDown(down(pointerId = 7))
        assertEquals(7, h.helper.pendingPointerId)
        assertEquals(800L, h.scheduledDelay)
        assertEquals(listOf(RecordedVisual(true, false, 400f, 300f, 800L)), h.visuals)
        assertTrue(h.clicks.isEmpty())

        // Small jitter inside default 28 px slop keeps the hold armed.
        assertTrue(h.helper.onMove(410f, 308f))
        assertTrue(h.clicks.isEmpty())

        h.pendingTask!!.run()
        assertEquals(listOf(true), h.armedStates)
        assertEquals(
            listOf(
                RecordedVisual(true, false, 400f, 300f, 800L),
                RecordedVisual(true, true, 400f, 300f, 800L),
            ),
            h.visuals,
        )
        assertTrue(h.helper.onUp(eventTimeMs = 1900L, canceled = false))
        h.liftClick()
        assertEquals(MotionEvent.INVALID_POINTER_ID, h.helper.pendingPointerId)

        assertEquals(listOf(true, false), h.armedStates)
        assertEquals(RecordedVisual(false, false, 0f, 0f, 0L), h.visuals.last())
        assertEquals(listOf(RecordedPos(640, 360, 1920, 1080)), h.positions)
        assertEquals(
            listOf(
                RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_RIGHT),
                RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_RIGHT),
            ),
            h.clicks,
        )
    }

    @Test
    fun radialRingProgressStaysHiddenBeforeRevealDelayAndSweepsCleanlyTo800Ms() {
        assertEquals(0f, PcScreenRightClickRingView.computeProgress(0L, 800L, armed = false), 1e-4f)
        assertEquals(0f, PcScreenRightClickRingView.computeProgress(279L, 800L, armed = false), 1e-4f)
        assertEquals(0.5f, PcScreenRightClickRingView.computeProgress(540L, 800L, armed = false), 1e-4f)
        assertEquals(1f, PcScreenRightClickRingView.computeProgress(800L, 800L, armed = false), 1e-4f)
        assertEquals(1f, PcScreenRightClickRingView.computeProgress(50L, 800L, armed = true), 1e-4f)
        assertEquals(28f, PcScreenLongPress.defaultSlopPx(isAndroidXr = false, density = 2f, scaledTouchSlop = 8), 1e-4f)
        assertEquals(64f, PcScreenLongPress.defaultSlopPx(isAndroidXr = true, density = 2f, scaledTouchSlop = 8), 1e-4f)
    }

    @Test
    fun relativeMouseModeDoesNotWarpCursorWithAbsolutePositionOnTapOrRightClick() {
        val h = Harness(relativeMouse = true)
        h.helper.onDown(down())
        h.pendingTask!!.run()
        assertTrue(h.helper.onUp(eventTimeMs = 1900L, canceled = false))
        h.liftClick()

        assertTrue("Relative mouse mode (Linux/Moves/Precise) must not send absolute warp", h.positions.isEmpty())
        assertEquals(
            listOf(
                RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_RIGHT),
                RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_RIGHT),
            ),
            h.clicks,
        )
    }

    @Test
    fun quickTapEmitsLeftClickWithoutRightClick() {
        val h = Harness()
        h.helper.onDown(down())
        val stale = h.pendingTask!!
        assertTrue(h.helper.onUp(eventTimeMs = 1120L, canceled = false))
        h.liftClick()
        assertNull(h.pendingTask)

        stale.run()
        assertTrue(h.armedStates.isEmpty())
        assertEquals(RecordedVisual(false, false, 0f, 0f, 0L), h.visuals.last())
        assertEquals(listOf(RecordedPos(640, 360, 1920, 1080)), h.positions)
        assertEquals(
            listOf(
                RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT),
                RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_LEFT),
            ),
            h.clicks,
        )
    }

    @Test
    fun movingPastSlopDisarmsRightClickAndFlushesLeftDown() {
        val h = Harness()
        h.helper.onDown(down())
        val stale = h.pendingTask!!
        stale.run()

        // Post-arm un-pinch recoil inside 28 * 2.5 = 70 px stays armed for 3D hand-ray stability.
        assertTrue("Post-arm un-pinch jitter within 70 px must stay armed", h.helper.onMove(400f, 360f))
        assertTrue(h.helper.isPending)

        // Deliberate drag past 70 px disarms right-click and flushes left press.
        assertFalse(h.helper.onMove(400f, 375f))
        assertEquals(listOf(true, false), h.armedStates)
        assertEquals(listOf(RecordedPos(640, 360, 1920, 1080)), h.positions)
        assertEquals(
            listOf(RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT)),
            h.clicks,
        )
        assertFalse(h.helper.isPending)
        stale.run()
        assertEquals(listOf(true, false), h.armedStates)
    }

    @Test
    fun secondPointerFlushAndMatchingPointerUpBehaveCleanly() {
        val h = Harness()
        h.helper.onDown(down(pointerId = 2))
        assertFalse("Unrelated pointer up must not cancel tracked pointer", h.helper.onPointerUp(9))
        assertTrue(h.helper.isPending)
        assertTrue("Tracked pointer up cancels cleanly", h.helper.onPointerUp(2))
        assertFalse(h.helper.isPending)
        assertTrue(h.clicks.isEmpty())

        h.helper.onDown(down(pointerId = 4))
        assertTrue(h.helper.flushLeftDown())
        assertFalse(h.helper.flushLeftDown())
        assertEquals(
            listOf(RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT)),
            h.clicks,
        )
    }

    @Test
    fun canceledUpAndCancelSuppressClickAndDisarmTimer() {
        val h = Harness()
        h.helper.onDown(down())
        h.pendingTask!!.run()
        assertTrue(h.helper.onUp(eventTimeMs = 1900L, canceled = true))
        assertEquals(listOf(true, false), h.armedStates)
        assertTrue(h.clicks.isEmpty())

        h.helper.onDown(down())
        val stale = h.pendingTask!!
        h.helper.cancel()
        assertNull(h.pendingTask)
        stale.run()
        assertTrue(h.clicks.isEmpty())
    }

    @Test
    fun slopBoundaryStaysArmedAtExactThresholdAndFlushesJustBeyond() {
        val h = Harness()
        h.helper.onDown(down(x = 400f, y = 300f))
        assertTrue("Exact 28.0 px slop boundary must stay armed", h.helper.onMove(428f, 300f))
        assertTrue(h.helper.isPending)
        assertFalse("28.1 px past slop boundary must flush left press", h.helper.onMove(428.1f, 300f))
        assertFalse(h.helper.isPending)
        assertEquals(
            listOf(RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT)),
            h.clicks,
        )
    }

    @Test
    fun withoutSchedulerUsesElapsedEventTimeFallback() {
        val shortHold = Harness(withScheduler = false)
        shortHold.helper.onDown(down(timeMs = 1000L))
        assertTrue(shortHold.helper.onUp(eventTimeMs = 1799L, canceled = false))
        assertEquals(
            listOf(
                RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT),
                RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_LEFT),
            ),
            shortHold.clicks,
        )

        val fullHold = Harness(withScheduler = false)
        fullHold.helper.onDown(down(timeMs = 1000L))
        assertTrue(fullHold.helper.onUp(eventTimeMs = 1800L, canceled = false))
        assertEquals(
            listOf(
                RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_RIGHT),
                RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_RIGHT),
            ),
            fullHold.clicks,
        )
    }

    @Test
    fun shouldBypassDistinguishesFingerPinchFromHardwareMouseAndSecondaryClick() {
        val finger = motionEvent(MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN)
        val xrMouseSourceFinger = motionEvent(MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_MOUSE, MotionEvent.BUTTON_PRIMARY)
        val btMouse = motionEvent(MotionEvent.TOOL_TYPE_MOUSE, InputDevice.SOURCE_MOUSE, MotionEvent.BUTTON_PRIMARY)
        val relMouse = motionEvent(MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_MOUSE_RELATIVE)
        val rightBtn = motionEvent(MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.BUTTON_SECONDARY)
        val stylus = motionEvent(MotionEvent.TOOL_TYPE_STYLUS, InputDevice.SOURCE_STYLUS)
        try {
            assertFalse(PcScreenLongPress.shouldBypass(finger))
            assertFalse(PcScreenLongPress.shouldBypass(xrMouseSourceFinger))
            assertTrue(PcScreenLongPress.shouldBypass(btMouse))
            assertTrue(PcScreenLongPress.shouldBypass(relMouse))
            assertTrue(PcScreenLongPress.shouldBypass(rightBtn))
            assertTrue(PcScreenLongPress.shouldBypass(stylus))
        } finally {
            finger.recycle(); xrMouseSourceFinger.recycle(); btMouse.recycle(); relMouse.recycle(); rightBtn.recycle(); stylus.recycle()
        }
    }

    @Test
    fun aClickIsLiftedOnceBeforeTheNextPressAndWhenTheStreamStops() {
        val press = RecordedClick(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT)
        val release = RecordedClick(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_LEFT)
        val h = Harness()
        h.helper.onDown(down())
        h.helper.onUp(eventTimeMs = 1050L, canceled = false)
        val firstLift = h.pendingTask!!
        assertEquals(listOf(press), h.clicks)

        // The second tap of a quick double tap: the first click lifts before it, and its late lift does nothing.
        h.helper.onDown(down(timeMs = 1080L))
        assertEquals(listOf(press, release), h.clicks)
        firstLift.run()
        assertEquals(listOf(press, release), h.clicks)
        h.helper.onUp(eventTimeMs = 1120L, canceled = false)
        assertEquals(listOf(press, release, press), h.clicks)

        // The stream stops ([PcScreenLongPress.cancel]) with the click still down: no button stays held on the computer.
        h.helper.cancel()
        assertEquals(listOf(press, release, press, release), h.clicks)
        h.helper.cancel()
        assertEquals(4, h.clicks.size)
    }
}
