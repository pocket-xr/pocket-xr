package com.hayeco.flipspaces.spatial

import android.opengl.EGL14
import android.opengl.EGL15
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSync
import android.opengl.GLES30
import android.os.Build
import androidx.annotation.RequiresApi
import com.hayeco.flipspaces.Log
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One frame's fence, made on the render thread and waited on by [GpuDoneWatcher]'s thread. */
internal interface FrameFence {
    /** True when the GPU finished the frame within [ns]. */
    fun await(ns: Long): Boolean

    /** Lets go of the fence; once, on any thread. */
    fun close()
}

/** Makes the fence of the frame just drawn, on the render thread; null when there is none, with why in [refused]. */
internal interface FrameFences {
    val refused: String?
    fun make(): FrameFence?
}

/**
 * 0.5.26 (findings: in 2D at 120 Hz the Space missed 10 to 13 % of its deadlines, and 20 to 50 % of the refreshes
 * showed a frame again, while the Space's own GPU work was 0.3 ms): when each frame's GPU work finished, found off the
 * render thread.
 *
 * Up to 0.5.25 the render thread waited for every frame's GPU fence before returning (`gpuDone`), so the buffer swap
 * and all of the next frame's work (input, panel copies, the plan) started only once the GPU was done, near the
 * deadline. With 4 to 9 ms of CPU a frame on an 8.3 ms period, a GPU that finished late (busy with SurfaceFlinger's
 * window composition or the hand model) pushed the next frame past its own wake time, and it missed too. Now the frame
 * gets an EGL fence, the render thread returns at once (the swap queues the buffer with its fence; SurfaceFlinger takes
 * it when the GPU is done), and this watcher's thread waits on the fence and hands back the time it signalled. The late
 * draw's budget and miss counts get the same measure as before, a frame or two later ([take]).
 *
 * Without EGL 1.5 fences (none were refused on the Flip; this is a fallback) [submit] returns false and the renderer
 * waits on the render thread as before.
 *
 * Unreleased (Google Play's crash reports, 1.6.62 to 1.9.8: Pocket XR closed inside Adreno's libGLESv2 on this thread, on
 * recent Samsung phones with Android 17): this thread waited with EGL calls, so it was inside the GPU driver while the
 * render thread drew. Now each fence is a file handle of Android's own where the phone has them ([EglFrameFences]), and
 * this thread waits on that without entering the driver at all.
 */
class GpuDoneWatcher internal constructor(private val fences: FrameFences) {
    constructor() : this(EglFrameFences())

    /** A frame's fence and what to hand back with its time. */
    private class Pending(val fence: FrameFence, val tag: Any)

    class Done<T>(val tag: T, val doneNs: Long, val timedOut: Boolean)

    private val queue = LinkedBlockingQueue<Pending>()
    private val done = ConcurrentLinkedQueue<Done<Any>>()
    @Volatile private var thread: Thread? = null
    @Volatile private var closed = false
    val refused: String? get() = if (closed) "the Space is over" else fences.refused

    /** Render thread, after the frame's last GL call: a fence for it, watched on the thread. False when there is none. */
    fun submit(tag: Any): Boolean {
        if (closed || fences.refused != null) return false
        val fence = fences.make() ?: return false
        queue.offer(Pending(fence, tag))
        ensureThread()
        // Shut down while this frame's fence was made: nothing waits on it any more.
        if (closed) closeQueued()
        return true
    }

    /** Render thread: the frames whose GPU work finished since the last call, oldest first. */
    @Suppress("UNCHECKED_CAST")
    fun <T> take(): List<Done<T>> {
        val out = ArrayList<Done<T>>()
        while (true) out += (done.poll() ?: break) as Done<T>
        return out
    }

