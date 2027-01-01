package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.ResizeLockGuard.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResizeLockGuardTest {
    private fun guard(saved: String? = null, model: String = "SM-F766B", build: String = "a") = ResizeLockGuard(saved, model, build)

    private fun ResizeLockGuard.lockAfter(atMs: Long, gapMs: Long, awake: Boolean = true): String? {
        sent(atMs)
        return locked(atMs + gapMs, awake)
    }

    @Test
    fun `the vivo that locks moves from the start and other phones resize`() {
        assertEquals(Way.MOVE, guard(model = "V2562").way)
        assertEquals(Way.RESIZE, guard().way)
    }

    @Test
    fun `an unknown phone changes over at its second lock right after a resize`() {
        val g = guard()
        // The gaps in the vivo's log ran from 0.12 to 0.55 s.
        assertNotNull(g.lockAfter(10_000, 550))
        assertEquals(Way.RESIZE, g.way)
        assertNotNull(g.lockAfter(60_000, 130))
        assertEquals(Way.MOVE, g.way)
    }

    @Test
    fun `the power button and later locks don't count`() {
        val g = guard()
        repeat(5) { i ->
            assertNull(g.lockAfter(i * 100_000L, 300, awake = false))
            assertNull(g.lockAfter(i * 100_000L + 50_000L, 5_000))
        }
        assertNull(guard().locked(1_000, awake = true))
        assertEquals(Way.RESIZE, g.way)
    }

    @Test
    fun `one resize explains one lock`() {
        val g = guard()
        g.sent(1_000)
        assertNotNull(g.locked(1_300, awake = true))
        assertNull(g.locked(1_800, awake = true))
        assertEquals(Way.RESIZE, g.way)
    }

    @Test
    fun `a phone that locks for a move too goes back to resizing for good`() {
        val g = guard(model = "V2562")
        g.lockAfter(1_000, 300)
        g.lockAfter(9_000, 300)
        assertEquals(Way.GAVE_UP, g.way)
        g.lockAfter(20_000, 300)
        g.lockAfter(30_000, 300)
        assertEquals(Way.GAVE_UP, g.way)
    }

    @Test
    fun `what was learnt is kept until Android is updated`() {
        val g = guard()
        g.lockAfter(1_000, 300)
        g.lockAfter(9_000, 300)
        assertEquals(Way.MOVE, guard(saved = g.saved).way)
        assertEquals(Way.RESIZE, guard(saved = g.saved, build = "b").way)
        assertEquals(Way.GAVE_UP, guard(saved = "GAVE_UP|a", model = "V2562").way)
        assertEquals(Way.RESIZE, guard(saved = "nonsense").way)
    }

    @Test
    fun `a window's tasks move bottom first and Android's own roots stay`() {
        val tasks = LaunchDisplay.parse(arrayOf("41 com.top", "7 -", "40 com.bottom"))
        assertEquals(listOf(40, 41), ResizeLockGuard.toMove(tasks))
        assertTrue(ResizeLockGuard.toMove(emptyList()).isEmpty())
    }

    @Test
    fun `a held panel's new size waits however long`() {
        val gate = PanelResizeGate()
        gate.opened(1, 100, 100)
        gate.request(1, 200, 100)
        assertTrue(gate.due(10_000, hold = { true }).isEmpty())
        assertTrue(gate.pending(1))
        assertEquals(listOf(1 to (200 to 100)), gate.due(10_001, hold = { false }))
    }

    /** The V2562's 1.9.13 log, 31 Dec 2026: YouTube opened at 880x496, Steady mode made it 1456x1038 meanwhile. */
    @Test
    fun `a size given while the display opened is a new size for the display`() {
        val gate = PanelResizeGate()
        gate.opened(1, 880, 496, 132)
        assertEquals(PanelDisplaySpec(880, 496, 132), gate.before(1))
        gate.request(1, 1456, 1038, 276)
        assertEquals(listOf(1 to (1456 to 1038)), gate.due(10_000))
        assertEquals(PanelDisplaySpec(880, 496, 132), gate.before(1))
        // A density alone is no new size.
        gate.request(1, 1456, 1038, 300)
        assertEquals(listOf(1 to (1456 to 1038)), gate.due(20_000))
        assertEquals(PanelDisplaySpec(1456, 1038, 276), gate.before(1))
    }
}
