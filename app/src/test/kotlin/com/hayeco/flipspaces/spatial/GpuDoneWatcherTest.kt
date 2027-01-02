package com.hayeco.flipspaces.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The frame fences' thread as a Space runs and closes (Play's crash reports, Dec 2026). */
@RunWith(RobolectricTestRunner::class)
class GpuDoneWatcherTest {
    /** A fence the test signals; [closes] counts how often it was let go of. */
    private class Fence(signalled: Boolean = true) : FrameFence {
        val gpu = CountDownLatch(if (signalled) 0 else 1)
        val waiting = CountDownLatch(1)
        val closes = AtomicInteger()
        @Volatile var closedWhileWaitedOn = false
        @Volatile private var inWait = false

        override fun await(ns: Long): Boolean {
            inWait = true
            waiting.countDown()
            // Not cut short by an interrupt, as a wait inside the system is not.
            val until = System.nanoTime() + ns
            while (gpu.count > 0 && System.nanoTime() < until) Thread.onSpinWait()
            inWait = false
            return gpu.count == 0L
        }

        override fun close() {
            if (inWait) closedWhileWaitedOn = true
            closes.incrementAndGet()
        }
    }

    private class Fences(vararg fences: Fence?) : FrameFences {
        private val left = ArrayDeque(fences.toList())
        var made = 0
        override var refused: String? = null
        override fun make(): FrameFence? {
            made++
            return left.removeFirst()
        }
    }

    private fun <T> GpuDoneWatcher.takeAll(count: Int): List<GpuDoneWatcher.Done<T>> {
        val out = ArrayList<GpuDoneWatcher.Done<T>>()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (out.size < count && System.nanoTime() < until) {
            out += take<T>()
            Thread.sleep(1)
        }
        return out
    }

    @Test fun framesComeBackInOrderAndTheirFencesAreLetGoOnce() {
        val late = Fence(signalled = false)
        val fences = arrayOf(Fence(), late, Fence())
        val w = GpuDoneWatcher(Fences(*fences))
        listOf("a", "b", "c").forEach { assertTrue(w.submit(it)) }
        val done = w.takeAll<String>(3)
        assertEquals(listOf("a", "b", "c"), done.map { it.tag })
        assertEquals("a frame the GPU never finished is said to have timed out", listOf(false, true, false), done.map { it.timedOut })
        assertEquals(listOf(1, 1, 1), fences.map { it.closes.get() })
        w.shutdown()
    }

    @Test fun shutdownWaitsForTheFenceInUseAndLetsGoOfTheRest() {
        val inUse = Fence(signalled = false)
        val queued = Fence()
        val w = GpuDoneWatcher(Fences(inUse, queued))
        w.submit("a")
        w.submit("b")
        assertTrue(inUse.waiting.await(5, TimeUnit.SECONDS))
        w.shutdown()
        assertEquals("the graphics context goes right after shutdown", 1, inUse.closes.get())
        assertEquals(1, queued.closes.get())
        assertFalse(inUse.closedWhileWaitedOn)
    }

    @Test fun aFrameAfterShutdownStartsNothing() {
        val fences = Fences(Fence())
        val w = GpuDoneWatcher(fences)
        w.shutdown()
        assertFalse(w.submit("late"))
        assertEquals("no fence is made for it", 0, fences.made)
    }

    @Test fun withoutAFenceTheRenderThreadWaitsItself() {
        val w = GpuDoneWatcher(Fences(null, Fence()))
        assertFalse(w.submit("a"))
        assertTrue("the next frame may have one", w.submit("b"))
        assertEquals("b", w.takeAll<String>(1).single().tag)
        w.shutdown()
    }
}
