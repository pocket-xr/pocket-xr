package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.5.11: Mike's "scrolling is hard". A hand pinches a panel's content and drags: the touch must
 * follow the hand 1:1 once past a small slop, never become a tap, and lift with the hand's speed
 * so the app flings. 0.5.10 aimed the lift at the recognizer's release point (where the cursor was
 * before the fingers started opening), which pulled the touch back and stopped the fling.
 */
class HandScrollTest {
    private val frustum = ViewFrustum(1920, 1080, 70f)
    private val panel = SpacePanel(1, "Chrome", "b", "B", yawDeg = 0f, pitchDeg = 0f)
    private val layout = SpaceLayout(listOf(panel))
    private val pixels = { _: Int -> Pair(1760, 990) }

    private fun dirTo(u: Float, v: Float): Vec3 =
        (panel.centre + panel.right * ((u - 0.5f) * panel.widthM) + panel.up * ((0.5f - v) * panel.heightM)).normalized()

    private fun hand(s: PointerSignal, dir: Vec3) = PointerSignal.ForHand(HandSide.RIGHT, s, Vec3.ZERO, dir)

    private class Run(val touches: List<SpaceAction.Touch>, val notes: List<String>, val timed: List<Pair<Long, SpaceAction.Touch>>)

    /**
     * The hand presses at v 0.5, moves its ray through [vs] (one per 16 ms frame), then lets go;
     * the recognizer's release point is [upV] (the cursor before the fingers opened).
     */
    private fun run(vs: List<Float>, upV: Float): Run {
        val p = SpatialPointer(frustum)
        val out = mutableListOf<SpaceAction>()
        val timed = mutableListOf<Pair<Long, SpaceAction.Touch>>()
        var t = 10_000L
        var seen = 0
        fun stamp() {
            out.drop(seen).filterIsInstance<SpaceAction.Touch>().forEach { timed += t to it }
            seen = out.size
        }
        out += p.frame(Quat.IDENTITY, layout, t)
        out += p.handle(hand(PointerSignal.MoveTo(0f, 0f), dirTo(0.5f, 0.5f)), Quat.IDENTITY, layout, pixels)
        out += p.handle(hand(PointerSignal.Down(Point(0f, 0f), pinch = true), dirTo(0.5f, 0.5f)), Quat.IDENTITY, layout, pixels)
        for (v in vs) {
            t += 16
            out += p.handle(hand(PointerSignal.MoveTo(0f, 0f), dirTo(0.5f, v)), Quat.IDENTITY, layout, pixels)
            out += p.frame(Quat.IDENTITY, layout, t)
            stamp()
        }
        t += 16
        out += p.frame(Quat.IDENTITY, layout, t)
        out += p.handle(hand(PointerSignal.Up(Point(0f, 0f)), dirTo(0.5f, upV)), Quat.IDENTITY, layout, pixels)
        stamp()
        // 0.5.45: a moving scroll's touch is thrown on for a few frames before it lifts.
        repeat(8) {
            t += 16
            out += p.frame(Quat.IDENTITY, layout, t)
            stamp()
        }
        return Run(out.filterIsInstance<SpaceAction.Touch>(), out.filterIsInstance<SpaceAction.Note>().map { it.line }, timed)
    }

    /**
     * The speed an app reads at the lift, panels a second (negative is up): Android's own VelocityTracker, a parabola
     * fitted to the touch's last 100 ms, on the places the app gets, which [PanelInput.pixel] keeps inside the window.
     */
    private fun appReads(r: Run): Double {
        val moves = r.timed.filter { it.second.phase != TouchPhase.UP }.associate { (t, m) -> t to m.v.coerceIn(0f, 1f).toDouble() }
        val end = moves.keys.max()
        val p = moves.filterKeys { end - it <= 100 }.map { (t, v) -> (t - end) / 1000.0 to v }
        val n = p.size
        fun sum(f: (Double, Double) -> Double) = p.sumOf { (x, y) -> f(x, y) }
        val sx = sum { x, _ -> x }
        val sx2 = sum { x, _ -> x * x }
        val sy = sum { _, y -> y }
        val xx = sx2 - sx * sx / n
        val xy = sum { x, y -> x * y } - sx * sy / n
        val xx2 = sum { x, _ -> x * x * x } - sx * sx2 / n
        val x2y = sum { x, y -> x * x * y } - sx2 * sy / n
        val x2x2 = sum { x, _ -> x * x * x * x } - sx2 * sx2 / n
        return (xy * x2x2 - x2y * xx2) / (xx * x2x2 - xx2 * xx2)
    }

    @Test
    fun aScrollFollowsTheHandAndLiftsAlongItsSpeed() {
        // Up the page at a steady 0.4 of the panel a second for 300 ms, released at the cursor of 60 ms before.
        val vs = (1..19).map { 0.5f - 0.4f * it * 0.016f }
        val r = run(vs, upV = vs[vs.size - 4])
        assertEquals(TouchPhase.DOWN, r.touches.first().phase)
        assertEquals(TouchPhase.UP, r.touches.last().phase)
        val moves = r.touches.filter { it.phase == TouchPhase.MOVE }
        // Never back: every move goes the way the hand went.
        moves.zipWithNext().forEach { (a, b) -> assertTrue("${a.v} then ${b.v}", b.v <= a.v + 1e-4f) }
        // 1:1 with the hand, then thrown on along its speed (0.5.45); the lift is where the last move is.
        assertTrue("last move ${moves.last().v} vs hand ${vs.last()}", moves.last().v < vs.last() - 0.001f)
        assertEquals(moves.last().v, r.touches.last().v, 1e-5f)
        assertTrue(r.notes.any { "follows the hand" in it })
        assertTrue(r.notes.joinToString(), r.notes.any { "flings" in it })
    }

