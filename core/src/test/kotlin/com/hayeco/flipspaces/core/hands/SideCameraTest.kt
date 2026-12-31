package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.hands.SideFrameReader.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SideCameraTest {
    private val header = 64
    private val room = 16 * 8
    private val slot = header + room
    private val memory = ByteBuffer.allocateDirect(4 * slot).order(ByteOrder.LITTLE_ENDIAN)
    private val reader = SideFrameReader(memory, 4, slot, header)
    private val now = 1_000_000_000_000L

    private fun put(n: Int, sequence: Long, at: Long = now, w: Int = 4, h: Int = 2, stride: Int = w, grey: (Int) -> Int = { it }) {
        val b = n * slot
        memory.putLong(b, sequence).putLong(b + 8, at).putLong(b + 16, 5L)
        memory.putInt(b + 24, w).putInt(b + 28, h).putInt(b + 32, stride).putInt(b + 36, 1)
        for (i in 0 until room) memory.put(b + header + i, grey(i).toByte())
    }

    @Test
    fun `a picture becomes opaque grey`() {
        put(1, 1) { if (it == 7) 255 else it }
        assertEquals(Verdict.OK, reader.read(1, 1, now + 1_000_000))
        assertEquals(4, reader.width)
        assertEquals(2, reader.height)
        assertEquals(now, reader.hostNs)
        assertEquals(0xFF030303.toInt(), reader.pixels[3])
        assertEquals(0xFFFFFFFF.toInt(), reader.pixels[7])
        assertEquals((0 + 1 + 2 + 3 + 4 + 5 + 6 + 255) / 8, reader.brightness)
    }

    @Test
    fun `rows with a gap are read without it`() {
        put(1, 1, w = 3, h = 2, stride = 5)
        assertEquals(Verdict.OK, reader.read(1, 1, now))
        assertEquals(listOf(0, 1, 2, 5, 6, 7), reader.pixels.map { it and 0xFF })
    }

    @Test
    fun `a slot written over or being written is dropped`() {
        put(1, 5)
        assertEquals(Verdict.TORN, reader.read(1, 1, now))
        put(1, 0)
        assertEquals(Verdict.TORN, reader.read(1, 1, now))
        assertEquals(2, reader.count(Verdict.TORN))
    }

    @Test
    fun `the same or an earlier picture is not taken twice`() {
        put(2, 2)
        assertEquals(Verdict.OK, reader.read(2, 2, now))
        assertEquals(Verdict.OLD, reader.read(2, 2, now))
        put(1, 1)
        assertEquals(Verdict.OLD, reader.read(1, 1, now))
    }

    @Test
    fun `old and future pictures are dropped`() {
        put(1, 1)
        assertEquals(Verdict.STALE, reader.read(1, 1, now + SideFrameReader.STALE_NS + 1))
        assertEquals(Verdict.STALE, reader.read(1, 1, now - SideFrameReader.FUTURE_NS - 1))
        assertEquals(Verdict.OK, reader.read(1, 1, now + SideFrameReader.STALE_NS))
    }

    @Test
    fun `numbers that do not fit are never followed`() {
        assertEquals(Verdict.BAD, reader.read(-1, 1, now))
        assertEquals(Verdict.BAD, reader.read(4, 1, now))
        assertEquals(Verdict.BAD, reader.read(1, 0, now))
        for ((w, h, stride) in listOf(Triple(0, 2, 4), Triple(4, -1, 4), Triple(4, 2, 3), Triple(16, 9, 16), Triple(4096, 4096, 4096), Triple(Int.MAX_VALUE, 2, Int.MAX_VALUE))) {
            put(1, 1, w = w, h = h, stride = stride)
            assertEquals("$w x $h, $stride a row", Verdict.BAD, reader.read(1, 1, now))
        }
    }

    @Test
    fun `memory smaller than its layout is refused`() {
        assertThrows(IllegalArgumentException::class.java) { SideFrameReader(memory, 5, slot, header) }
        assertThrows(IllegalArgumentException::class.java) { SideFrameReader(memory, 4, slot, 8) }
        assertThrows(IllegalArgumentException::class.java) { SideFrameReader(memory, 1, slot, header) }
    }

    @Test
    fun `the normal camera is the default and the fallback`() {
        assertEquals(HandCamera.NORMAL, HandCamera.of(null))
        assertEquals(HandCamera.NORMAL, HandCamera.of("top"))
        for (c in HandCamera.entries) assertEquals(c, HandCamera.of(c.key))
        assertTrue(SideCamera.use(HandCamera.LEFT, lumaUltra = true, bridgeOffers = true, refused = false))
        assertFalse(SideCamera.use(HandCamera.NORMAL, lumaUltra = true, bridgeOffers = true, refused = false))
        assertFalse(SideCamera.use(HandCamera.LEFT, lumaUltra = false, bridgeOffers = true, refused = false))
        assertFalse(SideCamera.use(HandCamera.LEFT, lumaUltra = true, bridgeOffers = false, refused = false))
        assertFalse(SideCamera.use(HandCamera.RIGHT, lumaUltra = true, bridgeOffers = true, refused = true))
    }

    @Test
    fun `the side camera keeps square pixels`() {
        val m = SideCamera.model()
        val right = m.plane(Landmark(1f, 0.5f, 0f)).first
        val up = m.plane(Landmark(0.5f, 0f, 0f)).second
        assertEquals(4f / 3f, right / up, 1e-3f)
    }
}
