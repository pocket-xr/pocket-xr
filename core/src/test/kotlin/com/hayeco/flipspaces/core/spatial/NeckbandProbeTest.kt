package com.hayeco.flipspaces.core.spatial

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class NeckbandProbeTest {
    @Test
    fun keepsLayerStacksOwnersAndVitureLinesOnly() {
        val display = """
            Display Devices: size=3
              DisplayDeviceInfo{"VITURE": uniqueId="local:4630946995014932098", 3840 x 1200, type EXTERNAL}
                mCurrentLayerStack=0
              something else
            Logical Displays: size=4
              Display 3:
                mDisplayId=3
                mLayerStack=3
                ownerPackageName=com.viture.launcher
        """.trimIndent()
        val lines = NeckbandProbe.displayLines(display)
        assertEquals(7, lines.size)
        assertTrue(lines.any { it == "mCurrentLayerStack=0" })
        assertTrue(lines.none { it.contains("something else") })

        val usb = NeckbandProbe.usbLines("device vendor_id=13770 product_id=4356\nother 1234\npackage com.viture.spacewalker uid 10123")
        assertEquals(2, usb.size)
        assertEquals(listOf("UsbDevice[mName=/dev/bus/usb/001/002,mVendorId=13770,mSerialNumber=<serial>,mProductName=VITURE]"),
            NeckbandProbe.usbLines("UsbDevice[mName=/dev/bus/usb/001/002,mVendorId=13770,mSerialNumber=ABC123XYZ,mProductName=VITURE]"))
        assertEquals(listOf("u0_a123 456 com.viture.launcher"), NeckbandProbe.vitureLines("u0_a123 456 com.viture.launcher\nroot 1 init"))
    }

    @Test
    fun reportListsEverySectionAndSaysNothingWhenEmpty() {
        val text = NeckbandProbe.report(listOf("display" to listOf("a"), "usb" to emptyList()))
        assertEquals("[display] \n  a\n[usb] nothing", text)
        val composed = NeckbandProbe.composedLines(mapOf("461" to listOf("TrackpadActivity#1", "StatusBar#90")))
        assertEquals(listOf("physical display 461 composes 2 layers: TrackpadActivity#1, StatusBar#90"), composed)
    }

    @Test
    fun callerPidsAreReadFromTheExitRecords() {
        val d = listOf("stop com.hayeco.flipspaces due to from pid 18697", null, "crash", "stopped by the user ... from pid 18697")
        assertEquals(listOf(18697), NeckbandProbe.callerPids(d))
    }

    @Test
    fun processLineFindsOnlyThatPid() {
        val ps = "  PID  PPID USER NAME\n 18697   812 system com.viture.xr\n 186970 1 u0_a1 other\n"
        assertEquals("18697   812 system com.viture.xr", NeckbandProbe.processLine(ps, 18697))
        assertEquals(null, NeckbandProbe.processLine(ps, 1869))
    }
}
