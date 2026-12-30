package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (C. R.'s Galaxy S20): a finished scene is kept for when they switch back, within the phone's memory. */
class WallpaperShelfTest {
    private val freed = mutableListOf<String>()
    private fun shelf(budget: Long) = WallpaperShelf<String, String>(budget) { freed += it }
    private val gb = 1024L * 1024 * 1024
    private val big = WallpaperShelf.budgetFor(7 * gb + gb / 2)
    private val moving = WallpaperShelf.movingBytes(living = true)

    @Test fun aMovingSceneIsThereAgain() {
        val s = shelf(big)
        assertTrue(s.put("dusk", "dusk", moving, 0))
        assertEquals("dusk", s.take("dusk"))
        assertNull(s.take("dusk"))
        assertTrue(freed.isEmpty())
    }

    @Test fun theOldestGoesFirstAndNothingIsKeptOverTheBudget() {
        val s = shelf(big)
        for (k in listOf("aurora", "silk", "ringed", "night", "sea")) s.put(k, k, WallpaperShelf.stillBytes, 0)
        assertEquals(listOf("aurora"), freed)
        s.put("dusk", "dusk", moving, 1)
        assertEquals(listOf("aurora", "silk", "ringed", "night", "sea"), freed)
        assertEquals(1, s.size)
        assertTrue(s.bytes <= big)
    }

    @Test fun aSmallerPhoneKeepsLessOrNothing() {
        val six = shelf(WallpaperShelf.budgetFor(5 * gb + gb / 2))
        assertFalse(six.put("dusk", "dusk", moving, 0))
        assertTrue(six.put("silk", "silk", WallpaperShelf.stillBytes, 0))
        val four = shelf(WallpaperShelf.budgetFor(4 * gb))
        assertFalse(four.put("silk", "silk2", WallpaperShelf.stillBytes, 0))
        assertEquals(listOf("dusk", "silk2"), freed)
    }

    @Test fun itIsGivenBackAfterAWhile() {
        val s = shelf(big)
        s.put("dusk", "dusk", moving, 1000)
        s.expire(1000 + WallpaperShelf.KEEP_MS - 1)
        assertEquals(1, s.size)
        s.expire(1000 + WallpaperShelf.KEEP_MS)
        assertEquals(0, s.size)
        assertEquals(listOf("dusk"), freed)
    }

    @Test fun theSameSceneTwiceFreesTheFirstAndALostContextFreesNothing() {
        val s = shelf(big)
        s.put("silk", "old", WallpaperShelf.stillBytes, 0)
        s.put("silk", "new", WallpaperShelf.stillBytes, 1)
        assertEquals(listOf("old"), freed)
        s.forget()
        assertEquals(0, s.size)
        assertEquals(listOf("old"), freed)
    }

    @Test fun progressOnlyGrowsAndNeverSaysItIsDone() {
        for (held in listOf(false, true)) {
            var last = 0
            for (i in 0..30) {
                val p = WallpaperProgress.percent((i / 10.0), (i / 10.0 - 1), (i / 10.0 - 2), held)
                assertTrue(p >= last && p % 5 == 0)
                last = p
            }
            assertEquals(95, last)
        }
        assertEquals(30, WallpaperProgress.percent(0.5, 0.0, 0.0, held = false))
    }

    @Test fun theLivingLayerSaysHowFarItsFirstPicturesAre() {
        val l = Wallpaper.LivingLayer(4, rows = 64)
        assertEquals(0, l.rowsMade)
        l.step(0.016f, true)
        assertEquals(32, l.rowsMade)
        repeat(3) { l.step(0.016f, true) }
        assertTrue(l.ready)
        assertEquals(128, l.rowsMade)
    }
}
