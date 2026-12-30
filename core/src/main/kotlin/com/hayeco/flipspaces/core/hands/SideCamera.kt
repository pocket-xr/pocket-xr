package com.hayeco.flipspaces.core.hands

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unreleased (a Luma Ultra owner's idea, December 2026): which of the glasses' cameras hands are read from. [NORMAL] is
 * the glasses' own front camera over USB, as always; [LEFT] and [RIGHT] are the Luma Ultra's two tracking cameras, which
 * only the Pocket XR Glasses Bridge can reach (link version 3, [eye] is its number for them).
 */
enum class HandCamera(val key: String, val eye: Int) {
    NORMAL("normal", 0),
    LEFT("left", 1),
    RIGHT("right", 2);

    companion object {
        /** The saved choice; anything unknown is the normal camera. */
        fun of(key: String?): HandCamera = entries.firstOrNull { it.key == key } ?: NORMAL
    }
}

/** What Pocket XR takes the Luma Ultra's side cameras to be, until someone measures one. */
object SideCamera {
    /** The bridge's link version, and the bridge app's version code, that first pass on a side camera. */
    const val LINK_VERSION = 3
    const val BRIDGE_VERSION_CODE = 3

    /**
     * How wide the side camera sees, degrees. A guess, not a measurement: tracking cameras are wide, and nothing on the
     * link says how wide. It sets how far a hand off the middle turns the cursor, and how far away a hand seems.
     */
    const val HFOV_DEG = 90f

    /** Looking straight ahead from the middle of the glasses: which way each camera really points is not known either. */
    fun model(): CameraModel = CameraModel(hfovDeg = HFOV_DEG, vfovDeg = CameraModel.verticalFor(HFOV_DEG, 4f / 3f))

    /**
     * Whether hands should come from a side camera now: chosen, on a Luma Ultra ([lumaUltra]), with a bridge that has the
     * call ([bridgeOffers]), and not already turned down since the glasses were plugged in ([refused]).
     */
    fun use(choice: HandCamera, lumaUltra: Boolean, bridgeOffers: Boolean, refused: Boolean): Boolean =
        choice != HandCamera.NORMAL && lumaUltra && bridgeOffers && !refused
}

/**
 * Reads the side camera's pictures out of the bridge's shared memory (IGlassesBridge.openSideCamera gives the layout).
 * The memory belongs to another app, which writes over the oldest picture while this reads, so every number in it is
 * checked, and a picture whose sequence changed during the copy is dropped. One thread.
 */
class SideFrameReader(memory: ByteBuffer, private val slots: Int, private val slotBytes: Int, private val headerBytes: Int) {
    enum class Verdict { OK, BAD, TORN, OLD, STALE }

    private val memory: ByteBuffer = memory.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private var grey = ByteArray(0)
    private val fence = AtomicInteger()

    init {
        require(slots in 2..64 && headerBytes in HEADER_USED..4096 && slotBytes > headerBytes) { "The side camera's memory has an unknown layout" }
        require(slots.toLong() * slotBytes <= memory.capacity()) { "The side camera's memory is smaller than it says" }
    }

    /** The last good picture: opaque ARGB, [width] by [height] in the first width * height of it. */
    var pixels = IntArray(0)
        private set
    var width = 0
        private set
    var height = 0
        private set

    /** When it was taken, on System.nanoTime's clock. */
    var hostNs = 0L
        private set
    var sequence = 0L
        private set

    /** Its mean brightness, 0 to 255, for the log: a covered or badly exposed camera shows here. */
    var brightness = 0
        private set

    private val counts = LongArray(Verdict.entries.size)

    /** How many pictures got [v]. */
    fun count(v: Verdict): Long = counts[v.ordinal]

    fun read(slot: Int, expected: Long, nowNs: Long): Verdict = take(slot, expected, nowNs).also { counts[it.ordinal]++ }

    private fun take(slot: Int, expected: Long, nowNs: Long): Verdict {
        if (slot !in 0 until slots || expected <= 0) return Verdict.BAD
        if (expected <= sequence) return Verdict.OLD
        val base = slot * slotBytes
        if (memory.getLong(base) != expected) return Verdict.TORN
        barrier()
        val at = memory.getLong(base + 8)
        val w = memory.getInt(base + 24)
        val h = memory.getInt(base + 28)
        val stride = memory.getInt(base + 32)
        val fits = w in 1..MAX_SIDE && h in 1..MAX_SIDE && stride in w..MAX_SIDE && stride.toLong() * h <= slotBytes - headerBytes
        if (fits) {
            if (grey.size < stride * h) grey = ByteArray(stride * h)
            memory.duplicate().apply { position(base + headerBytes) }.get(grey, 0, stride * h)
        }
        barrier()
        if (memory.getLong(base) != expected) return Verdict.TORN
        if (!fits) return Verdict.BAD
        val age = nowNs - at
        if (age > STALE_NS || age < -FUTURE_NS) return Verdict.STALE
        if (pixels.size != w * h) pixels = IntArray(w * h)
        var sum = 0L
        var o = 0
        for (y in 0 until h) {
            val row = y * stride
            for (x in 0 until w) {
                val g = grey[row + x].toInt() and 0xFF
                sum += g
                pixels[o++] = OPAQUE or (g * 0x010101)
            }
        }
        width = w
        height = h
        hostNs = at
        sequence = expected
        brightness = (sum / (w * h)).toInt()
        return Verdict.OK
    }

    /** Keeps the reads before it and after it apart. A volatile write then read does; VarHandle's fences need Android 13. */
    private fun barrier() {
        fence.set(1)
        fence.get()
    }

    /** One line for the log. */
    fun line(): String = "${width}x$height, brightness $brightness of 255; " + Verdict.entries.joinToString { "${it.name.lowercase()} ${count(it)}" }

    companion object {
        /** The part of the header this reads. */
        private const val HEADER_USED = 40
        private const val MAX_SIDE = 4096
        private const val OPAQUE = 0xFF shl 24

        /** A picture older than this is no use for a pointer; one from the future has a broken stamp. */
        const val STALE_NS = 200_000_000L
        const val FUTURE_NS = 5_000_000L
    }
}
