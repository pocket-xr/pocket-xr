package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased: Presentation mode for glasses a phone only mirrors to (an Oppo Find N5 on ColorOS). */
class PresentedSpaceTest {
    private val presentation = DisplayFlags.FLAG_PRESENTATION
    private val privatePresentation = DisplayFlags.FLAG_PRESENTATION or DisplayFlags.FLAG_PRIVATE

    @Test
    fun aMirroredOrRefusedDisplayThatTakesAPresentationIsPresented() {
        assertTrue(PresentedSpace.wanted(mirror = true, refused = false, flags = presentation))
        assertTrue(PresentedSpace.wanted(mirror = false, refused = true, flags = presentation))
    }

    @Test
    fun anExtendedDisplayOpensTheSpaceOnItAsBefore() {
        assertFalse(PresentedSpace.wanted(mirror = false, refused = false, flags = presentation))
    }

    @Test
    fun aDisplayThatRefusesAPresentationIsNotPresented() {
        assertFalse(PresentedSpace.wanted(mirror = true, refused = true, flags = 0))
        assertFalse(PresentedSpace.wanted(mirror = true, refused = true, flags = privatePresentation))
    }

    @Test
    fun aPresentedSpaceDrawsOnTheGlassesAndHoldsNoTaskThere() {
        assertEquals(7, PresentedSpace.drawnOn(activityDisplay = 0, presentedOn = 7))
        assertEquals(PresentedSpace.NONE, PresentedSpace.taskDisplay(openedOn = 7, presentedOn = 7))
        // Opened on the glasses themselves: nothing changes.
        assertEquals(7, PresentedSpace.drawnOn(activityDisplay = 7, presentedOn = PresentedSpace.NONE))
        assertEquals(7, PresentedSpace.taskDisplay(openedOn = 7, presentedOn = PresentedSpace.NONE))
        assertFalse(SpaceUnplug.holdOnOpen(PresentedSpace.taskDisplay(7, 7)))
        assertTrue(SpaceUnplug.closeOnRemoved(7, 7))
    }

    @Test
    fun theShellStartsAPresentedSpaceOnThePhoneWithTheGlassesInItsExtra() {
        val cmd = PresentedSpace.shellCommand(12, "pkg/.spatial.SpaceActivity", "present_on")
        assertEquals("0", cmd[cmd.indexOf("--display") + 1])
        assertEquals(listOf("--ei", "present_on", "12"), cmd.takeLast(3))
        assertTrue("--windowingMode" !in cmd)
    }
}
