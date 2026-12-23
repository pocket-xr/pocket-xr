package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.80 (a Play review from a vivo X300 Ultra in Russian, 5 Dec 2026: "the font is broken and goes past the frames' edges";
 * Pocket XR's Russian Control Center labels measured wider than their tiles with the bundled Inter, TextFitLocalesTest):
 * a label drawn on a canvas into a box of fixed width. It keeps its size when it fits; otherwise it is drawn smaller, down
 * to [MIN_SCALE] of its size; only if it is still too wide is its end cut with an ellipsis. It never draws past [maxWidth].
 */
object TextFit {
    /** The smallest a label is drawn, as a share of its size: 26 px text no smaller than about 17.7 px. */
    const val MIN_SCALE = 0.68f

    const val ELLIPSIS = "…"

    /** The line to draw and the size to draw it at. */
    data class Fit(val text: String, val size: Float) {
        val cut: Boolean get() = text.endsWith(ELLIPSIS)
    }

    /**
     * [text] fitted into [maxWidth] from [size]. [measure] is the line's width at a size (a Paint's measureText with that
     * text size); widths are taken as growing with size, which is how a font scales.
     */
    fun fit(text: String, size: Float, maxWidth: Float, measure: (String, Float) -> Float): Fit {
        if (text.isEmpty() || maxWidth <= 0f) return Fit(if (maxWidth <= 0f) "" else text, size)
        val full = measure(text, size)
        if (full <= maxWidth) return Fit(text, size)
        val floor = size * MIN_SCALE
        // A font scales in steps (hinting), so the size that should fit is checked and stepped down until it does.
        var s = (size * maxWidth / full).coerceAtLeast(floor)
        while (s > floor && measure(text, s) > maxWidth) s = (s - size * 0.01f).coerceAtLeast(floor)
        if (measure(text, s) <= maxWidth) return Fit(text, s)
        return Fit(ellipsize(text, s, maxWidth, measure), s)
    }

    /** One or two lines to draw at [size]. */
    data class Lines(val lines: List<String>, val size: Float) {
        val cut: Boolean get() = lines.any { it.endsWith(ELLIPSIS) }
    }

    /**
     * Unreleased (panel redesign): [text] fitted into [maxWidth] on one line, or on two when that keeps it clearly larger
     * ([TWO_LINE_GAIN]); broken at the space that leaves the lines most even. Still never past [maxWidth].
     */
    fun lines(text: String, size: Float, maxWidth: Float, measure: (String, Float) -> Float): Lines {
        val one = fit(text, size, maxWidth, measure)
        if (!one.cut && one.size == size) return Lines(listOf(one.text), one.size)
        val breaks = text.indices.filter { text[it] == ' ' }
        val at = breaks.minByOrNull { maxOf(measure(text.take(it), size), measure(text.drop(it + 1), size)) } ?: return Lines(listOf(one.text), one.size)
        val first = text.take(at)
        val second = text.drop(at + 1)
        val wider = if (measure(first, size) >= measure(second, size)) first else second
        val two = fit(wider, size, maxWidth, measure)
        if (!one.cut && (two.cut || two.size < one.size * TWO_LINE_GAIN)) return Lines(listOf(one.text), one.size)
        return Lines(listOf(ellipsize(first, two.size, maxWidth, measure), ellipsize(second, two.size, maxWidth, measure)), two.size)
    }

    /** Two lines are used only when they let the text be this much larger than one. */
    const val TWO_LINE_GAIN = 1.12f

    /** [text] cut at its end, with an ellipsis, to fit [maxWidth] at [size]; just the ellipsis when nothing else fits. */
    fun ellipsize(text: String, size: Float, maxWidth: Float, measure: (String, Float) -> Float): String {
        if (measure(text, size) <= maxWidth) return text
        var lo = 0
        var hi = text.length
        // The longest start of the text that fits with the ellipsis after it.
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (measure(text.take(mid).trimEnd() + ELLIPSIS, size) <= maxWidth) lo = mid else hi = mid - 1
        }
        return text.take(lo).trimEnd() + ELLIPSIS
    }
}
