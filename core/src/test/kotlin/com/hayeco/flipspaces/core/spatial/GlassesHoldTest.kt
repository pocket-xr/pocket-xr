package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (Mike, 19 Dec 2026): the Aura holds the Space's windows itself, and the Space stops turning them twice. */
class GlassesHoldTest {
    private class Io : GlassesDisplayCommands.Io {
        val wire = mutableListOf<ByteArray>()
        val lines = mutableListOf<String>()
        override fun send(bytes: ByteArray): Boolean {
            wire += bytes
            return true
        }
        override fun log(line: String) {
            lines += line
        }
        fun last(type: Int) = wire.last { ControlWire.typeOf(it) == type }
        fun count(type: Int) = wire.count { ControlWire.typeOf(it) == type }
    }

    private fun reply(type: Int, request: ByteArray, value: Long) =
        ControlMessage.Rpc(type, GlassesWarpTest.idOf(request) and 0x7FFFFFFF, 0L, 6, value = value)

    @Test
    fun holdingIsHoverOrSpatialAnchorIn2dOutsideUltrawide() {
        // The Aura's anchor mode (hover) holds in 3D and 2D.
        assertTrue(GlassesHold.holding(spatialAnchor = 0, spaceMode = GlassesControl.SPACE_HOVER, ultrawide = 0, stereo = 1))
        assertTrue(GlassesHold.holding(spatialAnchor = 0, spaceMode = GlassesControl.SPACE_HOVER, ultrawide = 0, stereo = 0))
        // Spatial Anchor held the Space in 2D (10 Nov), not in 3D (anchortest1, 19 Dec).
        assertTrue(GlassesHold.holding(spatialAnchor = 1, spaceMode = 1, ultrawide = 0, stereo = 0))
        assertFalse(GlassesHold.holding(spatialAnchor = 1, spaceMode = 1, ultrawide = 0, stereo = 1))
        assertFalse(GlassesHold.holding(spatialAnchor = 0, spaceMode = 1, ultrawide = 0, stereo = 1))
        // Steady mode's canvas is drawn still already.
        assertFalse(GlassesHold.holding(spatialAnchor = 0, spaceMode = GlassesControl.SPACE_HOVER, ultrawide = 1, stereo = 0))
        // Nothing read yet: Pocket XR's own tracking.
        assertFalse(GlassesHold.holding(spatialAnchor = null, spaceMode = null, ultrawide = null, stereo = null))
    }

    @Test
    fun theAuraAndTheOneSeriesAreOffered() {
        assertTrue(GlassesHold.offeredOn(GlassesModel.AURA))
        assertFalse(GlassesHold.userOnly(GlassesModel.AURA))
        for (m in listOf(GlassesModel.ONE, GlassesModel.ONE_PRO, GlassesModel.ONE_PRO_PLUS, GlassesModel.ONE_S)) {
            assertTrue(GlassesHold.offeredOn(m))
            assertTrue(GlassesHold.userOnly(m))
        }
        assertFalse(GlassesHold.offeredOn(null))
    }

    @Test
    fun theOneSeriesHoldsOnlyOnTheUsersHover() {
        // Hover seen after follow, outside Ultrawide (unread there unless Steady mode was used).
        assertTrue(GlassesHold.holdingUserOnly(GlassesControl.SPACE_HOVER, ultrawide = null, user = true))
        assertTrue(GlassesHold.holdingUserOnly(GlassesControl.SPACE_HOVER, ultrawide = 0, user = true))
        // A hover read with no change from follow seen could mean something else on these glasses.
        assertFalse(GlassesHold.holdingUserOnly(GlassesControl.SPACE_HOVER, ultrawide = null, user = false))
        assertFalse(GlassesHold.holdingUserOnly(GlassesControl.SPACE_FOLLOW, ultrawide = null, user = true))
        assertFalse(GlassesHold.holdingUserOnly(GlassesControl.SPACE_HOVER, ultrawide = 1, user = true))
        assertTrue(GlassesHold.line(0, GlassesControl.SPACE_HOVER, null, 1, user = false, userOnly = true).contains("not held"))
        assertTrue(GlassesHold.line(0, GlassesControl.SPACE_HOVER, null, 1, user = true, userOnly = true).contains("head locked"))
    }

    @Test
    fun aChangeOnTheGlassesIsSeenByTheQuietReadsAndLoggedOnce() {
        val io = Io()
        val c = GlassesDisplayCommands(io)
        c.linkOpened(menuSettings = true)
        c.received(reply(GlassesControl.SPATIAL_ANCHOR_GET, io.last(GlassesControl.SPATIAL_ANCHOR_GET), 0))
        c.received(reply(GlassesControl.SPACE_MODE_GET, io.last(GlassesControl.SPACE_MODE_GET), 1))
        assertEquals(0, c.spatialAnchor)
        val before = io.lines.size
        // The same answer again: nothing logged.
        c.readHold()
        c.received(reply(GlassesControl.SPATIAL_ANCHOR_GET, io.last(GlassesControl.SPATIAL_ANCHOR_GET), 0))
        c.received(reply(GlassesControl.SPACE_MODE_GET, io.last(GlassesControl.SPACE_MODE_GET), 1))
        assertEquals(before, io.lines.size)
        // The user presses the glasses' button (hover) and turns Spatial Anchor on in their menu.
        c.readHold()
        c.received(reply(GlassesControl.SPATIAL_ANCHOR_GET, io.last(GlassesControl.SPATIAL_ANCHOR_GET), 1))
        c.received(reply(GlassesControl.SPACE_MODE_GET, io.last(GlassesControl.SPACE_MODE_GET), 0))
        assertEquals(1, c.spatialAnchor)
        assertEquals(GlassesControl.SPACE_HOVER, c.spaceMode)
        assertEquals(before + 2, io.lines.size)
    }

    @Test
    fun unansweredQuietReadsAreDroppedNotPiledUp() {
        val io = Io()
        val c = GlassesDisplayCommands(io)
        repeat(GlassesDisplayCommands.QUIET_UNANSWERED_MAX / 2) { c.readHold() }
        assertTrue(io.lines.none { it.contains("unanswered") })
        c.readHold()
        assertTrue(io.lines.any { it.contains("unanswered") })
    }

    @Test
    fun hoverIsTheUsersOwnOnlyWhenItAppearsOnASettledLink() {
        val f = GlassesControl.SPACE_FOLLOW
        val h = GlassesControl.SPACE_HOVER
        assertTrue(GlassesHold.userChose(f, h, settled = true, steadyBusy = false, stereoChanging = false))
        // Found as the link opens: left over, so follow is sent as before.
        assertFalse(GlassesHold.userChose(null, h, settled = true, steadyBusy = false, stereoChanging = false))
        assertFalse(GlassesHold.userChose(f, h, settled = false, steadyBusy = false, stereoChanging = false))
        // Left by Steady mode or a 2D / 3D change.
        assertFalse(GlassesHold.userChose(f, h, settled = true, steadyBusy = true, stereoChanging = false))
        assertFalse(GlassesHold.userChose(f, h, settled = true, steadyBusy = false, stereoChanging = true))
        assertFalse(GlassesHold.userChose(h, f, settled = true, steadyBusy = false, stereoChanging = false))
    }
}
