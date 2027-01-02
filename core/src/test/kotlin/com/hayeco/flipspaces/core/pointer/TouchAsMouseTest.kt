package com.hayeco.flipspaces.core.pointer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchAsMouseTest {
    private val p = PhysicalMouse.BUTTON_PRIMARY

    @Test
    fun aShortStillTapClicks() {
        val t = TouchAsMouse()
        assertTrue(t.onDown(100f, 100f, 0).isEmpty())
        val up = t.onUp(102f, 101f, 120)
        assertEquals(listOf(0, p, 0), up.map { it.buttons })
        assertEquals(2f, up.first().dx)
    }

    @Test
    fun aMoveMovesWithoutClicking() {
        val t = TouchAsMouse()
        t.onDown(0f, 0f, 0)
        val move = t.onMove(80f, -20f, 40)
        assertEquals(1, move.size)
        assertEquals(80f, move[0].dx)
        assertEquals(-20f, move[0].dy)
        assertEquals(0, move[0].buttons)
        assertTrue(t.onUp(80f, -20f, 300).isEmpty())
    }

    @Test
    fun aHoldThenMoveDragsAndLetsGo() {
        val t = TouchAsMouse()
        t.onDown(0f, 0f, 0)
        val move = t.onMove(30f, 0f, 700)
        assertEquals(listOf(p, p), move.map { it.buttons })
        assertEquals(listOf(0), t.onUp(30f, 0f, 900).map { it.buttons })
    }

    @Test
    fun aCancelLetsGoOfADrag() {
        val t = TouchAsMouse()
        t.onDown(0f, 0f, 0)
        t.onMove(30f, 0f, 700)
        assertEquals(listOf(0), t.onCancel(800).map { it.buttons })
        assertTrue(t.onUp(0f, 0f, 900).isEmpty())
    }
}
