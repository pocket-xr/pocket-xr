package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.GlassesReady.From
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class AfterExitTest {
    @Test
    fun aProcessAndroidStartsAgainAfterExitStaysQuiet() {
        // Crr66's S20: the pointer service kept the process; Android may also start it again on its own.
        assertFalse(AfterExit.readyServiceStarts(exited = true, from = From.APP_START))
        assertFalse(AfterExit.cursorWindow(exited = true))
    }

    @Test
    fun anUpdateOrPocketXrOpenedEndsTheExit() {
        for (from in listOf(From.UPDATE, From.PHONE_SCREEN)) {
            assertTrue(from.name, AfterExit.clearedBy(from))
            assertTrue(from.name, AfterExit.readyServiceStarts(exited = true, from = from))
        }
    }

    @Test
    fun withoutExitEverythingAsBefore() {
        for (from in From.entries) assertTrue(AfterExit.readyServiceStarts(exited = false, from = from))
        assertTrue(AfterExit.cursorWindow(exited = false))
    }
}
