package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbPlugTest {
    private val name = "/dev/bus/usb/002/004"
    private val plug = UsbPlug()

    /** A Luma Ultra owner's log, 30 December 2026: the replug had the same name, and access was never asked for again. */
    @Test
    fun `a replug under the same name is asked about again`() {
        assertTrue(plug.attached(name, 1_000))
        plug.noteAsked()
        assertEquals(UsbAskStep.ALREADY_ASKED, UsbAsk.decide(plug.facts(false, 20_000)))
        assertTrue(plug.detached(name))
        assertTrue(plug.attached(name, 30_000))
        assertEquals(UsbAskStep.WAIT_FOR_ATTACH_PROMPT, UsbAsk.decide(plug.facts(false, 30_100)))
        assertEquals(UsbAskStep.ASK, UsbAsk.decide(plug.facts(false, 30_000 + UsbAsk.ATTACH_PROMPT_MS)))
    }

    @Test
    fun `the prompt's OK does not carry over to the next plug-in`() {
        assertTrue(plug.openedByAttach(name, 1_000))
        assertFalse(plug.openedByAttach(name, 1_100))
        plug.detached(name)
        plug.attached(name, 30_000)
        assertEquals(UsbAskStep.ASK, UsbAsk.decide(plug.facts(false, 30_000 + UsbAsk.ATTACH_PROMPT_MS)))
    }

    @Test
    fun `the same plug-in heard twice counts once`() {
        plug.attached(name, 1_000)
        plug.noteAsked()
        assertFalse(plug.attached(name, 5_000))
        assertEquals(UsbAskStep.ALREADY_ASKED, UsbAsk.decide(plug.facts(false, 20_000)))
    }

    @Test
    fun `another device leaving USB changes nothing`() {
        plug.attached(name, 1_000)
        plug.noteAsked()
        assertFalse(plug.detached("/dev/bus/usb/001/009"))
        assertEquals(UsbAskStep.ALREADY_ASKED, UsbAsk.decide(plug.facts(false, 20_000)))
    }
}
