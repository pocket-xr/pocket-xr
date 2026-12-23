package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (Mike, 23 Dec 2026: a "massive UI enhancement" of the control panel and the app launcher): what they do that is new. */
class PanelRedesignTest {
    private fun launcher(apps: Int = 40) = XrLauncher().apply {
        setApps((1..apps).map { AppEntry("App $it", "com.app$it", "Main") })
        open(0f, 0f, 1_000L)
        frame(3_000L)
    }

    private fun LauncherHit.button() = ((this as? LauncherHit.Item)?.placed?.item as? LauncherItem.Button)?.button

    @Test
    fun aPressOnTheSpeedBarSetsTheSpeedThere() {
        val c = ControlCenter()
        c.open(0f, 0f, 0L)
        val l = ControlCenterLayout.layout(ControlCenterState(windows = 2, cursorSpeed = 60))
        val bar = l.speedBar
        fun press(share: Float): ControlCenterAction {
            val x = bar[0] + (bar[2] - bar[0]) * share
            val yaw = (x / ControlCenterLayout.WIDTH_PX - 0.5f) * ControlCenter.WIDTH_DEG
            val pitch = (0.5f - (bar[1] + bar[3]) / 2f / l.heightPx) * c.heightDeg(l)
            return c.press(Ray(Vec3.ZERO, Vec3.direction(yaw, pitch)), l)
        }
        assertEquals("to 30", ControlCenterAction.Speed(-30), press(0.30f))
        assertEquals("to 75", ControlCenterAction.Speed(15), press(0.75f))
        assertEquals("where it is already", ControlCenterAction.Nothing, press(0.60f))
        assertEquals("minus, at the bar's left end", ControlCenterAction.Speed(-10), press(0.05f))
        assertTrue(c.isOpen)
    }

    @Test
    fun aLabelGoesOnTwoLinesOnlyWhenThatDrawsItLarger() {
        val width = { s: String, size: Float -> s.length * size * 0.5f }
        assertEquals(TextFit.Lines(listOf("Hand tracking"), 20f), TextFit.lines("Hand tracking", 20f, 140f, width))
        assertEquals(TextFit.Lines(listOf("Cursor", "follows head"), 20f), TextFit.lines("Cursor follows head", 20f, 130f, width))
        assertEquals("a little too wide: a little smaller, still one line", 1, TextFit.lines("Hand tracking", 20f, 125f, width).lines.size)
        assertEquals("one long word cannot be broken", 1, TextFit.lines("Fensteranordnungen", 20f, 130f, width).lines.size)
    }

    @Test
    fun theButtonsNamesArePartOfTheButtons() {
        val l = launcher()
        val first = LauncherGrid.buttons(l.buttons.size).first()
        assertEquals(l.buttons.first(), l.hitAt(first.cx, first.cy).button())
        assertEquals("its name", l.buttons.first(), l.hitAt(first.cx, LauncherGrid.BUTTON_NAME_Y).button())
        // Between two buttons there is no gap a tap could close the launcher through.
        val dock = LauncherGrid.dock(l.buttons.size)
        var x = dock.x + LauncherGrid.DOCK_PAD + 1f
        while (x < dock.right - LauncherGrid.DOCK_PAD) {
            assertTrue("$x", l.hitAt(x, LauncherGrid.BUTTON_Y).button() != null)
            x += 5f
        }
        assertTrue("the dock ends where the pinned apps begin", dock.bottom <= LauncherGrid.PINNED_TOP)
        assertTrue("and fits the panel with every button", LauncherGrid.dock(LauncherButton.entries.size).let { it.x > 0f && it.right < LauncherGrid.PANEL_W })
    }

    @Test
    fun theEdgeButtonsTurnThePages() {
        val l = launcher()
        val next = LauncherGrid.turn(true)
        val back = LauncherGrid.turn(false)
        assertFalse("nothing before the home tray", l.turnOffered(false))
        assertEquals(LauncherHit.Empty, l.hitAt(back.cx, back.cy))
        assertEquals(LauncherHit.Turn(true), l.hitAt(next.cx, next.cy))
        var now = 3_000L
        fun tap(r: DpRect) {
            val ray = l.placement.toWorld(r.cx, r.cy, l.scale(now)).let { Ray(Vec3.ZERO, it.normalized()) }
            l.hover(listOf(ray), now)
            l.down(ray, 0, now)
            assertTrue(l.input(LauncherInput.Release(false), 0, now + 50L).isEmpty())
            now += 1_000L
            l.frame(now)
        }
        repeat(3) { tap(next) }
        assertEquals(3, l.page)
        assertFalse("the last page", l.turnOffered(true))
        assertTrue("it stays open", l.isOpen)
        tap(back)
        assertEquals(2, l.page)
        assertEquals(false, l.turnHovered)
        l.hover(emptyList(), now)
        assertNull(l.turnHovered)
        // Clear of the grid's icons.
        for (i in 0 until LauncherGrid.PAGE_SIZE) {
            val cell = LauncherGrid.cell(i)
            assertTrue(cell.right <= next.x && cell.x >= back.right)
        }
    }

    @Test
    fun theLauncherArrivesFromTheTopDownAndThenStands() {
        val l = XrLauncher()
        l.open(0f, 0f, 1_000L)
        val top = DpRect(700f, 20f, 50f, 50f)
        val low = DpRect(700f, 800f, 50f, 50f)
        assertEquals(0f, l.arrival(top, 1_000L), 1e-3f)
        assertTrue(l.arrival(top, 1_200L) > l.arrival(low, 1_200L))
        for (r in listOf(top, low, LauncherGrid.turn(true))) assertEquals(1f, l.arrival(r, 1_000L + XrLauncher.ARRIVE_ALL_MS), 0f)
        // Opened again while it fades out: it only comes back.
        l.close(5_000L)
        l.open(0f, 0f, 5_050L)
        assertEquals(1f, l.arrival(low, 5_060L), 0f)
    }
}
