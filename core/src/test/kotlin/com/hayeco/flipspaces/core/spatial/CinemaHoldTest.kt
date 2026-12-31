package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.CinemaHold.Send
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaHoldTest {
    private val follow = GlassesControl.SPACE_FOLLOW
    private val hover = GlassesControl.SPACE_HOVER
    private fun CinemaHold.at(ms: Long, mode: Int?, film: Boolean = true, ready: Boolean = true, user: Boolean = false) =
        step(CinemaHold.Now(film, ready, mode, user, ms))

    @Test
    fun theAnchorGoesOnOnceForTheFilmAndOffAfterIt() {
        val c = CinemaHold()
        assertEquals(Send.NOTHING, c.at(0, follow, film = false))
        assertEquals(Send.NOTHING, c.at(50, follow, ready = false))
        assertTrue(c.active)
        assertEquals(Send.HOVER, c.at(100, follow))
        assertEquals(Send.NOTHING, c.at(150, follow))
        assertEquals(Send.NOTHING, c.at(1_100, hover))
        assertEquals(Send.RESET_FOLLOW, c.at(9_000, hover, film = false))
        assertFalse(c.active)
        assertEquals(Send.NOTHING, c.at(9_050, hover, film = false))
    }

    @Test
    fun theUsersButtonWinsDuringTheFilm() {
        val c = CinemaHold()
        c.at(0, follow)
        c.at(1_000, hover)
        // They press it off: it is not put back on.
        assertEquals(Send.NOTHING, c.at(60_000, follow))
        assertEquals(Send.NOTHING, c.at(120_000, follow))
    }

    @Test
    fun theUsersOwnAnchorIsLeftAsItWas() {
        val c = CinemaHold()
        assertEquals(Send.NOTHING, c.at(0, hover, user = true))
        assertEquals(Send.NOTHING, c.at(5_000, hover, film = false, user = true))
    }

    @Test
    fun hoverLeftOverFromBeforeIsEndedAfterTheFilm() {
        val c = CinemaHold()
        assertEquals(Send.NOTHING, c.at(0, hover))
        assertEquals(Send.RESET_FOLLOW, c.at(5_000, hover, film = false))
    }

    @Test
    fun glassesThatDoNotTakeItAreAskedThreeTimes() {
        val c = CinemaHold()
        val sent = (0L..60_000L step 50).count { c.at(it, follow) == Send.HOVER }
        assertEquals(CinemaHold.TRIES, sent)
        // It may have been taken late, so follow is still made sure of.
        assertEquals(Send.RESET_FOLLOW, c.at(61_000, follow, film = false))
    }

    @Test
    fun aNewLinkKeepsWhatIsOursAndTheUsersOff() {
        val c = CinemaHold()
        c.at(0, follow)
        c.at(1_000, hover)
        c.linkClosed()
        assertEquals(Send.NOTHING, c.at(5_000, null))
        assertEquals(Send.NOTHING, c.at(6_000, follow))
        assertEquals(Send.RESET_FOLLOW, c.at(7_000, hover, film = false))
    }

    @Test
    fun anAskLostWithItsLinkIsMadeAgain() {
        val c = CinemaHold()
        assertEquals(Send.HOVER, c.at(0, follow))
        c.linkClosed()
        assertEquals(Send.HOVER, c.at(500, follow))
    }

    @Test
    fun theScreenSizeGoesInStepsAndStopsAtTheGlassesRange() {
        assertEquals(0.9f, CinemaHold.nextSize(0.8f, 1.3f, bigger = true)!!, 0.001f)
        assertEquals(0.8f, CinemaHold.nextSize(0.85f, 1.3f, bigger = false)!!, 0.001f)
        assertEquals(null, CinemaHold.nextSize(0.8f, 1.3f, bigger = false))
        assertEquals(1.3f, CinemaHold.nextSize(1.25f, 1.3f, bigger = true)!!, 0.001f)
        assertEquals(null, CinemaHold.nextSize(1.3f, 1.3f, bigger = true))
        // Not read yet: nothing is guessed.
        assertEquals(null, CinemaHold.nextSize(null, null, bigger = true))
    }

    @Test
    fun theDistanceGoesInMetresAndStopsAtTheGlassesRange() {
        assertEquals(5f, CinemaHold.nextDistance(null, null, null, further = true)!!, 0.001f)
        assertEquals(3f, CinemaHold.nextDistance(4f, 1f, 10f, further = false)!!, 0.001f)
        assertEquals(null, CinemaHold.nextDistance(1f, 1f, 10f, further = false))
        assertEquals(null, CinemaHold.nextDistance(10f, 1f, 10f, further = true))
        assertEquals(10f, CinemaHold.nextDistance(9.6f, 1f, 10f, further = true)!!, 0.001f)
    }

    @Test
    fun aDistanceTheGlassesTookIsWhereTheNextPressStarts() {
        val wire = mutableListOf<ByteArray>()
        val c = GlassesDisplayCommands(object : GlassesDisplayCommands.Io {
            override fun send(bytes: ByteArray): Boolean = wire.add(bytes)
            override fun log(line: String) = Unit
        })
        fun answer(result: Long) {
            val sent = wire.last { ControlWire.typeOf(it) == GlassesControl.DEPTH_SET }
            c.received(ControlMessage.Rpc(GlassesControl.DEPTH_SET, GlassesWarpTest.idOf(sent) and 0x7FFFFFFF, result, 6))
        }
        c.cinemaDistance(5f)
        answer(5004L)
        assertEquals(null, c.cinemaDepth)
        c.cinemaDistance(5f)
        answer(0L)
        assertEquals(5f, c.cinemaDepth!!, 0.001f)
    }

    @Test
    fun aSizeTheGlassesTookIsKeptThoughAnOldReadAnsweredFirst() {
        val wire = mutableListOf<ByteArray>()
        val c = GlassesDisplayCommands(object : GlassesDisplayCommands.Io {
            override fun send(bytes: ByteArray): Boolean = wire.add(bytes)
            override fun log(line: String) = Unit
        })
        c.cinemaSize(1f)
        assertEquals(listOf(GlassesControl.SCREEN_SIZE_SET), wire.map { ControlWire.typeOf(it) })
        c.received(ControlMessage.Rpc(GlassesControl.SCREEN_SIZE_SET, GlassesWarpTest.idOf(wire.last()) and 0x7FFFFFFF, 0L, 6))
        assertEquals(1f, c.screenSize!!, 0.001f)
    }

    @Test
    fun aRefusedRecenterIsKnownSoTheAnchorIsTakenAfresh() {
        val wire = mutableListOf<ByteArray>()
        val c = GlassesDisplayCommands(object : GlassesDisplayCommands.Io {
            override fun send(bytes: ByteArray): Boolean = wire.add(bytes)
            override fun log(line: String) = Unit
        })
        c.recenter()
        assertFalse(c.takeRecenterRefused())
        c.received(ControlMessage.Rpc(GlassesControl.RECENTER, GlassesWarpTest.idOf(wire.last()) and 0x7FFFFFFF, 5004L, 6))
        assertTrue(c.takeRecenterRefused())
        assertFalse(c.takeRecenterRefused())
    }
}
