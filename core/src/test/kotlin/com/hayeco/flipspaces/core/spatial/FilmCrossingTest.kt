package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.Bounds
import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.pointer.HomeEvent
import com.hayeco.flipspaces.core.pointer.PadSignal
import com.hayeco.flipspaces.core.pointer.Phase
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerController
import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmCrossingTest {
    private val film = FilmBeside.box(3840, 1080)
    private val frustum = ViewFrustum(3840, 1080, 102f)
    private val pixels = { _: Int -> Pair(1280, 720) }
    private val move = PadSignal.Move(0f, 0f, 4f, 0f)

    @Test
    fun theCursorGoesInAndOutAtTheSameSpot() {
        val space = SpatialPointer(frustum)
        val head = Quat.fromYawPitch(30f, -5f)
        space.placeAt(Point(film.left - 60f, 600f), head)
        assertFalse(FilmCrossing.enters(space.displayPixel(head)!!, film))
        space.handle(move, head, SpaceLayout(), pixels)
        val at = space.displayPixel(head)!!
        assertTrue("$at", FilmCrossing.enters(at, film))

        val android = PointerController(Bounds(0, 0, 3840, 1080))
        assertTrue(android.place(at))
        assertEquals(at, android.cursor)
        android.handle(PadSignal.Move(0f, 0f, -6f, 0f), 0L, emptyList())
        assertTrue(FilmCrossing.leaves(android.cursor, film))

        space.placeAt(android.cursor, head)
        val back = space.displayPixel(head)!!
        assertEquals(android.cursor.x, back.x, 1f)
        assertEquals(android.cursor.y, back.y, 1f)
        assertFalse(FilmCrossing.enters(back, film))
    }

    @Test
    fun aCursorHeldInTheRoomIsPlacedThere() {
        val space = SpatialPointer(frustum).apply { cursorFollowsHead = false }
        space.placeAt(Point(1500f, 500f), Quat.IDENTITY)
        assertEquals(1500f, space.displayPixel(Quat.IDENTITY)!!.x, 1f)
        // The view turned right: what it is on, and it, go left.
        assertTrue(space.displayPixel(Quat.fromYawPitch(10f, 0f))!!.x < 1300f)
    }

    @Test
    fun anEdgeNeverFlickers() {
        for (x in film.left - 30..film.left + 30) {
            val p = Point(x.toFloat(), 540f)
            assertFalse(FilmCrossing.enters(p, film) && FilmCrossing.leaves(p, film))
        }
        assertFalse(FilmCrossing.leaves(Point(film.left - 8f, 540f), film))
        assertFalse(FilmCrossing.enters(Point(film.left - 8f, 540f), film))
        assertTrue(FilmCrossing.leaves(Point(1800f, 540f), film.slid(200f)))
        assertTrue(FilmCrossing.leaves(Point(2000f, film.top - 20f), film))
    }

    @Test
    fun nothingHeldIsTakenAlong() {
        val android = PointerController(Bounds(0, 0, 3840, 1080))
        val was = android.cursor
        android.handle(PointerSignal.Down(pad = true), 0L, emptyList())
        assertFalse(android.place(Point(10f, 10f)))
        assertEquals(was, android.cursor)
    }

    @Test
    fun onlyTheUsersOwnMoveOrPressCrosses() {
        assertTrue(FilmCrossing.moves(move) && FilmCrossing.moves(PadSignal.Aim(0f, 0f)))
        assertTrue(FilmCrossing.begins(PointerSignal.Down(pad = true)))
        assertTrue(FilmCrossing.begins(PointerSignal.Scroll(0f, 0f, Phase.BEGIN)))
        val going = PointerSignal.Scroll(0f, 1f, Phase.UPDATE)
        assertFalse(FilmCrossing.begins(going))
        assertTrue(FilmCrossing.follows(going) && FilmCrossing.follows(PointerSignal.Up()))
        val hand = PointerSignal.ForHand(HandSide.RIGHT, PointerSignal.MoveTo(1f, 1f))
        assertFalse(FilmCrossing.moves(hand) || FilmCrossing.begins(hand) || FilmCrossing.pinches(hand))
        assertTrue(FilmCrossing.pinches(PointerSignal.ForHand(HandSide.RIGHT, PointerSignal.Down(pinch = true))))
        assertFalse(FilmCrossing.follows(PadSignal.Home(HomeEvent.CLICK)))
    }

    @Test
    fun theXIsOutsideTheFilmAndInViewAtEverySize() {
        for (size in FilmBeside.sizes.indices) {
            val box = FilmBeside.box(3840, 1080, size)
            val x = FilmCrossing.closeAt(box)
            val half = FilmCrossing.CLOSE_PX / 2f
            assertTrue("$size $x", x.y - half >= 90f || size == FilmBeside.sizes.size - 1 && x.y - half >= 0f)
            assertTrue(x.y + half < box.top - FilmCrossing.OUT_PX || x.x + half < box.left - FilmCrossing.OUT_PX)
            assertTrue(FilmCrossing.onClose(x, box) && FilmCrossing.leaves(x, box))
            assertFalse(FilmCrossing.onClose(Point(box.right - 60f, box.top + 1f), box) && box.top >= 170)
            assertTrue(FilmCrossing.nearClose(x, box))
        }
        assertFalse(FilmCrossing.nearClose(Point(1300f, 540f), film))
    }

    @Test
    fun aSpotsDirectionIsWhereTheCursorLands() {
        val space = SpatialPointer(frustum)
        val head = Quat.fromYawPitch(-20f, 4f)
        val at = FilmCrossing.closeAt(film)
        val back = space.displayPixel(head, Ray(Vec3.ZERO, space.directionOf(at, head)))!!
        assertEquals(at.x, back.x, 0.5f)
        assertEquals(at.y, back.y, 0.5f)
    }
}
