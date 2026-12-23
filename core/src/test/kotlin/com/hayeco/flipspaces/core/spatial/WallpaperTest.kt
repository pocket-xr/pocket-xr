package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.37 (Crr66: a wallpaper behind the windows, "so you have a virtual room"). Unreleased (users: the wallpapers look
 * low quality and bland): Pocket XR's scenes are drawn live by shaders; the pictures themselves are checked on a PC with
 * tools/wallpaper-preview, and the shader files by the app's WallpaperAssetsTest.
 */
class WallpaperTest {
    private val painted = Wallpaper.Scene.entries.filter { it.painted }

    @Test fun offUntilChosenAndSavedByKey() {
        assertFalse(Wallpaper.Settings().on)
        Wallpaper.Scene.entries.forEach { assertEquals(it, Wallpaper.Scene.of(it.key)) }
        assertEquals(Wallpaper.Scene.NONE, Wallpaper.Scene.of("gone in a later version"))
        assertEquals(Wallpaper.Scene.NONE, Wallpaper.Scene.of(null))
        assertEquals(Wallpaper.Scene.entries.toSet(), Wallpaper.Scene.SHOWN.toSet())
    }

    @Test fun eachSceneHasItsShader() {
        for (scene in painted) assertEquals(scene.key, scene.shader)
        assertEquals(null, Wallpaper.Scene.NONE.shader)
        assertEquals(null, Wallpaper.Scene.PICTURE.shader)
    }

    @Test fun fullBrightnessMotionAndDarkLensesByDefault() {
        val s = Wallpaper.Settings(Wallpaper.Scene.AURORA)
        assertEquals(100, s.brightness)
        assertTrue(s.motion)
        assertTrue(s.darkens)
        assertFalse(s.copy(darkenLenses = false).darkens)
        // With no wallpaper the lenses are left alone, whatever the switch says.
        assertFalse(Wallpaper.Settings().darkens)
        assertTrue(Wallpaper.Settings(Wallpaper.Scene.PICTURE).darkens)
    }

    @Test fun theLogSaysWhatIsDrawn() {
        val s = Wallpaper.Settings(Wallpaper.Scene.NIGHT_SKY, brightness = 80, motion = false)
        assertEquals("wallpaper: night_sky, drawn live by Pocket XR, brightness 80 %, motion off, the lenses darkened where the glasses can", Wallpaper.line(s))
        assertTrue(Wallpaper.line(s.copy(darkenLenses = false)).endsWith(", the lenses left as they are"))
        assertEquals("wallpaper: none (the room through the glasses)", Wallpaper.line(Wallpaper.Settings()))
    }

    /** Runs [l] for [seconds] at [fps], checking every frame; returns the most rows drawn in one frame once it shows. */
    private fun run(l: Wallpaper.LivingLayer, seconds: Float, fps: Int): Int {
        val made = HashMap<Int, Float>()
        var most = 0
        var last = l.timeS
        repeat((seconds * fps).toInt()) {
            val shown = l.ready
            val b = l.step(1f / fps, moving = true)
            if (b != null) {
                if (shown) most = maxOf(most, b.count)
                // The picture being made is never one of the two on show.
                if (shown) assertTrue(b.layer != l.firstLayer && b.layer != l.secondLayer)
                if (b.row + b.count == Wallpaper.Live.LIVING_H) made[b.layer] = b.timeS
            }
            if (l.ready) {
                // What is shown is what the clock says: the picture just before now, and the one just after.
                val from = made.getValue(l.firstLayer)
                assertEquals(l.timeS, from + l.blend * l.spacingS, 1e-2f)
                assertEquals((from + l.spacingS) % Wallpaper.Live.LOOP_S, made.getValue(l.secondLayer), 1e-3f)
                val moved = l.timeS - last
                assertTrue("jumped by $moved", moved in -1e-3f..0.11f || moved < -4000f)
            }
            last = l.timeS
        }
        return most
    }

    @Test fun theLivingLayerFlowsAndKeepsAhead() {
        for (every in listOf(2, 4)) for (fps in listOf(120, 90, 60, 30)) {
            val l = Wallpaper.LivingLayer(every)
            assertFalse(l.ready)
            val start = l.timeS
            val most = run(l, 40f, fps)
            assertTrue(l.ready)
            // It keeps time: 40 s less the moment the first two pictures take.
            val first = 2f * Wallpaper.Live.LIVING_H / Wallpaper.LivingLayer.FIRST_ROWS / fps
            assertEquals("every $every at $fps fps", 40f - first, l.timeS - start, 0.2f)
            assertTrue("$most rows in a frame", most <= Wallpaper.LivingLayer.FIRST_ROWS)
        }
    }

    @Test fun theLivingLayerSlowsRatherThanJumpsAndLoops() {
        run(Wallpaper.LivingLayer(2), 60f, 8)
        // Past the loop's end (4096 s) it starts again without a gap.
        val l = Wallpaper.LivingLayer(4)
        run(l, 4100f, 15)
        assertTrue(l.timeS < 200f)
    }

    @Test fun motionOffHoldsStill() {
        val l = Wallpaper.LivingLayer(4)
        repeat(100) { l.step(0.016f, moving = false) }
        assertTrue(l.ready)
        val t = l.timeS
        repeat(100) { assertEquals(null, l.step(0.016f, moving = false)) }
        assertEquals(t, l.timeS, 0f)
        // On again, it goes on from there.
        repeat(60) { l.step(1f / 60, moving = true) }
        assertEquals(t + 1f, l.timeS, 0.02f)
    }

