package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #273: a Luma Ultra on a neckband, whose head turns became tilts after the start check met glasses facing down. */
class LumaUltraLayoutTest {
    // The log's start reading, 103 degrees from up on the glasses' own layout
    private val facingDown = Vec3(-0.33f, -2.21f, 9.56f)
    private val picked = AxisMap.entries.first { it.label == "x right, y front, z up" }

    private fun check(product: Int, reading: Vec3, inUse: AxisMap, bridge: Boolean = true, switches: VitureAxes = VitureAxes()) =
        GravityAxes.check(GravityAxes.Rest(reading, "start"), inUse, AxisMap.DEFAULT, VitureDevices.layoutKnown(product, bridge, switches)).axes

    @Test fun `a Luma Ultra facing down at the start keeps its layout`() {
        for (product in FollowDefault.LUMA_ULTRA) assertNull(check(product, facingDown, AxisMap.DEFAULT))
    }

    @Test fun `the wrong layout saved before goes back to its own once worn`() =
        assertEquals(AxisMap.DEFAULT, check(0x1104, Vec3(0.02f, 9.40f, -2.88f), picked))

    @Test fun `other VITURE glasses keep the safety net`() {
        assertEquals(picked, check(0x1131, facingDown, AxisMap.DEFAULT))
        assertFalse(VitureDevices.layoutKnown(null, true, VitureAxes()))
        assertTrue(VitureDevices.layoutKnown(0x1101, true, VitureAxes()))
    }

    @Test fun `a swap left on for another pair is still turned back`() {
        val swapped = VitureAxes(swapTurnTilt = true)
        val back = check(0x1104, swapped.apply(Vec3(0f, 9.81f, 0f)), AxisMap.DEFAULT, switches = swapped)
        assertNotNull(back)
        for (v in listOf(Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f))) assertEquals(v, back!!.apply(swapped.apply(v)))
    }

    @Test fun `up and down flipped alone does not touch which way is up`() =
        assertTrue(VitureDevices.layoutKnown(0x1104, true, VitureAxes(flipUpDown = true)))

    @Test fun `axes nothing has confirmed keep the safety net`() =
        assertEquals(picked, check(0x1104, facingDown, AxisMap.DEFAULT, bridge = false))
}
