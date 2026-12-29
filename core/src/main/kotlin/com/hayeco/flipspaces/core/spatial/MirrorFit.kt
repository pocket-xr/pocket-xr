package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Unreleased (protected video in a window): where a window's picture goes when Android's compositor draws it instead of
 * the Space's own renderer. A compositor layer can be moved, scaled, turned and sheared but not given perspective, so the
 * window's four corners as the eye sees them become the nearest parallelogram.
 */
object MirrorFit {
    /** A layer's transform: x' = a x + b y + tx, y' = c x + d y + ty, in the surface's pixels, y down. */
    data class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float) {
        fun x(px: Float, py: Float): Float = a * px + b * py + tx
        fun y(px: Float, py: Float): Float = c * px + d * py + ty

        /** What comes first when this is [outer] after it: this = outer(inner(p)). [outer] is upright. */
        fun within(outer: Affine): Affine = Affine(
            a / outer.a, b / outer.a, c / outer.d, d / outer.d, (tx - outer.tx) / outer.a, (ty - outer.ty) / outer.d,
        )

        /** How far from upright, as the larger of its two off-axis shares; about the tilt in radians. */
        val lean: Float get() = maxOf(abs(b), abs(c))

        /**
         * The same size with no tilt or shear, the point ([midX], [midY]) staying where it is. Android
         * throws away an app's transform that isn't upright (it stayed at full size on Mike's Flip 7, 29 December 2026).
         */
        fun upright(midX: Float, midY: Float): Affine {
            val sx = hypot(a, c)
            val sy = hypot(b, d)
            return Affine(sx, 0f, 0f, sy, x(midX, midY) - sx * midX, y(midX, midY) - sy * midY)
        }
    }

    /** The part of the surface one eye draws in, as GL counts it: [y] is up from the surface's bottom edge. */
    data class Viewport(val x: Int, val y: Int, val width: Int, val height: Int, val surfaceHeight: Int) {
        /** Whether a point in the surface's pixels, y down, is in this eye's part. */
        fun holds(px: Float, py: Float): Boolean {
            val top = surfaceHeight - y - height
            return px >= x && px < x + width && py >= top && py < top + height
        }

        /** Whether a point is within [views] of this eye's widths of its middle. */
        fun near(px: Float, py: Float, views: Float): Boolean =
            abs(px - x - width / 2f) <= views * width && abs(py - (surfaceHeight - y - height / 2f)) <= views * width

        /** Whether a rectangle reaches this eye's part, or comes close to it. */
        fun meets(left: Float, top: Float, right: Float, bottom: Float): Boolean {
            val by = width * 0.1f
            val upper = surfaceHeight - y - height
            return right >= x - by && left <= x + width + by && bottom >= upper - by && top <= upper + height + by
        }
    }

    /** [point] on the surface in pixels, y down, or null when it is behind the eye. */
    fun project(viewProj: Mat4, v: Viewport, point: Vec3): Pair<Float, Float>? {
        val p = viewProj.transform(point)
        if (p[3] <= 1e-4f) return null
        return Pair(
            v.x + (p[0] / p[3] + 1f) / 2f * v.width,
            v.surfaceHeight - (v.y + (p[1] / p[3] + 1f) / 2f * v.height),
        )
    }

    /** A part of the picture in its own pixels, y down. */
    data class Part(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun holds(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
    }

    /**
     * Where a part goes. [skew] is how far, in pixels, the part's true corners are from [affine]'s: the perspective a
     * layer can't have. A big window off to one side has a lot of it, and drawn whole it seems to swivel (Mike,
     * 29 December 2026: "when i look left, the left side of the netflix window swivels toward me"). [bend] is the same for
     * the middle of its top edge: a curved window, or one turned away, whose middle is not halfway between its corners.
     */
    data class Fit(val affine: Affine, val skew: Float, val bend: Float = 0f)

    /** How many parts a window is cut into. Each one is another live copy for the phone to draw. */
    data class Grid(val columns: Int, val rows: Int) { val size: Int get() = columns * rows }

    val GRIDS = listOf(Grid(1, 1), Grid(2, 1), Grid(2, 2), Grid(3, 2), Grid(4, 2), Grid(4, 3), Grid(6, 3), Grid(8, 3))

    /**
     * The fewest parts that keep a window with this [whole] fit right: the skew goes down with the number of parts, the
     * bend with the columns squared. With 48 copies always on, the Space fell to 44-53 fps (Mike's Flip 7, 29 December
     * 2026). [now] is kept until clearly fewer will do, so the window doesn't switch to and fro.
     */
    fun grid(whole: Fit?, now: Grid): Grid {
        if (whole == null) return GRIDS.last()
        fun right(g: Grid, ease: Float) =
            whole.skew <= SKEW_PX * ease * g.size && whole.bend <= BEND_PX * ease * g.columns * g.columns
        val need = GRIDS.firstOrNull { right(it, 1f) } ?: GRIDS.last()
        if (need.size >= now.size) return need
        val fewer = GRIDS.firstOrNull { right(it, 0.7f) } ?: GRIDS.last()
        return if (fewer.size < now.size) fewer else now
    }

    private const val SKEW_PX = 2.5f
    private const val BEND_PX = 3f

    /** The parts of a [w] by [h] picture cut into [columns] by [rows], row by row; whole pixels, so they meet exactly. */
    fun parts(w: Int, h: Int, columns: Int, rows: Int): List<Part> = (0 until rows).flatMap { r ->
        (0 until columns).map { c ->
            Part((w * c / columns).toFloat(), (h * r / rows).toFloat(), (w * (c + 1) / columns).toFloat(), (h * (r + 1) / rows).toFloat())
        }
    }

    /**
     * What is drawn of [part]: a little more on each side that another part joins. Neighbours are bent a little
     * differently, and a part's tilt can reach the screen a frame or two apart from its place, so parts that only just meet
     * open while the head moves (Mike, 29 December 2026: "black lines like a grid pattern when i move my head").
     */
    fun drawn(part: Part, w: Int, h: Int): Part {
        val over = ceil(OVERLAP_PX + OVERLAP_SHARE * maxOf(part.right - part.left, part.bottom - part.top))
        return Part(
            maxOf(0f, part.left - over), maxOf(0f, part.top - over),
            minOf(w.toFloat(), part.right + over), minOf(h.toFloat(), part.bottom + over),
        )
    }

    private const val OVERLAP_PX = 6f

    /** A late tilt moves a part's edges by its angle times the part's size. */
    private const val OVERLAP_SHARE = 0.035f

    /**
     * Black bars over the picture's outer edge, in the window's pixels. Each part ends on a slightly different line, 3 to 6
     * pixels apart where two meet off to one side, so the edge had steps (Mike, 29 December 2026: "the border around the
     * netflix window seems a little jagged"). The picture is drawn [INSET_PX] smaller and a bar from [BAR_FROM_PX] to
     * [BAR_TO_PX] cuts it straight, inside the Space's own smooth rim. With [split], for a window that is curved or
     * [wide], its top and bottom take several bars.
     */
    fun bars(w: Int, h: Int, split: Boolean): List<Part> {
        val n = if (split) BARS_ACROSS else 1
        val l = BAR_FROM_PX
        val r = w - BAR_FROM_PX
        val t = BAR_FROM_PX
        val b = h - BAR_FROM_PX
        val thick = BAR_TO_PX - BAR_FROM_PX
        val across = (0 until n).flatMap { i ->
            val from = l + (r - l) * i / n
            val to = minOf(r, l + (r - l) * (i + 1) / n + if (n > 1) thick / 2f else 0f)
            listOf(Part(from, t, to, t + thick), Part(from, b - thick, to, b))
        }
        return listOf(Part(l, t, l + thick, b), Part(r - thick, t, r, b)) + across
    }

    /** So wide that one end of a long bar can be too far round to draw while the other is in view. */
    fun wide(panel: SpacePanel): Boolean = panel.widthDeg > 40f

    const val INSET_PX = 12f
    private const val BAR_FROM_PX = 3f
    private const val BAR_TO_PX = 19f
    private const val BARS_ACROSS = 6
    /** The most [bars] a window has. */
    const val BARS = 2 + 2 * BARS_ACROSS

    /** The transform that puts a [widthPx] by [heightPx] picture on [panel], or null when a corner is behind the eye. */
    fun fit(panel: SpacePanel, viewProj: Mat4, v: Viewport, widthPx: Int, heightPx: Int): Affine? =
        fit(panel, viewProj, v, widthPx, heightPx, Part(0f, 0f, widthPx.toFloat(), heightPx.toFloat()))?.affine

    /**
     * A corner further out than this many times the view's width is some 70 degrees or more to the side. Near 90 it is
     * projected thousands of pixels away, and the parallelogram through it was drawn right across the view (Mike, 29
     * December 2026: "when i look up, the netflix window has streaks beaming right near my eyes across me").
     */
    private const val FAR_VIEWS = 3f

    /**
     * Null when the part is out of view. The same for one [part] of the picture, still in the whole picture's pixels. With [insetPx] the picture is drawn that
     * much smaller on every side, the window keeping its size.
     */
    fun fit(panel: SpacePanel, viewProj: Mat4, v: Viewport, widthPx: Int, heightPx: Int, part: Part, insetPx: Float = 0f): Fit? {
        val w = part.right - part.left
        val h = part.bottom - part.top
        if (widthPx <= 0 || heightPx <= 0 || w <= 0f || h <= 0f) return null
        val across = 1f - 2f * insetPx / widthPx
        val down = 1f - 2f * insetPx / heightPx
        fun corner(x: Float, y: Float) = project(viewProj, v, PanelCurve.point(panel, (x / widthPx - 0.5f) * across, (0.5f - y / heightPx) * down))
        val tl = corner(part.left, part.top) ?: return null
        val tr = corner(part.right, part.top) ?: return null
        val bl = corner(part.left, part.bottom) ?: return null
        val br = corner(part.right, part.bottom) ?: return null
        val far = listOf(tl, tr, bl, br)
        if (far.any { !v.near(it.first, it.second, FAR_VIEWS) }) return null
        val left = far.minOf { it.first }
        val right = far.maxOf { it.first }
        val top = far.minOf { it.second }
        val bottom = far.maxOf { it.second }
        if (!v.meets(left, top, right, bottom)) return null
        // The part's two edges as the mean of its opposite sides, about the mean of its corners.
        val a = (tr.first - tl.first + br.first - bl.first) / 2f / w
        val c = (tr.second - tl.second + br.second - bl.second) / 2f / w
        val b = (bl.first - tl.first + br.first - tr.first) / 2f / h
        val d = (bl.second - tl.second + br.second - tr.second) / 2f / h
        val midX = (part.left + part.right) / 2f
        val midY = (part.top + part.bottom) / 2f
        val affine = Affine(
            a, b, c, d,
            tx = (tl.first + tr.first + bl.first + br.first) / 4f - a * midX - b * midY,
            ty = (tl.second + tr.second + bl.second + br.second) / 4f - c * midX - d * midY,
        )
        val mid = corner(midX, part.top)
        val bend = if (mid == null) 0f else hypot(mid.first - affine.x(midX, part.top), mid.second - affine.y(midX, part.top))
        return Fit(affine, bend = bend, skew = hypot(tl.first - tr.first - bl.first + br.first, tl.second - tr.second - bl.second + br.second) / 4f)
    }
}
