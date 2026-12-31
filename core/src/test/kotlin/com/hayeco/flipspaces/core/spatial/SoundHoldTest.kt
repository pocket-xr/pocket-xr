package com.hayeco.flipspaces.core.spatial

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SoundHoldTest {
    @Test
    fun `nothing playing changes at once and nothing is resumed`() {
        val h = SoundHold()
        assertTrue(h.mayChange(0, playing = false))
        assertEquals(SoundHold.Act.NONE, h.act)
        // Sound that starts during the change does not stop it half way.
        assertTrue(h.mayChange(500, playing = true))
        assertEquals(SoundHold.Act.NONE, h.after(1_000, back = true, plugged = true))
        assertEquals(SoundHold.Act.NONE, h.after(4_000, back = true, plugged = true))
        assertFalse(h.mayChange(5_000, playing = true))
    }

    @Test
    fun `sound is paused, the output closes, and it goes on once the glasses are back`() {
        val h = SoundHold()
        assertFalse(h.mayChange(0, playing = true))
        assertEquals(SoundHold.Act.PAUSE, h.act)
        assertFalse(h.mayChange(300, playing = false))
        assertEquals(SoundHold.Act.NONE, h.act)
        assertFalse(h.mayChange(300 + SoundHold.QUIET_MS - 1, playing = false))
        assertTrue(h.mayChange(300 + SoundHold.QUIET_MS, playing = false))
        assertTrue(h.mayChange(9_000, playing = false))
        assertEquals(SoundHold.Act.NONE, h.after(10_000, back = false, plugged = true))
        assertEquals(SoundHold.Act.NONE, h.after(11_000, back = true, plugged = true))
        assertEquals(SoundHold.Act.RESUME, h.after(12_000, back = true, plugged = true))
        assertEquals(SoundHold.Phase.IDLE, h.phase)
    }

    @Test
    fun `an app that plays on does not block the change for good`() {
        val h = SoundHold()
        h.mayChange(0, playing = true)
        assertFalse(h.mayChange(SoundHold.MOST_MS - 1, playing = true))
        assertTrue(h.mayChange(SoundHold.MOST_MS, playing = true))
    }

    @Test
    fun `glasses unplugged never start the sound on the phone, glasses that stay quiet give it back`() {
        val h = SoundHold()
        h.mayChange(0, playing = true)
        h.mayChange(SoundHold.MOST_MS, playing = false)
        assertEquals(SoundHold.Act.NONE, h.after(8_000, back = false, plugged = false))
        assertEquals(SoundHold.Act.DROP, h.after(8_000 + SoundHold.AWAY_MS, back = false, plugged = false))
        h.mayChange(30_000, playing = true)
        h.mayChange(30_000 + SoundHold.MOST_MS, playing = false)
        assertEquals(SoundHold.Act.NONE, h.after(40_000, back = false, plugged = true))
        assertEquals(SoundHold.Act.RESUME, h.after(40_000 + SoundHold.GIVE_UP_MS, back = false, plugged = true))
    }
}
