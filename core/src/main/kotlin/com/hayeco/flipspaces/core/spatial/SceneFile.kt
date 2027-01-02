package com.hayeco.flipspaces.core.spatial

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * Unreleased (a tester's Galaxy S20: "Can't this be saved to local storage?"): a finished scene's pictures as a file, so the
 * phone makes each scene once and not every time it is picked. Nothing is lost: the file gives back the very same bits. A
 * moving scene is 103 MB of half floats on the GPU and 12 to 14 MB as a file (Above the clouds and Night sky, measured), because
 * neighbouring pixels are nearly alike: each value is written as its difference from the one to its left, the high bytes of
 * a row together and the low bytes together, then deflated.
 */
object SceneFile {
    /** Raised when the layout below changes, or the scenes' pictures do for a reason not in their shaders (the noise). */
    const val VERSION = 1
    private const val MAGIC = 0x50585343

    /** Made faster than this, a scene isn't worth the storage. */
    const val WORTH_MS = 3000L

    /** A scene found too heavy to move is shown still from its file this long, then the phone may try it moving again. */
    const val STILL_KEEP_MS = 7 * 24 * 3600_000L

    /** Not saved with less than this free on the phone. */
    const val LEAST_FREE = 500L * 1024 * 1024

    /** A picture in the file: [channels] values a pixel, each of [valueBytes] bytes (lowest first), read [band] rows at a time. */
    enum class Part(val w: Int, val h: Int, val channels: Int, val valueBytes: Int, val band: Int) {
        /** The living layer's two pictures come first: the scene soon draws over them. */
        LIVING_FIRST(Wallpaper.Live.LIVING_W, Wallpaper.Live.LIVING_H, 4, 2, 128),
        LIVING_SECOND(Wallpaper.Live.LIVING_W, Wallpaper.Live.LIVING_H, 4, 2, 128),
        /** The same of the lighter living layer ([Wallpaper.Scene.lightens]). */
        LIGHT_FIRST(Wallpaper.Live.LIGHT_W, Wallpaper.Live.LIGHT_H, 4, 2, 128),
        LIGHT_SECOND(Wallpaper.Live.LIGHT_W, Wallpaper.Live.LIGHT_H, 4, 2, 128),
        SKY(Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H, 4, 2, 48),

        /** The still picture of a scene too heavy to move, its 10 bit colours packed in one value. */
        STILL(Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H, 1, 4, 96),
        ;

        val rowBytes: Int get() = w * channels * valueBytes
    }

    /** What a file is of, and how its name ends: the scene moving, moving with its lighter living layer, or its still picture. */
    enum class Kind(val ending: String) {
        MOVING("moving"),
        LIGHT("light"),
        /** "still" in 1.9.14, which gave scenes up too soon ([WallpaperLoad.SETTLE_MS]): those files are not read, so each gets another try. */
        STILL("held"),
        ;

        companion object {
            /**
             * Which of the files that are there to read, null for none. A scene [held] still whose still picture isn't there
             * is read moving and the still picture made from that, in a second and not in ten.
             * One [lightened] since it was saved is not read as it was before.
             */
            fun toRead(held: Boolean, lightened: Boolean = false, there: (Kind) -> Boolean): Kind? = when {
                held -> listOf(STILL, MOVING, LIGHT)
                lightened -> listOf(LIGHT)
                else -> listOf(MOVING, LIGHT)
            }.firstOrNull(there)
        }
    }

    /** [rows] rows of [part] from [row]. */
    data class Band(val part: Part, val row: Int, val rows: Int) {
        val bytes: Int get() = rows * part.rowBytes
    }

    val largestBand: Int = Part.entries.maxOf { it.band * it.rowBytes }

    /** What a scene's file holds, in order. The skylines aren't in it: they are made at once anyway. */
    fun bands(kind: Kind, living: Boolean): List<Band> {
        val parts = when {
            kind == Kind.STILL -> listOf(Part.STILL)
            !living -> listOf(Part.SKY)
            kind == Kind.LIGHT -> listOf(Part.LIGHT_FIRST, Part.LIGHT_SECOND, Part.SKY)
            else -> listOf(Part.LIVING_FIRST, Part.LIVING_SECOND, Part.SKY)
        }
        return parts.flatMap { p -> (0 until p.h step p.band).map { Band(p, it, minOf(p.band, p.h - it)) } }
    }

    /** What the pictures depend on, short: another app version with other shaders makes its own. */
    fun keyOf(sources: List<String>, livingS: Int): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val sizes = Wallpaper.Live.run { "$VERSION $SKY_W $SKY_H $LIVING_W $LIVING_H $RIDGE_W $NOISE $START_S $livingS" }
        for (s in sources + sizes) {
            sha.update(s.toByteArray())
            sha.update(0)
        }
        return sha.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    /** [src]'s rows as they go in the file: a row's values less the ones to their left, channel by channel, high bytes first. */
    fun pack(src: ByteArray, band: Band, out: ByteArray) {
        val p = band.part
        val n = p.valueBytes
        val step = p.channels * n
        var o = 0
        for (r in 0 until band.rows) for (c in 0 until p.channels) {
            var i = r * p.rowBytes + c * n
            var left = 0
            for (x in 0 until p.w) {
                val v = value(src, i, n)
                val d = v - left
                left = v
                for (k in 0 until n) out[o + (n - 1 - k) * p.w + x] = (d ushr (8 * k)).toByte()
                i += step
            }
            o += n * p.w
        }
    }

    fun unpack(src: ByteArray, band: Band, out: ByteArray) {
        val p = band.part
        val n = p.valueBytes
        val step = p.channels * n
        var o = 0
        for (r in 0 until band.rows) for (c in 0 until p.channels) {
            var i = r * p.rowBytes + c * n
            var v = 0
            for (x in 0 until p.w) {
                var d = 0
                for (k in 0 until n) d = d or ((src[o + (n - 1 - k) * p.w + x].toInt() and 0xFF) shl (8 * k))
                v += d
                for (k in 0 until n) out[i + k] = (v ushr (8 * k)).toByte()
                i += step
            }
            o += n * p.w
        }
    }

    private fun value(b: ByteArray, at: Int, n: Int): Int {
        var v = 0
        for (k in 0 until n) v = v or ((b[at + k].toInt() and 0xFF) shl (8 * k))
        return v
    }

    /** Writes the [bands] in order, then [finish]. */
    class Writer(out: OutputStream, key: String) : Closeable {
        private val deflater = Deflater(Deflater.BEST_SPEED)
        private val packed = ByteArray(largestBand)
        private val crc = CRC32()
        private val data: DataOutputStream

        init {
            DataOutputStream(out).apply {
                writeInt(MAGIC)
                writeUTF(key)
                flush()
            }
            data = DataOutputStream(DeflaterOutputStream(out, deflater, 1 shl 16))
        }

        fun write(band: Band, pixels: ByteArray) {
            pack(pixels, band, packed)
            crc.update(packed, 0, band.bytes)
            data.write(packed, 0, band.bytes)
        }

        /** The check value goes last: a file cut short is never taken for a whole one. */
        fun finish() = data.writeLong(crc.value)

        override fun close() {
            try {
                data.close()
            } finally {
                deflater.end()
            }
        }
    }

    /** Reads the [bands] in order, then [finish]. Throws [IOException] on a file that isn't [key]'s or isn't whole. */
    class Reader(input: InputStream, key: String) : Closeable {
        private val inflater = Inflater()
        private val packed = ByteArray(largestBand)
        private val crc = CRC32()
        private val data: DataInputStream

        init {
            val head = DataInputStream(input)
            if (head.readInt() != MAGIC || head.readUTF() != key) throw IOException("not this scene's file")
            data = DataInputStream(InflaterInputStream(input, inflater, 1 shl 16))
        }

        fun read(band: Band, pixels: ByteArray) {
            data.readFully(packed, 0, band.bytes)
            crc.update(packed, 0, band.bytes)
            unpack(packed, band, pixels)
        }

        fun finish() {
            if (data.readLong() != crc.value) throw IOException("the file is damaged")
        }

        override fun close() {
            try {
                data.close()
            } finally {
                inflater.end()
            }
        }
    }
}
