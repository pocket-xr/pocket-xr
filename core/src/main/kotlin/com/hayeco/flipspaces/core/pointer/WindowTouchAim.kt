package com.hayeco.flipspaces.core.pointer

/**
 * Test build neckband7 (#273, a VITURE Neckband Pro in SpaceWalker mode with the Neckband Remote): the remote moves an
 * arrow of its own over the glasses' display and sends each tap as a finger down and up at the arrow's place, with no
 * move between. neckband6's logs had 16 taps at 5 different places (0, 829 to 3839, 939 on a 3840x1200 display) while
 * every press landed at the centre, since only the finger's motion moved the Space's pointer. The tap's place is taken
 * as a share of the Space's window and put at the same share of the view the pointer aims in (one eye's pixels when the
 * Space is side by side), so the press lands where the remote's arrow was.
 */
object WindowTouchAim {
    /** Where a touch at [x], [y] of a [windowWidth] x [windowHeight] window aims, in a [viewWidth] x [viewHeight] view. */
    fun aim(x: Float, y: Float, windowWidth: Int, windowHeight: Int, viewWidth: Int, viewHeight: Int): Point? {
        if (windowWidth <= 0 || windowHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return null
        val u = (x / windowWidth).coerceIn(0f, 1f)
        val v = (y / windowHeight).coerceIn(0f, 1f)
        return Point(u * viewWidth, v * viewHeight)
    }
}
