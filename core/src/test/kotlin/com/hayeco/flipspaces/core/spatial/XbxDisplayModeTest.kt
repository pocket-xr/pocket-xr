package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The XBX A01+'s 2D / 3D switch, from a tester's notes of 23 Dec 2026. Not run on the glasses by the project. */
class XbxDisplayModeTest {
    private val offered = listOf(Triple(1920, 1080, 60f), Triple(1920, 1080, 120f), Triple(640, 480, 60f))

    @Test
    fun theModeGoesAsFourBytes() {
        assertArrayEquals(byteArrayOf(0x13, 0, 0, 0), XbxDisplayMode.payload(XbxDisplayMode.of(true)))
        assertArrayEquals(byteArrayOf(0x11, 0, 0, 0), XbxDisplayMode.payload(XbxDisplayMode.of(false)))
        for (other in listOf(0, 1, 3, 0x12)) assertTrue(runCatching { XbxDisplayMode.payload(other) }.isFailure)
    }

    @Test
    fun theModeIsReadOnlyFromAnAnswerThatWorked() {
        assertEquals(XbxDisplayMode.MODE_HALF_SBS, XbxDisplayMode.modeOf(byteArrayOf(0, 0x13, 0, 0, 0)))
        assertNull(XbxDisplayMode.modeOf(byteArrayOf(1, 0x13)))
        assertNull(XbxDisplayMode.modeOf(byteArrayOf(0)))
    }

    @Test
    fun theMenuRowTogglesBetweenTheirOwnTwoModes() {
        assertEquals(XbxDisplayMode.MODE_HALF_SBS, AirDisplayMode.toggled(XbxDisplayMode.MODE_2D))
        assertEquals(XbxDisplayMode.MODE_2D, AirDisplayMode.toggled(XbxDisplayMode.MODE_HALF_SBS))
        assertTrue(AirDisplayMode.isSideBySide(XbxDisplayMode.MODE_HALF_SBS))
        assertFalse(AirDisplayMode.isSideBySide(XbxDisplayMode.MODE_2D))
        assertEquals("2D", AirDisplayMode.label(XbxDisplayMode.MODE_2D))
    }

    @Test
    fun inHalfSideBySideTheSpaceDrawsTwoEyesAt60Hz() {
        val plan = ViewModeChoice.plan(GlassesView.SBS_3D, offered, halfSideBySide = true)
        assertTrue(plan.half && plan.met && plan.eyesApart)
        assertEquals(0, plan.modeIndex)
        val eyes = ViewModeChoice.eyes(plan, 3840, 1080, 63f)
        assertEquals(2, eyes.size)
        assertTrue(eyes[0].offset != eyes[1].offset)
    }

    @Test
    fun twoDInHalfSideBySideIsTheSamePictureTwiceAndAsksForTheirTwoD() {
        val plan = ViewModeChoice.plan(GlassesView.FLAT_2D, offered, halfSideBySide = true)
        assertTrue(plan.half && !plan.met && !plan.eyesApart)
        assertFalse(ProtectedFlat.flatShown(plan))
        assertEquals(1, ViewModeChoice.eyes(plan, 3840, 1080, 63f).map { it.offset }.distinct().size)
    }

    @Test
    fun aWideDisplayWinsOverHalfAndWithoutHalfNothingChanges() {
        assertFalse(ViewModeChoice.plan(GlassesView.SBS_3D, offered + Triple(3840, 1080, 60f), halfSideBySide = true).half)
        assertEquals(StereoMode.MONO, ViewModeChoice.plan(GlassesView.SBS_3D, offered).draws)
    }

    @Test
    fun theGlassesAreNotSwitchedUntilTheUserPresses() {
        val asks = XbxStereoAsk()
        assertFalse(asks.ask(sideBySide = true, half = false))
        asks.userAsked()
        assertTrue(asks.ask(sideBySide = true, half = false))
        // Refused: not asked again on every display change, only on the next press.
        assertFalse(asks.ask(sideBySide = true, half = false))
        asks.userAsked()
        assertTrue(asks.ask(sideBySide = true, half = false))
    }

    @Test
    fun threeDTheyAreFoundInIsUndoneWhenTheViewIsTwoD() {
        assertTrue(XbxStereoAsk().ask(sideBySide = false, half = true))
        assertFalse(XbxStereoAsk().ask(sideBySide = false, half = false))
    }

    @Test
    fun theUsersThreeDComesBackWithTheNextSpaceButNotAfterAnUnplug() {
        val asks = XbxStereoAsk()
        asks.userAsked()
        assertTrue(asks.ask(sideBySide = true, half = false))
        asks.left()
        assertTrue(asks.ask(sideBySide = true, half = false))
        asks.unplugged()
        assertFalse(asks.ask(sideBySide = true, half = false))
    }
}
