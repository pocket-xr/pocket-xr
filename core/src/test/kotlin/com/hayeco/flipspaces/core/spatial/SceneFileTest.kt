package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random

/** Finished scenes kept as files, and given back bit for bit. */
class SceneFileTest {
    private val key = SceneFile.keyOf(listOf("a", "b"), 4)

    /** Smooth like a sky, with every 7th band random bits: any value must come back, also what is no number. */
    private fun pixels(band: SceneFile.Band, i: Int): ByteArray {
        val out = ByteArray(band.bytes)
        if (i % 7 == 6) return out.also { Random(i.toLong()).nextBytes(it) }
        for (at in out.indices step 2) {
            val v = 0x3000 + (at / 64 + band.row * 3) % 900
            out[at] = v.toByte()
            out[at + 1] = (v shr 8).toByte()
        }
        return out
    }

    private fun written(bands: List<SceneFile.Band>) = ByteArrayOutputStream().also { o ->
        SceneFile.Writer(o, key).use { w ->
            bands.forEachIndexed { i, b -> w.write(b, pixels(b, i)) }
            w.finish()
        }
    }.toByteArray()

    private fun read(file: ByteArray, bands: List<SceneFile.Band>, k: String = key, check: (Int, ByteArray) -> Unit = { _, _ -> }) =
        SceneFile.Reader(ByteArrayInputStream(file), k).use { r ->
            bands.forEachIndexed { i, b -> ByteArray(b.bytes).also { r.read(b, it) }.let { check(i, it) } }
            r.finish()
        }

    @Test fun everyKindComesBackBitForBit() {
        for ((kind, living) in listOf(SceneFile.Kind.STILL to true, SceneFile.Kind.MOVING to true, SceneFile.Kind.LIGHT to true, SceneFile.Kind.MOVING to false)) {
            val bands = SceneFile.bands(kind, living)
            read(written(bands), bands) { i, got -> assertArrayEquals("$kind $living band $i", pixels(bands[i], i), got) }
        }
    }

    @Test fun theBandsCoverEachPictureOnceAndTheLivingOnesComeFirst() {
        val parts = mapOf(
            SceneFile.Kind.MOVING to listOf(SceneFile.Part.LIVING_FIRST, SceneFile.Part.LIVING_SECOND, SceneFile.Part.SKY),
            SceneFile.Kind.LIGHT to listOf(SceneFile.Part.LIGHT_FIRST, SceneFile.Part.LIGHT_SECOND, SceneFile.Part.SKY),
            SceneFile.Kind.STILL to listOf(SceneFile.Part.STILL),
        )
        for ((kind, its) in parts) {
            val bands = SceneFile.bands(kind, living = true)
            assertEquals(its, bands.map { it.part }.distinct())
            for (p in its) {
                var row = 0
                for (b in bands.filter { it.part == p }) {
                    assertEquals(row, b.row)
                    row += b.rows
                }
                assertEquals(p.h, row)
            }
            assertTrue(bands.all { it.bytes <= SceneFile.largestBand })
        }
        assertEquals(WallpaperShelf.stillBytes, SceneFile.bands(SceneFile.Kind.STILL, living = true).sumOf { it.bytes.toLong() })
    }

    @Test fun aFileCutShortDamagedOrOfAnotherVersionIsRefused() {
        val bands = SceneFile.bands(SceneFile.Kind.STILL, living = true)
        val file = written(bands)
        assertThrows(IOException::class.java) { read(file.copyOf(file.size - 9), bands) }
        assertThrows(IOException::class.java) { read(file.copyOf(file.size / 2), bands) }
        assertThrows(IOException::class.java) { read(ByteArray(0), bands) }
        assertThrows(IOException::class.java) { read(file, bands, SceneFile.keyOf(listOf("a", "c"), 4)) }
        val bad = file.copyOf().also { it[file.size / 2] = (it[file.size / 2] + 1).toByte() }
        assertThrows(IOException::class.java) { read(bad, bands) }
    }

    @Test fun aSceneHeldStillIsReadFromWhateverIsThere() {
        fun read(held: Boolean, vararg there: SceneFile.Kind) = SceneFile.Kind.toRead(held) { it in there }
        val (moving, light, still) = SceneFile.Kind.entries
        assertEquals(still, read(true, moving, still))
        // Changed away before its still picture was written (C. R.'s Night sky, 1 January 2027): not made from nothing again.
        assertEquals(moving, read(true, moving))
        assertEquals(light, read(true, light))
        assertEquals(moving, read(false, moving, still))
        assertEquals(light, read(false, light, still))
        // Not held any more: a still picture is no moving scene.
        assertEquals(null, read(false, still))
        assertEquals(null, read(true))
        // Made lighter since: its full file would only fall behind again.
        assertEquals(null, SceneFile.Kind.toRead(held = false, lightened = true) { it == moving })
        assertEquals(light, SceneFile.Kind.toRead(held = false, lightened = true) { it != still })
    }

    @Test fun anotherShaderOrTimetableIsAnotherKey() {
        assertEquals(key, SceneFile.keyOf(listOf("a", "b"), 4))
        for (other in listOf(SceneFile.keyOf(listOf("ab"), 4), SceneFile.keyOf(listOf("b", "a"), 4), SceneFile.keyOf(listOf("a", "b"), 2))) assertNotEquals(key, other)
    }

    @Test fun aRestoredLivingLayerGoesOnAsAMadeOneDoes() {
        val made = Wallpaper.LivingLayer(4)
        assertTrue(made.stillThere(0))
        while (!made.ready) made.step(0.016f, true)
        val restored = Wallpaper.LivingLayer(4).apply { restored() }
        assertTrue(restored.ready)
        repeat(1000) { assertEquals("frame $it", made.step(0.016f, true), restored.step(0.016f, true)) }
        assertEquals(made.timeS, restored.timeS, 0f)
        // By now the first picture has been drawn over.
        assertFalse(made.stillThere(0))
        Wallpaper.LivingLayer(0).apply { restored() }.let { assertTrue(it.ready && it.firstMade) }
    }

    @Test fun theFirstTwoPicturesStayLongEnoughToBeRead() {
        for (every in listOf(2, 4)) {
            val l = Wallpaper.LivingLayer(every)
            while (!l.ready) l.step(0.016f, true)
            var ms = 0
            while (l.stillThere(0)) { l.step(0.016f, true); ms += 16 }
            // Eight bands, a few frames each.
            assertTrue("every $every s: $ms ms", ms > 1500)
        }
    }
}
