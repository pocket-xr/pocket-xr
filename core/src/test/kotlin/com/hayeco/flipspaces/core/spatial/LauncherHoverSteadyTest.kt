package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

/**
 * A tester (VITURE Luma, 1.9.10, 31 December 2026): the YouTube and Netflix icons "jump in place", the size changing
 * rapidly, depending on the viewing angle, never right after Recentre while looking straight ahead. Their recording shows
 * one icon growing as the other shrinks, back a frame later. Their log has Cursor follows head off, so the cursor stays
 * where Recentre put it: the exact middle of the launcher, which with an even number of pinned apps is the line between
 * the two middle ones. The cursor's ray goes from the room to the head's frame and back every frame, and the rounding of
 * that put it on one side or the other.
 */
class LauncherHoverSteadyTest {
    private val names = listOf("Chrome", "YouTube", "Netflix", "Photos")
    private val four = names.map { AppEntry(it, "com.example.${it.lowercase()}", "Main") }
    private fun key(i: Int) = "0:${four[i].key}"

    private fun launcher(yaw: Float, pitch: Float) = XrLauncher().apply {
        setApps(four)
        setPinned(four.map { it.key })
        fitViewWidthDeg = 44.2f
        fitViewHeightDeg = 25.8f
        open(yaw, pitch, 0L)
        frame(1_000L)
    }

    private fun rayAt(l: XrLauncher, x: Float, y: Float) = Ray(Vec3.ZERO, l.placement.toWorld(x, y).normalized())

    private val middleY = LauncherGrid.PINNED_TOP + 90f

    /** The head looking about: a few degrees, slowly, with a little roll. */
    private fun headAt(yaw: Float, pitch: Float, i: Int) =
        Quat.fromYawPitch(yaw - 8f + 6f * sin(i * 0.011f), pitch + 3f * sin(i * 0.017f)) *
            Quat.axisAngle(Vec3(0f, 0f, -1f), Math.toRadians(1.5 * sin(i * 0.007f)).toFloat())

    @Test
    fun aCursorLeftInTheMiddleDoesNotFlipBetweenTheTwoMiddleApps() {
        var flips = 0
        var jump = 0f
        for (start in 0 until 8) {
            val yaw = -15f + 3.7f * start
            val pitch = -5f + 0.9f * start
            val head0 = Quat.fromYawPitch(yaw, pitch)
            val gaze = Angles.of(head0.forward)
            val l = launcher(gaze.yawDeg, gaze.pitchDeg)
            val pointer = SpatialPointer(ViewFrustum(1920, 1080, 44.2f)).apply {
                cursorFollowsHead = false
                frame(head0, SpaceLayout(), 1_000L)
                centre()
            }
            var before: Set<String>? = null
            var sizes: List<Float>? = null
            for (i in 0 until 600) {
                val now = 1_000L + i * 1000L / 60L
                val head = headAt(yaw, pitch, i)
                pointer.frame(head, SpaceLayout(), now)
                l.hover(listOf(pointer.ray(head)), now)
                // Drawn for when the glasses show it, 42 ms on in the tester's log.
                val shown = listOf(1, 2).map { l.iconScale(key(it), now + 42L) }
                if (i > 30) {
                    if (l.hovered != before) flips++
                    sizes?.let { s -> jump = maxOf(jump, shown.zip(s).maxOf { (a, b) -> abs(a - b) }) }
                }
                before = l.hovered
                sizes = shown
            }
        }
        println("a cursor in the launcher's middle, 8 starts of 10 s: %d flips, the largest change of an icon in one frame %.3f of its size".format(Locale.ROOT, flips, jump))
        assertEquals(0, flips)
        assertEquals(0f, jump, 1e-4f)
    }

    @Test
    fun aPressOpensTheIconThatIsLitAndOnlyAClearMoveChangesIt() {
        val l = launcher(0f, 0f)
        val line = LauncherGrid.PANEL_W / 2f
        fun at(x: Float) = rayAt(l, x, middleY)
        l.hover(listOf(at(line + 40f)), 1_000L)
        assertEquals(setOf(key(2)), l.hovered)
        // A little over the line it stays, and a press there opens the lit icon.
        l.hover(listOf(at(line - 8f)), 1_016L)
        assertEquals(setOf(key(2)), l.hovered)
        // Well over it, the next icon.
        l.hover(listOf(at(line - 20f)), 1_032L)
        assertEquals(setOf(key(1)), l.hovered)
        l.hover(listOf(at(line + 8f)), 1_048L)
        assertEquals(setOf(key(1)), l.hovered)
        l.down(at(line + 8f), 0, 1_050L)
        // Pressed, it is not lit, and neither is its neighbour.
        l.hover(listOf(at(line + 8f)), 1_064L)
        assertEquals(emptySet<String>(), l.hovered)
        val launched = l.input(LauncherInput.Release(false), 0, 1_100L).filterIsInstance<XrLauncherAction.Launch>().single()
        assertEquals("YouTube", launched.app.label)
    }

    @Test
    fun anIconGrowsFromItsOwnSizeOnTheClockItIsDrawnOn() {
        val l = launcher(0f, 0f)
        val on = listOf(rayAt(l, LauncherGrid.PANEL_W / 2f + 100f, middleY))
        // Drawn 42 ms on, frame by frame at 60 Hz; the renderer hands over the last drawn time.
        var last = 1f
        var step = 0f
        for (i in 0 until 20) {
            val now = 1_000L + i * 17L
            l.hover(on, now, drawnMs = now + 42L - 17L)
            val size = l.iconScale(key(2), now + 42L)
            step = maxOf(step, size - last)
            last = size
        }
        assertEquals(XrLauncher.HOVER_SCALE, last, 1e-4f)
        assertTrue("grew by $step in one frame", step < 0.04f)
    }
}
