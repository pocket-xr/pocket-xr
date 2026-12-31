package com.hayeco.flipspaces.core.spatial

import kotlin.math.atan

/**
 * Netflix beside other windows (Mike, 30 December 2026: "users will want to watch netflix while also having
 * other windows open they are working on"). In Steady mode the glasses hold one flat canvas in the room by themselves, so
 * nothing on it is redrawn as the head turns. A protected app can then be an ordinary Android window on the glasses' own
 * display, over the Space, with the Space's windows to the left of it.
 *
 * Steady mode shows the canvas at the Aura's largest size, 1.2, so only [VIEW_W] of its 3840 pixels are in view at once.
 * The first try gave the app the whole right half (Mike: "cutoff a lot and it didnt load next to my other window"); now the
 * app and one window beside it are in view together, and the app grows from there ([sizes]), to the right.
 */
object FilmBeside {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left

        /** Slid [dx] pixels along the canvas. */
        fun slid(dx: Float): Box = Math.round(dx).let { copy(left = left + it, right = right + it) }
    }

    /** How much of the canvas the glasses show at once: the Aura's 1920 pixels a line at size 1.2. */
    const val VIEW_W = 1600

    /** The app's widths, pixels, on a 3840 wide canvas; 16:9. The first is how it opens. */
    val sizes = listOf(960, 1120, 1280, 1440, 1600, 1840)

    /** Where the app's left edge stays on a [width] pixel canvas, so growing it never covers a window: the opening size ends where the view does. */
    private fun leftEdge(width: Int): Int = width / 2 + VIEW_W / 2 - sizes.first()

    /** The app's window at [size] (a place in [sizes]) on a canvas of [width] by [height] pixels, level with its middle. */
    fun box(width: Int, height: Int, size: Int = 0): Box {
        val left = leftEdge(width).coerceIn(0, width / 2)
        val w = minOf(sizes[size.coerceIn(sizes.indices)], width - left, height * 16 / 9) / 2 * 2
        val h = w * 9 / 16 / 2 * 2
        val top = (height - h) / 2
        return Box(left, top, left + w, top + h)
    }

    /**
     * Fill screen: as much of a [width] by [height] canvas as the glasses show at once, in its middle, over the Space's
     * windows. The whole canvas is wider and taller than the view, and DeX cut an app sent full screen there in half (Mike,
     * 30 December 2026).
     */
    fun filled(width: Int, height: Int): Box {
        val w = minOf(VIEW_W, width, height * 16 / 9) / 2 * 2
        val h = w * 9 / 16 / 2 * 2
        return Box((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    /**
     * How far, pixels, an app whose left edge is at [left] slides when the view has turned [turnDeg] (right positive) over
     * a [width] pixel canvas [viewWDeg] wide, by Head scroll or the trackpad: as far as the Space's windows beside it do.
     */
    fun slide(left: Int, turnDeg: Float, width: Int, viewWDeg: Float): Float {
        val half = kotlin.math.tan(viewWDeg * DEG / 2f)
        val at = atan((2f * left / width - 1f) * half) / DEG
        val to = (at - turnDeg).coerceIn(-SLIDE_MAX_DEG, SLIDE_MAX_DEG)
        return width / 2f * (1f + kotlin.math.tan(to * DEG) / half) - left
    }

    /** The middle of [box] on such a canvas and its width, degrees, so Head scroll counts the app as one of the row. */
    fun angles(box: Box, width: Int, viewWDeg: Float): Pair<Float, Float> {
        val half = kotlin.math.tan(viewWDeg * DEG / 2f)
        fun deg(px: Int) = atan((2f * px / width - 1f) * half) / DEG
        return deg((box.left + box.right) / 2) to deg(box.right) - deg(box.left)
    }

    /** In the panel service's reply when the film's window can no longer slide: Head scroll then rests. */
    const val SLIDE_LOST = "it can't slide"

    /** Where the app's left edge goes while the launcher is open: just past the right of what the glasses show at once. */
    fun asideX(width: Int): Float = (width / 2 + VIEW_W / 2).coerceAtMost(width - 64).toFloat()

    private const val SLIDE_MAX_DEG = 75f

    /** The place in [sizes] after a press of Bigger or Smaller from [size]. */
    fun next(size: Int, bigger: Boolean): Int = (size + if (bigger) 1 else -1).coerceIn(sizes.indices)

    /** The app's left edge on a [width] pixel canvas [viewWDeg] wide, degrees from its middle. The canvas is flat, so by its tangent. */
    fun leftEdgeDeg(viewWDeg: Float, width: Int): Float =
        atan((2f * leftEdge(width).coerceIn(0, width / 2) / width - 1f) * kotlin.math.tan(viewWDeg * DEG / 2f)) / DEG

    /**
     * The Space's windows moved along, each its own size, so the last ends [gapDeg] before the app's left edge, the gap the
     * windows have between them ([SteadyArrange.gapDeg]), with the canvas centred on [yawDeg]. Made to fit the view beside the app, a window lost almost half its width (Mike, 30 December 2026: "it
     * makes the youtube window next to it much smaller"); what is past the view is a turn of Head scroll away.
     */
    fun beside(layout: SpaceLayout, yawDeg: Float, viewWDeg: Float, width: Int, gapDeg: Float): SpaceLayout {
        val (_, right) = ends(layout, yawDeg) ?: return layout
        return turned(layout, leftEdgeDeg(viewWDeg, width) - gapDeg - right)
    }

    /** The app gone: the windows as they are, their middle at [yawDeg] again. */
    fun centred(layout: SpaceLayout, yawDeg: Float): SpaceLayout {
        val (left, right) = ends(layout, yawDeg) ?: return layout
        return turned(layout, -(left + right) / 2f)
    }

    /** The row's left and right ends, degrees from [yawDeg]; null with no window. */
    private fun ends(layout: SpaceLayout, yawDeg: Float): Pair<Float, Float>? {
        val first = layout.panels.firstOrNull() ?: return null
        // From the first window, not from the view, so a row that was turned far from it is not split in two.
        val base = wrapDegrees(first.yawDeg - yawDeg)
        fun at(p: SpacePanel) = base + wrapDegrees(p.yawDeg - first.yawDeg)
        return layout.panels.minOf { at(it) - it.widthDeg / 2f } to layout.panels.maxOf { at(it) + it.widthDeg / 2f }
    }

    private fun turned(layout: SpaceLayout, deg: Float): SpaceLayout =
        layout.copy(panels = layout.panels.map { it.copy(yawDeg = wrapDegrees(it.yawDeg + deg)) })

    /** Where the launcher opens meanwhile: the middle of all the canvas left of the app. */
    fun launcherYaw(yawDeg: Float, viewWDeg: Float, width: Int): Float = yawDeg + (leftEdgeDeg(viewWDeg, width) - viewWDeg / 2f) / 2f

    /** The task's bounds in an Android configuration's text, "left, top - right, bottom"; null when it has none. */
    fun boundsIn(configuration: String?): String? = configuration?.let { BOUNDS.find(it)?.groupValues?.get(1) }

    private val BOUNDS = Regex("mBounds=Rect\\(([^)]*)\\)")
}
