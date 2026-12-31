package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.FilmSteady.After
import com.hayeco.flipspaces.core.spatial.FilmSteady.Wait
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class FilmSteadyTest {
    private val space = FilmSteady.Now(offered = true, ready = true, steady = false, refused = false)

    @Test fun fromTheNormalSpaceSteadyModeComesOn() = assertTrue(FilmSteady.comesOn(space))

    @Test fun otherwiseItOpensAsBefore() {
        assertFalse(FilmSteady.comesOn(space.copy(offered = false)))
        assertFalse(FilmSteady.comesOn(space.copy(ready = false)))
        assertFalse(FilmSteady.comesOn(space.copy(steady = true)))
        assertFalse(FilmSteady.comesOn(space.copy(refused = true)))
    }

    private fun wait(ms: Long, ultrawide: Boolean = false, active: Boolean = false, changing: Boolean = false, ready: Boolean = true) =
        FilmSteady.waiting(ultrawide, active, changing, ready, ms)

    @Test fun itOpensOnceTheWidePictureIsUpAndSettled() {
        assertEquals(Wait.STAY, wait(500))
        assertEquals(Wait.STAY, wait(8_000, active = true, changing = true))
        assertEquals(Wait.STAY, wait(9_000, ultrawide = true, active = true, changing = true))
        assertEquals(Wait.STAY, wait(9_000, ultrawide = true, active = true, ready = false))
        assertEquals(Wait.OPEN, wait(9_000, ultrawide = true, active = true))
    }

    @Test fun glassesThatRefuseGiveFullScreen() {
        assertEquals(Wait.STAY, wait(9_000, changing = true))
        assertEquals(Wait.FULL_SCREEN, wait(9_000))
        assertEquals(Wait.FULL_SCREEN, wait(31_000, active = true, changing = true))
    }

    @Test fun longAfterItIsNotOpenedAtAll() = assertEquals(Wait.DROP, wait(61_000, ultrawide = true, active = true))

    @Test fun steadyModeThatWasNeverUsedGoes() {
        assertEquals(After.STAY, FilmSteady.after(open = true, active = true, changing = false, awayMs = 0))
        assertEquals(After.STAY, FilmSteady.after(open = false, active = true, changing = false, awayMs = 1_000))
        assertEquals(After.STAY, FilmSteady.after(open = false, active = true, changing = true, awayMs = 9_000))
        assertEquals(After.LEAVE, FilmSteady.after(open = false, active = true, changing = false, awayMs = 9_000))
        assertEquals(After.FORGET, FilmSteady.after(open = false, active = false, changing = false, awayMs = 9_000))
    }
}
