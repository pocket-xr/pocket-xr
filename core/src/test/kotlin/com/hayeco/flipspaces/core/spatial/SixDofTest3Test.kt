package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.ExitRestore.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6doftest3: MrPopkorn's XREAL One with the Eye (9 December 2026). */
class SixDofTest3Test {
    @Test
    fun anEyeSeenOnceIsRememberedForTheModel() {
        val after = XrealEye.remember(GlassesModel.ONE, seenNow = true, remembered = emptySet())
        assertTrue(GlassesModel.ONE.key in after)
        assertTrue(XrealEye.known(GlassesModel.ONE, seenNow = false, remembered = after))
        assertFalse(XrealEye.known(GlassesModel.ONE_PRO, seenNow = false, remembered = after))
        assertFalse(XrealEye.known(GlassesModel.ONE, seenNow = false, remembered = emptySet()))
        // Not the One family: never.
        assertFalse(XrealEye.known(GlassesModel.AURA, seenNow = true, remembered = setOf(GlassesModel.AURA.key)))
        assertEquals(emptySet<String>(), XrealEye.remember(GlassesModel.AURA, seenNow = true, remembered = emptySet()))
        assertEquals(after, XrealEye.remember(GlassesModel.ONE, seenNow = false, remembered = after))
    }

    @Test
    fun theReportSaysARememberedEye() {
        assertTrue(XrealEye.reportLine(GlassesModel.ONE, emptyList(), remembered = true)!!.contains("seen before"))
        assertTrue(XrealEye.reportLine(GlassesModel.ONE, emptyList())!!.startsWith("XREAL Eye: not seen"))
    }

    @Test
    fun theirOwnAnchorOnlyCountsWherePocketXrDoesNotSetIt() {
        assertTrue(SteadyMode.ownAnchor(appAnchor = false, anchor = 1))
        assertFalse(SteadyMode.ownAnchor(appAnchor = false, anchor = 0))
        assertFalse(SteadyMode.ownAnchor(appAnchor = false, anchor = null))
        assertFalse(SteadyMode.ownAnchor(appAnchor = true, anchor = 1))
    }

    @Test
    fun exitPutsBack2dThenUltrawide() {
        // Never read: nothing to put back.
        assertEquals(Step.DONE, ExitRestore.next(null, null, 1, 0))
        // Started in 2D with Ultrawide (his DeX set-up), left in 3D.
        assertEquals(Step.TO_2D, ExitRestore.next(0, 1, 1, 0))
        assertEquals(Step.WAIT, ExitRestore.next(0, 1, null, null))
        assertEquals(Step.WAIT, ExitRestore.next(0, 1, 0, null))
        assertEquals(Step.ULTRAWIDE_ON, ExitRestore.next(0, 1, 0, 0))
        assertEquals(Step.DONE, ExitRestore.next(0, 1, 0, 1))
        // Started in 2D without Ultrawide: 2D is enough.
        assertEquals(Step.DONE, ExitRestore.next(0, 0, 0, 0))
        assertEquals(Step.DONE, ExitRestore.next(0, null, 0, null))
        // Started in 3D: left in 3D.
        assertEquals(Step.DONE, ExitRestore.next(1, null, 1, null))
    }

    @Test
    fun anOpenControlCenterMovesInFrontOnRecentre() {
        val c = ControlCenter()
        c.moveTo(40f, 5f)
        assertFalse(c.isOpen)
        c.open(10f, 0f, 100L, ControlPage.MAIN)
        c.moveTo(-30f, 2f)
        assertEquals(-30f, c.yaw, 0.001f)
        assertEquals(2f, c.pitch, 0.001f)
        assertEquals(100L, c.openedAtMs)
        assertTrue(c.isOpen)
    }
}
