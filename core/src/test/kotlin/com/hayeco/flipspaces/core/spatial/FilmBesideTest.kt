package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmBesideTest {
    @Test
    fun theFilmAndOneWindowAreInViewTogether() {
        val box = FilmBeside.box(3840, 1080)
        assertEquals(FilmBeside.Box(1760, 270, 2720, 810), box)
        // The view, centred on the canvas, runs from 1120 to 2720.
        assertEquals(1920 + FilmBeside.VIEW_W / 2, box.right)
    }

    @Test
    fun theFilmGrowsToTheRightAndStaysOnTheCanvas() {
        var size = 0
        var last = FilmBeside.box(3840, 1080, size)
        repeat(FilmBeside.sizes.size - 1) {
            size = FilmBeside.next(size, bigger = true)
            val box = FilmBeside.box(3840, 1080, size)
            assertEquals(last.left, box.left)
            assertTrue(box.width > last.width)
            assertTrue(box.right <= 3840 && box.top >= 0 && box.bottom <= 1080)
            last = box
        }
        assertEquals(size, FilmBeside.next(size, bigger = true))
        assertEquals(0, FilmBeside.next(0, bigger = false))
    }

    @Test
    fun theSpacesWindowsKeepLeftOfTheFilm() {
        val filmLeft = kotlin.math.atan((2f * 1760 / 3840 - 1f) * kotlin.math.tan(50f * DEG)) / DEG
        var layout = SpaceLayout()
        for (count in 1..4) {
            layout = layout.add("A$count", "a.b$count", "a.b.C")!!.first
            // As Steady mode has them, seen from a view turned to 170: the row crosses the half turn.
            val arranged = SteadyArrange.arrange(layout, 170f, 0f, 100f, 36f)
            val beside = FilmBeside.beside(arranged, 170f, 100f, 3840, 2f)
            val right = beside.panels.maxOf { wrapDegrees(it.yawDeg - 170f) + it.widthDeg / 2f }
            assertEquals(filmLeft - 2f, right, 0.01f)
            // Every window keeps its size and its place in the row.
            assertEquals(arranged.panels.map { it.widthDeg to it.heightDeg }, beside.panels.map { it.widthDeg to it.heightDeg })
            val back = FilmBeside.centred(beside, 170f)
            arranged.panels.zip(back.panels).forEach { (a, z) -> assertEquals(0f, wrapDegrees(a.yawDeg - z.yawDeg), 0.05f) }
        }
        assertEquals(SpaceLayout(), FilmBeside.beside(SpaceLayout(), 0f, 100f, 3840, 2f))
        assertTrue(FilmBeside.launcherYaw(0f, 100f, 3840) in -30f..-25f)
    }

    /** Mike, 31 December 2026: "when i added added more apps, the spacing gaps didnt stay gapped the same". */
    @Test
    fun everyGapIsTheSameHoweverManyWindowsAreBesideTheFilm() {
        val one = SpaceLayout().add("A", "a.b", "a.b.C")!!.first.panels[0]
        for ((viewW, viewH) in listOf(79f to 26f, 100f to 36f)) for (n in 1..5) {
            val gap = SteadyArrange.gapDeg(SteadyArrange.GAP_SHARE)
            assertEquals(4f, gap, 0f)
            val row = FilmBeside.beside(SteadyArrange.arrange(SpaceLayout(panels = List(n) { one.copy(id = it + 1) }), 170f, 0f, viewW, viewH), 170f, viewW, 3840, gap).panels
            val edges = row.map { wrapDegrees(it.yawDeg - 170f).let { at -> at - it.widthDeg / 2f to at + it.widthDeg / 2f } }
            edges.zipWithNext { a, b -> assertEquals("$n windows", gap, wrapDegrees(b.first - a.second), 0.02f) }
            assertEquals("$n windows, the film", gap, FilmBeside.leftEdgeDeg(viewW, 3840) - edges.last().second, 0.02f)
        }
    }

    @Test
    fun aTasksBoundsAreReadFromItsConfiguration() {
        val text = "{1.0 ?mcc?mnc w1920dp h1024dp 160dpi winConfig={ mBounds=Rect(960, 0 - 2880, 1024) mAppBounds=Rect(0, 0 - 1, 1) mMaxBounds=Rect(0, 0 - 3840, 1080) mWindowingMode=freeform}}"
        assertEquals("960, 0 - 2880, 1024", FilmBeside.boundsIn(text))
        assertEquals(null, FilmBeside.boundsIn(null))
    }

    @Test
    fun whereAnAppIsDrawnIsReadFromSurfaceFlinger() {
        val dump = " other/a.B#1\n   rel 0 | x\n com.film/a.Player#12\n   rel   1 |  DEVICE |  1760 270 2720 810\n"
        assertEquals(listOf("com.film/a.Player#12: rel 1 | DEVICE | 1760 270 2720 810"), SurfaceFlingerLayers.rows(dump, "com.film"))
    }

    @Test
    fun fillScreenIsTheViewInTheMiddle() {
        assertEquals(FilmBeside.Box(1120, 90, 2720, 990), FilmBeside.filled(3840, 1080))
        assertEquals(FilmBeside.Box(160, 90, 1760, 990), FilmBeside.filled(1920, 1080))
    }

    @Test
    fun theFilmSlidesWithTheWindowsBesideIt() {
        assertEquals(0f, FilmBeside.slide(1760, 0f, 3840, 100f), 0.01f)
        // The view turned right: everything on the canvas moves left; turned to the app's own middle, that is in the middle.
        val box = FilmBeside.box(3840, 1080)
        val (middle, wide) = FilmBeside.angles(box, 3840, 100f)
        assertTrue(middle > 0f && wide > 0f)
        assertTrue(FilmBeside.slide(box.left, 10f, 3840, 100f) < -200f)
        assertTrue(FilmBeside.slide(box.left, -10f, 3840, 100f) > 200f)
        // The windows' right edge and the app's left edge stay together.
        val edge = FilmBeside.leftEdgeDeg(100f, 3840) - 20f
        val px = 1920f * (1f + kotlin.math.tan(edge * DEG) / kotlin.math.tan(50f * DEG))
        assertEquals(px, box.left + FilmBeside.slide(box.left, 20f, 3840, 100f), 1f)
        assertTrue(FilmBeside.slide(box.left, 170f, 3840, 100f).isFinite())
    }

    @Test
    fun theFilmLeavesTheViewForTheLauncher() {
        assertEquals(2720f, FilmBeside.asideX(3840), 0f)
        assertTrue(FilmBeside.asideX(1920) < 1920f)
    }

    @Test
    fun aFilmBehindTheSpaceIsNotComposed() {
        fun dump(vararg layers: String) = "Display 4611 (active) HWC layers:\n Layer name\n" + layers.joinToString("") { " $it\n   rel 0 | 1 | DEVICE | 0 0 3840 1080\n" } + "\n"
        assertEquals(true, SurfaceFlingerLayers.composes(dump("VRI-com.film.app/a.b#1", "SurfaceView[x]#2"), "com.film.app"))
        assertEquals(true, SurfaceFlingerLayers.composes(dump("SurfaceView[com.film.a[...]PlayerActivity]#3"), "com.film.app"))
        assertEquals(false, SurfaceFlingerLayers.composes(dump("SurfaceView[x]#2") + "buffer com.film.app/a.b#1\n", "com.film.app"))
        assertEquals(null, SurfaceFlingerLayers.composes("nothing", "com.film.app"))
    }

    /** The Flip 7's dump of 31 December 2026: the task list had Netflix in root task 23656, its layer was in DeX's Desk. */
    @Test
    fun theTaskAFilmIsDrawnInIsReadFromTheLayerTree() {
        val dump = """
Layer [47556] Task=23655#47556
Layer Hierarchy
 ROOT
 ├─ Display 668 name="Glasses"#47445 pid=5a0 uid=3e8  [flags(0x2)]
 │  ├─ DefaultTaskDisplayArea_d668#47437 pid=5a0 uid=3e8  [flags(0x0)]
 │  │  ├─ Task=23656(FlipSpaces Space)#47590 pid=5a0 uid=3e8  [flags(0x0)]
 │  │  ├─ Task=23653(FlipSpaces Space)#47506 pid=5a0 uid=3e8  [flags(0x4000)]
 │  │  │  └─ Task=23652#47501 pid=5a0 uid=3e8  [flags(0x0)]
 │  │  ├─ Task=23650(Desk)#47457 pid=5a0 uid=3e8  [flags(0x0)]
 │  │  │  └─ Task=23655#47556 pid=5a0 uid=3e8  [flags(0x0)]
 │  │  │     ├─ Freeform Outline of Task=23655#47578 pid=996 uid=2748  [flags(0x0)]
Offscreen Hierarchy
 ROOT
 ├─ Task=23631(FlipSpaces Space)#47069 pid=5a0 uid=3e8  [flags(0x1)]
"""
        assertEquals(23650, SurfaceFlingerLayers.taskAbove(dump, 23655))
        assertEquals(23653, SurfaceFlingerLayers.taskAbove(dump, 23652))
        assertEquals(SurfaceFlingerLayers.NO_TASK, SurfaceFlingerLayers.taskAbove(dump, 23656))
        assertEquals("not drawn anywhere", null, SurfaceFlingerLayers.taskAbove(dump, 23631))
        assertEquals(null, SurfaceFlingerLayers.taskAbove("nothing", 23655))
    }
}
