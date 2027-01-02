package com.hayeco.flipspaces.spatial

import android.opengl.GLES30
import android.os.SystemClock
import android.util.Half
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.SceneFile
import com.hayeco.flipspaces.core.spatial.Wallpaper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unreleased (a tester's Galaxy S20: "Can't this be saved to local storage?"): finished scenes kept as files ([SceneFile]) in
 * the app's cache, so one is made once and then only read. One file a scene; Android may clear them when the phone
 * runs short, and so may the user (Clear cache). A scene held still keeps its moving file too, for when it gets another try. The GPU's side runs on the GL thread a band at a time and never waits;
 * packing, reading and writing are on a thread of their own.
 */
class WallpaperStore(private val dir: File) {
    fun file(scene: Wallpaper.Scene, key: String, kind: SceneFile.Kind) = File(dir, "${scene.key}-$key.${kind.ending}")

    /** The file to read [scene] from, null for none ([SceneFile.Kind.toRead]). */
    fun toRead(scene: Wallpaper.Scene, key: String, held: Boolean, lightened: Boolean): SceneFile.Kind? = SceneFile.Kind.toRead(held, lightened) { file(scene, key, it).exists() }

    /** [scene] was found too heavy to move not long ago, and its still picture is here. */
    fun heldLately(scene: Wallpaper.Scene, key: String): Boolean {
        val age = System.currentTimeMillis() - file(scene, key, SceneFile.Kind.STILL).lastModified()
        return age in 0 until SceneFile.STILL_KEEP_MS
    }

    /** [scene]'s still pictures gone: it gets another try at moving. */
    fun dropStill(scene: Wallpaper.Scene) = drop { it.name.startsWith("${scene.key}-") && it.name.endsWith(".${SceneFile.Kind.STILL.ending}") }

    private fun drop(which: (File) -> Boolean) {
        dir.listFiles()?.filter(which)?.forEach { it.delete() }
    }

    /**
     * A finished scene read off the GPU and written away: [step] once a frame until it says it is over. Each band is copied
     * by the GPU into a buffer and fetched a frame or more later, so no frame waits for it.
     */
    inner class Saver(private val scene: Wallpaper.Scene, private val key: String, private val kind: SceneFile.Kind, private val pictures: Pictures) {
        private val still = kind == SceneFile.Kind.STILL
        private val bands = SceneFile.bands(kind, scene.livingS > 0)
        private var next = 0
        private var fence = 0L
        private var fbo = 0
        private var buffer = 0
        private var type = 0
        private val waiting = AtomicInteger()

        /** Written and free for the next band, so saving a scene doesn't make 100 MB of garbage. */
        private val spare = ConcurrentLinkedQueue<ByteArray>()
        @Volatile private var failed: String? = null

        // The worker's.
        private var writer: SceneFile.Writer? = null
        private val target = file(scene, key, kind)
        private val part = File(dir, "${scene.key}.part")

        init {
            worker.execute {
                attempt {
                    dir.mkdirs()
                    check(dir.usableSpace >= SceneFile.LEAST_FREE) { "too little storage free" }
                    writer = SceneFile.Writer(part.outputStream(), key)
                }
            }
        }

        /** False once it is over, done or not. [clock]: the scene's, whose first two pictures are read before it needs their layers; null once only the still picture is left. */
        fun step(clock: Wallpaper.LivingLayer?): Boolean {
            if (failed != null) return end()
            if (fence != 0L) {
                val state = GLES30.glClientWaitSync(fence, 0, 0L)
                if (state == GLES30.GL_TIMEOUT_EXPIRED) return true
                GLES30.glDeleteSync(fence)
                fence = 0L
                if (state == GLES30.GL_WAIT_FAILED) return end("the GPU's copy failed")
                val band = bands[next++]
                val pixels = fetch(band) ?: return end("the GPU's copy could not be read")
                waiting.incrementAndGet()
                worker.execute {
                    attempt { writer?.write(band, if (type == GLES30.GL_FLOAT) halves(pixels, band.bytes) else pixels) }
                    spare.offer(pixels)
                    waiting.decrementAndGet()
                }
            }
            if (next == bands.size) {
                worker.execute { attempt { done() } }
                free()
                return false
            }
            // Storage slower than the GPU: no more than a few megabytes wait.
            if (waiting.get() >= MOST_WAITING) return true
            val band = bands[next]
            val made = when (band.part) {
                SceneFile.Part.LIVING_FIRST, SceneFile.Part.LIGHT_FIRST -> clock?.stillThere(0) == true
                SceneFile.Part.LIVING_SECOND, SceneFile.Part.LIGHT_SECOND -> clock?.stillThere(1) == true
                else -> true
            }
            if (!made) return end("the scene had moved on")
            return ask(band)?.let { end(it) } ?: true
        }

        /** The GPU told to copy [band]; why not, or null. */
        private fun ask(band: SceneFile.Band): String? {
            val fb = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_READ_FRAMEBUFFER_BINDING, it, 0) }[0]
            if (fbo == 0) {
                fbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
                buffer = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
            }
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fbo)
            pictures.attach(band.part)
            if (type == 0) {
                type = if (still) GLES30.GL_UNSIGNED_INT_2_10_10_10_REV else {
                    val f = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_IMPLEMENTATION_COLOR_READ_FORMAT, it, 0) }[0]
                    val t = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_IMPLEMENTATION_COLOR_READ_TYPE, it, 0) }[0]
                    // Every GPU that draws into half floats reads them as floats; most as half floats too.
                    if (f == GLES30.GL_RGBA && t == GLES30.GL_HALF_FLOAT) t else GLES30.GL_FLOAT
                }
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
                GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, SceneFile.largestBand * scale(), null, GLES30.GL_STREAM_READ)
            }
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
            GLES30.glReadPixels(0, band.row, band.part.w, band.rows, GLES30.GL_RGBA, type, 0)
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fb)
            val err = GLES30.glGetError()
            if (err != GLES30.GL_NO_ERROR) return "GL error 0x${Integer.toHexString(err)}"
            fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            return null
        }

        private fun scale() = if (type == GLES30.GL_FLOAT) 2 else 1

        private fun fetch(band: SceneFile.Band): ByteArray? {
            val size = band.bytes * scale()
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer)
            val mapped = GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, size, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
            val out = mapped?.let { m -> (spare.poll() ?: ByteArray(SceneFile.largestBand * scale())).also { m.get(it, 0, size) } }
            if (mapped != null) GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            return out
        }

        /** The scene is leaving the GPU, or is shown no more. */
        fun cancel() {
            end("the scene was changed first")
        }

        /** The GPU's things went with their context. */
        fun forget() {
            fence = 0L
            fbo = 0
            buffer = 0
            cancel()
        }

        private fun end(why: String? = null): Boolean {
            if (why != null && failed == null) failed = why
            worker.execute {
                runCatching { writer?.close() }
                writer = null
                part.delete()
                Log.i(TAG, "wallpaper: ${scene.key} not saved: $failed")
            }
            free()
            return false
        }

        private fun free() {
            if (fence != 0L) GLES30.glDeleteSync(fence)
            if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            if (buffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
            fence = 0L
            fbo = 0
            buffer = 0
        }

        /** On the worker: [what], unless it has failed already. */
        private fun attempt(what: () -> Unit) {
            if (failed != null) return
            try {
                what()
            } catch (e: Exception) {
                failed = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        private fun done() {
            val w = writer ?: return
            writer = null
            try {
                w.use { it.finish() }
                check(part.renameTo(target)) { "the file could not be named" }
            } catch (e: Exception) {
                part.delete()
                Log.i(TAG, "wallpaper: ${scene.key} not saved: ${e.javaClass.simpleName}: ${e.message}")
                return
            }
            // The scene's other files are of no more use, but for the moving one beside its still picture.
            drop { it.name.startsWith("${scene.key}-") && it != target && !(still && it.name.startsWith("${scene.key}-$key.") && !it.name.endsWith(OLD_STILL)) }
            Log.i(TAG, "wallpaper: ${scene.key} saved${said(kind)}, ${target.length() shr 10} KB; all of them ${(dir.listFiles()?.sumOf { it.length() } ?: 0L) shr 20} MB")
        }
    }

    /** Puts one of the scene's pictures on the framebuffer bound for reading. */
    fun interface Pictures {
        fun attach(part: SceneFile.Part)
    }

    /** A saved scene read back: [step] once a frame puts a band in its picture, until it is [Step.DONE] or [Step.FAILED]. */
    inner class Restorer(scene: Wallpaper.Scene, key: String, val kind: SceneFile.Kind) {
        private val bands = SceneFile.bands(kind, scene.livingS > 0)
        private val startMs = SystemClock.uptimeMillis()
        private var next = 0
        private val empty = ArrayBlockingQueue<ByteBuffer>(READY)
        private val ready = ArrayBlockingQueue<ByteBuffer>(READY)
        @Volatile private var stopped = false
        @Volatile private var whole = false

        /** Why it failed; null too when there simply was no file. */
        @Volatile var why: String? = null
            private set
        val tookMs: Long get() = SystemClock.uptimeMillis() - startMs

        init {
            val f = file(scene, key, kind)
            worker.execute {
                try {
                    if (!stopped && f.exists()) read(f, key)
                } catch (e: Exception) {
                    why = "${e.javaClass.simpleName}: ${e.message}"
                    f.delete()
                }
                if (!whole) stopped = true
            }
        }

        private fun read(f: File, key: String) = SceneFile.Reader(f.inputStream(), key).use { r ->
            repeat(READY) { empty.put(ByteBuffer.allocateDirect(SceneFile.largestBand).order(ByteOrder.nativeOrder())) }
            val pixels = ByteArray(SceneFile.largestBand)
            for (b in bands) {
                r.read(b, pixels)
                val into = take() ?: return@use
                into.clear()
                into.put(pixels, 0, b.bytes)
                into.flip()
                ready.put(into)
            }
            r.finish()
            whole = true
        }

        /** An empty buffer, or null when nobody fetches any more (the Space was closed). */
        private fun take(): ByteBuffer? {
            val until = SystemClock.uptimeMillis() + GONE_MS
            while (!stopped && SystemClock.uptimeMillis() < until) empty.poll(100, TimeUnit.MILLISECONDS)?.let { return it }
            return null
        }

        /** [upload] gets the band and its pixels. */
        fun step(upload: (SceneFile.Band, ByteBuffer) -> Unit): Step {
            if (next == bands.size) return if (whole) Step.DONE else if (stopped) Step.FAILED else Step.READING
            // Read before the queue: a stop after the last band came is seen on the next frame.
            val over = stopped
            val b = ready.poll() ?: return if (over) Step.FAILED else Step.READING
            upload(bands[next++], b)
            empty.offer(b)
            return Step.READING
        }

        fun cancel() {
            stopped = true
        }
    }

    enum class Step { READING, DONE, FAILED }

    companion object {
        private const val TAG = "FlipSpaces/Space"

        /** What of a scene was saved or read, for the log. */
        fun said(kind: SceneFile.Kind) = when (kind) {
            SceneFile.Kind.MOVING -> ""
            SceneFile.Kind.LIGHT -> " with its lighter living layer"
            SceneFile.Kind.STILL -> " as its still picture"
        }

        /** What 1.9.14 called a still picture, no longer read ([SceneFile.Kind.STILL]). */
        private const val OLD_STILL = ".still"

        /** Bands fetched and not yet written, at most. */
        private const val MOST_WAITING = 3

        /** Bands read ahead of the GPU. */
        private const val READY = 3
        private const val GONE_MS = 20_000L

        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "PocketXR-scenes").also { it.priority = Thread.MIN_PRIORITY + 1 } }

        /** Floats that were half floats on the GPU, as half floats again: exact. */
        private fun halves(floats: ByteArray, bytes: Int): ByteArray {
            val from = ByteBuffer.wrap(floats).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val out = ByteArray(bytes)
            val to = ByteBuffer.wrap(out).order(ByteOrder.nativeOrder()).asShortBuffer()
            for (i in 0 until to.capacity()) to.put(i, Half.toHalf(from.get(i)))
            return out
        }
    }
}
