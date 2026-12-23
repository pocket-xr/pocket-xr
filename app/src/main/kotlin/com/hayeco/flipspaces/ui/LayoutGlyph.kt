package com.hayeco.flipspaces.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.hayeco.flipspaces.core.spatial.ArrangeKind

/**
 * Unreleased (panel redesign): a small picture of an Arrange layout, for the glasses' Control Center and the phone's Menu:
 * the main window in one colour, the others in another.
 */
class LayoutGlyph {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** [kind] in [box], its main window in [main] and the rest in [color]. */
    fun draw(c: Canvas, kind: ArrangeKind, box: RectF, color: Int, main: Int) {
        val w = box.width()
        val h = box.height()
        val corner = (h * 0.11f).coerceIn(2f, 8f)
        fun r(x0: Float, y0: Float, x1: Float, y1: Float, front: Boolean = false) {
            fill.color = if (front) main else color
            c.drawRoundRect(RectF(box.left + x0 * w, box.top + y0 * h, box.left + x1 * w, box.top + y1 * h), corner, corner, fill)
        }
        when (kind) {
            ArrangeKind.CENTER -> r(0.22f, 0.1f, 0.78f, 0.9f, true)
            ArrangeKind.THEATER -> r(0f, 0f, 1f, 1f, true)
            ArrangeKind.SIDE_BY_SIDE -> { r(0.05f, 0.18f, 0.48f, 0.82f, true); r(0.52f, 0.18f, 0.95f, 0.82f) }
            ArrangeKind.ACROSS -> { r(0f, 0.2f, 0.31f, 0.8f); r(0.345f, 0.2f, 0.655f, 0.8f, true); r(0.69f, 0.2f, 1f, 0.8f) }
            ArrangeKind.STACKED -> { r(0.26f, 0f, 0.74f, 0.47f, true); r(0.26f, 0.53f, 0.74f, 1f) }
            ArrangeKind.MAIN_SIDE -> { r(0f, 0.04f, 0.61f, 0.96f, true); r(0.66f, 0.04f, 1f, 0.47f); r(0.66f, 0.53f, 1f, 0.96f) }
            ArrangeKind.GRID, ArrangeKind.COLLECT -> { r(0.12f, 0f, 0.48f, 0.47f, true); r(0.52f, 0f, 0.88f, 0.47f); r(0.12f, 0.53f, 0.48f, 1f); r(0.52f, 0.53f, 0.88f, 1f) }
            ArrangeKind.MAIN_STRIP -> { r(0.2f, 0f, 0.8f, 0.62f, true); r(0.1f, 0.7f, 0.34f, 1f); r(0.38f, 0.7f, 0.62f, 1f); r(0.66f, 0.7f, 0.9f, 1f) }
            ArrangeKind.CIRCLE -> { r(0.27f, 0.02f, 0.73f, 0.98f, true); r(0f, 0.26f, 0.22f, 0.74f); r(0.78f, 0.26f, 1f, 0.74f) }
            ArrangeKind.WRAPAROUND -> {
                stroke.color = color
                stroke.strokeWidth = h * 0.09f
                c.drawOval(RectF(box.left + 0.06f * w, box.top + 0.24f * h, box.right - 0.06f * w, box.bottom - 0.04f * h), stroke)
                r(0.34f, 0f, 0.66f, 0.5f, true)
            }
            // 0.5.88: two windows inside one outline, held together.
            ArrangeKind.ADJUST_ALL -> {
                stroke.color = color
                stroke.strokeWidth = h * 0.06f
                c.drawRoundRect(RectF(box.left + 0.04f * w, box.top + 0.03f * h, box.right - 0.04f * w, box.bottom - 0.03f * h), corner * 2f, corner * 2f, stroke)
                r(0.14f, 0.22f, 0.48f, 0.78f, true)
                r(0.52f, 0.22f, 0.86f, 0.78f, true)
            }
        }
    }
}