    private fun ensureThread() {
        if (closed || thread?.isAlive == true) return
        thread = Thread({ run() }, "space-gpu-done").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun run() {
        while (!closed) {
            val p = try {
                queue.poll(2, TimeUnit.SECONDS) ?: continue
            } catch (_: InterruptedException) {
                return
            }
            val signalled = runCatching { p.fence.await(WAIT_NS) }.getOrDefault(false)
            val now = System.nanoTime()
            runCatching { p.fence.close() }
            done.offer(Done(p.tag, now, !signalled))
        }
    }

    /** Any thread, once the Space is over: the thread has let go of its fence when this returns, and no later frame starts it again. */
    fun shutdown() {
        closed = true
        thread?.let { t ->
            t.interrupt()
            // At most the one wait under way; the graphics context goes right after this.
            runCatching { t.join(WAIT_NS / 1_000_000L + 50L) }
        }
        thread = null
        closeQueued()
        done.clear()
    }

    private fun closeQueued() {
        while (true) runCatching { (queue.poll() ?: return).fence.close() }
    }

    companion object {
        /** At most this long a frame (a GPU that hangs longer is the watchdog's business). */
        const val WAIT_NS = 100_000_000L
    }
}

/**
 * The real fences. From Android 13 an EGL fence is handed over as a [android.hardware.SyncFence], a file handle that is
 * waited on and closed without the GPU driver, and its EGL side is gone again before [make] returns. On older Android,
 * or where the driver has no such fences, an EGL fence as before.
 */
private class EglFrameFences : FrameFences {
    @Volatile override var refused: String? = null
        private set
    private var handles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var handleSeen = false
    private var misses = 0

    override fun make(): FrameFence? {
        val display = EGL14.eglGetCurrentDisplay()
        if (handles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val fence = handle(display)
            if (fence != null) {
                misses = 0
                if (!handleSeen) Log.i(TAG, "frame fences: Android's own, waited on without the GPU driver")
                handleSeen = true
                return fence
            }
            // Read, so the failed try's error is not taken for the next call's.
            val error = EGL14.eglGetError()
            if (++misses >= MAX_MISSES) {
                handles = false
                Log.i(TAG, "frame fences: no Android fence $misses times in a row (EGL error 0x${Integer.toHexString(error)}); EGL's own from here")
            }
        }
        val sync = runCatching { EGL15.eglCreateSync(display, EGL15.EGL_SYNC_FENCE, longArrayOf(EGL14.EGL_NONE.toLong()), 0) }.getOrNull()
        if (sync == null || sync == EGL15.EGL_NO_SYNC) {
            refused = "eglCreateSync(EGL_SYNC_FENCE) refused (EGL error 0x${Integer.toHexString(EGL14.eglGetError())})"
            return null
        }
        // The fence's commands must reach the GPU before another thread waits on it.
        GLES30.glFlush()
        return EglFence(display, sync)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun handle(display: EGLDisplay): FrameFence? {
        val sync = runCatching {
            EGL15.eglCreateSync(display, EGLExt.EGL_SYNC_NATIVE_FENCE_ANDROID, longArrayOf(EGL14.EGL_NONE.toLong()), 0)
        }.getOrNull()
        if (sync == null || sync == EGL15.EGL_NO_SYNC) return null
        // The handle exists only once the fence's commands were flushed.
        GLES30.glFlush()
        val fence = runCatching { EGLExt.eglDupNativeFenceFDANDROID(display, sync) }.getOrNull()
        runCatching { EGL15.eglDestroySync(display, sync) }
        if (fence == null) return null
        if (!fence.isValid) {
            fence.close()
            return null
        }
        return HandleFence(fence)
    }

    private class EglFence(private val display: EGLDisplay, private val sync: EGLSync) : FrameFence {
        override fun await(ns: Long) = EGL15.eglClientWaitSync(display, sync, 0, ns) == EGL15.EGL_CONDITION_SATISFIED
        override fun close() {
            EGL15.eglDestroySync(display, sync)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private class HandleFence(private val fence: android.hardware.SyncFence) : FrameFence {
        override fun await(ns: Long) = fence.await(Duration.ofNanos(ns))
        override fun close() = fence.close()
    }

    private companion object {
        const val TAG = "FlipSpaces/Space"

        /** So many frames in a row without an Android fence, and it is not asked for again. */
        const val MAX_MISSES = 3
    }
}