    @Test fun aSceneWithoutALivingLayerOnlyHasAClock() {
        assertEquals(0, Wallpaper.Scene.STUDIO.livingS)
        val l = Wallpaper.LivingLayer(0)
        assertTrue(l.ready)
        val t = l.timeS
        repeat(60) { assertEquals(null, l.step(1f / 60, moving = true)) }
        assertEquals(t + 1f, l.timeS, 1e-2f)
    }

    @Test fun eachEyeSeesFromItsOwnPlace() {
        // Looking ahead, the head 10 cm to the right: the left eye 32 mm left of that.
        val left = Wallpaper.Live.eyeAt(Mat4.translation(Vec3(-0.1f, 0f, 0f)), Vec3(-0.032f, 0f, 0f))
        assertEquals(0.068f, left[0], 1e-5f)
        // Turned to face right (+x), the right eye is behind the head's middle (+z).
        val facingRight = Mat4.rotation(Quat.axisAngle(Vec3(0f, 1f, 0f), (-Math.PI / 2).toFloat()).conjugate())
        val right = Wallpaper.Live.eyeAt(facingRight, Vec3(0.032f, 0f, 0f))
        assertEquals(0.032f, right[2], 1e-5f)
        assertEquals(0f, right[0], 1e-5f)
        // Walking away never takes you out of the scene or under the water.
        val far = Wallpaper.Live.eyeAt(Mat4.translation(Vec3(-5f, 9f, 0f)), Vec3.ZERO)
        val farLeft = Wallpaper.Live.eyeAt(Mat4.translation(Vec3(-5f, 9f, 0f)), Vec3(-0.032f, 0f, 0f))
        assertEquals(Wallpaper.Live.EYE_MAX_M, far[0], 0f)
        assertEquals(0.032f, far[0] - farLeft[0], 1e-5f)
        assertEquals(-Wallpaper.Live.EYE_MAX_M, far[1], 0f)
    }

    @Test fun theNoiseIsTheShadersHash() {
        // The same values the shaders' hash and the PC preview tool give (worked out there in JavaScript).
        assertEquals(0f, Wallpaper.Live.hash(0, 0, 0), 0f)
        assertEquals(0.8648304343223572f, Wallpaper.Live.hash(1, 2, 3), 1e-7f)
        assertEquals(0.7663101553916931f, Wallpaper.Live.hash(63, 63, 63), 1e-7f)
        val n = Wallpaper.Live.NOISE
        val lattice = Wallpaper.Live.noiseLattice()
        assertEquals(n * n * n, lattice.size)
        // x fastest, as the 3D texture is uploaded.
        assertEquals(Wallpaper.Live.hash(5, 0, 0), lattice[5], 0f)
        assertEquals(Wallpaper.Live.hash(1, 2, 3), lattice[(3 * n + 2) * n + 1], 0f)
        assertTrue(lattice.all { it in 0f..1f })
        // Spread evenly: the mean near a half.
        assertEquals(0.5, lattice.average(), 0.01)
    }

    @Test fun halfFloats() {
        assertEquals(0x3C00, Wallpaper.Live.half(1f).toInt() and 0xFFFF)
        assertEquals(0x3800, Wallpaper.Live.half(0.5f).toInt() and 0xFFFF)
        assertEquals(0, Wallpaper.Live.half(0f).toInt())
        // A small value keeps its precision: within 0.1 % of itself.
        val v = 0.0123f
        val h = Wallpaper.Live.half(v).toInt() and 0xFFFF
        val back = Math.scalb(1f + (h and 0x3FF) / 1024f, (h shr 10) - 15)
        assertEquals(v, back, v * 0.001f)
    }

    @Test fun theBakeFitsTheGpusPromise() {
        // OpenGL ES 3 promises 2048 a side; the phones Pocket XR runs on take 8192 or more (the picture path asks).
        assertTrue(Wallpaper.Live.SKY_W <= 8192 && Wallpaper.Live.RIDGE_W <= 8192)
        assertEquals(0, Wallpaper.Live.SKY_H % Wallpaper.Live.BAKE_ROWS)
        assertEquals(0, Wallpaper.Live.LIVING_H % Wallpaper.LivingLayer.FIRST_ROWS)
        for (s in painted.filter { it.livingS > 0 }) assertEquals(0f, Wallpaper.Live.LOOP_S % s.livingS, 0f)
    }

    @Test fun panoramasAndFramedPictures() {
        assertTrue(Wallpaper.isPanorama(8000, 4000))
        assertTrue(Wallpaper.isPanorama(4096, 2048))
        assertFalse(Wallpaper.isPanorama(4000, 3000))
        assertFalse(Wallpaper.isPanorama(1920, 1080))
        // A 16:9 photo at the default width is a wide curved screen ahead, its shape kept on the cylinder: the arc
        // (radius 1) against its height, 2 tan(half height), is 16:9.
        val f = Wallpaper.frame(1920, 1080, Wallpaper.DEFAULT_PICTURE_DEG)
        assertEquals(110f, f.widthDeg, 0.01f)
        val arc = Math.toRadians(f.widthDeg.toDouble())
        val tall2 = 2 * kotlin.math.tan(Math.toRadians(f.heightDeg / 2.0))
        assertEquals(16.0 / 9.0, arc / tall2, 0.001)
        // A tall portrait is held to the height limit and narrows instead, keeping its shape.
        val tall = Wallpaper.frame(1000, 2000, 120)
        assertEquals(Wallpaper.MAX_PICTURE_HEIGHT_DEG, tall.heightDeg, 0.01f)
        assertEquals(0.5, Math.toRadians(tall.widthDeg.toDouble()) / (2 * kotlin.math.tan(Math.toRadians(60.0))), 0.001)
        assertEquals(Wallpaper.MAX_PICTURE_DEG, Wallpaper.pictureDeg(500))
        assertEquals(Wallpaper.MIN_BRIGHTNESS, Wallpaper.brightness(0))
    }
}
