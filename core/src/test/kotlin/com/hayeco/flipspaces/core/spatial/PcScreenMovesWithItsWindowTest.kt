package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A PC screen closes when its window's display goes, not when a resize gives its window a new one (vivo, 30 Dec 2026). */
class PcScreenMovesWithItsWindowTest {
    private val pc = PanelDisplays.displayName("Экран PC")

    @Test fun aResizedWindowsNewDisplayKeepsTheSession() {
        // The displays in the logs: opened on 73, arranged onto 76, then onto 78 when another window closed.
        assertFalse(PanelDisplays.leftItsWindow(73, 76, pc))
        assertFalse(PanelDisplays.leftItsWindow(76, 78, pc))
    }

    @Test fun thePhonesOwnScreenOrTheGlassesEndIt() {
        assertTrue(PanelDisplays.leftItsWindow(73, 0, "Built-in Screen"))
        assertTrue(PanelDisplays.leftItsWindow(73, 61, "XREAL 1 Pro+"))
        assertTrue(PanelDisplays.leftItsWindow(73, 61, null))
        assertTrue(PanelDisplays.leftItsWindow(73, 5, PanelDisplays.RIG_NAME))
    }

    @Test fun aPcScreenNotInAWindowStays() {
        assertFalse(PanelDisplays.leftItsWindow(0, 61, "XREAL 1 Pro+"))
        assertFalse(PanelDisplays.leftItsWindow(-1, 0, "Built-in Screen"))
        assertFalse(PanelDisplays.leftItsWindow(73, 73, pc))
    }
}
