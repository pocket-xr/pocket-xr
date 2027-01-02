package com.hayeco.flipspaces.pcscreen

import com.hayeco.flipspaces.pcscreen.PcScreenMicrophone.Choice
import org.junit.Assert.assertEquals
import org.junit.Test

class PcScreenMicrophoneTest {
    @Test fun offUnlessTurnedOn() {
        assertEquals(Choice.OFF, PcScreenMicrophone.decide(false, "ready", true))
    }

    @Test fun onlyAComputerThatSaysSoIsSentTheVoice() {
        assertEquals(Choice.SEND, PcScreenMicrophone.decide(true, "ready", true))
        assertEquals(Choice.NOT_THIS_COMPUTER, PcScreenMicrophone.decide(true, null, true))
        assertEquals(Choice.NOT_THIS_COMPUTER, PcScreenMicrophone.decide(true, "something new", true))
        assertEquals(Choice.NO_VIRTUAL_MIC, PcScreenMicrophone.decide(true, "no-device", true))
    }

    @Test fun nothingWithoutThePermission() {
        assertEquals(Choice.NO_PERMISSION, PcScreenMicrophone.decide(true, "ready", false))
    }

    @Test fun askedOnceAndOnlyWhereTheVoiceIsTaken() {
        assertEquals(true, PcScreenMicrophone.ask(false, "ready"))
        assertEquals(false, PcScreenMicrophone.ask(true, "ready"))
        assertEquals(false, PcScreenMicrophone.ask(false, "no-device"))
        assertEquals(false, PcScreenMicrophone.ask(false, null))
    }

    @Test fun usbGlassesBeforeThePhonesOwn() {
        // 15 the phone's own, 22 a USB headset, 11 a USB device.
        assertEquals(1, PcScreenMicrophone.preferred(listOf(15, 22)))
        assertEquals(2, PcScreenMicrophone.preferred(listOf(15, 18, 11)))
        assertEquals(-1, PcScreenMicrophone.preferred(listOf(15)))
    }

    @Test fun theLoudestSample() {
        assertEquals(32768, PcScreenMicrophone.peak(shortArrayOf(5, Short.MIN_VALUE, 7)))
    }

    private fun MicGaps.readAt(vararg ms: Long) = ms.forEach { read(it * 1_000_000) }

    @Test fun `packets read on time leave no gap`() {
        val g = MicGaps()
        g.readAt(1000, 1020, 1040, 1060)
        assertEquals("longest wait 20 ms, 0 over 60 ms, 0 ms behind the clock", g.line())
    }

    @Test fun `a long wait that is caught up loses nothing`() {
        val g = MicGaps()
        g.readAt(1000, 1080, 1081, 1082, 1083, 1100)
        assertEquals("longest wait 80 ms, 1 over 60 ms, 0 ms behind the clock", g.line())
    }

    @Test fun `lost sound stays behind the clock`() {
        val g = MicGaps()
        g.readAt(1000, 1200, 1220)
        assertEquals("longest wait 200 ms, 1 over 60 ms, 180 ms behind the clock", g.line())
        g.readAt(1240)
        assertEquals("longest wait 20 ms, 0 over 60 ms, 180 ms behind the clock", g.line())
    }
}
