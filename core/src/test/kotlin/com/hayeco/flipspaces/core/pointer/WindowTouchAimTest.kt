package com.hayeco.flipspaces.core.pointer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WindowTouchAimTest {
    @Test fun sideBySideWindowMapsOntoOneEye() {
        // neckband6: 3840x1200 side by side, the pointer aims in one eye's 1920x1200.
        val p = WindowTouchAim.aim(3839f, 939f, 3840, 1200, 1920, 1200)!!
        assertEquals(1919.5f, p.x, 0.01f)
        assertEquals(939f, p.y, 0.01f)
        val left = WindowTouchAim.aim(0f, 829f, 3840, 1200, 1920, 1200)!!
        assertEquals(0f, left.x, 0.01f)
    }

    @Test fun centreStaysCentre() {
        val p = WindowTouchAim.aim(1920f, 600f, 3840, 1200, 1920, 1200)!!
        assertEquals(960f, p.x, 0.01f)
        assertEquals(600f, p.y, 0.01f)
    }

    @Test fun monoIsUnchanged() {
        val p = WindowTouchAim.aim(789f, 415f, 1920, 1080, 1920, 1080)!!
        assertEquals(789f, p.x, 0.01f)
        assertEquals(415f, p.y, 0.01f)
    }

    @Test fun outsideIsClampedAndNoSizeIsNull() {
        val p = WindowTouchAim.aim(-5f, 5000f, 1920, 1080, 1920, 1080)!!
        assertEquals(0f, p.x, 0.01f)
        assertEquals(1080f, p.y, 0.01f)
        assertNull(WindowTouchAim.aim(1f, 1f, 0, 1080, 1920, 1080))
    }
}
