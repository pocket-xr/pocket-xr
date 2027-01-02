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
    fun theOneWithTheEyeIsSetLikeTheAura() {
        // 6doftest4: with the Eye Pocket XR turns the One's 6DoF on last and off first, as on the Aura.
        fun g(stereo: Int? = 0, ultrawide: Int = 0, anchor: Int? = 0, size: Float = 1.2f) = SteadyMode.Glasses(stereo, ultrawide, anchor, size, 1.2f)
        val app = SteadyMode.appAnchor(GlassesModel.ONE, eye = true)
        assertTrue(app)
        assertEquals(SteadyMode.Step.WAIT, SteadyMode.next(true, g(anchor = null), sixDof = true, appAnchor = app))
        assertEquals(SteadyMode.Step.ULTRAWIDE_ON, SteadyMode.next(true, g(), sixDof = true, appAnchor = app))
        assertEquals(SteadyMode.Step.ANCHOR_ON, SteadyMode.next(true, g(ultrawide = 1), sixDof = true, appAnchor = app))
        assertEquals(SteadyMode.Step.DONE, SteadyMode.next(true, g(ultrawide = 1, anchor = 1), sixDof = true, appAnchor = app))
        assertEquals(SteadyMode.Step.ANCHOR_OFF, SteadyMode.next(false, g(ultrawide = 1, anchor = 1), sixDof = true, appAnchor = app))
    }

    @Test
    fun anAnchorPocketXrDidNotAskForIsStillTheUsers() {
        // Aura: always Pocket XR's, as before 6doftest4.
        assertTrue(SteadyMode.anchorIsOurs(appAnchor = true, sixDof = false, oneFamily = false))
        // One with the Eye: Pocket XR's only while Steady mode in 6DoF set it.
        assertTrue(SteadyMode.anchorIsOurs(appAnchor = true, sixDof = true, oneFamily = true))
        assertFalse(SteadyMode.anchorIsOurs(appAnchor = true, sixDof = false, oneFamily = true))
        assertTrue(SteadyMode.ownAnchor(SteadyMode.anchorIsOurs(appAnchor = true, sixDof = false, oneFamily = true), anchor = 1))
        // One without the Eye: never Pocket XR's.
        assertFalse(SteadyMode.anchorIsOurs(appAnchor = false, sixDof = false, oneFamily = true))
    }

    @Test
    fun aRefused6DofIsSaidOnTheOneSeriesOnly() {
        assertTrue(SteadyMode.sixDofNotSaid(sixDof = true, appAnchor = true, oneFamily = true, anchor = 0))
        assertTrue(SteadyMode.sixDofNotSaid(sixDof = true, appAnchor = true, oneFamily = true, anchor = null))
        assertFalse(SteadyMode.sixDofNotSaid(sixDof = true, appAnchor = true, oneFamily = true, anchor = 1))
        assertFalse(SteadyMode.sixDofNotSaid(sixDof = false, appAnchor = true, oneFamily = true, anchor = 0))
        assertFalse(SteadyMode.sixDofNotSaid(sixDof = true, appAnchor = true, oneFamily = false, anchor = 0))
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
    fun exitUndoesSteadyModeIn6Dof() {
        // 6doftest4, Mike's Aura log (13 December 2026): started 2D, no Ultrawide, anchor off; left in Steady mode in 6DoF.
        assertEquals(Step.ANCHOR_OFF, ExitRestore.next(0, 0, 0, 1, firstAnchor = 0, anchor = 1))
        assertEquals(Step.WAIT, ExitRestore.next(0, 0, 0, 1, firstAnchor = 0, anchor = null))
        assertEquals(Step.ULTRAWIDE_OFF, ExitRestore.next(0, 0, 0, 1, firstAnchor = 0, anchor = 0))
        assertEquals(Step.WAIT, ExitRestore.next(0, 0, 0, null, firstAnchor = 0, anchor = 0))
        assertEquals(Step.DONE, ExitRestore.next(0, 0, 0, 0, firstAnchor = 0, anchor = 0))
        // Ultrawide off before 3D comes back: 3D cannot be set in Ultrawide.
        assertEquals(Step.ULTRAWIDE_OFF, ExitRestore.next(1, 0, 0, 1))
        assertEquals(Step.TO_2D, ExitRestore.next(0, 0, 1, 0))
        // An anchor the user had on at the start stays on, and one never read is left alone.
        assertEquals(Step.DONE, ExitRestore.next(0, 1, 0, 1, firstAnchor = 1, anchor = 1))
        assertEquals(Step.DONE, ExitRestore.next(0, 1, 0, 1, firstAnchor = null, anchor = 1))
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
