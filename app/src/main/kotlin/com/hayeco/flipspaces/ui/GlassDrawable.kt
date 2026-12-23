package com.hayeco.flipspaces.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import com.hayeco.flipspaces.core.Look

/**
 * Unreleased (panel redesign): a view's background as [Glass] paints it, for the trackpad and its Menu: a [Fill], the lit
 * rim, a light over it while pressed, and the lit accent while [lit], which fades in and out over [LIT_MS]. [radiusDp]
 * null is a pill. The light round a lit surface ([haloDp]) falls outside the view, so its parent must not clip it.
 */
class GlassDrawable(
    context: Context,
    private val fill: Fill,
    private val radiusDp: Float? = null,
    private val rim: Boolean = true,
    private val haloDp: Float = 0f,
) : Drawable() {
    /** What the surface is made of, at the top and at the bottom. */
    enum class Fill(val top: Int, val bottom: Int) {
        /** A control on the page: buttons, the bar, the tools' dock. */
        RAISED(0xFF252A36.toInt(), 0xFF161920.toInt()),

        /** A card in the Menu, a popup. */
        CARD(0xFF1B1F28.toInt(), 0xFF14171D.toInt()),

        /** A control inside a card or a dock: a faint wash. */
        WASH(0x12FFFFFF, 0x0DFFFFFF),

        /** Nothing until it is pressed or lit: a key in the dock. */
        CLEAR(0, 0),
    }

    private val glass = Glass()
    private val density = context.resources.displayMetrics.density
    private val box = RectF()
    private var down = false
    private var drawn = false
    private var litSince = 0L

    /** The accent rim of a surface that asks for a tap (the update and Open the Space banners). */
    var asks = false
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    var lit = false
        set(value) {
            if (field == value) return
            field = value
            // A surface not on screen yet starts as it is.
            litSince = if (drawn) SystemClock.uptimeMillis() else 0L
            invalidateSelf()
        }

    private val again = Runnable { invalidateSelf() }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = android.R.attr.state_pressed in state
        if (now == down) return false
        down = now
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        box.set(bounds)
        if (box.isEmpty) return
        val r = radiusDp?.let { it * density } ?: (minOf(box.width(), box.height()) / 2f)
        val t = if (litSince == 0L) 1f else ((SystemClock.uptimeMillis() - litSince).toFloat() / LIT_MS).coerceIn(0f, 1f)
        val on = Look.EASE_ENTER.at(t).let { if (lit) it else 1f - it }
        if (on > 0f && haloDp > 0f) glass.halo(canvas, box, r, haloDp * density, Look.ACCENT, 0.32f * on)
        if (on < 1f && fill != Fill.CLEAR) {
            glass.fill(canvas, box, r, 0, LinearGradient(0f, box.top, 0f, box.bottom, fill.top, fill.bottom, Shader.TileMode.CLAMP))
        }
        if (on > 0f) glass.on(canvas, box, r, on)
        if (down) glass.fill(canvas, box, r, 0x1FFFFFFF)
        if (asks) {
            glass.halo(canvas, box, r, 10f * density, Look.ACCENT, 0.18f)
            glass.fill(canvas, box, r, Look.alpha(Look.ACCENT, 0.10f))
        }
        if (rim || on > 0f) glass.rim(canvas, box, r, density, if (rim) 1f else on)
        drawn = true
        if (t < 1f) scheduleSelf(again, SystemClock.uptimeMillis() + 8L)
    }

    override fun getOutline(outline: android.graphics.Outline) {
        val r = radiusDp?.let { it * density } ?: (minOf(bounds.width(), bounds.height()) / 2f)
        outline.setRoundRect(bounds, r)
        // No shadow: light on glass has none.
        outline.alpha = 0f
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        const val LIT_MS = 220L
    }
}

/**
 * Unreleased (panel redesign): a page's backdrop: [Look.PAGE] with the accent's light low at the left and a trace of its
 * violet high at the right. Still, so it costs one draw.
 */
class AmbientDrawable(private val strength: Float = 1f) : Drawable() {
    private val glass = Glass()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        canvas.save()
        canvas.clipRect(b)
        canvas.drawColor(Look.PAGE)
        val reach = maxOf(b.width(), b.height()) * 0.62f
        glass.glow(canvas, b.left.toFloat(), b.bottom.toFloat(), reach, Look.ON_MID, 0.20f * strength)
        glass.glow(canvas, b.right.toFloat(), b.top.toFloat(), reach, Look.ON_EDGE, 0.16f * strength)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * Unreleased (panel redesign): a switch, 46 x 28 dp, in place of the ": ON" and tick of the Menu's rows. It only shows the
 * state (its row takes the tap and says it to a screen reader); built with the state it had [from], it slides over.
 */
class SwitchView(context: Context, private val on: Boolean, from: Boolean = on) : View(context) {
    private val glass = Glass()
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val box = RectF()
    private val moves = from != on
    private var since = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (since == 0L) since = now
        val t = if (moves) ((now - since).toFloat() / SLIDE_MS).coerceIn(0f, 1f) else 1f
        val k = Look.EASE_ENTER.at(t).let { if (on) it else 1f - it }
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = height / 2f
        glass.fill(canvas, box, r, 0x24FFFFFF)
        glass.on(canvas, box, r, k)
        knob.alpha = (190 + 65 * k).toInt()
        val inset = height * 0.11f
        canvas.drawCircle(r + (width - 2 * r) * k, r, r - inset, knob)
        if (t < 1f) postInvalidateOnAnimation()
    }

    companion object {
        const val SLIDE_MS = 240L
    }
}

/** Unreleased (panel redesign): a button gives a little under the finger, [down] of its size, and springs back. */
fun pressMotion(v: View, down: Float = 0.94f) {
    fun to(scale: Float, ms: Long, x1: Float, y1: Float) = ObjectAnimator.ofPropertyValuesHolder(
        v, PropertyValuesHolder.ofFloat(View.SCALE_X, scale), PropertyValuesHolder.ofFloat(View.SCALE_Y, scale),
    ).apply {
        duration = ms
        interpolator = PathInterpolator(x1, y1, 0.3f, 1f)
    }
    v.stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), to(down, 90L, 0.2f, 0f))
        // Past its size and back.
        addState(intArrayOf(), to(1f, 300L, 0.3f, 1.8f))
    }
}
