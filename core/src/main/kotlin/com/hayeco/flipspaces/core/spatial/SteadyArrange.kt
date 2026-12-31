package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.tan

/**
 * Steady mode's windows: its canvas has a fixed height, so anything past an edge cannot be reached by looking at it. Going in,
 * the open windows fill the canvas in the rows that give them the best shape ([rows]), each with its buttons inside. Coming
 * out, each goes back where the user had it ([restored]).
 */
object SteadyArrange {
    /** How much of the view is used each way. Height is tighter: the Aura's top and bottom rows were cut at 0.88. */
    const val WIDTH_FIT = 0.96f
    const val HEIGHT_FIT = 0.78f

    /** A share of each cell left between windows: the Screen gap setting's default. */
    const val GAP_SHARE = 0.04f

    /**
     * The Screen gap setting's range (a user on Windows asked for it): 0, screens touching, to [MAX_GAP], a tenth of each
     * cell. The default, [GAP_SHARE], is the gap Steady mode always had.
     */
    const val MIN_GAP = 0f
    const val MAX_GAP = 0.10f

    /** [gap] within the setting's range; a saved value that is not a number is the default. */
    fun clampGap(gap: Float): Float = if (gap.isNaN()) GAP_SHARE else gap.coerceIn(MIN_GAP, MAX_GAP)

    /**
     * The gap between neighbours in a row at [gapShare], degrees: the same however many windows are open, and between the
     * last one and a film's window ([FilmBeside]). A share of each cell, it was about 8 degrees between two windows, which
     * keep a screen's shape in the middle of their wide cells, and 1 or less between more (Mike, 31 December 2026: "when i
     * added added more apps, the spacing gaps didnt stay gapped the same").
     */
    fun gapDeg(gapShare: Float): Float = GAP_DEG * clampGap(gapShare) / GAP_SHARE

    /**
     * At the setting's default. The Space's own 2 degrees is too little here: the log had two windows 2.0 degrees apart when
     * they were seen as touching (Mike, 31 December 2026), the focused one's glow taking 0.7 of it. 4 was the gap before a
     * film's window in the builds where it was seen as one.
     */
    const val GAP_DEG = 4f

    /** A wide Screen gap never takes more than this of the row's narrowest cell, so many windows stay usable. */
    private const val GAP_MOST = 0.35f
    const val ROW_LIMIT = 3

    /** The window shape aimed for, width over height. */
    const val GOOD_SHAPE = 1.4f

    /**
     * 1.3.3 (a tester: "the windows are super wide now"): no window wider than this, width over height. One window used
     * to stretch across the whole Ultrawide canvas; now it keeps a screen's shape, centred in its place.
     */
    const val WIDEST_SHAPE = 16f / 9f

    /** About what a window's buttons take above and below it, degrees. */
    const val BUTTONS_DEG = 3.6f

    /**
     * Windows in each row, top first, the fuller rows on top. Up to [ROW_LIMIT] take one row. Past that the rows are chosen by
     * the shape they give: on the Aura's short, wide canvas two rows made four windows very wide and thin (7 November 2026),
     * with the buttons between them taking much of the height, so one row wins there. A taller view gets two.
     */
    fun rows(n: Int, viewWDeg: Float, viewHDeg: Float): List<Int> {
        if (n <= 0) return emptyList()
        if (n <= ROW_LIMIT) return listOf(n)
        fun miss(count: Int): Float {
            val w = viewWDeg * WIDTH_FIT / ceil(n / count.toFloat())
            val h = (viewHDeg * HEIGHT_FIT / count - BUTTONS_DEG).coerceAtLeast(1f)
            return abs(ln(w / h / GOOD_SHAPE))
        }
        val count = (1..ROW_LIMIT).minByOrNull(::miss) ?: 1
        val base = n / count
        return List(count) { i -> base + if (i < n % count) 1 else 0 }
    }

