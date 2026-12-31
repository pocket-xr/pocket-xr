package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelParkTest {
    private fun youtube(display: Int = 40, at: Long = 1_000) = PanelPark.Parked(1, "yt.Main", display, 3, at)

    @Test
    fun aWindowGetsItsDisplayBackOnce() {
        val park = PanelPark()
        assertNull(park.park(youtube()))
        assertEquals(setOf(40), park.displays)
        assertEquals(40, park.take(1, "yt.Main", 3, 6_000)?.displayId)
        assertNull(park.take(1, "yt.Main", 3, 6_000))
        assertTrue(park.left(60_000).isEmpty())
    }

    @Test
    fun notAnotherAppsNorAnOldServices() {
        val park = PanelPark().apply { park(youtube()) }
        assertNull(park.take(2, "yt.Main", 3, 2_000))
        assertNull(park.take(1, "chrome.Main", 3, 2_000))
        assertNull(park.take(1, "yt.Main", 4, 2_000))
        assertNull(park.take(1, "yt.Main", 3, 30_000))
    }

    @Test
    fun whatIsLeftIsReleased() {
        val park = PanelPark().apply { park(youtube()) }
        assertTrue(park.left(2_000).isEmpty())
        assertEquals(listOf(40), park.left(21_000))
        park.park(youtube())
        assertEquals(40, park.park(youtube(display = 41)))
        assertEquals(listOf(41), park.left(2_000, all = true))
        assertTrue(park.displays.isEmpty())
    }
}
