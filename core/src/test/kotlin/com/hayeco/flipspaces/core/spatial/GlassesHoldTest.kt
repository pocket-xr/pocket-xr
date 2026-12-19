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
    fun onlyTheAuraIsOffered() {
        assertTrue(GlassesHold.offeredOn(GlassesModel.AURA))
        assertFalse(GlassesHold.offeredOn(GlassesModel.ONE))
        assertFalse(GlassesHold.offeredOn(null))
    }

    @Test
    fun hoverIsSentWithTheSettingOnceTheViewHasSettledWithBoundedTries() {
        val far = Long.MAX_VALUE / 2
        val follow = GlassesControl.SPACE_FOLLOW
        val ok = { tries: Int, since: Long -> GlassesHold.turnHover(true, true, follow, 0, false, false, tries, since) }
        assertTrue(ok(0, far))
        assertFalse("too soon after the last", ok(1, GlassesHold.HOVER_RETRY_MS - 1))
        assertTrue(ok(1, GlassesHold.HOVER_RETRY_MS))
        assertFalse("tries used up", ok(GlassesHold.HOVER_TRIES, far))
        assertFalse("setting off", GlassesHold.turnHover(false, true, follow, 0, false, false, 0, far))
        assertFalse("not the Aura", GlassesHold.turnHover(true, false, follow, 0, false, false, 0, far))
        assertFalse("already hover", GlassesHold.turnHover(true, true, GlassesControl.SPACE_HOVER, 0, false, false, 0, far))
        assertFalse("unread", GlassesHold.turnHover(true, true, null, 0, false, false, 0, far))
        assertFalse("Ultrawide", GlassesHold.turnHover(true, true, follow, 1, false, false, 0, far))
        assertFalse("Steady mode", GlassesHold.turnHover(true, true, follow, 0, true, false, 0, far))
        assertFalse("a 3D change waits", GlassesHold.turnHover(true, true, follow, 0, false, true, 0, far))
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
    fun holdHoverSendsSpaceModeHoverAndCountsItsTries() {
        val io = Io()
        val c = GlassesDisplayCommands(io)
        c.linkOpened(menuSettings = true)
        c.holdHover(10_000L)
        assertEquals(1, io.count(GlassesControl.SPACE_MODE))
        // Hover is 0, which proto3 leaves out: an empty field 3.
        assertTrue(ControlWire.hex(io.last(GlassesControl.SPACE_MODE)).endsWith("1a00"))
        assertEquals(1, c.holdHoverTries)
        assertEquals(10_000L, c.holdHoverSentMs)
        // A new link counts from nothing.
        c.linkOpened(menuSettings = true)
        assertEquals(0, c.holdHoverTries)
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

    private fun yawOf(q: Quat?) = Angles.of(q!!.forward).yawDeg

    @Test
    fun theSpaceIsDrawnWhereTheGlassesScreenIsUntilTheHeadTurnsPastItsEdge() {
        val t = GlassesHoldTurn()
        // The hold starts: the screen is where the head looks, level.
        val start = t.update(Quat.fromYawPitch(10f, 5f), 0L)
        assertFalse(start.recenter)
        assertEquals(10f, yawOf(start.pose), 0.1f)
        // Turns within the edge: the screen (and the drawn Space) stays put.
        val small = t.update(Quat.fromYawPitch(10f + GlassesHoldTurn.EDGE_DEG - 1f, 0f), 1_000L)
        assertFalse(small.recenter)
        assertEquals(10f, yawOf(small.pose), 0.1f)
        // Past the edge: the glasses recenter and the Space is drawn for the new heading.
        val far = t.update(Quat.fromYawPitch(60f, 0f), 2_000L)
        assertTrue(far.recenter)
        assertEquals(60f, yawOf(far.pose), 0.1f)
        assertEquals(1, t.recenters)
        // Not again within the gap, even past the edge.
        assertFalse(t.update(Quat.fromYawPitch(120f, 0f), 2_000L + GlassesHoldTurn.GAP_MS - 1).recenter)
        assertTrue(t.update(Quat.fromYawPitch(120f, 0f), 2_000L + GlassesHoldTurn.GAP_MS).recenter)
        // Pitch past its edge counts too, and the yaw wraps round 180.
        assertTrue(t.update(Quat.fromYawPitch(120f, GlassesHoldTurn.PITCH_EDGE_DEG + 5f), 10_000L).recenter)
        val w = GlassesHoldTurn()
        w.update(Quat.fromYawPitch(170f, 0f), 0L)
        assertFalse(w.update(Quat.fromYawPitch(-170f, 0f), 5_000L).recenter)
    }

    @Test
    fun aResetTakesTheNextHeadAsTheScreenAndNoHeadKeepsThePose() {
        val t = GlassesHoldTurn()
        t.update(Quat.fromYawPitch(0f, 0f), 0L)
        assertEquals(0f, yawOf(t.update(null, 100L).pose), 0.1f)
        t.reset()
        val again = t.update(Quat.fromYawPitch(90f, 0f), 200L)
        assertFalse(again.recenter)
        assertEquals(90f, yawOf(again.pose), 0.1f)
    }
}
