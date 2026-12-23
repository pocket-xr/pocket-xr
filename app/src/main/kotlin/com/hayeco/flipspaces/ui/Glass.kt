package com.hayeco.flipspaces.ui

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.hayeco.flipspaces.core.Look
import kotlin.math.abs

/**
 * Unreleased (Mike, 23 Dec 2026: a "massive UI enhancement" of the control panel, launcher, trackpad and its Menu): the
 * one way a glass surface is painted with Android's Canvas, on the glasses and on the phone, so all four share their
 * light. A surface is a fill and a rim lit from the top left ([Look.RIM_LIGHT]); what is on is filled with [Look.ON]; a
 * glow is a radial gradient, never a blur pass, so a repaint stays cheap. Sizes are the canvas' own pixels.
 *
 * Not thread safe: each painter keeps its own.
 */
class Glass {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val box = RectF()

    /** [r] filled with [color], or with [shader] when given. */
    fun fill(c: Canvas, r: RectF, radius: Float, color: Int, shader: Shader? = null) {
        fill.shader = shader
        fill.color = if (shader == null) color else 0xFF000000.toInt()
        c.drawRoundRect(r, radius, radius, fill)
        fill.shader = null
    }

    /** [r] filled with the lit accent, at [alpha]. */
    fun on(c: Canvas, r: RectF, radius: Float, alpha: Float = 1f) = fill(c, r, radius, 0, onShader(r, alpha))

    /** The rim, drawn just inside [r], [width] wide, at [alpha] of its light. */
    fun rim(c: Canvas, r: RectF, radius: Float, width: Float, alpha: Float = 1f) {
        val i = width / 2f
        box.set(r.left + i, r.top + i, r.right - i, r.bottom - i)
        rim.shader = across(r, Look.RIM_LIGHT, Look.RIM_STOPS, alpha)
        // A paint's own alpha dims its shader too, and [halo] leaves a faint colour behind.
        rim.color = 0xFF000000.toInt()
        rim.strokeWidth = width
        c.drawRoundRect(box, radius - i, radius - i, rim)
        rim.shader = null
    }

    /** A soft light round ([cx], [cy]), gone at [radius]. */
    fun glow(c: Canvas, cx: Float, cy: Float, radius: Float, color: Int, alpha: Float) {
        if (alpha <= 0f || radius <= 0f) return
        fill.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(Look.alpha(color, alpha), Look.alpha(color, alpha * 0.45f), Look.alpha(color, alpha * 0.12f), Look.alpha(color, 0f)),
            GLOW_STOPS, Shader.TileMode.CLAMP,
        )
        fill.color = 0xFF000000.toInt()
        c.drawCircle(cx, cy, radius, fill)
        fill.shader = null
    }

    /** A light round the outside of [r], [reach] wide, for a surface that is on: rings of falling light, no blur. */
    fun halo(c: Canvas, r: RectF, radius: Float, reach: Float, color: Int, alpha: Float) {
        val step = reach / HALO_RINGS
        rim.shader = null
        rim.strokeWidth = step + 0.5f
        for (i in 0 until HALO_RINGS) {
            val out = step * (i + 0.5f)
            val fall = 1f - (i + 0.5f) / HALO_RINGS
            box.set(r.left - out, r.top - out, r.right + out, r.bottom + out)
            rim.color = Look.alpha(color, alpha * fall * fall)
            c.drawRoundRect(box, radius + out, radius + out, rim)
        }
    }

    /** [r]'s part up to [right], filled with the lit accent: a slider's filled end, square where it stops. */
    fun level(c: Canvas, r: RectF, radius: Float, right: Float, alpha: Float = 1f) {
        if (right <= r.left + 1f) return
        val whole = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        val part = Path().apply { addRect(r.left, r.top, right.coerceAtMost(r.right), r.bottom, Path.Direction.CW) }
        whole.op(part, Path.Op.INTERSECT)
        fill.shader = onShader(r, alpha)
        fill.color = 0xFF000000.toInt()
        c.drawPath(whole, fill)
        fill.shader = null
    }

    companion object {
        private const val HALO_RINGS = 12
        private val GLOW_STOPS = floatArrayOf(0f, 0.4f, 0.72f, 1f)

        fun onShader(r: RectF, alpha: Float = 1f): Shader = across(r, Look.ON, Look.ON_STOPS, alpha)

        /** A gradient over [r] falling from its top left, about 30 degrees off the vertical, whatever [r]'s shape. */
        fun across(r: RectF, colors: IntArray, stops: FloatArray, alpha: Float = 1f): Shader {
            val dx = 0.5f
            val dy = 0.866f
            val half = (abs(r.width() * dx) + abs(r.height() * dy)) / 2f
            val cx = r.centerX()
            val cy = r.centerY()
            val cs = if (alpha >= 1f) colors else IntArray(colors.size) { Look.alpha(colors[it], alpha) }
            return LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half, cs, stops, Shader.TileMode.CLAMP)
        }
    }
}
