package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unreleased (C. R.'s Galaxy S20, 1.8.0 log of 23 December 2026: Aurora about 30 frames a second, Silk 10 to 13, their own
 * picture 60, thermal never past moderate): when a scene is too heavy for the phone to move.
 */
class WallpaperLoadTest {
    private val refresh = 1000.0 / 60

    /** Shows a scene for [seconds] at [fps] with [gpuMs] of GPU time a frame; returns the seconds until the verdict, or null. */
    private fun show(l: WallpaperLoad, fps: Double, gpuMs: Double, seconds: Int = 20, from: Long = 1000L, refreshMs: Double = refresh): Double? {
        var i = 0
        while (i < seconds * fps) {
            l.onFrame(from + (i * 1000 / fps).toLong(), refreshMs)
            l.onFrameGpu(gpuMs)
            if (l.tooHeavy != null) return i / fps
            i++
        }
        return null
    }

    @Test fun theS20sSlowScenesStopWithinSeconds() {
        for ((name, fps, gpu) in listOf(Triple("aurora", 31.0, 28.0), Triple("silk", 11.0, 95.0), Triple("moonlit_sea", 40.0, 21.0))) {
            val s = show(WallpaperLoad(2), fps, gpu)
            assertNotNull(name, s)
            assertTrue("$name after $s s", s!! < 4.5)
        }
        // Ringed planet, 47 to 50 frames a second: two windows once the Space has settled.
        assertTrue(show(WallpaperLoad(2), 48.0, 17.5)!! in 11.5..14.5)
    }

    @Test fun aSceneThePhoneKeepsUpWithGoesOnMoving() {
        // Above the clouds and Night sky on the S20: 59 frames a second.
        assertNull(show(WallpaperLoad(4), 59.0, 12.0))
        assertNull(show(WallpaperLoad(4), 59.0, 15.5))
        // Mike's Flip 7 and Aura: 57 to 60 frames a second, 6 to 10 ms.
        assertNull(show(WallpaperLoad(2), 57.0, 10.0))
        // 120 Hz glasses at 80 frames a second are still over 60.
        assertNull(show(WallpaperLoad(2), 80.0, 12.0, refreshMs = 1000.0 / 120))
    }

    @Test fun aSceneAlmostKeepingUpIsGivenTimeBeforeItIsGivenUp() {
        // Night sky on the S20, 1 January 2027: 55 to 59 frames a second for half a minute, then 52 for 4 seconds at 15.5 ms.
        // 1.9.13 held it still for good.
        val l = WallpaperLoad(4)
        assertNull(show(l, 57.0, 15.0, seconds = 28, from = 1000))
        assertNull(show(l, 52.0, 15.5, seconds = 5, from = 29_000))
        assertNull(show(l, 57.0, 15.0, seconds = 20, from = 34_000))
        // Never better than that: after 12 seconds it is.
        assertTrue(show(WallpaperLoad(4), 52.0, 15.5, seconds = 30)!! in 11.5..13.0)
    }

    @Test fun theSpacesOwnStartIsNotTheScenes() {
        // Aurora on the S20, 2 January 2027: read back as the Space started again after Netflix, and given up 4 seconds later
        // at 50 frames a second and 13.5 ms.
        val l = WallpaperLoad(2)
        assertNull(show(l, 50.0, 13.5, seconds = 8, from = 1000))
        assertNull(show(l, 57.0, 13.0, seconds = 30, from = 9000))
        // The Space hidden and back: its start again.
        assertNull(show(l, 50.0, 13.5, seconds = 8, from = 60_000))
        // One very slow window then isn't enough either.
        val m = WallpaperLoad(2)
        assertNull(show(m, 30.0, 20.0, seconds = 2, from = 1000))
        assertNull(show(m, 58.0, 13.0, seconds = 20, from = 3000))
    }

    @Test fun aLighterLivingLayerIsMeasuredByItsOwnRows() {
        // Aurora's rows at an eighth of the work for the whole picture: a quarter a row, half the rows.
        val full = WallpaperLoad(2)
        make(full) { if (it >= 512) 5.0 else 0.02 }
        assertNotNull(full.tooHeavy)
        val light = WallpaperLoad(2, Wallpaper.Live.LIGHT_H)
        make(light, Wallpaper.Live.LIGHT_H) { if (it >= 256) 1.25 else 0.02 }
        assertNull(light.tooHeavy)
        // Its first picture is over: later ones are not added to it.
        repeat(100) { light.onBand(WallpaperLoad.Band.LIVING, 32, 40.0) }
        assertNull(light.tooHeavy)
    }