    /**
     * [layout]'s windows filling a [viewWDeg] by [viewHDeg] canvas centred on [yawDeg], [pitchDeg], each row's side by side
     * with the same gap ([gapDeg] of [gapShare]) and centred, and [gapShare] of the height left between rows.
     */
    fun arrange(layout: SpaceLayout, yawDeg: Float, pitchDeg: Float, viewWDeg: Float, viewHDeg: Float, gapShare: Float = GAP_SHARE): SpaceLayout {
        val rows = rows(layout.panels.size, viewWDeg, viewHDeg)
        if (rows.isEmpty()) return layout
        val gap = clampGap(gapShare)
        val tanW = tan(viewWDeg * WIDTH_FIT * DEG / 2f)
        val tanH = tan(viewHDeg * HEIGHT_FIT * DEG / 2f)
        // Even on the flat canvas, so the edges are spaced by tangent, not by angle.
        fun edge(i: Int, count: Int, t: Float) = atan(t * (2f * i / count - 1f)) / DEG
        val out = ArrayList<SpacePanel>(layout.panels.size)
        var next = 0
        rows.forEachIndexed { r, cols ->
            val top = -edge(r, rows.size, tanH)
            val bottom = -edge(r + 1, rows.size, tanH)
            val cellH = (top - bottom) * (1f - gap)
            val apart = minOf(gapDeg(gap), (edge(1, cols, tanW) - edge(0, cols, tanW)) * GAP_MOST)
            val row = ArrayList<SpacePanel>(cols)
            for (c in 0 until cols) {
                val left = edge(c, cols, tanW)
                val right = edge(c + 1, cols, tanW)
                var p = layout.panels[next++].copy(
                    pitchDeg = pitchDeg + (top + bottom) / 2f,
                    distanceM = PanelLimits.DEFAULT_DISTANCE,
                    widthDeg = right - left - apart,
                    heightDeg = cellH,
                    curve = 0f,
                )
                // Twice: the buttons' share grows a little as the window shrinks.
                repeat(2) { p = p.copy(heightDeg = cellH / (1f + WindowControls.aboveShare(p) + WindowControls.belowShare(p))) }
                // Never wider than a screen's shape: narrower, with its neighbours closing up.
                repeat(2) {
                    val shape = PanelDisplaySize.aspect(p)
                    if (shape > WIDEST_SHAPE) p = p.copy(widthDeg = p.widthDeg * WIDEST_SHAPE / shape)
                }
                // Centred with its buttons: a window with none below sits a little lower in its cell.
                val above = WindowControls.aboveShare(p)
                val below = WindowControls.belowShare(p)
                p = p.copy(pitchDeg = p.pitchDeg - (above - below) * p.heightDeg / 2f)
                row += p
            }
            var x = -(row.sumOf { it.widthDeg.toDouble() }.toFloat() + apart * (cols - 1)) / 2f
            for (p in row) {
                out += p.copy(yawDeg = wrapDegrees(yawDeg + x + p.widthDeg / 2f)).sizedByUser()
                x += p.widthDeg + apart
            }
        }
        return layout.copy(panels = out, wrap = null)
    }

    /**
     * [layout], arranged at [yawDeg], [pitchDeg] with [oldGap], arranged again with [newGap] where it is now: a Recentre or
     * Head scroll since then moved the row, so the new centre is the old one moved as far as the first window moved.
     * Returns the layout and its new centre.
     */
    fun regapped(layout: SpaceLayout, yawDeg: Float, pitchDeg: Float, viewWDeg: Float, viewHDeg: Float, oldGap: Float, newGap: Float): Pair<SpaceLayout, Pair<Float, Float>> {
        val first = layout.panels.firstOrNull()
        val was = first?.let { arrange(layout, yawDeg, pitchDeg, viewWDeg, viewHDeg, oldGap).panel(it.id) }
        val yaw = if (first != null && was != null) wrapDegrees(yawDeg + wrapDegrees(first.yawDeg - was.yawDeg)) else yawDeg
        val pitch = if (first != null && was != null) pitchDeg + first.pitchDeg - was.pitchDeg else pitchDeg
        return arrange(layout, yaw, pitch, viewWDeg, viewHDeg, newGap) to (yaw to pitch)
    }

    /** [current] with each window that was in [saved] back as it was there; one opened since stays where it is. */
    fun restored(current: SpaceLayout, saved: SpaceLayout): SpaceLayout =
        current.copy(panels = current.panels.map { saved.panel(it.id) ?: it }, wrap = saved.wrap)
}
