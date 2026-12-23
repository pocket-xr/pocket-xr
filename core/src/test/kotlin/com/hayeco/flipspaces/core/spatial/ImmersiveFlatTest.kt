package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** John Davis, 23 Dec 2026: the big screen flat every time, without curving it back by hand ([ImmersiveMode.openingCurve]). */
class ImmersiveFlatTest {
    private val video = SpacePanel(1, "YouTube", "y", "y", yawDeg = -30f, pitchDeg = 4f, distanceM = 1.4f, widthDeg = 40f, heightDeg = 22.5f)
    private val chat = SpacePanel(2, "Chat", "c", "c", yawDeg = 25f, pitchDeg = 0f, distanceM = 1.2f, widthDeg = 24f, heightDeg = 34f, curve = 0.35f)
    private val layout = SpaceLayout(listOf(video, chat))
    private val flat = ImmersiveMode.openingCurve(true)

    private fun run(m: ImmersiveMode, start: SpaceLayout, from: Long, until: ImmersiveMode.Phase): Pair<SpaceLayout, Long> {
        var l = start
        var t = from
        while (m.phase != until) { t += 16L; m.step(l, t)?.let { l = it.layout } }
        return l to t
    }

    @Test
    fun offIsTheCurvedScreenAsBefore() {
        assertEquals(ImmersiveMode.CINEMA_CURVE, ImmersiveMode.openingCurve(false), 0f)
        assertEquals(0f, flat, 0f)
    }

    @Test
    fun flatEveryTimeAndAsWideAsTheCurvedOne() {
        val m = ImmersiveMode()
        var l = layout
        var t = 0L
        repeat(3) {
            assertTrue(m.enter(l, 1, 0f, 0f, t, curve = flat))
            val on = run(m, l, t, ImmersiveMode.Phase.ON)
            assertFalse(PanelCurve.isCurved(on.first.panel(1)!!))
            assertEquals(ImmersiveMode.cinema(video, 0f, 0f).widthDeg, on.first.panel(1)!!.widthDeg, 0.05f)
            m.exit(on.second)
            val back = run(m, on.first, on.second, ImmersiveMode.Phase.IDLE)
            l = back.first
            t = back.second
        }
    }

    @Test
    fun aCurvedWindowIsFlatInImmersiveAndGetsItsOwnCurveBack() {
        val m = ImmersiveMode()
        m.enter(layout, 2, 0f, 0f, 0L, curve = flat)
        val (on, t) = run(m, layout, 0L, ImmersiveMode.Phase.ON)
        assertEquals(0f, on.panel(2)!!.curve, 0f)
        m.exit(t)
        assertEquals(0.35f, run(m, on, t, ImmersiveMode.Phase.IDLE).first.panel(2)!!.curve, 0f)
    }

    @Test
    fun switchedWhileOnItShowsAtOnceWhereTheWindowIsNow() {
        val m = ImmersiveMode()
        m.enter(layout, 1, 0f, 0f, 0L)
        val (on, _) = run(m, layout, 0L, ImmersiveMode.Phase.ON)
        val moved = on.replace(on.panel(1)!!.copy(yawDeg = 12f, label = "Films"))
        val now = m.recurve(moved, flat)
        assertNotNull(now)
        val p = now!!.panel(1)!!
        assertEquals(0f, p.curve, 0f)
        assertEquals(12f, p.yawDeg, 0f)
        assertEquals("Films", p.label)
        // Its shape is the video's own, and back to curved is the screen it opened with.
        assertEquals(PanelDisplaySize.aspect(video), PanelDisplaySize.aspect(p), 0.01f)
        val again = m.recurve(now, ImmersiveMode.CINEMA_CURVE)!!.panel(1)!!
        assertEquals(on.panel(1)!!.curve, again.curve, 1e-4f)
        assertEquals(on.panel(1)!!.heightDeg, again.heightDeg, 1e-3f)
    }

    @Test
    fun switchedWhileEnteringItLandsFlatAndOtherwiseNothingMoves() {
        val m = ImmersiveMode()
        assertNull("idle", m.recurve(layout, flat))
        m.enter(layout, 1, 0f, 0f, 0L)
        val part = m.step(layout, 200L)!!.layout
        assertNull("its motion goes on", m.recurve(part, flat))
        val (on, t) = run(m, part, 200L, ImmersiveMode.Phase.ON)
        assertEquals(0f, on.panel(1)!!.curve, 0f)
        m.exit(t)
        assertNull("leaving", m.recurve(on, ImmersiveMode.CINEMA_CURVE))
    }
}
