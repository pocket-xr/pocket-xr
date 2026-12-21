package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.pointer.PointerSignal
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.SpaceAction
import com.hayeco.flipspaces.core.spatial.SpaceLayout
import com.hayeco.flipspaces.core.spatial.SpacePanel
import com.hayeco.flipspaces.core.spatial.SpatialPointer
import com.hayeco.flipspaces.core.spatial.ViewFrustum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PeaceScrollTest {
    /** Builds a synthetic hand centred at (0.5, 0.5) with specified finger extensions and tilt (deg right of up). */
    private fun makeHand(
        nowMs: Long,
        tiltDeg: Float = 0f,
        indexUp: Boolean = true,
        middleUp: Boolean = true,
        ringUp: Boolean = false,
        pinkyUp: Boolean = false,
        pinching: Boolean = false,
    ): HandFrame {
        val rad = Math.toRadians(tiltDeg.toDouble())
        val ux = sin(rad).toFloat()
        val uy = -cos(rad).toFloat() // up is -y in image space
        val rx = -uy
        val ry = ux

        fun pt(along: Float, across: Float) = Landmark(0.5f + ux * along + rx * across, 0.5f + uy * along + ry * across)

        val lms = MutableList(HandFrame.COUNT) { pt(0f, 0f) }
        lms[HandFrame.WRIST] = pt(-0.10f, 0f)
        // Thumb
        lms[HandFrame.THUMB_CMC] = pt(-0.06f, -0.04f)
        lms[HandFrame.THUMB_MCP] = pt(-0.02f, -0.06f)
        lms[HandFrame.THUMB_IP] = pt(0.02f, -0.07f)
        lms[HandFrame.THUMB_TIP] = if (pinching) pt(0.14f, -0.03f) else pt(0.05f, -0.09f)

        fun setFinger(mcp: Int, pip: Int, dip: Int, tip: Int, across: Float, extended: Boolean) {
            lms[mcp] = pt(0.02f, across)
            lms[pip] = pt(0.08f, across)
            lms[dip] = pt(if (extended) 0.13f else 0.05f, across)
            lms[tip] = pt(if (extended) 0.18f else 0.02f, across)
        }

        setFinger(HandFrame.INDEX_MCP, HandFrame.INDEX_PIP, HandFrame.INDEX_DIP, HandFrame.INDEX_TIP, -0.03f, indexUp)
        setFinger(HandFrame.MIDDLE_MCP, HandFrame.MIDDLE_PIP, HandFrame.MIDDLE_DIP, HandFrame.MIDDLE_TIP, 0.00f, middleUp)
        setFinger(HandFrame.RING_MCP, HandFrame.RING_PIP, HandFrame.RING_DIP, HandFrame.RING_TIP, 0.03f, ringUp)
        setFinger(HandFrame.PINKY_MCP, HandFrame.PINKY_PIP, HandFrame.PINKY_DIP, HandFrame.PINKY_TIP, 0.06f, pinkyUp)
        return HandFrame(lms, nowMs)
    }

    @Test
    fun peaceSignEngagesAfterHoldAndTiltsLeftAndRight() {
        val ps = PeaceScroll()
        // First frame: not engaged yet.
        assertTrue(ps.update(listOf(makeHand(0L, tiltDeg = 0f)), 0L).isEmpty())
        assertFalse(ps.engaged)

        // Held past ENGAGE_MS: engages and cancels any prior press.
        val engage = ps.update(listOf(makeHand(200L, tiltDeg = 0f)), 200L)
        assertTrue(ps.engaged)
        assertEquals(listOf(PointerSignal.Cancel), engage)

        // Upright inside dead zone (5 deg): no turn.
        assertTrue(ps.update(listOf(makeHand(250L, tiltDeg = 5f)), 250L).isEmpty())

        // Tilt right (+30 deg) for 100 ms: positive TurnView.
        val right = ps.update(listOf(makeHand(350L, tiltDeg = 30f)), 350L)
            .filterIsInstance<PointerSignal.TurnView>().single()
        assertTrue("expected positive turn for right tilt, got ${right.deltaYawDeg}", right.deltaYawDeg > 0f)

        // Tilt left (-30 deg) for 100 ms: negative TurnView of equal magnitude.
        val left = ps.update(listOf(makeHand(450L, tiltDeg = -30f)), 450L)
            .filterIsInstance<PointerSignal.TurnView>().single()
        assertEquals(-right.deltaYawDeg, left.deltaYawDeg, 1e-3f)

        // Drop peace sign past LOST_MS: disengages.
        ps.update(listOf(makeHand(500L, indexUp = false, middleUp = false)), 500L)
        assertTrue(ps.engaged) // within LOST_MS grace
        ps.update(listOf(makeHand(750L, indexUp = false, middleUp = false)), 750L)
        assertFalse(ps.engaged)
    }

    @Test
    fun otherPosesDoNotTriggerPeaceScroll() {
        val openPalm = makeHand(0L, indexUp = true, middleUp = true, ringUp = true, pinkyUp = true)
        val fist = makeHand(0L, indexUp = false, middleUp = false, ringUp = false, pinkyUp = false)
        val point = makeHand(0L, indexUp = true, middleUp = false, ringUp = false, pinkyUp = false)
        val pinch = makeHand(0L, indexUp = true, middleUp = true, pinching = true)
        assertFalse(PeaceScroll.isPeace(openPalm))
        assertFalse(PeaceScroll.isPeace(fist))
        assertFalse(PeaceScroll.isPeace(point))
        assertFalse(PeaceScroll.isPeace(pinch))
    }

    @Test
    fun spatialPointerTurnsViewOnPeaceScrollEvenOverAWindow() {
        val p = SpatialPointer(ViewFrustum(1920, 1080, 70f))
        val layout = SpaceLayout(listOf(SpacePanel(1, "Browser", "com.android.chrome", "Main", yawDeg = 0f, pitchDeg = 0f)))
        val out = p.handle(PointerSignal.TurnView(4.5f), Quat.IDENTITY, layout, { Pair(1280, 720) })
        val turn = out.filterIsInstance<SpaceAction.TurnView>().single()
        assertEquals(4.5f, turn.deltaYawDeg, 1e-4f)
    }

    @Test
    fun handsRecognizerEmitsTurnViewForTiltedPeaceSign() {
        val r = HandsRecognizer(HandGestureRecognizer(1920, 1080), second = HandGestureRecognizer(1920, 1080))
        r.update(listOf(makeHand(0L, tiltDeg = 0f)), 0L)
        r.update(listOf(makeHand(200L, tiltDeg = 0f)), 200L)
        assertTrue(r.peaceScroll.engaged)
        val u = r.update(listOf(makeHand(300L, tiltDeg = 35f)), 300L)
        val turn = u.signals.filterIsInstance<PointerSignal.TurnView>().single()
        assertTrue(turn.deltaYawDeg > 0f)
        // No accidental clicks while peace-scrolling.
        assertTrue(u.signals.none { (it as? PointerSignal.ForHand)?.signal is PointerSignal.Down })
    }
}