    @Test fun slowForAnotherReasonIsNotTheScenes() {
        // The S20 with a 60 fps video in a window: the Space at 25 frames a second, its own drawing 6 ms.
        assertNull(show(WallpaperLoad(2), 25.0, 6.0))
        // No GPU times from this driver: nothing to judge by.
        val l = WallpaperLoad(2)
        for (i in 0 until 300) l.onFrame(i * 40L, refresh)
        assertNull(l.tooHeavy)
    }

    @Test fun aStumbleOrAHiddenSpaceIsNotAVerdict() {
        val l = WallpaperLoad(2)
        var t = 0L
        // One slow window (50 frames a second), then well again, over and over.
        repeat(10) {
            repeat(100) { l.onFrame(t, refresh); l.onFrameGpu(16.0); t += 20 }
            repeat(260) { l.onFrame(t, refresh); l.onFrameGpu(12.0); t += 16 }
        }
        assertNull(l.tooHeavy)
        // Hidden for a minute.
        assertNull(show(l, 60.0, 14.0, seconds = 5, from = t + 60_000))
    }

    /** Makes the living layer's first picture at [rowMs] a row, its results 3 frames late; returns the longest band after the first few, ms. */
    private fun make(l: WallpaperLoad, rows: Int = Wallpaper.Live.LIVING_H, rowMs: (Int) -> Double): Double {
        val late = ArrayDeque<Pair<Int, Double>>()
        var row = 0
        var longest = 0.0
        var frame = 0
        while (row < rows) {
            val n = l.rows(WallpaperLoad.Band.LIVING, minOf(Wallpaper.LivingLayer.FIRST_ROWS, rows - row))
            val ms = (row until row + n).sumOf(rowMs)
            late.addLast(n to ms)
            if (late.size > 3) late.removeFirst().let { l.onBand(WallpaperLoad.Band.LIVING, it.first, it.second) }
            row += n
            longest = maxOf(longest, ms)
            check(++frame < 5000)
        }
        late.forEach { l.onBand(WallpaperLoad.Band.LIVING, it.first, it.second) }
        return longest
    }

    @Test fun silkOnTheS20IsNeverStarted() {
        // 93 ms for 32 rows, every row; 1.8.0 drew them so, at 10 frames a second.
        val l = WallpaperLoad(2)
        val longest = make(l) { 2.9 }
        assertTrue("$longest ms", longest < 13.0)
        assertNotNull(l.tooHeavy)
    }

    @Test fun lighterScenesAreGivenAChance() {
        // Above the clouds there: 1.85 ms a row in one half, next to nothing in the other.
        val clouds = WallpaperLoad(4)
        make(clouds) { if (it < 512) 1.85 else 0.02 }
        assertNull(clouds.tooHeavy)
        val fast = WallpaperLoad(2)
        make(fast) { 0.5 }
        assertNull(fast.tooHeavy)
    }

    @Test fun bandsFitTheTimeThereIs() {
        val l = WallpaperLoad(4)
        assertEquals(WallpaperLoad.FIRST_ROWS, l.rows(WallpaperLoad.Band.SKY, 16))
        // Cheap rows: larger, but never more than double the last.
        l.onBand(WallpaperLoad.Band.SKY, 4, 0.1)
        assertEquals(8, l.rows(WallpaperLoad.Band.SKY, 16))
        // Dear ones: smaller at once, never none.
        l.onBand(WallpaperLoad.Band.SKY, 8, 80.0)
        assertEquals(1, l.rows(WallpaperLoad.Band.SKY, 16))
        // Each kind has its own cost, and a driver without times gets the whole band after a while.
        assertEquals(WallpaperLoad.FIRST_ROWS, l.rows(WallpaperLoad.Band.STILL, 64))
        repeat(WallpaperLoad.NO_ANSWER) { l.rows(WallpaperLoad.Band.STILL, 64) }
        assertEquals(64, l.rows(WallpaperLoad.Band.STILL, 64))
    }

    @Test fun theFirstPictureIsEnoughForAStill() {
        val l = Wallpaper.LivingLayer(2)
        assertTrue(!l.firstMade)
        var rows = 0
        while (!l.firstMade) rows += l.step(0.016f, moving = false, firstRows = 5)!!.count
        assertEquals(Wallpaper.Live.LIVING_H, rows)
        assertTrue(!l.ready)
        assertTrue(Wallpaper.LivingLayer(0).firstMade)
    }
}
