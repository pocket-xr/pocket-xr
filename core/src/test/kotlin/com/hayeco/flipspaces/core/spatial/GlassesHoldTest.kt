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
    fun holdingIsSpatialAnchorOrHoverOutsideUltrawide() {
        assertTrue(GlassesHold.holding(spatialAnchor = 1, spaceMode = 1, ultrawide = 0))
        assertTrue(GlassesHold.holding(spatialAnchor = 0, spaceMode = GlassesControl.SPACE_HOVER, ultrawide = 0))
        assertFalse(GlassesHold.holding(spatialAnchor = 0, spaceMode = 1, ultrawide = 0))
        // Steady mode's canvas is drawn still already.
        assertFalse(GlassesHold.holding(spatialAnchor = 1, spaceMode = 1, ultrawide = 1))
        // Nothing read yet: Pocket XR's own tracking.
        assertFalse(GlassesHold.holding(spatialAnchor = null, spaceMode = null, ultrawide = null))
    }

    @Test
    fun onlyTheAuraIsOffered() {
        assertTrue(GlassesHold.offeredOn(GlassesModel.AURA))
        assertFalse(GlassesHold.offeredOn(GlassesModel.ONE))
        assertFalse(GlassesHold.offeredOn(null))
    }

    @Test
    fun spatialAnchorIsTurnedOnWithTheSettingAndBoundedTries() {
        val ok = { tries: Int, since: Long -> GlassesHold.turnOn(true, true, 0, 0, false, tries, since) }
        assertTrue(ok(0, Long.MAX_VALUE / 2))
        assertFalse("too soon after the last", ok(1, GlassesHold.ON_RETRY_MS - 1))
        assertTrue(ok(1, GlassesHold.ON_RETRY_MS))
        assertFalse("tries used up", ok(GlassesHold.ON_TRIES, Long.MAX_VALUE / 2))
        assertFalse("setting off", GlassesHold.turnOn(false, true, 0, 0, false, 0, Long.MAX_VALUE / 2))
        assertFalse("not the Aura", GlassesHold.turnOn(true, false, 0, 0, false, 0, Long.MAX_VALUE / 2))
        assertFalse("already on", GlassesHold.turnOn(true, true, 1, 0, false, 0, Long.MAX_VALUE / 2))
        assertFalse("unread", GlassesHold.turnOn(true, true, null, 0, false, 0, Long.MAX_VALUE / 2))
        assertFalse("Ultrawide", GlassesHold.turnOn(true, true, 0, 1, false, 0, Long.MAX_VALUE / 2))
        assertFalse("Steady mode", GlassesHold.turnOn(true, true, 0, 0, true, 0, Long.MAX_VALUE / 2))
    }

    @Test
    fun theLinkOpenAutoOffLeavesTheAnchorOnWithTheSetting() {
        assertTrue(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = true, sixDofHold = false, headTracking = true))
        assertFalse(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = true, sixDofHold = false, headTracking = true, glassesHold = true))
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
    fun holdOnSendsTheSetAndCountsItsTries() {
        val io = Io()
        val c = GlassesDisplayCommands(io)
        c.linkOpened(menuSettings = true)
        c.holdOn(10_000L)
        assertEquals(1, io.count(GlassesControl.SPATIAL_ANCHOR_SET))
        assertTrue("on: field 1 = 1", ControlWire.hex(io.last(GlassesControl.SPATIAL_ANCHOR_SET)).endsWith("1a020801"))
        assertEquals(1, c.holdOnTries)
        assertEquals(10_000L, c.holdOnSentMs)
        // A new link counts from nothing.
        c.linkOpened(menuSettings = true)
        assertEquals(0, c.holdOnTries)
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
}
