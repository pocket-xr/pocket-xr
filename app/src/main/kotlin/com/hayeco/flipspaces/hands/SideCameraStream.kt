package com.hayeco.flipspaces.hands

import android.graphics.Bitmap
import android.os.SharedMemory
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.hands.HandCamera
import com.hayeco.flipspaces.core.hands.SideFrameReader
import com.hayeco.flipspaces.hands.uvc.UsbLinkLostException
import com.hayeco.flipspaces.spatial.GlassesBridgeLink
import com.hayeco.pocketxr.bridge.IGlassesBridgeCamera
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The bridge will not give a side camera, in its own words: asking again before a new plug-in would not help. */
class SideCameraRefusedException(message: String) : java.io.IOException(message)

/**
 * Unreleased: one of the Luma Ultra's side cameras, through the Pocket XR Glasses Bridge, beside the head tracking
 * already running there ([GlassesBridgeLink]). The pictures sit in memory the bridge shares and are turned into bitmaps
 * here; they are never logged, saved or sent. Not yet tried on glasses.
 */
class SideCameraStream(private val link: GlassesBridgeLink, private val camera: HandCamera) {
    private class News(val slot: Int, val sequence: Long)

    private val latest = AtomicReference<News?>()
    private val woken = Semaphore(0)
    @Volatile private var ended: String? = null

    /** Pictures not in use, so three take turns: one read into, one waiting, one with the hand model. */
    private val free = ArrayBlockingQueue<Bitmap>(PICTURES)
    private var made = 0

    private val callback = object : IGlassesBridgeCamera.Stub() {
        override fun frame(slot: Int, sequence: Long) {
            // Binder's thread: only the newest is kept, and it is read on the stream's own thread.
            latest.set(News(slot, sequence))
            if (woken.availablePermits() == 0) woken.release()
        }

        override fun ended(why: String?) {
            ended = why ?: "The bridge stopped the side camera."
            woken.release()
        }
    }

    /** Gives a picture back once nothing uses it. */
    fun recycle(bitmap: Bitmap) {
        free.offer(bitmap)
    }

    /**
     * Streams until [stop] says so (returns), or the pictures end (throws). [onFrame] gets each picture, when it was
     * taken on the uptime clock, and how long it took to make.
     */
    fun run(stop: () -> Boolean, onFrame: (Bitmap, Long, Long) -> Unit, onStats: (String) -> Unit) {
        val answer = link.openSideCamera(callback, camera.eye)
        val state = answer.getString("state") ?: "The bridge gave no answer."
        if (state.isNotEmpty()) throw SideCameraRefusedException(state)
        var memory: SharedMemory? = null
        var mapped: ByteBuffer? = null
        try {
            @Suppress("DEPRECATION")
            memory = answer.getParcelable("memory") ?: throw SideCameraRefusedException("The bridge shared no memory for the side camera.")
            mapped = memory.mapReadOnly()
            val reader = SideFrameReader(mapped, answer.getInt("slots"), answer.getInt("slotBytes"), answer.getInt("headerBytes"))
            var lastGood = SystemClock.uptimeMillis()
            var loggedAt = lastGood
            var first = true
            while (!stop()) {
                woken.tryAcquire(WAIT_MS, TimeUnit.MILLISECONDS)
                ended?.let { throw UsbLinkLostException(it) }
                val now = SystemClock.uptimeMillis()
                val news = latest.getAndSet(null)
                if (news != null && reader.read(news.slot, news.sequence, System.nanoTime()) == SideFrameReader.Verdict.OK) {
                    lastGood = now
                    if (first) {
                        first = false
                        Log.i(TAG, "Side camera (${camera.key}): ${reader.line()}")
                    }
                    picture(reader)?.let { onFrame(it, reader.hostNs / 1_000_000, SystemClock.uptimeMillis() - now) }
                }
                if (now - lastGood > SILENT_MS) throw UsbLinkLostException("The ${camera.key} side camera sent no pictures for ${SILENT_MS / 1000} s (${reader.line()})")
                if (now - loggedAt >= STATS_MS) {
                    loggedAt = now
                    onStats("Side camera (${camera.key}): ${reader.line()}")
                }
            }
        } finally {
            link.closeSideCamera()
            mapped?.let { SharedMemory.unmap(it) }
            memory?.close()
        }
    }

    /** [reader]'s picture as a bitmap, or null while all of them are in use (the picture is then skipped). */
    private fun picture(reader: SideFrameReader): Bitmap? {
        var b = free.poll()
        if (b != null && (b.width != reader.width || b.height != reader.height)) {
            made--
            b = null
        }
        if (b == null) {
            if (made >= PICTURES) return null
            made++
            b = Bitmap.createBitmap(reader.width, reader.height, Bitmap.Config.ARGB_8888)
        }
        b.setPixels(reader.pixels, 0, reader.width, 0, 0, reader.width, reader.height)
        return b
    }

    private companion object {
        const val TAG = "FlipSpacesHands"
        const val PICTURES = 3
        const val WAIT_MS = 200L
        const val SILENT_MS = 3_000L
        const val STATS_MS = 30_000L
    }
}