    /** The hand settles back a hair as the fingers open: 7 of a tester's 21 scrolls ended without a fling (30 December 2026). */
    @Test
    fun aHairBackAtTheReleaseStillFlings() {
        val vs = (1..19).map { 0.5f - 0.4f * it * 0.016f }
        val r = run(vs + List(4) { vs.last() + 0.0005f * (it + 1) }, upV = vs.last())
        assertTrue(r.notes.joinToString(), r.notes.any { "flings" in it })
    }

    /**
     * A tester's pages jumped back when they let go "closer to or right on the fixed area" at the top (30 December 2026).
     * The touch had run off the window's top, where the app gets it stuck at the edge: a finger that stops dead, which
     * Android's fit reads as a swipe the other way.
     */
    @Test
    fun aScrollOffTheTopFlingsOnFromTheEdge() {
        // The hand carries on past the top at a steady speed; let go at several places around it.
        for (frames in 26..40) {
            val vs = (1..frames).map { 0.5f - 0.7f * it * 0.016f }
            val r = run(vs, upV = vs.last())
            assertTrue("released at ${vs.last()}: the app reads ${appReads(r)}", appReads(r) < -0.5)
            assertTrue("released at ${vs.last()}: ${r.touches.map { it.v }}", r.touches.all { it.v in 0f..1f })
            assertEquals(1, r.touches.count { it.phase == TouchPhase.UP })
            assertEquals(TouchPhase.UP, r.touches.last().phase)
        }
    }

    @Test
    fun aScrollOffTheBottomFlingsOnFromTheEdge() {
        for (frames in 26..40) {
            val vs = (1..frames).map { 0.5f + 0.7f * it * 0.016f }
            val r = run(vs, upV = vs.last())
            assertTrue("released at ${vs.last()}: the app reads ${appReads(r)}", appReads(r) > 0.5)
            assertTrue(r.touches.all { it.v in 0f..1f })
            assertEquals(1, r.touches.count { it.phase == TouchPhase.UP })
        }
    }

    /** A quick flick let go just inside the window: its throw would run off the edge, so it lifts before. */
    @Test
    fun aThrowStopsBeforeTheEdge() {
        for (end in listOf(0.02f, 0.05f, 0.1f, 0.2f, 0.3f)) {
            // A slow start, then the last 64 ms at 7 panels a second with the gain: as quick as the tester's releases.
            val from = end + 0.28f
            val vs = (1..20).map { 0.5f + (from - 0.5f) * it / 20f } + (1..4).map { from - 0.07f * it }
            val r = run(vs, upV = vs.last())
            assertTrue("released at $end: the app reads ${appReads(r)}", appReads(r) < -0.5)
            assertTrue("released at $end: ${r.touches.map { it.v }}", r.touches.all { it.v in 0f..1f })
            assertEquals(1, r.touches.count { it.phase == TouchPhase.UP })
        }
    }

    /** Dragged slowly past the edge (a slider, a careful read): held as before, and the hand can bring it back. */
    @Test
    fun aSlowDragPastTheEdgeStaysHeld() {
        val off = (1..260).map { 0.5f - 0.1f * it * 0.016f }
        val r = run(off + off.reversed(), upV = 0.5f)
        val up = r.timed.first { it.second.phase == TouchPhase.UP }.first
        assertTrue("lifted at $up", up > 10_000L + 16 * 2 * 255)
    }

    @Test
    fun aHandThatCameBackDoesNotFling() {
        val vs = (1..19).map { 0.5f - 0.4f * it * 0.016f }
        val r = run(vs + List(6) { vs.last() + 0.005f * (it + 1) }, upV = vs.last())
        assertTrue(r.notes.joinToString(), r.notes.any { "no fling" in it })
    }

    @Test
    fun aScrollThatStoppedLiftsWhereItIsWithoutAFling() {
        val vs = (1..12).map { 0.5f - 0.4f * it * 0.016f } + List(12) { 0.5f - 0.4f * 12 * 0.016f }
        val r = run(vs, upV = vs.last() + 0.02f)
        val moves = r.touches.filter { it.phase == TouchPhase.MOVE }
        assertEquals(vs.last(), r.touches.last().v, 0.002f)
        moves.zipWithNext().forEach { (a, b) -> assertTrue(b.v <= a.v + 1e-4f) }
        assertTrue(r.notes.joinToString(), r.notes.any { "no fling" in it })
    }

    @Test
    fun aTapIsNeverAScroll() {
        // The ray wobbles 0.2 degrees while the fingers pinch: a tap, lifted where the recognizer says.
        val vs = listOf(0.501f, 0.502f, 0.5005f)
        val r = run(vs, upV = 0.5f)
        assertTrue(r.notes.isEmpty())
        assertEquals(TouchPhase.UP, r.touches.last().phase)
        assertEquals(0.5f, r.touches.last().v, 0.001f)
    }

    @Test
    fun theHandsDeadZoneIsSmall() {
        assertEquals(2f, com.hayeco.flipspaces.core.hands.PinchLockSettings().dragStartDeg, 0f)
    }
}
