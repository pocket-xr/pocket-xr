package com.hayeco.flipspaces.spatial

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.spatial.Wallpaper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.nio.Buffer
import java.nio.ByteBuffer
import java.time.Duration

/**
 * Unreleased (C. R.'s Galaxy S20, log of 1 January 2027, 1.9.13): a scene held as a still picture was made again each time it
 * was picked ("not saved: the scene was changed first", half a minute after it was done), and Aurora never moved.
 * [WallpaperGl] frame by frame on a GPU that only says yes, with the GPU times handed to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [WallpaperGlStorageTest.Gl20::class, WallpaperGlStorageTest.Gl30::class])
class WallpaperGlStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scenes = File(context.cacheDir, "scenes")
    private val lines = mutableListOf<String>()

    /** From the moment a scene is finished until its file is there. */
    private var saving = false

    @Before fun empty() {
        scenes.deleteRecursively()
        org.robolectric.util.ReflectionHelpers.setField(WallpaperLoader, "lightened", emptySet<Wallpaper.Scene>())
        WallpaperLoader.held.value.forEach { WallpaperLoader.tryAgain(context, it) }
        WallpaperLoader.request(context, Wallpaper.Settings())
        until { WallpaperLoader.held.value.isEmpty() && WallpaperLoader.loaded is WallpaperLoader.Loaded.None }
    }

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "waited too long; $lines; ${files()}" }
            Thread.sleep(2)
        }
    }

    private fun files() = scenes.list().orEmpty().filter { !it.endsWith(".part") }.sorted()

    private fun pick(gl: WallpaperGl, scene: Wallpaper.Scene) {
        WallpaperLoader.request(context, Wallpaper.Settings(scene))
        until { (WallpaperLoader.loaded as? WallpaperLoader.Loaded.Painted)?.scene == scene }
        frame(gl, 0.0)
    }

    /** A frame: [rowMs] of GPU time for each row of its band, [frameMs] for the frame itself, [everyMs] after the last. */
    private fun frame(gl: WallpaperGl, rowMs: Double, frameMs: Double = 5.0, everyMs: Long = 16) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(everyMs))
        val note = gl.prepare(moving = true, refreshMs = 1000.0 / 60) {}
        gl.onGpu(note, (note and 0xFFFF) * rowMs, frameMs)
        gl.line?.let {
            if (it != lines.lastOrNull()) {
                lines += it
                saving = it.contains("ready in") && !it.contains("studio")
            }
        }
        // The clock here is not the real one, and storage has a thread of its own that needs real time.
        if (saving) Thread.sleep(8) else Thread.sleep(0, 200_000)
    }

    private fun frames(gl: WallpaperGl, rowMs: Double, frameMs: Double = 5.0, everyMs: Long = 16, done: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "waited too long; $lines; ${files()}" }
            frame(gl, rowMs, frameMs, everyMs)
        }
    }

    private fun said(what: String) = lines.lastOrNull()?.contains(what) == true

    @Test fun aSceneTooHeavyToMoveIsSavedAsItsStillPictureAndReadBack() {
        val gl = WallpaperGl(context).apply { init() }
        pick(gl, Wallpaper.Scene.SILK)
        frames(gl, 2.9) { said("shown as a still picture") }
        frames(gl, 0.0) { files().any { it.startsWith("silk-") && it.endsWith(".held") } }
        pick(gl, Wallpaper.Scene.STUDIO)
        pick(gl, Wallpaper.Scene.SILK)
        frames(gl, 2.9) { said("read from storage") || said("shown as a still picture") }
        assertTrue(lines.last(), said("as its still picture"))
    }

    @Test fun aMovingSceneFoundTooHeavyLaterKeepsItsFileAndIsNotMadeAgain() {
        val gl = WallpaperGl(context).apply { init() }
        pick(gl, Wallpaper.Scene.NIGHT_SKY)
        frames(gl, 0.5) { files().any { it.endsWith(".moving") } }
        // 40 frames a second; then changed at once, before the still picture can be written.
        frames(gl, 0.01, frameMs = 20.0, everyMs = 25) { said("shown as a still picture") }
        pick(gl, Wallpaper.Scene.STUDIO)
        assertFalse(files().toString(), files().any { it.startsWith("night_sky") && it.endsWith(".held") })
        pick(gl, Wallpaper.Scene.NIGHT_SKY)
        val from = lines.size
        frames(gl, 0.5) { said("shown as a still picture") }
        assertTrue(lines.toString(), lines.drop(from).any { it.contains("read from storage") })
        frames(gl, 0.0) { files().any { it.endsWith(".held") } }
        assertTrue(files().toString(), files().any { it.endsWith(".moving") })
        // Motion off and on: it moves again, from its file.
        WallpaperLoader.tryAgain(context, Wallpaper.Scene.NIGHT_SKY)
        until { WallpaperLoader.held.value.isEmpty() }
        pick(gl, Wallpaper.Scene.STUDIO)
        pick(gl, Wallpaper.Scene.NIGHT_SKY)
        frames(gl, 0.5) { said("read from storage") || said("ready in") }
        assertTrue(lines.last(), said("read from storage") && !said("still picture"))
    }

    @Test fun auroraMovesWithALighterLivingLayerAndIsReadBackSo() {
        val gl = WallpaperGl(context).apply { init() }
        pick(gl, Wallpaper.Scene.AURORA)
        frames(gl, 3.0) { said("made lighter, 1280x512") }
        frames(gl, 0.7) { said("ready in") }
        assertTrue(lines.last(), said("living 1280x512 every 2 s"))
        frames(gl, 0.7) { files().any { it.startsWith("aurora-") && it.endsWith(".light") } }
        assertTrue(WallpaperLoader.held.value.isEmpty())
        pick(gl, Wallpaper.Scene.STUDIO)
        pick(gl, Wallpaper.Scene.AURORA)
        frames(gl, 0.7) { said("read from storage") || said("ready in") }
        assertTrue(lines.last(), said("with its lighter living layer"))
    }

    @Test fun auroraFallingBehindOnceShownGoesOnMovingLighter() {
        // C. R.'s S20, 2 January 2027: made and moving at full size, then given up for good as a still picture.
        val gl = WallpaperGl(context).apply { init() }
        pick(gl, Wallpaper.Scene.AURORA)
        frames(gl, 0.5) { files().any { it.startsWith("aurora-") && it.endsWith(".moving") } }
        // What 1.9.14 left behind isn't read.
        val old = files().single().removeSuffix(".moving") + ".still"
        File(scenes, old).writeBytes(ByteArray(10))
        frames(gl, 0.5, frameMs = 20.0, everyMs = 25) { lines.any { it.contains("started over with its living layer made lighter") } }
        frames(gl, 0.5) { said("living 1280x512 every 2 s") }
        frames(gl, 0.5) { files().any { it.endsWith(".light") } && files().size == 1 }
        assertTrue(WallpaperLoader.held.value.isEmpty())
        // The next start of the app.
        org.robolectric.util.ReflectionHelpers.setField(WallpaperLoader, "lightened", emptySet<Wallpaper.Scene>())
        val next = WallpaperGl(context).apply { init() }
        pick(next, Wallpaper.Scene.STUDIO)
        pick(next, Wallpaper.Scene.AURORA)
        frames(next, 0.5) { said("read from storage") || said("ready in") }
        assertTrue(lines.last(), said("with its lighter living layer"))
        // Too heavy even so: a still picture, as before.
        frames(next, 0.5, frameMs = 20.0, everyMs = 25) { said("shown as a still picture") }
    }

    @Implements(GLES20::class)
    class Gl20 {
        companion object {
            private var next = 1
            private fun ids(n: Int, out: IntArray, at: Int) { for (i in 0 until n) out[at + i] = next++ }

            @JvmStatic @Implementation fun glCreateProgram(): Int = next++
            @JvmStatic @Implementation fun glCreateShader(type: Int): Int = next++
            @JvmStatic @Implementation fun glGetShaderiv(s: Int, what: Int, out: IntArray, at: Int) { out[at] = 1 }
            @JvmStatic @Implementation fun glGetProgramiv(p: Int, what: Int, out: IntArray, at: Int) { out[at] = 1 }
            @JvmStatic @Implementation fun glGenTextures(n: Int, out: IntArray, at: Int) = ids(n, out, at)
            @JvmStatic @Implementation fun glGenBuffers(n: Int, out: IntArray, at: Int) = ids(n, out, at)
            @JvmStatic @Implementation fun glGenFramebuffers(n: Int, out: IntArray, at: Int) = ids(n, out, at)
            @JvmStatic @Implementation fun glGetIntegerv(what: Int, out: IntArray, at: Int) {
                out[at] = when (what) {
                    GLES20.GL_IMPLEMENTATION_COLOR_READ_FORMAT -> GLES20.GL_RGBA
                    GLES20.GL_IMPLEMENTATION_COLOR_READ_TYPE -> GLES30.GL_HALF_FLOAT
                    else -> 0
                }
            }
            @JvmStatic @Implementation fun glCheckFramebufferStatus(target: Int): Int = GLES20.GL_FRAMEBUFFER_COMPLETE
            @JvmStatic @Implementation fun glGetError(): Int = 0
        }
    }

    @Implements(GLES30::class)
    class Gl30 {
        companion object {
            private val pixels: ByteBuffer by lazy { ByteBuffer.allocateDirect(8 shl 20) }

            @JvmStatic @Implementation fun glFenceSync(what: Int, flags: Int): Long = 1L
            @JvmStatic @Implementation fun glClientWaitSync(sync: Long, flags: Int, ns: Long): Int = GLES30.GL_ALREADY_SIGNALED
            @JvmStatic @Implementation fun glMapBufferRange(target: Int, at: Int, size: Int, how: Int): Buffer = pixels.duplicate().apply { clear() }
        }
    }
}
