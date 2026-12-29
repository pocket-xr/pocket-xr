package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorFitTest {
    private val projection = Mat4.perspective(28f, 16f / 9f, 0.05f, 100f)
    private val whole = MirrorFit.Viewport(0, 0, 1920, 1080, 1080)
    private val ahead = SpacePanel(1, "Film", "p", "a", 0f, 0f, distanceM = 2f, widthDeg = 30f, heightDeg = 17f)

    private fun corners(f: MirrorFit.Affine, w: Float, h: Float) =
        listOf(f.x(0f, 0f) to f.y(0f, 0f), f.x(w, 0f) to f.y(w, 0f), f.x(0f, h) to f.y(0f, h), f.x(w, h) to f.y(w, h))

    @Test
    fun `a window straight ahead is upright, centred and on its corners`() {
        val f = requireNotNull(MirrorFit.fit(ahead, projection, whole, 1280, 720))
        assertEquals(960f, f.x(640f, 360f), 0.5f)
        assertEquals(540f, f.y(640f, 360f), 0.5f)
        assertTrue("not mirrored or upside down", f.a > 0f && f.d > 0f)
        assertEquals(0f, f.b, 1e-4f)
        assertEquals(0f, f.c, 1e-4f)
        val topLeft = requireNotNull(MirrorFit.project(projection, whole, PanelCurve.point(ahead, -0.5f, 0.5f)))
        assertEquals(topLeft.first, f.x(0f, 0f), 0.5f)
        assertEquals(topLeft.second, f.y(0f, 0f), 0.5f)
    }

    @Test
    fun `turned and tilted, the picture stays within a few pixels of the window`() {
        val head = Quat.axisAngle(Vec3(0f, 0f, 1f), 0.3f) * Quat.axisAngle(Vec3(0f, 1f, 0f), 0.12f)
        val viewProj = projection * Mat4.rotation(head.conjugate())
        val f = requireNotNull(MirrorFit.fit(ahead, viewProj, whole, 1280, 720))
        assertTrue("the tilt is kept", abs(f.b) > 0.01f)
        val want = listOf(-0.5f to 0.5f, 0.5f to 0.5f, -0.5f to -0.5f, 0.5f to -0.5f)
            .map { (x, y) -> requireNotNull(MirrorFit.project(viewProj, whole, PanelCurve.point(ahead, x, y))) }
        corners(f, 1280f, 720f).zip(want).forEach { (got, w) ->
            assertTrue("$got is far from $w", hypot(got.first - w.first, got.second - w.second) < 40f)
        }
    }

    @Test
    fun `the right eye's half is offset by the left's width`() {
        val left = requireNotNull(MirrorFit.fit(ahead, projection, MirrorFit.Viewport(0, 0, 1920, 1080, 1080), 1280, 720))
        val right = requireNotNull(MirrorFit.fit(ahead, projection, MirrorFit.Viewport(1920, 0, 1920, 1080, 1080), 1280, 720))
        assertEquals(1920f, right.tx - left.tx, 0.5f)
    }

    @Test
    fun `upright keeps the size and the middle and drops the tilt`() {
        val head = Quat.axisAngle(Vec3(0f, 0f, 1f), 0.3f)
        val f = requireNotNull(MirrorFit.fit(ahead, projection * Mat4.rotation(head.conjugate()), whole, 1786, 976))
        val level = requireNotNull(MirrorFit.fit(ahead, projection, whole, 1786, 976))
        val up = f.upright(893f, 488f)
        assertEquals(0f, up.b, 0f)
        assertEquals(0f, up.c, 0f)
        assertEquals(level.a, up.a, 0.01f)
        assertEquals(level.d, up.d, 0.01f)
        assertEquals(f.x(893f, 488f), up.x(893f, 488f), 0.5f)
        assertEquals(f.y(893f, 488f), up.y(893f, 488f), 0.5f)
    }

    @Test
    fun `the upright part and the tilt inside it make the whole`() {
        val head = Quat.axisAngle(Vec3(0f, 0f, 1f), 0.2f) * Quat.axisAngle(Vec3(0f, 1f, 0f), 0.1f)
        val f = requireNotNull(MirrorFit.fit(ahead, projection * Mat4.rotation(head.conjugate()), whole, 1786, 976))
        val up = f.upright(893f, 488f)
        val tilt = f.within(up)
        assertEquals(0.2f, tilt.lean, 0.05f)
        for ((x, y) in listOf(0f to 0f, 1786f to 0f, 300f to 900f)) {
            assertEquals(f.x(x, y), up.x(tilt.x(x, y), tilt.y(x, y)), 0.2f)
            assertEquals(f.y(x, y), up.y(tilt.x(x, y), tilt.y(x, y)), 0.2f)
        }
    }

    @Test
    fun `in parts, a window off to one side has its far edge taller, as in the Space`() {
        val big = ahead.copy(widthDeg = 40f, heightDeg = 22.5f)
        // Parts out of view aren't placed, so the view here holds all of it.
        val whole = MirrorFit.Viewport(-1920, -1080, 5760, 3240, 1080)
        val projection = Mat4.perspective(73.6f, 16f / 9f, 0.05f, 100f)
        val viewProj = projection * Mat4.rotation(Quat.fromYawPitch(-15f, 0f).conjugate())
        val part = MirrorFit.Part(0f, 0f, 1786f, 976f)
        val one = requireNotNull(MirrorFit.fit(big, viewProj, whole, 1786, 976, part))
        val parts = MirrorFit.parts(1786, 976, 8, 3)
        val many = parts.map { requireNotNull(MirrorFit.fit(big, viewProj, whole, 1786, 976, it)) }
        assertTrue("whole ${one.skew}", one.skew > 20f)
        assertTrue("in parts ${many.maxOf { it.skew }}", many.maxOf { it.skew } < 3f)
        assertTrue("the far column is the taller", many[7].affine.d > many[0].affine.d * 1.1f)
        for ((p, f) in parts.zip(many)) {
            val x = (p.left + p.right) / 2f
            val y = (p.top + p.bottom) / 2f
            val true_ = requireNotNull(MirrorFit.project(viewProj, whole, PanelCurve.point(big, x / 1786f - 0.5f, 0.5f - y / 976f)))
            assertTrue(hypot(true_.first - f.affine.x(x, y), true_.second - f.affine.y(x, y)) < 2f)
        }
    }

    @Test
    fun `a window is cut into only as many parts as its view needs`() {
        val big = ahead.copy(widthDeg = 40f, heightDeg = 22.5f, curve = 0f)
        val part = MirrorFit.Part(0f, 0f, 1786f, 976f)
        val now = MirrorFit.GRIDS.last()
        val sizes = listOf(0f, -4f, -8f, -15f).map { yaw ->
            val viewProj = projection * Mat4.rotation(Quat.fromYawPitch(yaw, 0f).conjugate())
            val g = MirrorFit.grid(MirrorFit.fit(big, viewProj, whole, 1786, 976, part), MirrorFit.GRIDS.first())
            val fits = MirrorFit.parts(1786, 976, g.columns, g.rows).mapNotNull { MirrorFit.fit(big, viewProj, whole, 1786, 976, it) }
            if (g != MirrorFit.GRIDS.last()) assertTrue("$yaw: ${fits.maxOf { it.skew }}", fits.maxOf { it.skew } < 3.5f)
            g.size
        }
        println("parts at 0, 4, 8, 15 degrees: $sizes")
        assertEquals(1, sizes[0])
        assertEquals(sizes.sorted(), sizes)
        assertTrue("$sizes", sizes[1] <= 6)
        assertEquals(now, MirrorFit.grid(null, now))
    }

    @Test
    fun `the parts don't switch to and fro on the limit`() {
        val a = MirrorFit.Affine(1f, 0f, 0f, 1f, 0f, 0f)
        val one = MirrorFit.GRIDS[0]
        val two = MirrorFit.grid(MirrorFit.Fit(a, 2.6f), one)
        assertEquals(2, two.size)
        assertEquals(two, MirrorFit.grid(MirrorFit.Fit(a, 2.4f), two))
        assertEquals(one, MirrorFit.grid(MirrorFit.Fit(a, 1.6f), two))
    }

    @Test
    fun `parts cover the picture once`() {
        val parts = MirrorFit.parts(1786, 976, 8, 3)
        assertEquals(24, parts.size)
        assertEquals(1786f * 976f, parts.sumOf { ((it.right - it.left) * (it.bottom - it.top)).toDouble() }.toFloat(), 1f)
        assertEquals(1, parts.count { it.holds(1000f, 500f) })
    }

    /** How far, in window pixels, the worst spot on the parts' joints is from any part's picture, tilts from [older]. */
    private fun gap(p: SpacePanel, view: Mat4, older: Mat4, g: MirrorFit.Grid, cut: (MirrorFit.Part) -> MirrorFit.Part): Float {
        val w = 1786
        val h = 976
        val tiles = MirrorFit.parts(w, h, g.columns, g.rows).mapNotNull { part ->
            val x = (part.left + part.right) / 2f
            val y = (part.top + part.bottom) / 2f
            val old = (MirrorFit.fit(p, older, whole, w, h, part) ?: return@mapNotNull null).affine
            val up = (MirrorFit.fit(p, view, whole, w, h, part) ?: return@mapNotNull null).affine.upright(x, y)
            val tilt = old.within(old.upright(x, y))
            Triple(cut(part), up, tilt)
        }
        fun outside(at: Pair<Float, Float>) = tiles.minOf { (d, up, tilt) ->
            val ux = (at.first - up.tx) / up.a - tilt.tx
            val uy = (at.second - up.ty) / up.d - tilt.ty
            val det = tilt.a * tilt.d - tilt.b * tilt.c
            val px = (tilt.d * ux - tilt.b * uy) / det
            val py = (tilt.a * uy - tilt.c * ux) / det
            maxOf(d.left - px, px - d.right, d.top - py, py - d.bottom)
        }
        val columns = (1 until g.columns).flatMap { c -> (1..99).map { w * c / g.columns.toFloat() to h * it / 100f } }
        val rows = (1 until g.rows).flatMap { r -> (1..199).map { w * it / 200f to h * r / g.rows.toFloat() } }
        // A little to either side too: where two parts have moved apart, the hole is not always on the joint itself.
        return (columns + rows).flatMap { (x, y) -> listOf(-3f, 0f, 3f).flatMap { o -> listOf(x + o to y, x to y + o) } }
            .mapNotNull { (x, y) -> MirrorFit.project(view, whole, PanelCurve.point(p, x / w - 0.5f, 0.5f - y / h))?.takeIf { whole.holds(it.first, it.second) } }
            .maxOfOrNull { outside(it) } ?: -99f
    }

    @Test
    fun `no holes between the parts while the head turns`() {
        var before = 0f
        val worst = mutableMapOf<MirrorFit.Grid, Float>()
        for (curve in listOf(0f, 1f)) for (size in listOf(30f, 40f, 55f)) for (yaw in listOf(-20f, -8f, 0f, 14f)) for (pitch in listOf(-10f, 0f, 8f)) for (roll in listOf(-0.2f, 0f, 0.1f)) {
            val p = ahead.copy(widthDeg = size, heightDeg = size * 976f / 1786f, curve = curve)
            fun view(more: Float) = projection *
                Mat4.rotation((Quat.fromYawPitch(yaw + more, pitch + more) * Quat.axisAngle(Vec3(0f, 0f, 1f), roll + Math.toRadians(more.toDouble()).toFloat())).conjugate())
            // Two degrees: two frames of a quick turn, 60 degrees a second.
            val g = MirrorFit.grid(MirrorFit.fit(p, view(0f), whole, 1786, 976, MirrorFit.Part(0f, 0f, 1786f, 976f)), MirrorFit.GRIDS.first())
            if (g.size == 1) continue
            before = maxOf(before, gap(p, view(0f), view(2f), g) { it })
            val now = gap(p, view(0f), view(2f), g) { MirrorFit.drawn(it, 1786, 976) }
            worst[g] = maxOf(worst[g] ?: -99f, now)
        }
        println("widest hole without the overlap: $before px")
        println("closest to a hole with it, below 0 is covered: $worst")
        assertTrue("$worst", worst.values.all { it < 0f })
        assertTrue("the test finds the holes Mike saw: $before", before > 1f)
    }

    @Test
    fun `the bars cover the steps along the picture's edge`() {
        val w = 1786
        val h = 976
        var steps = 0f
        for (curve in listOf(0f, 0.4f)) for (size in listOf(30f, 40f)) for (yaw in listOf(-15f, -5f, 0f, 10f, 20f)) for (roll in listOf(0f, 0.15f)) {
            val p = ahead.copy(widthDeg = size, heightDeg = size * h / w, curve = curve)
            val view = projection * Mat4.rotation((Quat.fromYawPitch(yaw, 4f) * Quat.axisAngle(Vec3(0f, 0f, 1f), roll)).conjugate())
            fun fit(part: MirrorFit.Part, inset: Float) = MirrorFit.fit(p, view, whole, w, h, part, inset)
            val bars = MirrorFit.bars(w, h, PanelCurve.isCurved(p) || MirrorFit.wide(p))
            assertTrue(bars.size <= MirrorFit.BARS)
            val black = bars.mapNotNull { b -> fit(b, 0f)?.let { b to it.affine } }
            fun inBar(x: Float, y: Float) = black.any { (part, f) ->
                val det = f.a * f.d - f.b * f.c
                val px = (f.d * (x - f.tx) - f.b * (y - f.ty)) / det
                val py = (f.a * (y - f.ty) - f.c * (x - f.tx)) / det
                px >= part.left - 0.5f && px <= part.right + 0.5f && py >= part.top - 0.5f && py <= part.bottom + 0.5f
            }
            val g = MirrorFit.grid(fit(MirrorFit.Part(0f, 0f, w.toFloat(), h.toFloat()), MirrorFit.INSET_PX), MirrorFit.GRIDS.first())
            val fits = MirrorFit.parts(w, h, g.columns, g.rows).mapNotNull { part -> fit(part, MirrorFit.INSET_PX)?.let { MirrorFit.drawn(part, w, h) to it.affine } }
            for ((d, f) in fits) for (i in 0..20) {
                val x = d.left + (d.right - d.left) * i / 20f
                val y = d.top + (d.bottom - d.top) * i / 20f
                val edge = listOfNotNull((x to 0f).takeIf { d.top == 0f }, (x to h.toFloat()).takeIf { d.bottom == h.toFloat() }, (0f to y).takeIf { d.left == 0f }, (w.toFloat() to y).takeIf { d.right == w.toFloat() })
                for ((ex, ey) in edge) if (whole.holds(f.x(ex, ey), f.y(ex, ey))) assertTrue("edge at $ex, $ey shows: curve $curve, $size wide, yaw $yaw, roll $roll, $g", inBar(f.x(ex, ey), f.y(ex, ey)))
            }
            for ((a, b) in fits.zip(fits.drop(1)).take(g.columns - 1)) steps = maxOf(steps, abs(a.second.y(b.first.left, 0f) - b.second.y(b.first.left, 0f)))
        }
        assertTrue("there were steps to cover: $steps", steps > 2f)
    }

    @Test
    fun `looking away, no part is drawn across the view`() {
        val w = 1786
        val h = 976
        var worst = 0f
        var seen = 0
        for (curve in listOf(0f, 0.4f)) for (size in listOf(30f, 55f, 90f)) for (away in -95..95 step 5) for (up in listOf(true, false)) {
            val p = ahead.copy(widthDeg = size, heightDeg = size * h / w, curve = curve)
            val head = if (up) Quat.fromYawPitch(0f, away.toFloat()) else Quat.fromYawPitch(away.toFloat(), 0f)
            val view = projection * Mat4.rotation(head.conjugate())
            val parts = MirrorFit.parts(w, h, 8, 3).map { it to MirrorFit.INSET_PX } + MirrorFit.bars(w, h, PanelCurve.isCurved(p) || MirrorFit.wide(p)).map { it to 0f }
            for ((part, inset) in parts) {
                val fit = MirrorFit.fit(p, view, whole, w, h, part, inset)
                if (fit == null) {
                    // Nothing that is in view may go missing.
                    val mid = MirrorFit.project(view, whole, PanelCurve.point(p, (part.left + part.right) / 2f / w - 0.5f, 0.5f - (part.top + part.bottom) / 2f / h))
                    assertTrue("a part in view is hidden: $size wide, $away away, up $up, $part", mid == null || !whole.holds(mid.first, mid.second))
                    continue
                }
                val f = fit.affine
                for (i in 0..10) for (j in 0..10) {
                    val x = part.left + (part.right - part.left) * i / 10f
                    val y = part.top + (part.bottom - part.top) * j / 10f
                    val at = f.x(x, y) to f.y(x, y)
                    if (!whole.holds(at.first, at.second)) continue
                    seen++
                    val u = (x / w - 0.5f) * (1f - 2f * inset / w)
                    val v = (0.5f - y / h) * (1f - 2f * inset / h)
                    val true_ = MirrorFit.project(view, whole, PanelCurve.point(p, u, v))
                    worst = maxOf(worst, if (true_ == null) 9999f else hypot(true_.first - at.first, true_.second - at.second))
                }
            }
        }
        assertTrue("$seen spots, one is drawn $worst px from where it is", seen > 1000 && worst < 120f)
    }

    @Test
    fun `straight ahead there is nothing to cut up for`() {
        val f = requireNotNull(MirrorFit.fit(ahead, projection, whole, 1786, 976, MirrorFit.Part(0f, 0f, 1786f, 976f)))
        assertTrue(f.skew < 0.1f)
    }

    @Test
    fun `an eye holds only its own half`() {
        val right = MirrorFit.Viewport(1920, 0, 1920, 1080, 1080)
        assertTrue(right.holds(1920f, 0f) && right.holds(3839f, 1079f))
        assertTrue(!right.holds(1919f, 500f) && !right.holds(2000f, 1080f))
    }

    @Test
    fun `behind the head there is nothing to draw`() {
        assertNull(MirrorFit.fit(ahead.copy(yawDeg = 180f), projection, whole, 1280, 720))
    }
}
