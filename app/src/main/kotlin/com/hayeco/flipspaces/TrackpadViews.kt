package com.hayeco.flipspaces

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.pointer.CoverButton
import com.hayeco.flipspaces.core.pointer.CoverLayout
import com.hayeco.flipspaces.core.pointer.CoverLayoutMath
import com.hayeco.flipspaces.core.pointer.DpRect
import com.hayeco.flipspaces.core.pointer.WindowAction
import com.hayeco.flipspaces.core.pointer.PadDirection
import com.hayeco.flipspaces.core.pointer.PadMode
import com.hayeco.flipspaces.core.pointer.StripSide
import com.hayeco.flipspaces.core.pointer.TrackpadMenu
import com.hayeco.flipspaces.core.pointer.TrackpadMenu.Item as MenuItem
import com.hayeco.flipspaces.core.pointer.TrackpadSettings
import com.hayeco.flipspaces.core.spatial.ArrangeKind
import com.hayeco.flipspaces.core.spatial.FollowMode
import com.hayeco.flipspaces.ui.AmbientDrawable
import com.hayeco.flipspaces.ui.Glass
import com.hayeco.flipspaces.ui.GlassDrawable
import com.hayeco.flipspaces.ui.GlassDrawable.Fill
import com.hayeco.flipspaces.ui.SwitchView
import com.hayeco.flipspaces.ui.pressMotion

/*
 * 0.5.17: the phone trackpad's screens, drawn with Android views. Sizes are in dp, laid out for
 * a thumb on the Flip's main screen and cover screen.
 * Nothing here decides a gesture: the pad forwards its touches to [TrackpadActivity], whose
 * TrackpadInterpreter (core) does.
 */

private const val WHITE = 0xFFFFFFFF.toInt()
private const val TEXT_B3 = 0xB3FFFFFF.toInt()
private const val TEXT_99 = 0x99FFFFFF.toInt()
private const val TEXT_80 = 0x80FFFFFF.toInt()
private const val DIVIDER_1A = 0x1AFFFFFF
private const val DIVIDER_33 = 0x33FFFFFF
private const val MASK = 0x80000000.toInt()

/** The Spatial Mouse page's hint (1.1.10, issue 35: after the one finger scroll's line while it is on). */
private fun Context.laserTipText(): String = getString(R.string.pad_laser_tip)

private const val DARK_TEXT = 0xFF222222.toInt()

internal fun Context.dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
internal fun Context.dpf(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

internal fun Context.padText(text: String, sp: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    includeFontPadding = false
    // 0.5.68: the bundled Inter; bold is its Medium ([Look]: Regular and Medium only).
    typeface = if (bold) com.hayeco.flipspaces.ui.LookType.medium else com.hayeco.flipspaces.ui.LookType.regular
}

private fun Context.icon(res: Int, sizeDp: Float): ImageView = ImageView(this).apply {
    setImageResource(res)
    scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

private fun Context.divider(insetDp: Float, color: Int = DIVIDER_1A): View = View(this).apply {
    setBackgroundColor(color)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
        marginStart = dp(insetDp)
        marginEnd = dp(insetDp)
    }
}

/** The mode icons, normal and disabled. */
internal fun modeIcon(mode: PadMode, enabled: Boolean = true): Int = when (mode) {
    PadMode.SPATIAL_MOUSE -> if (enabled) R.drawable.ic_air_mouse else R.drawable.ic_air_mouse_disabled
    PadMode.VERTICAL -> if (enabled) R.drawable.ic_touchpad_portrait else R.drawable.ic_touchpad_portrait_disabled
    PadMode.HORIZONTAL -> if (enabled) R.drawable.ic_touchpad_landscape else R.drawable.ic_touchpad_landscape_disabled
}

/**
 * The touch area and its art: dark glass with a grid of dots that fades out at the edges, and the thin scroll
 * strip on one side (redrawn for the panel redesign, Mike, 23 Dec 2026). In portrait the art is
 * inset [insetPx] each side but the whole width takes touches, so a finger at the very edge still
 * counts; in landscape the art is the touch area.
 */
@SuppressLint("ViewConstructor")
internal class PadArtView(context: Context, private val onTouch: (MotionEvent, Float, Float) -> Unit) : View(context) {
    var landscape = false
    var insetPx = 0f

    /** 0.5.17 cover screen: the cover pad's own art, a square dot grid (the landscape art would stretch). */
    var cover = false

    /** 0.5.21: the thin scroll strip's side, drawn as a faint groove down the pad ([ScrollStrip]); null for none. */
    var thin: StripSide? = null
    private val glass = Glass()
    private val box = RectF()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        touches(event)
        onTouch(event, width.toFloat(), height.toFloat())
        return true
    }

    /*
     * 0.5.73 (Mike: the trackpad is one of the four things he dislikes; "Light on glass"): the pad answers the
     * finger. A soft glow of light sits under each finger while it touches and fades over [TOUCH_FADE_MS] after it lifts;
     * a quick tap sends a ring out ([RIPPLE_MS]). The pad's dots, rim and light are drawn once into a bitmap ([art]) and
     * blitted, so a touch's redraws cost a copy and a few circles, not the whole dot grid.
     */
    private class Touch(var x: Float, var y: Float, val downMs: Long, var upMs: Long = 0L, val inStrip: Boolean = false)

    private val live = HashMap<Int, Touch>()
    private val fading = ArrayList<Touch>()
    private val ripples = ArrayList<Touch>()
    private val glowRadius = context.dpf(74f)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf(0x597FB0FF, 0x2B5A93FF, 0x0A5A93FF, 0x005A93FF), floatArrayOf(0f, 0.38f, 0.75f, 1f), Shader.TileMode.CLAMP,
        )
    }
    private val glowMatrix = android.graphics.Matrix()
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpf(1.5f)
    }

    private fun touches(e: MotionEvent) {
        val now = android.os.SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                live[e.getPointerId(i)] = Touch(e.getX(i), e.getY(i), now, inStrip = inStrip(e.getX(i)))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) live[e.getPointerId(i)]?.let { it.x = e.getX(i); it.y = e.getY(i) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> live.remove(e.getPointerId(e.actionIndex))?.let { t ->
                t.upMs = now
                fading += t
                if (now - t.downMs < TAP_MS && !t.inStrip) ripples += Touch(t.x, t.y, now)
            }
            MotionEvent.ACTION_CANCEL -> {
                live.values.forEach { it.upMs = now; fading += it }
                live.clear()
            }
        }
        postInvalidateOnAnimation()
    }

    private fun drawTouches(canvas: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        fading.removeAll { now - it.upMs > TOUCH_FADE_MS }
        ripples.removeAll { now - it.downMs > RIPPLE_MS }
        fun glow(t: Touch, a: Float) {
            glowMatrix.setTranslate(t.x, t.y)
            glowPaint.shader.setLocalMatrix(glowMatrix)
            glowPaint.alpha = (255 * a).toInt().coerceIn(0, 255)
            canvas.drawCircle(t.x, t.y, glowRadius, glowPaint)
        }
        fun light(t: Touch, a: Float) {
            if (t.inStrip) {
                stripLight(canvas, t.y, a)
            } else {
                glow(t, a)
                nearDots(canvas, t, a)
            }
        }
        for (t in live.values) light(t, Look.EASE_ENTER.at(((now - t.downMs).toFloat() / TOUCH_IN_MS).coerceIn(0f, 1f)))
        for (t in fading) light(t, 1f - (now - t.upMs).toFloat() / TOUCH_FADE_MS)
        for (r in ripples) {
            val k = (now - r.downMs).toFloat() / RIPPLE_MS
            val e = 1f - (1f - k) * (1f - k) * (1f - k)
            ripplePaint.color = Look.alpha(Look.ACCENT, 0.8f * (1f - k))
            canvas.drawCircle(r.x, r.y, context.dpf(10f) + context.dpf(34f) * e, ripplePaint)
        }
        if (fading.isNotEmpty() || ripples.isNotEmpty() || live.values.any { now - it.downMs < TOUCH_IN_MS }) postInvalidateOnAnimation()
    }

    /** Unreleased (panel redesign): the grid's dots near a finger swell and take the accent, most under it. */
    private fun nearDots(canvas: Canvas, t: Touch, a: Float) {
        val reach = glowRadius
        for (i in dots.indices step 2) {
            val dx = dots[i] - t.x
            val dy = dots[i + 1] - t.y
            val d2 = dx * dx + dy * dy
            if (d2 >= reach * reach) continue
            val k = 1f - kotlin.math.sqrt(d2) / reach
            dot.color = Look.alpha(Look.ACCENT_INK, k * a)
            canvas.drawCircle(dots[i], dots[i + 1], dotRadius * (1f + 1.9f * k * k), dot)
        }
    }

    /** The scroll strip under a finger: a length of its groove alight round the finger, brightest at it. */
    private fun stripLight(canvas: Canvas, y: Float, a: Float) {
        val g = grooveRect() ?: return
        val half = context.dpf(56f)
        val top = (y - half).coerceAtLeast(g.top)
        val bottom = (y + half).coerceAtMost(g.bottom)
        if (bottom <= top) return
        val w = context.dpf(1f)
        glass.glow(canvas, g.centerX(), y.coerceIn(g.top, g.bottom), context.dpf(30f), Look.ACCENT, 0.5f * a)
        box.set(g.left - w, top, g.right + w, bottom)
        val clear = Look.alpha(Look.ACCENT_INK, 0f)
        glass.fill(canvas, box, box.width() / 2f, 0, LinearGradient(0f, y - half, 0f, y + half, intArrayOf(clear, Look.alpha(Look.ACCENT_INK, a), clear), null, Shader.TileMode.CLAMP))
    }

    /** Whether [x] is in the thin scroll strip's touch band. */
    private fun inStrip(x: Float): Boolean {
        val side = thin ?: return false
        val d = resources.displayMetrics.density
        val band = com.hayeco.flipspaces.core.pointer.ScrollStrip.layout(width / d, height / d, side, artInset).touch
        return x / d in band.left..band.right
    }

    private val artInset get() = if (!cover && !landscape) com.hayeco.flipspaces.core.pointer.ScrollStrip.MAIN_PORTRAIT_INSET_DP else 0f

    private fun grooveRect(): RectF? {
        val side = thin ?: return null
        val d = resources.displayMetrics.density
        val g = com.hayeco.flipspaces.core.pointer.ScrollStrip.layout(width / d, height / d, side, artInset).groove
        return RectF(g.left * d, g.top * d, g.right * d, g.bottom * d)
    }

    private var art: android.graphics.Bitmap? = null
    private var artKey = ""

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val key = "$width/$height/$insetPx/$landscape/$cover/$thin"
        if (art == null || key != artKey) {
            art?.recycle()
            art = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).also { drawArt(Canvas(it)) }
            artKey = key
        }
        art?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        drawTouches(canvas)
    }

    /** The grid's dots, x and y in turn, for [nearDots]. */
    private var dots = FloatArray(0)
    private val dotRadius = context.dpf(1.1f)

    /**
     * Unreleased (panel redesign): the pad's glass with the page's light in it, the rim lit from the top left, a grid of
     * dots [GRID_DP] apart whichever way the pad is turned, faint toward the edges, and the scroll strip.
     */
    private fun drawArt(canvas: Canvas) {
        val l = insetPx
        val r = width - insetPx
        val ah = height.toFloat()
        if (r - l <= 0f || ah <= 0f) return
        val radius = context.dpf(if (cover) CoverLayoutMath.PAD_RADIUS else PAD_RADIUS_DP)
        box.set(l, 0f, r, ah)
        canvas.save()
        canvas.clipPath(android.graphics.Path().apply { addRoundRect(box, radius, radius, android.graphics.Path.Direction.CW) })
        glass.fill(canvas, box, 0f, 0, LinearGradient(0f, 0f, 0f, ah, 0xFF1B1F29.toInt(), 0xFF101218.toInt(), Shader.TileMode.CLAMP))
        val reach = maxOf(r - l, ah) * 0.6f
        glass.glow(canvas, l, ah, reach, Look.ON_MID, 0.26f)
        glass.glow(canvas, r, 0f, reach, Look.ON_EDGE, 0.24f)
        canvas.restore()
        glass.rim(canvas, box, radius, context.dpf(1.2f))
        drawDots(canvas, l, r, ah)
        drawGroove(canvas)
    }

    private fun drawDots(canvas: Canvas, l: Float, r: Float, ah: Float) {
        val step = context.dpf(if (cover) 18f else GRID_DP)
        // Landscape's buttons sit on the pad, along its top and its bottom: no dots there.
        val top = if (landscape && !cover) context.dpf(74f) else step
        val bottom = if (landscape && !cover) ah - context.dpf(82f) else ah - step
        val side = if (thin != null) context.dpf(28f) else step
        val cols = ((r - l - 2 * side) / step).toInt()
        val rows = ((bottom - top) / step).toInt()
        if (cols <= 0 || rows <= 0) {
            dots = FloatArray(0)
            return
        }
        val x0 = (l + r - cols * step) / 2f
        val y0 = (top + bottom - rows * step) / 2f
        val at = FloatArray((cols + 1) * (rows + 1) * 2)
        var n = 0
        dot.color = WHITE
        for (i in 0..cols) for (j in 0..rows) {
            val x = x0 + i * step
            val y = y0 + j * step
            at[n++] = x
            at[n++] = y
            // Full strength in the middle, a quarter at the very edge.
            val edge = minOf(minOf(i, cols - i) / (cols * 0.3f), minOf(j, rows - j) / (rows * 0.3f)).coerceIn(0f, 1f)
            dot.alpha = (18 + 58 * edge).toInt()
            canvas.drawCircle(x, y, dotRadius, dot)
        }
        dots = at
    }

    /** 0.5.21: the thin scroll strip's groove, [ScrollStrip.GROOVE_DP] wide; at rest a trace of light marks its middle. */
    private fun drawGroove(canvas: Canvas) {
        val g = grooveRect() ?: return
        glass.fill(canvas, g, g.width() / 2f, 0x1FFFFFFF)
        val half = minOf(context.dpf(44f), g.height() / 3f)
        box.set(g.left, g.centerY() - half, g.right, g.centerY() + half)
        val clear = Look.alpha(Look.ACCENT_INK, 0f)
        glass.fill(canvas, box, box.width() / 2f, 0, LinearGradient(0f, box.top, 0f, box.bottom, intArrayOf(clear, Look.alpha(Look.ACCENT_INK, 0.75f), clear), null, Shader.TileMode.CLAMP))
    }

    companion object {
        /** 0.5.73: a finger's glow fading after it lifts, a touch short enough to ripple, and the ripple's time, ms. */
        const val TOUCH_FADE_MS = 220L
        const val TAP_MS = 220L
        const val RIPPLE_MS = 360L

        /** Unreleased (panel redesign): a finger's light coming up, the grid's step and the open phone's pad corners, dp. */
        const val TOUCH_IN_MS = 90L
        const val GRID_DP = 21f
        const val PAD_RADIUS_DP = 30f
    }
}

/**
 * 0.5.37 (Mike: preset app windows in the Menu, "very visually well designed"): one preset's row. At the left a small dark
 * room: a soft arc at eye level and each of the preset's windows where it sits around the head (left to right by its
 * direction, up and down by its pitch, sized by its angles, nearer windows brighter). Then the preset's name and its
 * apps, and a delete mark at the right. A tap on the row opens it; a tap on the mark deletes it.
 */
@SuppressLint("ViewConstructor")
internal class PresetRow(
    context: Context,
    private val preset: com.hayeco.flipspaces.core.spatial.WindowPreset,
    private val onOpen: () -> Unit,
    private val onDelete: () -> Unit,
    /** 0.5.47: the pencil left of the delete mark. */
    private val onRename: () -> Unit = {},
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = com.hayeco.flipspaces.ui.LookType.medium; color = 0xFFFFFFFF.toInt() }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
    private var pressed0 = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(84f))
    }

    override fun onDraw(canvas: Canvas) {
        val d = context.dpf(1f)
        val h = height.toFloat()
        if (pressed0) {
            fill.color = 0x14FFFFFF
            canvas.drawRect(0f, 0f, width.toFloat(), h, fill)
        }
        // The room: 120 x 60 dp, a dark rounded box with a faint horizon arc.
        val room = android.graphics.RectF(16 * d, 12 * d, 136 * d, h - 12 * d)
        fill.shader = android.graphics.LinearGradient(0f, room.top, 0f, room.bottom, 0xFF1E2433.toInt(), 0xFF10131B.toInt(), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRoundRect(room, 12 * d, 12 * d, fill)
        fill.shader = null
        line.color = 0x22FFFFFF
        line.strokeWidth = 1.5f * d
        canvas.drawArc(android.graphics.RectF(room.left - 30 * d, room.centerY() - 4 * d, room.right + 30 * d, room.bottom + 40 * d), 200f, 140f, false, line)
        // Each window: x from its direction (-100 to 100 deg across the room), y from its pitch, its size from its angles.
        val panels = preset.layout.panels
        val yaws = panels.map { it.yawDeg }
        val mid = if (yaws.isEmpty()) 0f else (yaws.max() + yaws.min()) / 2f
        val sx = room.width() / 200f
        val sy = room.height() / 90f
        for (p in panels.sortedByDescending { it.distanceM }) {
            val cx = room.centerX() + com.hayeco.flipspaces.core.spatial.wrapDegrees(p.yawDeg - mid) * sx
            val cy = room.centerY() - p.pitchDeg * sy
            val w = (p.widthDeg * sx).coerceAtLeast(6 * d)
            val ht = (p.heightDeg * sy).coerceAtLeast(5 * d)
            val near = (1f - ((p.distanceM - 0.5f) / 4f).coerceIn(0f, 0.6f))
            fill.color = android.graphics.Color.argb((255 * near).toInt(), 0x5A, 0x93, 0xFF)
            val r = android.graphics.RectF(cx - w / 2f, cy - ht / 2f, cx + w / 2f, cy + ht / 2f)
            canvas.drawRoundRect(r, 3 * d, 3 * d, fill)
            line.color = 0x66FFFFFF
            line.strokeWidth = 1f * d
            canvas.drawRoundRect(r, 3 * d, 3 * d, line)
        }
        // The name, the apps, and the delete mark.
        val tx = room.right + 16 * d
        val right = width - 104 * d
        name.textSize = 16 * d
        canvas.drawText(ellipsize(preset.name, name, right - tx), tx, h / 2f - 4 * d, name)
        sub.textSize = 12.5f * d
        canvas.drawText(ellipsize(resources.getQuantityString(R.plurals.pad_preset_windows_apps, panels.size, panels.size, preset.apps), sub, right - tx), tx, h / 2f + 16 * d, sub)
        line.color = 0x88FFFFFF.toInt()
        line.strokeWidth = 2f * d
        line.strokeCap = Paint.Cap.ROUND
        val xc = width - 30 * d
        val k = 6 * d
        canvas.drawLine(xc - k, h / 2f - k, xc + k, h / 2f + k, line)
        canvas.drawLine(xc + k, h / 2f - k, xc - k, h / 2f + k, line)
        // 0.5.47: Rename, a pencil.
        val px = width - 78 * d
        val py = h / 2f
        canvas.drawLine(px - 7 * d, py + 7 * d, px + 5 * d, py - 5 * d, line)
        canvas.drawLine(px + 5 * d, py - 5 * d, px + 8 * d, py - 2 * d, line)
        canvas.drawLine(px + 8 * d, py - 2 * d, px - 4 * d, py + 10 * d, line)
        canvas.drawLine(px - 7 * d, py + 7 * d, px - 8 * d, py + 11 * d, line)
        canvas.drawLine(px - 8 * d, py + 11 * d, px - 4 * d, py + 10 * d, line)
    }

    private fun ellipsize(text: String, paint: Paint, max: Float): String {
        if (paint.measureText(text) <= max) return text
        var t = text
        while (t.isNotEmpty() && paint.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { pressed0 = true; invalidate() }
            android.view.MotionEvent.ACTION_CANCEL -> { pressed0 = false; invalidate() }
            android.view.MotionEvent.ACTION_UP -> {
                pressed0 = false
                invalidate()
                when {
                    event.x > width - context.dpf(56f) -> onDelete()
                    event.x > width - context.dpf(104f) -> onRename()
                    else -> onOpen()
                }
            }
        }
        return true
    }
}

/**
 * Cursor Speed: a 0..100 slider, 40 tall with 20 padding. Unreleased (panel redesign): a groove filled with the lit accent
 * up to a white knob, which grows and glows while held. The value is sent on the lift, so dragging never floods the Space.
 */
@SuppressLint("ViewConstructor")
internal class SpeedSlider(context: Context, private val onLift: (Int) -> Unit) : View(context) {
    var progress = 50
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }
    private var pressed0 = false
    private val glass = Glass()
    private val box = RectF()
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    private val pad get() = context.dpf(20f)

    override fun onDraw(canvas: Canvas) {
        val l = pad
        val r = width - pad
        val cy = height / 2f
        val th = context.dpf(8f)
        val x = l + (r - l) * progress / 100f
        box.set(l, cy - th / 2f, r, cy + th / 2f)
        glass.fill(canvas, box, th / 2f, 0x1FFFFFFF)
        // The middle, the setting it starts at.
        knob.color = 0x4DFFFFFF
        canvas.drawCircle((l + r) / 2f, cy, context.dpf(1.5f), knob)
        glass.level(canvas, box, th / 2f, x)
        if (pressed0) glass.glow(canvas, x, cy, context.dpf(24f), Look.ACCENT, 0.7f)
        knob.color = WHITE
        canvas.drawCircle(x, cy, context.dpf(if (pressed0) 12f else 10f), knob)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val span = (width - 2 * pad).coerceAtLeast(1f)
        fun at() = (((event.x - pad) / span) * 100f).toInt().coerceIn(0, 100)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                pressed0 = true
                progress = at()
            }
            MotionEvent.ACTION_MOVE -> progress = at()
            MotionEvent.ACTION_UP -> {
                pressed0 = false
                progress = at()
                onLift(progress)
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed0 = false
                invalidate()
                onLift(progress)
            }
        }
        return true
    }
}

/**
 * The usage instructions' cover picture: a
 * still sketch of the gesture instead: a pad with the fingers and the way they go.
 */
internal class IntroCover(context: Context, private val art: com.hayeco.flipspaces.core.pointer.IntroArt) : View(context) {
    // 0.5.78 (Mike: "update the trackpad usage design and color ... flip spaces is dark themed but that usage page is white"):
    // the tokens' glass pad with its rim on the page's dark, white fingers with a soft glow, the accent's arrows.
    private val padPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.GLASS_RAISED or 0xFF000000.toInt() }
    private val padRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dpf(1f)
        color = Look.RIM_FOCUS
    }
    private val finger = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.INK }
    private val fingerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(Look.ACCENT, 0.28f) }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Look.ACCENT
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Look.INK
        textSize = context.dpf(13f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Look.PAD)
        val cx = width / 2f
        val cy = height / 2f
        arrow.strokeWidth = context.dpf(3f)
        val r = context.dpf(9f)
        val len = context.dpf(46f)
        // 1.1.9: the pages that are not a gesture on the pad draw their own picture.
        when (art) {
            com.hayeco.flipspaces.core.pointer.IntroArt.GLASSES_MENU -> return glassesMenu(canvas, cx, cy)
            com.hayeco.flipspaces.core.pointer.IntroArt.AIM_PHONE -> return aim(canvas, cx, cy, handheld = false)
            com.hayeco.flipspaces.core.pointer.IntroArt.AIM_HANDHELD -> return aim(canvas, cx, cy, handheld = true)
            com.hayeco.flipspaces.core.pointer.IntroArt.ADDON -> return addon(canvas, cx, cy)
            else -> Unit
        }
        val w = context.dpf(120f)
        val h = context.dpf(190f)
        canvas.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, context.dpf(14f), context.dpf(14f), padPaint)
        canvas.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, context.dpf(14f), context.dpf(14f), padRim)
        when (art) {
            com.hayeco.flipspaces.core.pointer.IntroArt.POINT -> {
                canvas.drawCircle(cx - len / 2f, cy, r * 1.8f, fingerGlow)
                canvas.drawCircle(cx - len / 2f, cy, r, finger)
                line(canvas, cx - len / 2f + r * 1.6f, cy, cx + len / 2f + r, cy)
            }
            com.hayeco.flipspaces.core.pointer.IntroArt.SCROLL -> {
                val dx = context.dpf(14f)
                canvas.drawCircle(cx - dx, cy + len / 3f, r * 1.8f, fingerGlow)
                canvas.drawCircle(cx - dx, cy + len / 3f, r, finger)
                canvas.drawCircle(cx + dx, cy + len / 3f, r * 1.8f, fingerGlow)
                canvas.drawCircle(cx + dx, cy + len / 3f, r, finger)
                line(canvas, cx - dx, cy + len / 3f - r * 1.6f, cx - dx, cy - len)
                line(canvas, cx + dx, cy + len / 3f - r * 1.6f, cx + dx, cy - len)
            }
            else -> {
                val dx = context.dpf(22f)
                for (k in -1..1) {
                    canvas.drawCircle(cx + k * dx, cy, r * 1.8f, fingerGlow)
                    canvas.drawCircle(cx + k * dx, cy, r, finger)
                }
                line(canvas, cx, cy - r * 1.6f, cx, cy - len - r)
                line(canvas, cx, cy + r * 1.6f, cx, cy + len + r)
            }
        }
    }

    /**
     * 1.1.9 (issue 31): the glasses' own menu, Follow picked and Stabilizer off, over a pair of glasses. A sketch, not
     * their real menu.
     */
    private fun glassesMenu(canvas: Canvas, cx: Float, cy: Float) {
        val d = context::dpf
        // The menu card, two rows.
        val mw = d(180f)
        val rowH = d(34f)
        val top = cy - d(70f)
        canvas.drawRoundRect(cx - mw / 2f, top, cx + mw / 2f, top + 2 * rowH, d(12f), d(12f), padPaint)
        canvas.drawRoundRect(cx - mw / 2f, top, cx + mw / 2f, top + 2 * rowH, d(12f), d(12f), padRim)
        val textX = cx - mw / 2f + d(14f)
        val base = (rowH - label.descent() - label.ascent()) / 2f
        canvas.drawText(context.getString(R.string.pad_glasses_menu_follow_mode), textX, top + base, label)
        // The pick: an accent tick at the row's end.
        arrow.strokeWidth = d(2.5f)
        val tx = cx + mw / 2f - d(26f)
        val ty = top + rowH / 2f
        canvas.drawLine(tx, ty, tx + d(5f), ty + d(5f), arrow)
        canvas.drawLine(tx + d(5f), ty + d(5f), tx + d(14f), ty - d(6f), arrow)
        canvas.drawText(context.getString(R.string.pad_glasses_menu_stabilizer), textX, top + rowH + base, label)
        // An off switch: a dim track with its knob at the left.
        val sw = d(30f)
        val sh = d(16f)
        val sx = cx + mw / 2f - d(14f) - sw
        val sy = top + rowH + (rowH - sh) / 2f
        canvas.drawRoundRect(sx, sy, sx + sw, sy + sh, sh / 2f, sh / 2f, padRim)
        canvas.drawCircle(sx + sh / 2f, sy + sh / 2f, sh / 2f - d(3f), finger)
        // The glasses: two lenses, the bridge and the arms going back.
        val lw = d(62f)
        val lh = d(36f)
        val gap = d(16f)
        val gy = top + 2 * rowH + d(34f)
        val rim = Paint(padRim).apply { strokeWidth = d(3f); color = Look.INK }
        canvas.drawRoundRect(cx - gap / 2f - lw, gy, cx - gap / 2f, gy + lh, d(12f), d(12f), rim)
        canvas.drawRoundRect(cx + gap / 2f, gy, cx + gap / 2f + lw, gy + lh, d(12f), d(12f), rim)
        canvas.drawLine(cx - gap / 2f, gy + d(10f), cx + gap / 2f, gy + d(10f), rim)
        canvas.drawLine(cx - gap / 2f - lw, gy + d(8f), cx - gap / 2f - lw - d(14f), gy + d(2f), rim)
        canvas.drawLine(cx + gap / 2f + lw, gy + d(8f), cx + gap / 2f + lw + d(14f), gy + d(2f), rim)
    }

    /**
     * 1.1.9 (issue 33): Spatial Mouse held the device's way: a phone upright, a landscape handheld sideways like a game
     * controller. The dot goes where the top edge points; the arrows show the tilt up and down.
     */
    private fun aim(canvas: Canvas, cx: Float, cy: Float, handheld: Boolean) {
        val d = context::dpf
        val w = if (handheld) d(170f) else d(70f)
        val h = if (handheld) d(76f) else d(130f)
        val top = cy - h / 2f + d(36f)
        canvas.drawRoundRect(cx - w / 2f, top, cx + w / 2f, top + h, d(14f), d(14f), padPaint)
        canvas.drawRoundRect(cx - w / 2f, top, cx + w / 2f, top + h, d(14f), d(14f), padRim)
        if (handheld) {
            // The screen in the middle, a pad on the left, buttons on the right.
            val sw = d(84f)
            canvas.drawRoundRect(cx - sw / 2f, top + d(10f), cx + sw / 2f, top + h - d(10f), d(6f), d(6f), padRim)
            val lx = cx - w / 2f + d(22f)
            val my = top + h / 2f
            val arm = d(8f)
            val dpad = Paint(finger).apply { strokeWidth = d(5f); strokeCap = Paint.Cap.ROUND }
            canvas.drawLine(lx - arm, my, lx + arm, my, dpad)
            canvas.drawLine(lx, my - arm, lx, my + arm, dpad)
            val rx = cx + w / 2f - d(22f)
            for ((ox, oy) in listOf(0f to -8f, 0f to 8f, -8f to 0f, 8f to 0f)) canvas.drawCircle(rx + d(ox), my + d(oy), d(3.5f), finger)
        }
        // The laser from the top edge to the dot.
        val dotY = top - d(52f)
        val laser = Paint(arrow).apply { strokeWidth = d(2f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(d(5f), d(5f)), 0f) }
        canvas.drawLine(cx, top - d(4f), cx, dotY + d(9f), laser)
        canvas.drawCircle(cx, dotY, d(16f), fingerGlow)
        canvas.drawCircle(cx, dotY, d(7f), finger)
        // Tilt up and down: a double arrow beside the top edge.
        arrow.strokeWidth = d(3f)
        val ax = cx + w / 2f + d(20f)
        line(canvas, ax, top + d(14f), ax, top - d(22f))
        line(canvas, ax, top - d(8f), ax, top + d(28f))
    }

    /** 1.2.1: the add-on's page: a phone notification going up to a pair of glasses. A sketch, not the real page. */
    private fun addon(canvas: Canvas, cx: Float, cy: Float) {
        val d = context::dpf
        // The notification: a card with a dot for the app's icon and two lines of text.
        val nw = d(170f)
        val nh = d(44f)
        val top = cy + d(14f)
        canvas.drawRoundRect(cx - nw / 2f, top, cx + nw / 2f, top + nh, d(12f), d(12f), padPaint)
        canvas.drawRoundRect(cx - nw / 2f, top, cx + nw / 2f, top + nh, d(12f), d(12f), padRim)
        val ix = cx - nw / 2f + d(22f)
        canvas.drawCircle(ix, top + nh / 2f, d(9f), fingerGlow)
        canvas.drawCircle(ix, top + nh / 2f, d(6f), finger)
        val bar = Paint(finger).apply { strokeWidth = d(4f); strokeCap = Paint.Cap.ROUND }
        canvas.drawLine(ix + d(18f), top + d(16f), cx + nw / 2f - d(20f), top + d(16f), bar)
        bar.alpha = 120
        canvas.drawLine(ix + d(18f), top + d(28f), cx + d(30f), top + d(28f), bar)
        // Up to the glasses.
        arrow.strokeWidth = d(3f)
        line(canvas, cx, top - d(6f), cx, top - d(30f))
        val lw = d(62f)
        val lh = d(36f)
        val gap = d(16f)
        val gy = top - d(40f) - lh
        val rim = Paint(padRim).apply { strokeWidth = d(3f); color = Look.INK }
        canvas.drawRoundRect(cx - gap / 2f - lw, gy, cx - gap / 2f, gy + lh, d(12f), d(12f), rim)
        canvas.drawRoundRect(cx + gap / 2f, gy, cx + gap / 2f + lw, gy + lh, d(12f), d(12f), rim)
        canvas.drawLine(cx - gap / 2f, gy + d(10f), cx + gap / 2f, gy + d(10f), rim)
        canvas.drawLine(cx - gap / 2f - lw, gy + d(8f), cx - gap / 2f - lw - d(14f), gy + d(2f), rim)
        canvas.drawLine(cx + gap / 2f + lw, gy + d(8f), cx + gap / 2f + lw + d(14f), gy + d(2f), rim)
    }

    /** A line with an arrow head at its end. */
    private fun line(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        canvas.drawLine(x0, y0, x1, y1, arrow)
        val a = kotlin.math.atan2(y1 - y0, x1 - x0)
        val head = context.dpf(9f)
        for (s in floatArrayOf(-0.5f, 0.5f)) {
            canvas.drawLine(x1, y1, x1 - head * kotlin.math.cos(a + s).toFloat(), y1 - head * kotlin.math.sin(a + s).toFloat(), arrow)
        }
    }
}

/** What the screen asks the trackpad to do; the activity implements it. */
interface PadHost {
    /** 1.2.3 (issue 54): Air glasses are plugged in, so the Menu offers the display mode switch. */
    fun airDisplayOffered(): Boolean

    /** XBX glasses whose 2D / 3D mode is known: the mode row shows without the Air's untested switch. */
    fun xbxDisplayShown(): Boolean

    /** 1.2.3 (issue 54): the "Air display mode (untested)" switch, off by default. */
    fun airDisplayOn(): Boolean

    fun airDisplayChosen(on: Boolean)

    /** 1.2.3 (issue 54): the mode the glasses last reported, or what is happening ("reading", an error). */
    fun airDisplayLine(): String

    /** 1.2.3 (issue 54): what a tap on the mode row does. */
    fun airDisplayAction(): String

    /** 1.2.3 (issue 54): switch the Air between 2D and 3D side by side. */
    fun airDisplaySwitch()

    /** 1.2.3 (issue 58): the focused window's label and whether its app shows Side by side 3D, or null with none focused. */
    fun focusedSideBySide(): Pair<String, Boolean>?

    /** The focused window's label and whether its app shows AI 3D; null when there is none or this build cannot. */
    fun focusedAi3d(): Pair<String, Boolean>?
    fun ai3dChosen(on: Boolean)

    /** 1.3.3: the focused window's name and shape, for the Shape row; null without one. */
    fun focusedShape(): Pair<String, Float>?

    /** 1.6.0 (issue 119): the focused window's label and whether its app has Scroll by swiping on, or null with none focused. */
    fun focusedSwipeScroll(): Pair<String, Boolean>?

    /** 1.6.0 (issue 119): Scroll by swiping on or off for the focused window's app. */
    fun swipeScrollChosen(on: Boolean)

    fun shapeChosen(ratio: Float)

    /** 1.3.3: Save settings to a file, and Restore settings from one. */
    fun backupSettings()

    fun restoreSettings()

    /** 1.2.3 (issue 58): Side by side 3D on or off for the focused window's app. */
    fun sideBySideChosen(on: Boolean)

    /** 1.2.3 (issue 58): 2D while moving for side by side windows (off by default). */
    fun sideBySideFlatOn(): Boolean

    /** Unreleased (discussion 303): the focused window's app shows full side by side, and the Menu's switch for it. */
    fun focusedSideBySideFull(): Boolean
    fun sideBySideFormatChosen(full: Boolean)

    fun sideBySideFlatChosen(on: Boolean)

    /** 0.5.101: the Menu's settings back to Pocket XR's defaults (the pad type, presets and windows stay). */
    fun resetSettings()

    /** 1.5.0: the Menu's "Tour of Pocket XR". */
    fun openTour()

    /** Unreleased: the Menu's "What's new", under the tour. */
    fun openWhatsNew() {}

    /** 1.1.9: the Menu's "How to use the trackpad" pages, for this device ([com.hayeco.flipspaces.core.pointer.IntroPages.trackpad]). */
    fun introPages(): List<com.hayeco.flipspaces.core.pointer.IntroPage>

    /**
     * 1.1.9: the glasses setup page for the glasses plugged in (else the last ones used), or null when they have none.
     * 1.1.16 (issue 12): the setup check ([GlassesCheckCard]) for any glasses known, opened by [openGlassesCheck].
     */
    fun glassesCheckAvailable(): Boolean
    fun openGlassesCheck()
    fun padTouch(event: MotionEvent, width: Float, height: Float)
    fun backClicked()
    fun homeDown()
    fun homeUp()
    fun modeChosen(mode: PadMode)
    fun modeAvailable(mode: PadMode): Boolean
    fun gestureClicked()

    /** 0 hidden (no hand tracking), 1 off, 2 on, 3 loading. */
    fun gestureState(): Int
    fun speedChanged(speed: Int)

    /** 0.5.83: the Menu's scroll speed sliders, 0..100. */
    fun scrollSpeedChanged(speed: Int)
    fun stripSpeedChanged(speed: Int)

    /** 1.1.10 (issue 35): the Menu's "One-finger scroll on Spatial Mouse". */
    fun oneFingerScrollChosen(on: Boolean)
    fun stripChosen(side: StripSide)
    fun directionChosen(direction: PadDirection)
    fun followChosen(mode: FollowMode)
    fun currentFollow(): FollowMode

    /** Steady mode ([com.hayeco.flipspaces.core.spatial.SteadyMode]): its key shows for glasses that have it. */
    fun steadyOffered(): Boolean
    fun steadyOn(): Boolean
    fun arrange(kind: ArrangeKind)

    /** 0.5.32: the windows the Space has open (0 without a Space). */
    fun windowCount(): Int
    fun returnHome()

    /** 0.5.87: the app's settings home. */
    fun openSettings()

    /**
     * 1.6.75 (a YouTube viewer could not find how to start the Space): what the trackpad's top says while no Space runs
     * ([com.hayeco.flipspaces.core.pointer.SpacePrompt]), whether the glasses are plugged in, and the Space opened on them
     * the way Spatial windows' Open the Space does.
     */
    fun spacePrompt(): com.hayeco.flipspaces.core.pointer.SpacePrompt = com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE
    fun glassesConnected(): Boolean = false
    fun openSpace() {}

    /** 1.6.75 (Mike: wallpapers far easier to find): the wallpaper picker, one tap from the Menu. */
    fun openWallpaper() {}

    /** 0.5.99: whether the Space is recording, and start ([on]) or stop it. */
    fun recordingGlasses(): Boolean
    fun recordGlasses(on: Boolean)
    fun unlockTouch(event: MotionEvent)

    /** 0.5.17 cover screen: a cover button went down ([down]) or up. */
    fun coverButton(button: CoverButton, down: Boolean)

    /** The window rail's side. */
    fun coverControlsChosen(side: StripSide)

    /** Move or Resize while it holds a window, else null (the button is drawn lit). */
    fun windowHold(): WindowAction?

    /** Unlock the phone (a keyguard dismiss, its PIN on the cover where it is secure). */
    fun unlockPhone()

    /** 1.2.3 (issue 59): Game keys are on (the open phone shows them). */
    fun gameKeysOn(): Boolean

    /** 1.2.3 (issue 59): the Menu's Game keys row, or the cluster's Done. */
    fun gameKeysChosen(on: Boolean)

    /** 1.2.3 (issue 59): the Game controller's mode (Off, Gamepad, Touch). */
    fun controllerMode(): com.hayeco.flipspaces.core.pointer.GameControllerMode

    fun controllerModeChosen(mode: com.hayeco.flipspaces.core.pointer.GameControllerMode)

    /** 1.2.3 (issue 59): a Game controller control moved; the screen's [PadScreen.controllerState] says to what. */
    fun controllerChanged()

    /** 1.2.3 (issue 59): Touch mode is setting spots (a held control takes the dot's spot). */
    fun touchSpotSetting(): Boolean

    fun touchSpotSettingChosen(on: Boolean)

    /** 1.2.3 (issue 59): forget the focused game's touch spots. */
    fun clearTouchSpots()

    /** 1.2.3 (issue 59): a game key went down or up. */
    fun gameKey(change: com.hayeco.flipspaces.core.pointer.GameKeyChange)

    /** 1.2.3 (issue 52): the lock overlay now, black, at the lowest brightness, the screen kept on. */
    fun pocketMode()

    /** 1.2.3 (issue 50): the Menu's Control panel row: opens it in the glasses as three fingers down do. */
    fun openControlPanel()

    /** 1.2.3 (issue 57): the focused window's label and its app's text size in percent, or null with no window focused. */
    fun focusedTextSize(): Pair<String, Int>?

    /** 1.2.3 (issue 57): the focused window's app's text size [steps] steps up or down; 0 puts it back to 100 %. */
    fun textSizeStep(steps: Int)

    /**
     * 1.2.7: the Text size keys are off, a tap still being laid out in the glasses (at most 3 s,
     * [com.hayeco.flipspaces.core.spatial.TextSizeLock]); a tap meanwhile is dropped.
     */
    fun textSizeBusy(): Boolean

    /** 1.1.10: Exit Pocket XR ([AppExit]): the Space, the services and every screen closed. */
    fun exitApp()

    /** The cover's text field: its text went from [old] to [new]; Enter; the field opened or closed. */
    fun textChanged(old: String, new: String)
    fun textEnter()
    fun typing(on: Boolean)

    /** The shortcut row ([ShortcutKeys]): a plain key, or a modifier tapped. */
    fun shortcutKey(keyCode: Int)
    fun shortcutModifier(mod: ShortcutKeys.Mod)

    /** 0.5.19: a slide along a Curve key, [dyPx] screen pixels up since the last call. */
    fun curveSlide(dyPx: Float, phase: com.hayeco.flipspaces.core.pointer.Phase)

    /** 0.5.19: the menu's default curve for new windows, and the wraparound. */
    fun currentCurveDefault(): Float
    fun curveDefaultChosen(curve: Float)

    /** 1.6.61 (issue 12): the size, percent, and distance, metres, new windows open at. */
    fun currentNewWindowSize(): Int
    fun newWindowSizeChosen(percent: Int)
    fun currentNewWindowDistance(): Float
    fun newWindowDistanceChosen(metres: Float)

    /** Unreleased (John Davis): Immersive opens flat. */
    fun immersiveFlatOn(): Boolean
    fun immersiveFlatChosen(on: Boolean)
    fun currentWrap(): Boolean
    fun wrapChosen(on: Boolean)

    /** 0.5.27: the edge check on the Menu, a test that sends nothing. */
    fun edgeCheckOn(): Boolean
    fun edgeCheckChosen(on: Boolean)

    /** 0.5.29: the edge check on both eyes or one at a time. */
    fun edgeEyes(): com.hayeco.flipspaces.core.spatial.EdgeEyes
    fun edgeEyesChosen(eyes: com.hayeco.flipspaces.core.spatial.EdgeEyes)

    /**
     * 0.5.29: the glasses' 3D screen distance (metres, and where it came from: the setting or
     * their own log) and the per-eye correction for it.
     */
    fun glassesDistance(): Pair<Float, String>
    fun glassesDistanceChanged(m: Float)
    fun distanceFixOn(): Boolean
    fun distanceFixChosen(on: Boolean)


    /** 0.5.32: the head cursor's mode ([com.hayeco.flipspaces.core.spatial.HeadCursorMode]), auto hide by default. */
    fun headCursorMode(): com.hayeco.flipspaces.core.spatial.HeadCursorMode
    fun headCursorChosen(mode: com.hayeco.flipspaces.core.spatial.HeadCursorMode)

    /** 1.2.6: the Space is open on the glasses; the Menu leaves out what only acts on it while it isn't. */
    fun spaceActive(): Boolean = false

    /** 1.2.6: the phone's lock screen is up, so the Menu offers Unlock phone. */
    fun phoneLocked(): Boolean = false

    /** 0.5.43: hand tracking on the NPU (Developer). 1.1.15: applied to the running hands at once. */
    fun npuHandsOn(): Boolean = true
    fun npuHandsChosen(on: Boolean) {}

    /** 0.5.52: window displays on a virtual device of their own, so they stay awake when the phone sleeps (test). */
    fun deviceWindowsOn(): Boolean = false
    fun deviceWindowsChosen(on: Boolean) {}

    /** 0.5.32: the still head's lock on the Developer card. */
    fun stillLockOn(): Boolean
    fun stillLockChosen(on: Boolean)
    fun drawSmoothingOn(): Boolean
    fun drawSmoothingChosen(on: Boolean)
    fun autoGlassesViewOn(): Boolean
    fun autoGlassesViewChosen(on: Boolean)
    fun factoryCalibrationOn(): Boolean
    fun factoryCalibrationChosen(on: Boolean)
    fun magYawOn(): Boolean
    fun magYawChosen(on: Boolean)

    /** 0.5.32: the glasses warp without LSR, and its way back in after a drop (Developer). Applied at the next switch on. */
    fun warpNoLsrOn(): Boolean
    fun warpNoLsrChosen(on: Boolean)
    fun warpReenterOn(): Boolean
    fun warpReenterChosen(on: Boolean)

    /** 1.1.15: Lock screens ([com.hayeco.flipspaces.core.spatial.WindowLock]), from the Lock button and the Menu. */
    fun windowsLockedOn(): Boolean = false
    fun windowsLockedChosen(on: Boolean) {}

    /** 1.4.6 (John Davis): Head scroll ([com.hayeco.flipspaces.core.spatial.HeadScroll]), from the Menu. */
    fun headScrollOn(): Boolean = false
    fun headScrollChosen(on: Boolean) {}

    /** Unreleased (John Davis): the spatial keyboard instead of the phone's, from the Menu. */
    fun spatialKeyboardOn(): Boolean = false
    fun spatialKeyboardChosen(on: Boolean) {}

    /** 0.5.37: window snapping, a new instance for a running app, and the window presets. */
    fun snapWindowsOn(): Boolean
    fun snapWindowsChosen(on: Boolean)
    fun newInstanceOn(): Boolean
    fun newInstanceChosen(on: Boolean)
    fun presets(): List<com.hayeco.flipspaces.core.spatial.WindowPreset>
    fun savePreset()
    fun openPreset(preset: com.hayeco.flipspaces.core.spatial.WindowPreset)
    fun deletePreset(preset: com.hayeco.flipspaces.core.spatial.WindowPreset)

    /** 1.4.5: Share layouts (the share sheet with the presets' file) and Import layouts (the file picker) ([LayoutsShare]). */
    fun shareLayouts() {}
    fun importLayouts() {}

    /** 0.5.47: asks for a new name for [preset], then [done] (the Menu builds its list again). */
    fun renamePreset(preset: com.hayeco.flipspaces.core.spatial.WindowPreset, done: () -> Unit)

    /** 0.5.36: the trackpad cursor follows the head (on) or stays where it is in the room (off). */
    fun cursorFollowsHeadOn(): Boolean
    fun cursorFollowsHeadChosen(on: Boolean)

    /** 0.5.51: the trackpad keeps the phone's screen awake (and wakes it), or lets it sleep. */
    fun keepsScreenOnOn(): Boolean
    fun keepsScreenOnChosen(on: Boolean)

    /** Unreleased (the Beam Pro tester): "Open on the glasses when plugged in" ([com.hayeco.flipspaces.core.OpenOnPlugIn]). */
    fun openOnPlugInOn(): Boolean
    fun openOnPlugInChosen(on: Boolean)

    /** 0.5.54: the glasses as SurfaceFlinger's pacesetter (a test, off by default); [frameClockUnavailable] says why it cannot run. */
    fun frameClockOn(): Boolean
    fun frameClockUnavailable(): String?
    fun frameClockChosen(on: Boolean)

    /** 0.5.58: the last force or give back's outcome, under the switch on the Developer card; null before any. */
    fun frameClockState(): String?

    /** 0.5.55: the trackpad drawn at the panel's own pixels where its window is compat scaled (Developer, on by default). */
    fun nativeBufferOn(): Boolean
    fun nativeBufferChosen(on: Boolean)

    /** 0.5.35: Spatial Mouse on the cover screen (the Flip closed), from the cover's Menu. */
    fun coverSpatialMouseOn(): Boolean
    fun coverSpatialMouseAvailable(): Boolean
    fun coverSpatialMouseChosen(on: Boolean)

    /** 0.5.32: the glasses' duty lowered on fast turns, and the 72 Hz 3D try (Developer). */
    fun turnDutyOn(): Boolean
    fun turnDutyChosen(on: Boolean)

    /** 1.1.0: the hover duty test (Developer, off at every start), and its line under the switch. */

    /** 0.5.28: the per-row pose in the glasses' 3D mode, for an A/B by eye. */
    fun rowPoseSbsOn(): Boolean
    fun rowPoseSbsChosen(on: Boolean)

    /** 0.5.27: the per-eye picture adjust, opened from the edge check: as saved for these glasses, and a change ([what], for the log). */
    fun pictureAdjust(): com.hayeco.flipspaces.core.spatial.PictureAdjust
    fun pictureAdjustChanged(next: com.hayeco.flipspaces.core.spatial.PictureAdjust, what: String)


}

/**
 * 0.5.17 cover screen: one cover button, a 24 dp icon over a 10 sp label that shrinks to 8 sp
 * rather than be cut, on a #1C1C1C rounded square (lit in the held colour while it holds a window).
 */
@SuppressLint("ViewConstructor")
internal class CoverKey(
    context: Context,
    val button: CoverButton,
    iconRes: Int,
    private val onPress: (Boolean) -> Unit,
    /**
     * 0.5.19: a slide along the key (the Curve key): the thumb's travel since the last call in pixels,
     * up positive, once it has moved [SLIDE_DP]; a slide is no press (its release sends no up).
     */
    private val onSlide: ((Float, com.hayeco.flipspaces.core.pointer.Phase) -> Unit)? = null,
) : LinearLayout(context) {
    private var look = GlassDrawable(context, Fill.RAISED, CoverLayoutMath.BUTTON_RADIUS, haloDp = 8f)
    private val label = TextView(context).apply {
        text = button.text
        setTextColor(TEXT_B3)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CoverLayoutMath.LABEL_SP)
        includeFontPadding = false
        maxLines = 1
        ellipsize = null
        gravity = Gravity.CENTER
        setAutoSizeTextTypeUniformWithConfiguration(8, CoverLayoutMath.LABEL_SP.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = look
        pressMotion(this)
        val p = context.dp(CoverLayoutMath.LABEL_PAD)
        setPadding(p, 0, p, 0)
        addView(ImageView(context).apply { setImageResource(iconRes) }, LayoutParams(context.dp(24f), context.dp(24f)))
        addView(label, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(14f)).apply { topMargin = context.dp(4f) })
        contentDescription = button.text
        isClickable = true
        // An accessibility click is a press and a release.
        setOnClickListener {
            onPress(true)
            onPress(false)
        }
    }

    var lit = false
        set(value) {
            if (field == value) return
            field = value
            look.lit = value
            label.setTextColor(if (value) WHITE else TEXT_B3)
        }

    /** Unreleased (panel redesign): in the tools' dock, with no surface of its own; or alone as a round button, no label. */
    fun wear(docked: Boolean, round: Boolean = false) {
        look = GlassDrawable(context, if (docked) Fill.CLEAR else Fill.RAISED, if (round) null else CoverLayoutMath.BUTTON_RADIUS + if (docked) 4f else 0f, rim = !docked, haloDp = 8f)
        look.lit = lit
        background = look
        label.visibility = if (round) View.GONE else View.VISIBLE
    }

    private var downY = 0f
    private var lastY = 0f
    private var sliding = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                downY = event.rawY
                lastY = event.rawY
                sliding = false
                onPress(true)
            }
            MotionEvent.ACTION_MOVE -> onSlide?.let { slide ->
                if (!sliding && kotlin.math.abs(event.rawY - downY) >= context.dpf(SLIDE_DP)) {
                    sliding = true
                    slide(0f, com.hayeco.flipspaces.core.pointer.Phase.BEGIN)
                }
                if (sliding && event.rawY != lastY) slide(lastY - event.rawY, com.hayeco.flipspaces.core.pointer.Phase.UPDATE)
                lastY = event.rawY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (sliding) onSlide?.invoke(0f, com.hayeco.flipspaces.core.pointer.Phase.END) else onPress(false)
                sliding = false
            }
        }
        return true
    }

    companion object {
        /** 0.5.19: the thumb's travel along the key that makes a press a slide (about 2 mm on the cover). */
        const val SLIDE_DP = 12f
    }
}

/**
 * 1.1.15 (tester John Davis: a "lock screens" option): the Lock screens quick toggle beside the window keys, in their
 * look ([CoverKey]): a 24 dp padlock over a 10 sp label, lit in the held colour while the screens are locked. At least
 * 48 dp each way, and read by a screen reader as one switch with its state.
 */
@SuppressLint("ViewConstructor")
internal class LockKey(context: Context, private val onToggle: () -> Unit) : LinearLayout(context) {
    private val look = GlassDrawable(context, Fill.CLEAR, CoverLayoutMath.BUTTON_RADIUS + 4f, rim = false, haloDp = 8f)
    private val icon = ImageView(context).apply { setImageResource(R.drawable.ic_cover_lock_open) }
    private val label = TextView(context).apply {
        text = com.hayeco.flipspaces.core.spatial.WindowLock.SHORT_LABEL
        setTextColor(TEXT_B3)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CoverLayoutMath.LABEL_SP)
        includeFontPadding = false
        maxLines = 1
        gravity = Gravity.CENTER
        setAutoSizeTextTypeUniformWithConfiguration(8, CoverLayoutMath.LABEL_SP.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = look
        pressMotion(this)
        val p = context.dp(CoverLayoutMath.LABEL_PAD)
        setPadding(p, 0, p, 0)
        minimumWidth = context.dp(MIN_DP)
        minimumHeight = context.dp(MIN_DP)
        addView(icon, LayoutParams(context.dp(24f), context.dp(24f)))
        addView(label, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(14f)).apply { topMargin = context.dp(4f) })
        isClickable = true
        isFocusable = true
        for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Switch::class.java.name
                info.isCheckable = true
                // Android 16's setChecked(int) is not on the older releases Pocket XR runs on.
                @Suppress("DEPRECATION")
                info.isChecked = locked
            }
        }
        contentDescription = com.hayeco.flipspaces.core.spatial.WindowLock.description(false)
        setOnClickListener { onToggle() }
    }

    var locked = false
        set(value) {
            if (field == value) return
            field = value
            look.lit = value
            icon.setImageResource(if (value) R.drawable.ic_cover_lock else R.drawable.ic_cover_lock_open)
            label.text = if (value) com.hayeco.flipspaces.core.spatial.WindowLock.SHORT_LABEL_ON else com.hayeco.flipspaces.core.spatial.WindowLock.SHORT_LABEL
            label.setTextColor(if (value) WHITE else TEXT_B3)
            contentDescription = com.hayeco.flipspaces.core.spatial.WindowLock.description(value)
        }

    companion object {
        /** The smallest the toggle is drawn, each way (Android's touch target). */
        const val MIN_DP = 48f

        /** The Menu's Lock screens row's tag (the tests). */
        const val MENU_TAG = "menu:lock-screens"
    }
}

/** The cover buttons' icons. */
internal fun coverIcon(b: CoverButton): Int = when (b) {
    CoverButton.MENU -> R.drawable.ic_drawer_button
    CoverButton.KEYBOARD -> R.drawable.ic_cover_keyboard
    CoverButton.BACK -> R.drawable.ic_back
    CoverButton.HOME -> R.drawable.ic_home_new
    CoverButton.RECENTRE -> R.drawable.ic_cover_recentre
    CoverButton.STEADY -> R.drawable.ic_cover_steady
    CoverButton.MOVE -> R.drawable.ic_cover_move
    CoverButton.RESIZE -> R.drawable.ic_cover_resize
    CoverButton.FURTHER -> R.drawable.ic_cover_further
    CoverButton.CLOSER -> R.drawable.ic_cover_closer
    CoverButton.CURVE -> R.drawable.ic_cover_curve
}

/**
 * 0.5.17: the whole trackpad screen: the page (Vertical, Horizontal or Spatial Mouse, or the Flip's
 * cover screen layout), and over it the drawer, the mode popup, the usage instructions, a dialog,
 * the toast and the screen-lock overlay. Children are placed at fixed dp positions for the
 * screen's size each time it is measured.
 */
@SuppressLint("ViewConstructor")
internal class PadScreen(context: Context, private val host: PadHost) : ViewGroup(context) {
    /**
     * The keyboard's cover when the text field was last placed. The trackpad never hears of the keyboard through its own
     * insets (phone test, 18 Nov 2026: the field stayed at the top with the keyboard up), so each drawn frame looks,
     * and a change places the field again (keyboardCover). One comparison a frame while the field is open.
     */
    private var placedKeyboardCover = -1
    private var lastKeyboardSeen = ""
    private val keyboardWatch = android.view.ViewTreeObserver.OnPreDrawListener {
        if (textOpen) {
            val kb = keyboardCover()
            if (kb != placedKeyboardCover) requestLayout()
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(keyboardWatch)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(keyboardWatch)
        super.onDetachedFromWindow()
    }

    private var settings = TrackpadSettings()
    private var cover = false

    /** 1.1.8 (issue 33): the phone is a landscape handheld, so Spatial Mouse's page is landscape too. */
    var landscapeDevice = false

    /**
     * The open phone's page is laid out landscape ([TrackpadSettings.landscapePage]), or the cover screen's. 1.1.9: Spatial
     * Mouse on a handheld as the screen is now, which it no longer locks.
     */
    private val landscapeLayout: Boolean
        get() = cover || TrackpadSettings.landscapePage(
            settings.mode, landscapeDevice, resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
        )
    private val rects = HashMap<View, IntArray>()

    val pad = PadArtView(context) { e, w, h -> host.padTouch(e, w, h) }
    private val drawerButton = ImageView(context).apply {
        setImageResource(R.drawable.ic_drawer_button)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val p = context.dp(13f)
        setPadding(p, p, p, p)
        background = GlassDrawable(context, Fill.RAISED)
        pressMotion(this)
        setOnClickListener { openDrawer() }
        contentDescription = context.getString(R.string.pad_menu)
    }
    private val selectorIcon = context.icon(R.drawable.ic_touchpad_portrait, 20f)
    private val selectorLabel = context.padText(context.getString(R.string.pad_vertical_trackpad), SELECTOR_SP, WHITE, bold = true).apply { maxLines = 1 }
    private val selectorTriangle = context.icon(R.drawable.ic_down_triangle, 20f)
    private val selector = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(16f), 0, context.dp(12f), 0)
        minimumHeight = context.dp(46f)
        background = GlassDrawable(context, Fill.RAISED)
        pressMotion(this, 0.97f)
        addView(selectorIcon)
        addView(selectorLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(7f) })
        addView(selectorTriangle, LinearLayout.LayoutParams(context.dp(20f), context.dp(20f)).apply { marginStart = context.dp(3f) })
        setOnClickListener { if (System.currentTimeMillis() >= selectorBlockedUntil) togglePopup() }
    }
    private var selectorBlockedUntil = 0L
    private val hintIcon = context.icon(R.drawable.ic_gesture_hint, 13f)
    private val hint = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(hintIcon)
        addView(context.padText(context.getString(R.string.pad_hand_tracking), 12f, TEXT_80), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(5f) })
        visibility = View.GONE
    }

    // 0.5.36 (Mike: on the cover screen, Spatial Mouse at the top of the trackpad like when the Flip is open, not in the
    // Menu): a chip over the top of the cover pad; a tap switches between the cover trackpad and Spatial Mouse.
    private val coverMouseIcon = ImageView(context).apply { setImageResource(R.drawable.ic_air_mouse) }
    private val coverMouseLabel = context.padText(context.getString(R.string.pad_spatial_mouse), 13f, WHITE)
    private val coverMouseChip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(context.dp(14f), 0, context.dp(14f), 0)
        background = GlassDrawable(context, Fill.RAISED)
        pressMotion(this, 0.97f)
        addView(coverMouseIcon, LinearLayout.LayoutParams(context.dp(18f), context.dp(18f)))
        addView(coverMouseLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(6f) })
        visibility = View.GONE
        setOnClickListener {
            host.coverSpatialMouseChosen(!host.coverSpatialMouseOn())
            refreshCoverMouse()
        }
    }

    /** 0.5.36: the cover chip's look for the mode in use. */
    private fun refreshCoverMouse() {
        val on = host.coverSpatialMouseOn()
        coverMouseLabel.text = context.getString(if (on) R.string.pad_spatial_mouse_on else R.string.pad_spatial_mouse_off)
        (coverMouseChip.background as? GlassDrawable)?.lit = on
        coverMouseChip.visibility = if (cover && !textOpen && host.coverSpatialMouseAvailable()) View.VISIBLE else View.GONE
    }

    /**
     * 1.1.15 (Mike: updates were only found under Menu, Pocket XR Settings): "Update available: <version>" across the top of
     * the open phone's trackpad, with Update and Later ([showUpdate]). Not on the cover screen, which has no room.
     */
    private var updateVersion: String? = null
    private var onUpdate: (() -> Unit)? = null
    private var onUpdateLater: (() -> Unit)? = null
    private val updateText = context.padText("", 14f, WHITE, bold = true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }
    private val updateLater = context.padText(context.getString(R.string.pad_later), 14f, WHITE).apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(12f), 0, context.dp(12f), 0)
        setOnClickListener { onUpdateLater?.invoke() }
    }
    private val updateNow = context.padText(context.getString(R.string.pad_update), 14f, DARK_TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_pad_button_light)
        setPadding(context.dp(14f), 0, context.dp(14f), 0)
        setOnClickListener { onUpdate?.invoke() }
    }
    private val updateBanner = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(16f), context.dp(8f), context.dp(8f), context.dp(8f))
        background = GlassDrawable(context, Fill.RAISED, 22f).apply { asks = true }
        addView(updateText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(updateLater, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(updateNow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = context.dp(4f) })
        visibility = View.GONE
        isClickable = true
    }

    /** 1.1.15: the update banner for [version] (null hides it); also a row at the top of the Menu. */
    fun showUpdate(version: String?, onUpdate: () -> Unit, onLater: () -> Unit) {
        this.onUpdate = onUpdate
        onUpdateLater = onLater
        if (version == updateVersion) return
        updateVersion = version
        updateText.text = version?.let { com.hayeco.flipspaces.core.UpdateCheck.bannerLine(it) } ?: ""
        updateBanner.visibility = if (version != null && !cover) View.VISIBLE else View.GONE
        if (drawer.visibility == View.VISIBLE) buildDrawer()
        requestLayout()
    }

    /**
     * 1.6.75 (a YouTube viewer: "home button says please launch a space, but went thru all the menu, option just can't
     * find it"): while no Space runs, the open phone's trackpad says so across its top, under any update banner. With the
     * glasses in: a line and an accent Open the Space button, the same open as Spatial windows' button. Without them: a
     * plain line to plug them in. A toast was all there was before, and only after a touch. Not on the cover screen.
     */
    private var shownPrompt = com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE
    private val spaceIcon = context.icon(R.drawable.ic_open_space, 22f)
    private val spaceText = context.padText("", 14f, WHITE, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val spaceOpen = context.padText(context.getString(R.string.home_open_space), 14f, WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        background = GlassDrawable(context, Fill.RAISED, haloDp = 6f).apply { lit = true }
        pressMotion(this)
        setPadding(context.dp(16f), 0, context.dp(16f), 0)
        tag = SPACE_PROMPT_OPEN
        setOnClickListener { if (shownPrompt == com.hayeco.flipspaces.core.pointer.SpacePrompt.PHONE_LOCKED) host.unlockPhone() else host.openSpace() }
    }
    private val spaceBanner = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(14f), context.dp(8f), context.dp(8f), context.dp(8f))
        background = GlassDrawable(context, Fill.RAISED, 24f)
        addView(spaceIcon, LinearLayout.LayoutParams(context.dp(22f), context.dp(22f)))
        addView(spaceText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(10f) })
        addView(spaceOpen, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = context.dp(8f) })
        visibility = View.GONE
        isClickable = true
    }

    /** 1.6.75: the prompt for the host's state now; the trackpad asks as the Space or the glasses come and go. */
    fun refreshSpacePrompt() {
        val p = if (cover) com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE else host.spacePrompt()
        if (p == shownPrompt && (spaceBanner.visibility == View.VISIBLE) == (p != com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE)) return
        shownPrompt = p
        val locked = p == com.hayeco.flipspaces.core.pointer.SpacePrompt.PHONE_LOCKED
        val button = locked || p == com.hayeco.flipspaces.core.pointer.SpacePrompt.OPEN
        spaceText.text = when (p) {
            com.hayeco.flipspaces.core.pointer.SpacePrompt.OPEN -> context.getString(R.string.find_space_ready)
            com.hayeco.flipspaces.core.pointer.SpacePrompt.PLUG_IN -> context.getString(R.string.find_plug_in)
            com.hayeco.flipspaces.core.pointer.SpacePrompt.PHONE_LOCKED -> context.getString(R.string.find_phone_locked)
            com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE -> ""
        }
        spaceOpen.text = context.getString(if (locked) R.string.pad_unlock_phone else R.string.home_open_space)
        spaceIcon.setImageResource(if (locked) R.drawable.ic_unlock_icon else R.drawable.ic_open_space)
        spaceOpen.visibility = if (button) View.VISIBLE else View.GONE
        // The accent's light only when there is something to tap, so the button is what the eye lands on.
        (spaceBanner.background as? GlassDrawable)?.asks = button
        spaceIcon.alpha = if (button) 1f else 0.7f
        spaceBanner.visibility = if (p != com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE) View.VISIBLE else View.GONE
        if (drawer.visibility == View.VISIBLE) buildDrawer()
        requestLayout()
    }

    /** 1.6.75: the prompt on screen now (the tests). */
    val spacePromptShown: com.hayeco.flipspaces.core.pointer.SpacePrompt
        get() = if (spaceBanner.visibility == View.VISIBLE) shownPrompt else com.hayeco.flipspaces.core.pointer.SpacePrompt.NONE

    /** 1.6.75: the prompt's Open the Space, as a tap would press it (the tests). */
    fun pressOpenSpace() {
        spaceOpen.performClick()
    }

    /** 1.1.15: whether the banner is on screen (the tests, and the notification permission's ask). */
    val updateShown: Boolean get() = updateBanner.visibility == View.VISIBLE

    /** 1.1.15: the banner's line, for the tests. */
    val updateLine: CharSequence get() = updateText.text

    /** 1.1.15: the banner's buttons, as a tap would press them (the tests). */
    fun pressUpdate(later: Boolean) {
        if (later) updateLater.performClick() else updateNow.performClick()
    }

    // 0.5.32 (Mike: a way to recenter the Spatial Mouse's dot): a tip that stays on the page, above the Home it names,
    // rather than one shown once in the intro and forgotten.
    private val laserTip = context.padText(context.laserTipText(), 12f, TEXT_80).apply { visibility = View.GONE }

    /**
     * A round key of the bar: its [icon] on a [DISC_DP] disc in the middle of the key, which takes touches across its
     * whole share of the bar.
     */
    private fun barKey(icon: ImageView, iconDp: Float, look: GlassDrawable) = FrameLayout(context).apply {
        addView(FrameLayout(context).apply {
            background = look
            isDuplicateParentStateEnabled = true
            pressMotion(this)
            addView(icon, FrameLayout.LayoutParams(context.dp(iconDp), context.dp(iconDp), Gravity.CENTER))
        }, FrameLayout.LayoutParams(context.dp(DISC_DP), context.dp(DISC_DP), Gravity.CENTER))
    }

    // The portrait bar: Back, Recentre, Steady mode on glasses that have it, and Home.
    private val barBack = barKey(ImageView(context).apply { setImageResource(R.drawable.ic_back) }, 30f, GlassDrawable(context, Fill.CLEAR, rim = false)).apply {
        contentDescription = context.getString(R.string.core_cover_back)
    }
    private val barHome = barKey(ImageView(context).apply { setImageResource(R.drawable.ic_home_new) }, 30f, GlassDrawable(context, Fill.CLEAR, rim = false)).apply {
        contentDescription = context.getString(R.string.core_cover_home)
    }

    /**
     * 0.5.106 (Mike: the open phone's trackpad needs "more needed buttons like how the cover screen has"): Recentre in the
     * bar. Unreleased (panel redesign): the one control with a light of its own, as it is what a lost view needs.
     */
    private val barRecentre = barKey(ImageView(context).apply { setImageResource(R.drawable.ic_cover_recentre) }, 30f, GlassDrawable(context, Fill.RAISED).apply { asks = true }).apply {
        contentDescription = context.getString(R.string.pad_recentre)
    }

    /** Steady mode in the portrait bar, beside Recentre, as in the launcher. Landscape has a key, the cover its own. */
    private val barSteadyLook = GlassDrawable(context, Fill.CLEAR, rim = false, haloDp = 8f)
    private val barSteady = barKey(ImageView(context).apply { setImageResource(R.drawable.ic_cover_steady) }, 28f, barSteadyLook).apply {
        contentDescription = context.getString(R.string.pad_steady_mode)
    }
    private val bar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        background = GlassDrawable(context, Fill.RAISED)
        for (k in listOf(barBack, barRecentre, barSteady, barHome)) addView(k.apply { clipChildren = false }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }

    // The landscape Back and Home buttons, 70 x 54.
    private fun sideKey(icon: Int, name: Int) = FrameLayout(context).apply {
        background = GlassDrawable(context, Fill.RAISED, 20f)
        pressMotion(this)
        addView(ImageView(context).apply { setImageResource(icon) }, FrameLayout.LayoutParams(context.dp(24f), context.dp(24f), Gravity.CENTER))
        contentDescription = context.getString(name)
    }
    private val sideBack = sideKey(R.drawable.ic_back, R.string.core_cover_back)
    private val sideHome = sideKey(R.drawable.ic_home_new, R.string.core_cover_home)

    /** Unreleased (panel redesign): the one glass surface the window keys share, behind them. */
    private val dock = View(context).apply { background = GlassDrawable(context, Fill.RAISED, 24f) }

    // Overlays.
    private val mask = View(context).apply {
        setBackgroundColor(MASK)
        visibility = View.GONE
        isClickable = true
        setOnClickListener { if (popup.visibility == View.VISIBLE) closePopup() }
    }
    private val popup = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GlassDrawable(context, Fill.CARD, 26f)
        val p = context.dp(20f)
        setPadding(p, 0, p, 0)
        visibility = View.GONE
        isClickable = true
    }
    private val drawerScrim = View(context).apply {
        setBackgroundColor(MASK)
        visibility = View.GONE
        alpha = 0f
        isClickable = true
        setOnClickListener { closeDrawer() }
    }
    private val drawerBody = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = context.dp(18f)
        setPadding(p, 0, p, p)
        // A lit button's light falls outside it.
        clipChildren = false
    }
    private val drawer = ScrollView(context).apply {
        background = AmbientDrawable(0.8f)
        // Unreleased (panel redesign): a sheet of glass from the left, its two right corners round.
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                val r = view.context.dp(DRAWER_RADIUS_DP)
                outline.setRoundRect(-r, 0, view.width, view.height, r.toFloat())
                outline.alpha = 0f
            }
        }
        clipToOutline = true
        isVerticalScrollBarEnabled = false
        addView(drawerBody, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        visibility = View.GONE
    }
    private val dialog = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_pad_dialog)
        val p = context.dp(20f)
        setPadding(p, p, p, p)
        visibility = View.GONE
        isClickable = true
    }
    private val intro = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
    }
    /** 1.6.38 (Mike, 28 Nov 2026): what each button does, over the dimmed trackpad ([showButtonGuide]). */
    private val guide = ButtonGuideView(context) { closeGuide() }.apply { visibility = View.GONE }
    private val toast = context.padText("", 16f, WHITE).apply {
        setBackgroundResource(R.drawable.bg_pad_toast)
        setPadding(context.dp(20f), context.dp(9f), context.dp(20f), context.dp(9f))
        minHeight = context.dp(40f)
        maxWidth = context.dp(200f)
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val lockGradient = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00FFFFFF, 0x33FFFFFF))
    private val lockIcon = ImageView(context).apply { setImageResource(R.drawable.ic_unlock_icon) }
    private val lockText = context.padText(context.getString(R.string.pad_hold_to_unlock), 13f, TEXT_80)
    private val lockGlow = View(context).apply { background = lockGradient }
    @SuppressLint("ClickableViewAccessibility")
    private val lockTarget = View(context).apply {
        setOnTouchListener { _, e ->
            host.unlockTouch(e)
            true
        }
    }
    private val lock = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true
        addView(lockGlow)
        addView(lockIcon)
        addView(lockText)
        addView(lockTarget)
    }

    // 0.5.17 cover screen: the cover layout's buttons and its text field.
    private var coverLayout: CoverLayout? = null
    private val coverKeys: Map<CoverButton, CoverKey> = CoverButton.entries.associateWith { b ->
        CoverKey(context, b, coverIcon(b), { down -> host.coverButton(b, down) }, if (b == CoverButton.CURVE) host::curveSlide else null).apply { visibility = View.GONE }
    }

    /**
     * 0.5.19: the main screen's Curve key (the cover has its own on the rail): at the top right in
     * portrait, between Back and Home in landscape. Tap holds the window under the cursor to curve it
     * with a sideways swipe on the pad; a slide up and down the key curves it directly.
     */
    private val curveKey = CoverKey(context, CoverButton.CURVE, coverIcon(CoverButton.CURVE), { down -> host.coverButton(CoverButton.CURVE, down) }, host::curveSlide)

    /** 1.1.15: Lock screens' quick toggle: last in the window keys' row in portrait, left of Keyboard in landscape. */
    private val lockKey = LockKey(context) {
        host.windowsLockedChosen(!host.windowsLockedOn())
        refreshCover()
        if (drawerOpen) buildDrawer()
    }

    /**
     * 0.5.106 (Mike: "On the opened flip trackpad, there also needs to be a keyboard button so think about how to redesign the
     * trackpad to include more needed buttons like how the cover screen has"): the cover's keys on the open phone. Portrait:
     * Keyboard at the top right (where Curve was), and Move, Resize, Further, Closer and Curve in a row over the bar, which
     * is Back, Recentre, Home. Landscape: Keyboard and Recentre either side of Curve, between Back and Home.
     */
    private val mainKeys: Map<CoverButton, CoverKey> = listOf(
        CoverButton.KEYBOARD, CoverButton.RECENTRE, CoverButton.STEADY, CoverButton.MOVE, CoverButton.RESIZE, CoverButton.FURTHER, CoverButton.CLOSER,
    ).associateWith { b -> CoverKey(context, b, coverIcon(b), { down -> host.coverButton(b, down) }) }
    private val mainRow = listOf(CoverButton.MOVE, CoverButton.RESIZE, CoverButton.FURTHER, CoverButton.CLOSER)
    private var typedSoFar = ""
    private val textField = EditText(context).apply {
        setTextColor(WHITE)
        setHintTextColor(TEXT_80)
        // 0.5.82: held in the field and sent on Enter (TrackpadActivity.flushText), so the keyboard stays open while typing.
        hint = context.getString(R.string.pad_type_hint)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setSingleLine(true)
        background = GradientDrawable().apply {
            cornerRadius = context.dpf(12f)
            setColor(Look.GLASS_RAISED or 0xFF000000.toInt())
            setStroke(context.dp(1f), DIVIDER_33)
        }
        setPadding(context.dp(12f), 0, context.dp(12f), 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        // No full screen extract editor on the small cover screen: the field stays in view.
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setOnEditorActionListener { _, _, _ ->
            host.textEnter()
            typedSoFar = ""
            setText("")
            true
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val now = s?.toString() ?: ""
                if (now == typedSoFar) return
                host.textChanged(typedSoFar, now)
                typedSoFar = now
            }
        })
    }
    private val textDone = context.padText(context.getString(R.string.pad_done), 14f, DARK_TEXT).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_pad_button_light)
        setOnClickListener { showText(false) }
    }
    private val textBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        addView(textField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(textDone, LinearLayout.LayoutParams(context.dp(72f), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = context.dp(8f) })
    }

    val textOpen: Boolean get() = textBar.visibility == View.VISIBLE

    /**
     * 19 Nov 2026 (PC screens roadmap): the shortcut row over the keyboard while typing ([ShortcutKeys]): Esc, Tab, the
     * arrows and Del go at once; Ctrl, Alt, Shift and Win light up and hold for the next key, typed or from the row; a
     * lit one tapped again goes on its own (Win alone: the Start menu).
     */
    private val modKeys = HashMap<ShortcutKeys.Mod, TextView>()
    private fun shortcutChip(text: String, tap: () -> Unit) = context.padText(text, 15f, WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(14f), 0, context.dp(14f), 0)
        minWidth = context.dp(48f)
        background = chipLook(false)
        setOnClickListener { tap() }
    }
    private fun chipLook(lit: Boolean) = GradientDrawable().apply {
        cornerRadius = context.dpf(10f)
        setColor(if (lit) Look.ACCENT else Look.GLASS_RAISED or 0xFF000000.toInt())
        setStroke(context.dp(1f), DIVIDER_33)
    }
    private val shortcutRow = android.widget.HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            fun add(v: View) = addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(6f) })
            for (code in ShortcutKeys.PLAIN.take(2)) add(shortcutChip(ShortcutKeys.label(code)) { host.shortcutKey(code) })
            for (m in ShortcutKeys.Mod.entries) add(shortcutChip(ShortcutKeys.label(m)) { host.shortcutModifier(m) }.also { modKeys[m] = it })
            for (code in ShortcutKeys.PLAIN.drop(2)) add(shortcutChip(ShortcutKeys.label(code)) { host.shortcutKey(code) })
        }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** The shortcut row's held modifiers, lit. */
    fun showHeld(held: Set<ShortcutKeys.Mod>) {
        for ((m, v) in modKeys) v.background = chipLook(m in held)
    }

    /** The field emptied without sending (its text went as shortcuts). */
    fun clearTyped() {
        textField.post {
            typedSoFar = ""
            textField.setText("")
        }
    }

    /** 1.2.3 (issue 59): Game keys, a cluster for each thumb ([GameKeysView]), on the open phone while on. */
    private val gameLeft = GameKeysView(context, com.hayeco.flipspaces.core.pointer.GameKeyLayout.LEFT) { host.gameKey(it) }.apply { visibility = View.GONE }
    private val gameRight = GameKeysView(context, com.hayeco.flipspaces.core.pointer.GameKeyLayout.RIGHT) { host.gameKey(it) }.apply { visibility = View.GONE }

    /** Game keys are shown: the window keys and the bar make room for them. */
    private val gameKeysShown: Boolean get() = !cover && host.gameKeysOn()

    /** 1.2.3 (issue 59): the Game controller, in the same place as Game keys, while its mode is not Off. */
    private val padLeft = GameControllerView(context, com.hayeco.flipspaces.core.pointer.GameControllerLayout.LEFT) { host.controllerChanged() }.apply { visibility = View.GONE }
    private val padRight = GameControllerView(context, com.hayeco.flipspaces.core.pointer.GameControllerLayout.RIGHT) { host.controllerChanged() }.apply { visibility = View.GONE }
    private val controllerShown: Boolean get() = !cover && host.controllerMode() != com.hayeco.flipspaces.core.pointer.GameControllerMode.OFF

    /** What the Game controller's two clusters hold now, as one controller. */
    fun controllerState(): com.hayeco.flipspaces.core.pointer.ControllerState = com.hayeco.flipspaces.core.pointer.GameControllerPresses.merge(padLeft.state(), padRight.state())

    init {
        background = AmbientDrawable()
        // A lit key's light falls outside it.
        clipChildren = false
        listOf(pad, dock, drawerButton, selector, hint, laserTip, bar, sideBack, sideHome, curveKey, coverMouseChip, updateBanner, spaceBanner).forEach { addView(it) }
        mainKeys.values.forEach { addView(it) }
        coverKeys.values.forEach { addView(it) }
        addView(lockKey)
        addView(gameLeft)
        addView(gameRight)
        addView(padLeft)
        addView(padRight)
        listOf(textBar, shortcutRow, mask, popup, intro, dialog, drawerScrim, drawer, guide, toast, lock).forEach { addView(it) }
        for (v in listOf(barBack, sideBack)) pressable(v, isHome = false)
        for (v in listOf(barHome, sideHome)) pressable(v, isHome = true)
        barSteady.setOnClickListener {
            host.coverButton(CoverButton.STEADY, true)
            host.coverButton(CoverButton.STEADY, false)
        }
        barRecentre.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    host.coverButton(CoverButton.RECENTRE, true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (e.actionMasked == MotionEvent.ACTION_UP && e.x in 0f..v.width.toFloat() && e.y in 0f..v.height.toFloat()) host.coverButton(CoverButton.RECENTRE, false)
                }
            }
            true
        }
    }

    /** Back clicks on its release inside; Home sends its press and its release, so a long press can be timed. */
    @SuppressLint("ClickableViewAccessibility")
    private fun pressable(v: View, isHome: Boolean) {
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    if (isHome) host.homeDown()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (isHome) {
                        host.homeUp()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP && e.x in 0f..v.width.toFloat() && e.y in 0f..v.height.toFloat()) {
                        host.backClicked()
                    }
                }
            }
            true
        }
    }

    /**
     * The page for [s]; [onCover] for the Flip's cover screen layout, placed by [layout] (core's
     * [CoverLayoutMath], from the screen's cutouts and corners; the Flip7's when null).
     */
    fun configure(s: TrackpadSettings, onCover: Boolean, layout: CoverLayout? = null) {
        settings = s
        cover = onCover
        coverLayout = layout
        val landscape = landscapeLayout
        pad.landscape = landscape
        pad.cover = cover
        // 0.5.21: the thin scroll strip on every page and on the cover takes the place of the old
        // wide strip (and its art): opposite the cover's rail, on the Scroll strip side on the main screen.
        pad.thin = if (cover) com.hayeco.flipspaces.core.pointer.ScrollStrip.coverSide(s.coverControls) else com.hayeco.flipspaces.core.pointer.ScrollStrip.mainSide(s.stripSide)
        selectorIcon.setImageResource(modeIcon(s.mode))
        selectorLabel.text = s.mode.label
        bar.visibility = if (landscape) View.GONE else View.VISIBLE
        laserTip.visibility = if (!cover && s.mode == PadMode.SPATIAL_MOUSE) View.VISIBLE else View.GONE
        // 1.1.10 (issue 35): the Spatial Mouse page's hint names the one finger scroll while it is on.
        laserTip.text = if (s.oneFingerScroll) "${com.hayeco.flipspaces.core.pointer.IntroPages.ONE_FINGER_SCROLL_LINE}. ${context.laserTipText()}" else context.laserTipText()
        // 0.5.17 cover screen: its own buttons take the place of the selector, the drawer button and the corner buttons.
        sideBack.visibility = if (landscape && !cover) View.VISIBLE else View.GONE
        sideHome.visibility = if (landscape && !cover) View.VISIBLE else View.GONE
        drawerButton.visibility = if (cover) View.GONE else View.VISIBLE
        selector.visibility = if (cover) View.GONE else View.VISIBLE
        curveKey.visibility = if (cover) View.GONE else View.VISIBLE
        // 1.1.15: the update banner on the open phone only.
        updateBanner.visibility = if (!cover && updateVersion != null) View.VISIBLE else View.GONE
        // 1.6.75: the Space prompt on the open phone only, as the cover has no room (its Menu has the tile).
        refreshSpacePrompt()
        // 0.5.106: the open phone's keys; landscape has room for Keyboard and Recentre only.
        for ((b, k) in mainKeys) {
            val shown = !cover && if (b == CoverButton.STEADY) landscape && host.steadyOffered() else !landscape || b == CoverButton.KEYBOARD || b == CoverButton.RECENTRE
            k.visibility = if (shown) View.VISIBLE else View.GONE
        }
        // Unreleased (panel redesign): the window keys share a dock; portrait's Keyboard stands alone, across from the Menu.
        dock.visibility = if (cover) View.GONE else View.VISIBLE
        for ((b, k) in mainKeys) (b == CoverButton.KEYBOARD && !landscape).let { alone -> k.wear(docked = !alone, round = alone) }
        curveKey.wear(docked = true)
        barSteady.visibility = if (host.steadyOffered()) View.VISIBLE else View.GONE
        for ((b, k) in coverKeys) k.visibility = if (cover && !textOpen && coverShown(b)) View.VISIBLE else View.GONE
        // 1.1.15: Lock screens' toggle on the open phone; the cover reaches it from its Menu.
        lockKey.visibility = if (cover) View.GONE else View.VISIBLE
        // 1.2.3 (issue 59): Game keys take the bottom of the screen; Keyboard and the pad stay. Done on the right cluster,
        // or the Menu, gives the window keys back.
        val keys = gameKeysShown
        val controller = controllerShown && !keys
        val game = keys || controller
        gameLeft.visibility = if (keys) View.VISIBLE else View.GONE
        gameRight.visibility = if (keys) View.VISIBLE else View.GONE
        padLeft.visibility = if (controller) View.VISIBLE else View.GONE
        padRight.visibility = if (controller) View.VISIBLE else View.GONE
        if (!keys) {
            gameLeft.releaseAll()
            gameRight.releaseAll()
        }
        if (!controller) {
            padLeft.releaseAll()
            padRight.releaseAll()
        }
        if (game) {
            for (v in listOf(bar, sideBack, sideHome, curveKey, lockKey, laserTip, dock)) v.visibility = View.GONE
            mainKeys[CoverButton.KEYBOARD]?.wear(docked = false, round = true)
            for ((b, k) in mainKeys) if (b != CoverButton.KEYBOARD) k.visibility = View.GONE
        }
        if (!cover && textOpen) showText(false)
        refreshCover()
        // 0.5.74 (Mike: the cover's Spatial Mouse pill "gets left over on the flipped open trackpad at the very top of the
        // screen"): its visibility was only set in the cover's layout pass, so opening the phone never hid it.
        refreshCoverMouse()
        refreshGesture()
        if (drawer.visibility == View.VISIBLE) buildDrawer()
        if (popup.visibility == View.VISIBLE) buildPopup()
        requestLayout()
        pad.invalidate()
    }

    private fun coverShown(b: CoverButton) = b != CoverButton.STEADY || host.steadyOffered()

    /** 0.5.17 cover screen: Move or Resize lit while it holds a window. 0.5.19: Curve too, on both screens. */
    fun refreshCover() {
        val hold = host.windowHold()
        lockKey.locked = host.windowsLockedOn()
        val stillOn = host.steadyOn()
        mainKeys[CoverButton.STEADY]?.lit = stillOn
        coverKeys[CoverButton.STEADY]?.lit = stillOn
        barSteadyLook.lit = stillOn
        curveKey.lit = hold == WindowAction.CURVE
        mainKeys[CoverButton.MOVE]?.lit = hold == WindowAction.MOVE
        mainKeys[CoverButton.RESIZE]?.lit = hold == WindowAction.RESIZE
        if (!cover) return
        coverKeys[CoverButton.MOVE]?.lit = hold == WindowAction.MOVE
        coverKeys[CoverButton.RESIZE]?.lit = hold == WindowAction.RESIZE
        coverKeys[CoverButton.CURVE]?.lit = hold == WindowAction.CURVE
    }

    /**
     * 1.2.3 (issue 55: in the launcher's Search apps "I have to tap it myself to start typing"): the keyboard is asked for
     * once the trackpad's window has focus. Opening the field makes the window focusable ([PadHost.typing]), but it
     * gains focus a moment later, and Android drops a keyboard request from a window without focus. From the cover's
     * Keyboard button the window often had focus already, so it worked there; from the glasses' search it did not.
     */
    private var keyboardOnFocus = false

    /** 0.5.17 cover screen: the text field over the top of the cover, its keyboard below; the buttons hide meanwhile. */
    fun showText(show: Boolean) {
        if (show == textOpen) return
        textBar.visibility = if (show) View.VISIBLE else View.GONE
        shortcutRow.visibility = textBar.visibility
        for ((b, k) in coverKeys) k.visibility = if (cover && !show && coverShown(b)) View.VISIBLE else View.GONE
        host.typing(show)
        val ime = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        if (show) {
            typedSoFar = ""
            textField.setText("")
            textField.requestFocus()
            keyboardOnFocus = !textField.hasWindowFocus()
            if (!keyboardOnFocus) askKeyboard()
        } else {
            keyboardOnFocus = false
            ime?.hideSoftInputFromWindow(textField.windowToken, 0)
            textField.clearFocus()
        }
        requestLayout()
    }

    /** The trackpad's window gained focus: the keyboard the open text field asked for before it had focus. */
    fun windowFocused() {
        if (!keyboardOnFocus || !textOpen) return
        keyboardOnFocus = false
        textField.requestFocus()
        askKeyboard()
    }

    /**
     * The keyboard for the open text field, asked for in two ways, and once more 300 ms later if it is not up: on the
     * open Flip 7 the Keyboard button's field came up without its keyboard, and Mike had to tap the field (18 Nov 2026).
     */
    private fun askKeyboard(retry: Boolean = true) {
        textField.post {
            if (!textOpen) return@post
            textField.requestFocus()
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(textField, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            textField.windowInsetsController?.show(android.view.WindowInsets.Type.ime())
            if (retry) textField.postDelayed({
                val up = textField.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
                if (textOpen && !up) askKeyboard(retry = false)
            }, 300)
        }
    }

    /** How much of this view the keyboard covers, from its bottom, in pixels (0 with no keyboard). */
    private fun keyboardCover(): Int {
        val insets = rootWindowInsets ?: return 0
        var ime = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
        if (ime <= 0 && insets.isVisible(android.view.WindowInsets.Type.ime())) {
            // Insets without the keyboard's size: the part of the window it hides instead.
            val r = android.graphics.Rect().also { getWindowVisibleDisplayFrame(it) }
            ime = (rootView.height - r.bottom).coerceAtLeast(0)
        }
        val at = IntArray(2).also { getLocationInWindow(it) }
        val belowView = (rootView.height - (at[1] + height)).coerceAtLeast(0)
        val cover = if (ime <= 0) 0 else (ime - belowView).coerceIn(0, height)
        // Phone test (18 Nov 2026: the field stayed at the top): what the keyboard's size was read as, on each change.
        val seen = "ime $ime visible ${insets.isVisible(android.view.WindowInsets.Type.ime())} view y ${at[1]} h $height root ${rootView.height} cover $cover"
        if (seen != lastKeyboardSeen) {
            lastKeyboardSeen = seen
            com.hayeco.flipspaces.Log.i("FlipSpaces/Trackpad", "keyboard field: $seen")
        }
        return cover
    }

    /** The gesture hint shows only while gestures are on (state 2). */
    fun refreshGesture() {
        val on = host.gestureState() == 2 && !cover
        hint.visibility = if (on) View.VISIBLE else View.GONE
        if (popup.visibility == View.VISIBLE) updateGestureButton()
    }

    // ---- placement ----

    /** The selector's words at [SELECTOR_SP], or as much smaller (to 11) as fits the capsule in [maxW]. */
    private fun fitSelector(maxW: Int) {
        val room = maxW - context.dp(16f + 12f + 20f + 20f + 7f + 3f)
        val full = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SELECTOR_SP, resources.displayMetrics)
        val wide = android.text.TextPaint(selectorLabel.paint).apply { textSize = full }.measureText(selectorLabel.text.toString())
        val size = if (wide <= room) full else (full * room / wide).coerceAtLeast(full * 11f / SELECTOR_SP)
        if (kotlin.math.abs(size - selectorLabel.textSize) > 0.5f) selectorLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        place(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            val rc = rects[c] ?: continue
            c.layout(rc[0], rc[1], rc[0] + rc[2], rc[1] + rc[3])
        }
        // 1.6.38: the guide follows the buttons where they are now (a turn to landscape moves them).
        if (guide.visibility == View.VISIBLE) guideTargets().let { t -> guide.post { guide.show(t) } }
    }

    /** 1.6.92: the left edge of the part of the screen the phone's own buttons leave free (see [place]). */
    private var ox = 0

    /** 1.6.92: the phone's own navigation buttons over this screen, in pixels (none on the cover screen or with gesture
     *  navigation, whose handle takes no taps). */
    private fun navButtons(): android.graphics.Insets =
        if (cover) android.graphics.Insets.NONE
        else rootWindowInsets?.getInsets(android.view.WindowInsets.Type.tappableElement()) ?: android.graphics.Insets.NONE

    /** 1.6.92: the last [navButtons], so the page is placed again when they change. */
    var placedNavButtons: android.graphics.Insets = android.graphics.Insets.NONE
        private set

    private fun put(v: View, x: Int, y: Int, w: Int, h: Int) {
        rects[v] = intArrayOf(x + ox, y, w, h)
        v.measure(MeasureSpec.makeMeasureSpec(w.coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h.coerceAtLeast(0), MeasureSpec.EXACTLY))
    }

    private fun wrap(v: View, maxW: Int): Pair<Int, Int> {
        v.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return v.measuredWidth to v.measuredHeight
    }

    private fun dp(v: Float) = context.dp(v)

    private fun place(fullW: Int, fullH: Int) {
        // 1.6.92 (dann1551's report, then the emulator with three-button navigation, 14 Dec 2026): the app is drawn behind
        // the phone's navigation bar (targetSdk 36), and its Back, Home and Recents buttons covered the lower part of the
        // Back, Recenter and Home bar, so taps there went to the phone. Everything is placed in the part those buttons leave
        // free: above them in portrait, beside them in landscape. Gesture navigation and the cover screen are unchanged.
        val nav = navButtons()
        placedNavButtons = nav
        ox = nav.left
        val w = (fullW - nav.left - nav.right).coerceAtLeast(0)
        val h = (fullH - nav.bottom).coerceAtLeast(0)
        val landscape = landscapeLayout
        // The selector between the Menu and Keyboard buttons in portrait, its words smaller where a language needs it.
        if (!cover && !landscape) fitSelector(w - 2 * dp(SIDE_DP + ROUND_DP + 8f)) else fitSelector(w / 2)
        val (sw, sh) = wrap(selector, w)
        var selectorBottom: Int
        if (cover) {
            // 0.5.17 cover screen: core's layout for this screen (the pad clear of the cutouts and
            // the rounded corners, the buttons 48 dp and more for one thumb), in this view's pixels.
            // While typing: the text field at the top and the pad under it, above the keyboard.
            val l = coverLayout ?: CoverLayoutMath.flip7(settings.coverControls, host.steadyOffered())
            val sx = w / context.dpf(l.widthDp)
            val sy = h / context.dpf(l.heightDp)
            fun at(v: View, rc: DpRect) = put(
                v,
                Math.round(context.dpf(rc.left) * sx), Math.round(context.dpf(rc.top) * sy),
                Math.round(context.dpf(rc.width) * sx), Math.round(context.dpf(rc.height) * sy),
            )
            pad.insetPx = 0f
            if (textOpen) {
                val m = dp(CoverLayoutMath.MARGIN)
                put(textBar, m, m, w - 2 * m, dp(52f))
                put(shortcutRow, m, m + dp(52f) + dp(6f), w - 2 * m, dp(40f))
                val top = m + dp(52f) + dp(6f) + dp(40f) + dp(CoverLayoutMath.GAP)
                put(pad, m, top, w - 2 * m, (h - top - m).coerceAtLeast(dp(48f)))
            } else {
                at(pad, l.pad)
                for ((b, rc) in l.buttons) coverKeys[b]?.let { at(it, rc) }
                // 0.5.36: the Spatial Mouse chip, centred over the top of the pad.
                refreshCoverMouse()
                // 0.5.37 (Mike: the Spatial Mouse toggle not on the trackpad but in the empty area above it, centred): the chip
                // centred in the strip between the screen's top and the pad.
                if (coverMouseChip.visibility == View.VISIBLE) {
                    val py = Math.round(context.dpf(l.pad.top) * sy)
                    val chipH = minOf(dp(36f), (py - dp(4f)).coerceAtLeast(dp(28f)))
                    // Unreleased (panel redesign): between Menu and Keyboard, whose wide key it lay over.
                    val row = listOfNotNull(l.buttons[CoverButton.MENU], l.buttons[CoverButton.KEYBOARD], l.buttons[CoverButton.STEADY].takeIf { host.steadyOffered() })
                        .filter { it.top < l.pad.top }.sortedBy { it.left }
                    val gap = row.zipWithNext { a, b -> a.right to b.left }.maxByOrNull { it.second - it.first } ?: (0f to l.widthDp)
                    val from = Math.round(context.dpf(gap.first) * sx) + dp(4f)
                    val room = Math.round(context.dpf(gap.second) * sx) - dp(4f) - from
                    val (cw, _) = wrap(coverMouseChip, room)
                    put(coverMouseChip, from + (room - cw) / 2, ((py - chipH) / 2).coerceAtLeast(0), cw, chipH)
                }
            }
            selectorBottom = dp(64f)
        } else if (landscape) {
            // Landscape: the pad with 20 and 10 margins, the drawer button 12 / 9 inside it, the
            // selector at the top right 24 in, Back and Home 70 x 54 at the bottom corners 6 in.
            val pl = dp(20f)
            val pt = dp(10f)
            put(pad, pl, pt, w - 2 * pl, h - 2 * pt)
            pad.insetPx = 0f
            put(drawerButton, pl + dp(12f), pt + dp(9f), dp(50f), dp(50f))
            val cy = pt + dp(9f) + dp(25f)
            put(selector, w - pl - dp(24f) - sw, cy - sh / 2, sw, sh)
            selectorBottom = cy + sh / 2
            // 1.1.15: the update banner between the drawer button and the selector, over the top of the pad.
            val left = pl + dp(12f) + dp(50f) + dp(16f)
            val bw = minOf(dp(440f), w - pl - dp(24f) - sw - dp(16f) - left)
            val bx = left + ((w - pl - dp(24f) - sw - dp(16f) - left) - bw) / 2
            var by = cy - dp(26f)
            if (updateBanner.visibility == View.VISIBLE) {
                put(updateBanner, bx, by, bw, dp(52f))
                by += dp(52f) + dp(8f)
            }
            // 1.6.75: the Space prompt in the same place, or under the update banner when both show.
            if (spaceBanner.visibility == View.VISIBLE) put(spaceBanner, bx, by, bw, dp(56f))
            // Unreleased (panel redesign): 14 in, clear of the pad's rounder corners.
            val inset = dp(14f)
            val ky = h - pt - inset - dp(54f)
            put(sideBack, pl + inset, ky, dp(70f), dp(54f))
            put(sideHome, w - pl - inset - dp(70f), ky, dp(70f), dp(54f))
            // 0.5.19: Curve between Back and Home, the same size, so a thumb finds it from either. 0.5.106: Keyboard on its left
            // and Recentre on its right.
            val kx = (w - dp(70f)) / 2
            put(curveKey, kx, ky, dp(70f), dp(54f))
            mainKeys[CoverButton.KEYBOARD]?.let { put(it, kx - dp(8f) - dp(70f), ky, dp(70f), dp(54f)) }
            mainKeys[CoverButton.RECENTRE]?.let { put(it, kx + dp(70f) + dp(8f), ky, dp(70f), dp(54f)) }
            // Steady mode right of Recentre, across from Lock screens.
            mainKeys[CoverButton.STEADY]?.let { put(it, kx + 2 * (dp(8f) + dp(70f)), ky, dp(70f), dp(54f)) }
            // 1.1.15: Lock screens left of Keyboard.
            put(lockKey, kx - 2 * (dp(8f) + dp(70f)), ky, dp(70f), dp(54f))
            // The dock behind them, from Lock screens to the last key showing.
            val last = if (host.steadyOffered()) 2 else 1
            val dockLeft = kx - 2 * dp(78f) - dp(5f)
            put(dock, dockLeft, ky - dp(5f), kx + last * dp(78f) + dp(70f) + dp(5f) - dockLeft, dp(64f))
            // 1.1.8 (issue 33): Spatial Mouse's recentre tip over the keys, on a landscape handheld.
            if (laserTip.visibility == View.VISIBLE) wrap(laserTip, w).let { (tw, th) -> put(laserTip, (w - tw) / 2, ky - dp(8f) - th, tw, th) }
        } else {
            // Portrait: the drawer button 7 / 48, the selector centred on it, the pad from 34 below
            // the selector to 10 above the bar, the 80 tall bar 20 from the bottom and the sides.
            // 1.1.15: the update banner at the very top; the drawer button, the selector and Keyboard move down under it.
            var down = 0
            if (updateBanner.visibility == View.VISIBLE) {
                put(updateBanner, dp(12f), dp(44f), w - dp(24f), dp(56f))
                down += dp(56f) + dp(8f)
            }
            // 1.6.75: the Space prompt under it, a little taller for its two lines; the rest moves down the same way.
            if (spaceBanner.visibility == View.VISIBLE) {
                put(spaceBanner, dp(12f), dp(44f) + down, w - dp(24f), dp(64f))
                down += dp(64f) + dp(8f)
            }
            put(drawerButton, dp(SIDE_DP), dp(48f) + down, dp(ROUND_DP), dp(ROUND_DP))
            // 0.5.19: Curve at the top right, across from the drawer button. 0.5.106: Keyboard there; Curve joins the row of
            // window keys over the bar.
            mainKeys[CoverButton.KEYBOARD]?.let { put(it, w - dp(SIDE_DP) - dp(ROUND_DP), dp(48f) + down, dp(ROUND_DP), dp(ROUND_DP)) }
            val cy = dp(48f) + dp(25f) + down
            put(selector, (w - sw) / 2, cy - sh / 2, sw, sh)
            selectorBottom = cy + sh / 2
            val barTop = h - dp(20f) - dp(80f)
            put(bar, dp(20f), barTop, w - dp(40f), dp(80f))
            // 0.5.106: Move, Resize, Further, Closer and Curve in a row over the bar, the bar's width. 1.1.15: and Lock
            // screens at the row's end. Unreleased (panel redesign): in one dock, each key 48 dp or more.
            val keyIn = dp(5f)
            val rowH = dp(58f) + 2 * keyIn
            val rowTop = barTop - dp(12f) - rowH
            val keys = mainRow.mapNotNull { mainKeys[it] } + curveKey + lockKey
            val dockW = w - 2 * dp(SIDE_DP)
            put(dock, dp(SIDE_DP), rowTop, dockW, rowH)
            val kw = (dockW - 2 * keyIn) / keys.size
            keys.forEachIndexed { i, k -> put(k, dp(SIDE_DP) + keyIn + i * kw, rowTop + keyIn, kw, rowH - 2 * keyIn) }
            val padTop = maxOf(selectorBottom, dp(48f) + dp(ROUND_DP) + down) + dp(18f)
            // 0.5.32: the Spatial Mouse's recentre tip sits between the pad and the bar.
            val tipRoom = if (laserTip.visibility == View.VISIBLE) wrap(laserTip, w).let { (tw, th) -> put(laserTip, (w - tw) / 2, rowTop - dp(8f) - th, tw, th); th + dp(14f) } else 0
            put(pad, 0, padTop, w, (rowTop - dp(12f) - tipRoom - padTop).coerceAtLeast(dp(100f)))
            pad.insetPx = dp(20f).toFloat()
        }
        val (hw, hh) = wrap(hint, w)
        // 0.5.82 (Mike: the launcher's "Search apps bar doesnt work"): on the open phone too the text field shows at the top,
        // over the selector, while typing into the Space (the cover's has its own place above).
        // 18 Nov 2026 (Mike: the field "is placed terribly and way too far up"): just above the keyboard, where the
        // eye is while typing; at the top only while the keyboard is not up.
        if (!cover && textOpen) {
            val kb = keyboardCover()
            placedKeyboardCover = kb
            // The shortcut row just above the keyboard, the field above it.
            // The keyboard's cover is measured from the bottom of the whole screen, the navigation bar included.
            val rowTop = if (kb > 0) (fullH - kb - dp(8f) - dp(44f)).coerceAtLeast(dp(72f)) else dp(72f)
            val top = if (kb > 0) rowTop - dp(8f) - dp(52f) else dp(12f)
            put(textBar, dp(20f), top, w - dp(40f), dp(52f))
            put(shortcutRow, dp(20f), rowTop, w - dp(40f), dp(44f))
        }
        if (landscape) put(hint, w - dp(23f) - dp(20f) - hw, selectorBottom + dp(35f), hw, hh) else put(hint, (w - hw) / 2, selectorBottom + dp(35f), hw, hh)
        // The mask, the scrim and the guide still cover the whole screen.
        put(mask, -ox, 0, fullW, fullH)
        put(drawerScrim, -ox, 0, fullW, fullH)
        put(guide, -ox, 0, fullW, fullH)
        // Unreleased (panel redesign): wider (it was 290 and 316), always leaving some of the trackpad to tap shut.
        val dw = minOf(w - dp(28f), dp(DRAWER_DP))
        put(drawer, 0, 0, dw, h)
        if (drawer.visibility != View.VISIBLE) drawer.translationX = -dw.toFloat()
        // Popup: 230 wide, 240 tall with the gesture button, 156 without; 30 below the selector,
        // centred in portrait and right aligned in landscape.
        val ph = if (host.gestureState() > 0) dp(240f) else dp(156f)
        val pw = dp(230f)
        val selectorRect = rects[selector] ?: intArrayOf(0, 0, 0, 0)
        val popX = if (landscape) (selectorRect[0] - ox + selectorRect[2] - pw).coerceAtLeast(0) else (w - pw) / 2
        put(popup, popX, (selectorBottom + dp(30f)).coerceAtMost((h - ph).coerceAtLeast(0)), pw, ph)
        // Dialog: 30 side margins, as tall as its content, centred.
        val dlgW = w - 2 * dp(30f)
        dialog.measure(MeasureSpec.makeMeasureSpec(dlgW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        put(dialog, dp(30f), (h - dialog.measuredHeight) / 2, dlgW, dialog.measuredHeight)
        // Usage instructions: 300 x 486, centred (smaller on a short screen).
        val iw = minOf(dp(300f), w)
        val ih = minOf(dp(486f), h)
        put(intro, (w - iw) / 2, (h - ih) / 2, iw, ih)
        // Toast: 120 above the bottom, centred.
        val (tw, th) = wrap(toast, dp(200f))
        put(toast, (w - tw) / 2, h - dp(120f) - th, tw, th)
        if (gameKeysShown || controllerShown) placeGameKeys(w, h, landscape)
        placeLock(landscape)
        put(lock, -ox, 0, fullW, fullH)
        ox = 0
    }

    /** 1.2.3 (issue 59): lets go of every held game key and controller control (the trackpad paused). */
    fun releaseGameKeys() {
        gameLeft.releaseAll()
        gameRight.releaseAll()
        padLeft.releaseAll()
        padRight.releaseAll()
    }

    /**
     * 1.2.3 (issue 59): portrait: the two clusters side by side across the bottom, the pad between the selector and them.
     * Landscape: one in each lower corner, under the thumbs of a phone held sideways, over the pad's edges. Game keys and
     * the Game controller share the place; only one of them shows.
     */
    private fun placeGameKeys(w: Int, h: Int, landscape: Boolean) {
        val m = dp(12f)
        if (landscape) {
            val cw = minOf(dp(300f), (w * 0.34f).toInt())
            val ch = minOf(dp(230f), (h * 0.62f).toInt())
            put(gameLeft, m, h - m - ch, cw, ch)
            put(gameRight, w - m - cw, h - m - ch, cw, ch)
            put(padLeft, m, h - m - ch, cw, ch)
            put(padRight, w - m - cw, h - m - ch, cw, ch)
        } else {
            val ch = minOf(dp(240f), (h * 0.36f).toInt())
            val top = h - dp(20f) - ch
            val cw = (w - 2 * m - dp(8f)) / 2
            put(gameLeft, m, top, cw, ch)
            put(gameRight, m + cw + dp(8f), top, cw, ch)
            put(padLeft, m, top, cw, ch)
            put(padRight, m + cw + dp(8f), top, cw, ch)
            val padRect = rects[pad] ?: return
            put(pad, padRect[0] - ox, padRect[1], padRect[2], (top - dp(10f) - padRect[1]).coerceAtLeast(dp(100f)))
        }
    }

    private var lockPlacedLandscape: Boolean? = null

    /** The screen-lock overlay's parts, portrait or landscape figures; set only when they change, so measuring never asks for another layout. */
    private fun placeLock(landscape: Boolean) {
        if (lockPlacedLandscape == landscape) return
        lockPlacedLandscape = landscape
        fun lp(wDp: Float, hDp: Float, bottomDp: Float) = FrameLayout.LayoutParams(if (wDp < 0) ViewGroup.LayoutParams.MATCH_PARENT else dp(wDp), dp(hDp), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(bottomDp) }
        if (landscape) {
            lockGlow.layoutParams = lp(-1f, 303f, 0f)
            lockIcon.layoutParams = lp(140f, 140f, 120f)
            lockText.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(76f) }
            lockTarget.layoutParams = lp(200f, 220f, 57f)
        } else {
            lockGlow.layoutParams = lp(-1f, 407f, 0f)
            lockIcon.layoutParams = lp(140f, 140f, 159f)
            lockText.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(125f) }
            lockTarget.layoutParams = lp(180f, 200f, 109f)
        }
    }

    // ---- the mode popup ----

    private var gestureButton: LinearLayout? = null
    private var gestureIcon: ImageView? = null
    private var gestureLabel: TextView? = null
    private var gestureLoading: TextView? = null

    private fun togglePopup() = if (popup.visibility == View.VISIBLE) closePopup() else openPopup()

    fun openPopup() {
        buildPopup()
        mask.visibility = View.VISIBLE
        popup.visibility = View.VISIBLE
        selectorTriangle.rotation = 180f
        selectorBlockedUntil = System.currentTimeMillis() + 300L
        requestLayout()
    }

    fun closePopup() {
        popup.visibility = View.GONE
        if (dialog.visibility != View.VISIBLE && intro.visibility != View.VISIBLE) mask.visibility = View.GONE
        selectorTriangle.rotation = 0f
    }

    private fun buildPopup() {
        popup.removeAllViews()
        PadMode.entries.forEachIndexed { i, m ->
            if (i > 0) popup.addView(context.divider(0f, DIVIDER_33))
            val enabled = host.modeAvailable(m)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.icon(modeIcon(m, enabled), 20f))
                addView(context.padText(m.label, 14f, if (enabled) WHITE else 0xFF666666.toInt()), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(10f) })
                if (m == settings.mode) addView(context.icon(R.drawable.ic_scroll_checked, 20f).apply { setColorFilter(Look.ACCENT_INK) })
                isEnabled = enabled
                if (enabled) pressLight(this, 0f)
                setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    tick(this)
                    closePopup()
                    host.modeChosen(m)
                }
            }
            popup.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(46f)).apply { if (i == 0) topMargin = context.dp(8f) })
        }
        gestureButton = null
        if (host.gestureState() > 0) {
            val icon = context.icon(R.drawable.ic_gesture_off, 30f)
            val label = context.padText(context.getString(R.string.pad_hand_tracking_off), 14f, 0xE6FFFFFF.toInt())
            val loading = context.padText("• • •", 14f, 0xFF888888.toInt())
            val b = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(icon)
                addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(8f) })
                addView(loading)
                setOnClickListener { host.gestureClicked() }
            }
            popup.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(50f)).apply { topMargin = context.dp(22f) })
            gestureButton = b
            gestureIcon = icon
            gestureLabel = label
            gestureLoading = loading
            shownGestureState = -1
            updateGestureButton()
        }
    }

    private var shownGestureState = -1

    /** States 1 off, 2 on, 3 loading (three dots, icon and text hidden); redrawn only when it changes. */
    private fun updateGestureButton() {
        val b = gestureButton ?: return
        val state = host.gestureState()
        if (state == shownGestureState) return
        shownGestureState = state
        when (state) {
            2 -> {
                b.setBackgroundResource(R.drawable.bg_gesture_on)
                gestureIcon?.setImageResource(R.drawable.ic_gesture_on)
                gestureLabel?.text = context.getString(R.string.pad_hand_tracking_on)
                gestureLabel?.setTextColor(DARK_TEXT)
                gestureIcon?.visibility = View.VISIBLE
                gestureLabel?.visibility = View.VISIBLE
                gestureLoading?.visibility = View.GONE
            }
            3 -> {
                b.setBackgroundResource(R.drawable.bg_gesture_off)
                gestureIcon?.visibility = View.GONE
                gestureLabel?.visibility = View.GONE
                gestureLoading?.visibility = View.VISIBLE
            }
            else -> {
                b.setBackgroundResource(R.drawable.bg_gesture_off)
                gestureIcon?.setImageResource(R.drawable.ic_gesture_off)
                gestureLabel?.text = context.getString(R.string.pad_hand_tracking_off)
                gestureLabel?.setTextColor(0xE6FFFFFF.toInt())
                gestureIcon?.visibility = View.VISIBLE
                gestureLabel?.visibility = View.VISIBLE
                gestureLoading?.visibility = View.GONE
            }
        }
    }

    // ---- the drawer ----

    private var speedSlider: SpeedSlider? = null

    /** 0.5.37: the Menu's speed slider follows a change made on the glasses' Control Center. */
    fun refreshSpeed(speed: Int) {
        speedSlider?.let {
            it.progress = speed
            it.invalidate()
        }
    }

    /**
     * 0.5.105 (Mike: from Settings' Trackpad row the Menu "should auto scroll down to the trackpad section since its confusing
     * when its not showing that"): [atTrackpad] scrolls it to the Trackpad heading as it slides in.
     */
    fun openDrawer(atTrackpad: Boolean = false) {
        closePopup()
        // 1.2.6: Trackpad and controls starts closed; from Settings' Trackpad row it opens.
        if (atTrackpad) setSectionOpen(TrackpadMenu.Section.TRACKPAD, true)
        buildDrawer()
        drawer.visibility = View.VISIBLE
        drawerScrim.visibility = View.VISIBLE
        requestLayout()
        drawer.post {
            drawer.translationX = -drawer.width.toFloat()
            drawer.animate().translationX(0f).setDuration(DRAWER_MS).setInterpolator(DRAWER_EASE).start()
            arrive()
            drawerScrim.animate().alpha(1f).setDuration(DRAWER_MS).start()
            trackpadHeading?.takeIf { atTrackpad }?.let { h ->
                drawer.post { drawer.smoothScrollTo(0, (h.top - context.dp(24f)).coerceAtLeast(0)) }
            }
        }
    }

    /** Unreleased (panel redesign): the Menu's parts follow the sheet in, each a moment after the one above. */
    private fun arrive() {
        for (i in 0 until minOf(drawerBody.childCount, ARRIVE_PARTS)) {
            val v = drawerBody.getChildAt(i)
            v.translationX = -context.dpf(28f)
            v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setStartDelay(40L + 28L * i).setDuration(300L).setInterpolator(DRAWER_EASE).start()
        }
    }

    /** 0.5.105: the Menu's Trackpad heading, for [openDrawer]'s scroll. */
    private var trackpadHeading: View? = null

    fun closeDrawer() {
        drawer.animate().translationX(-drawer.width.toFloat()).setDuration(DRAWER_MS).withEndAction {
            drawer.visibility = View.GONE
            drawerScrim.visibility = View.GONE
        }.start()
        drawerScrim.animate().alpha(0f).setDuration(DRAWER_MS).start()
    }

    val drawerOpen: Boolean get() = drawer.visibility == View.VISIBLE

    /** 0.5.58: the open Menu built again (a result that came in after its tap, such as the frame clock's give back). */
    fun refreshDrawer() {
        if (drawerOpen) buildDrawer()
    }

    /**
     * Unreleased (John Davis: no Text size in the Menu after clicking a window): the Menu was built once as it opened, so
     * a window focused while it was open (a hand pinch, the gaze, a mouse, the Space starting again) never showed in This
     * window. The trackpad asks every tick; the open Menu is built again when the focused window, its text size, its Side
     * by side 3D or the window count changed since. 1.2.7: and when the Text size keys go off or come back on.
     */
    fun refreshDrawerForFocus() {
        if (drawerOpen && focusInputs() != builtFor) buildDrawer()
    }

    /** What the open Menu's This window and Arrange were built from ([refreshDrawerForFocus]). */
    private var builtFor: Any? = null

    private fun focusInputs(): Any = listOf(host.focusedTextSize(), host.focusedAi3d(), host.focusedSideBySide(), host.focusedSwipeScroll(), host.windowCount(), host.textSizeBusy(), host.steadyOn())

    /**
     * 1.2.6 (Mike: the Menu "has become congested and feels like too much"): built from [TrackpadMenu], which picks the
     * rows and their order; this only draws them. The wordmark, the Ko-fi pill and the update row, then the quick tiles,
     * This window, the Space, three sections that start closed, and Exit. docs/design/menu-reorganization.md.
     */
    private fun buildDrawer() {
        val c = context
        builtFor = focusInputs()
        drawerBody.removeAllViews()
        trackpadHeading = null
        // 1.1.6 (issue 26: "there's no Developer settings"): the Developer card has its own switch in Help and more; the
        // wordmark's hidden long press (0.5.30) is gone.
        // Unreleased (Anton Kravchenko, in Russian): 48 dp or more, never just that: a status of two lines was sliced off.
        drawerBody.addView(menuHeader().apply { minimumHeight = c.dp(48f) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(if (cover) 20f else 46f) })
        // 1.1.15 (Mike: the Ko-fi link at the very top of the Menu): one slim pill, then the update row when there is one.
        // Never in the Play build.
        val top = com.hayeco.flipspaces.core.Support.menuTop(BuildConfig.PLAY_BUILD, updateVersion)
        val koFi = com.hayeco.flipspaces.core.Support.MenuTop.KO_FI in top
        if (koFi) drawerBody.addView(supportPill(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(48f)).apply { topMargin = c.dp(18f) })
        var gap = if (koFi) 12f else 18f
        // Unreleased (Mike, 12 Dec 2026): a copy from GitHub is told Pocket XR is on Google Play, under the Ko-fi pill and
        // over the update row. Never in the Play build. It replaces 1.6.68's closed-test card.
        if (com.hayeco.flipspaces.core.PlayMove.shows(BuildConfig.PLAY_BUILD, padPrefs.playMove, System.currentTimeMillis())) {
            drawerBody.addView(playMoveCard(), cardParams(gap))
            gap = 12f
        }
        // 1.1.15: a newer Pocket XR, in a card of its own until Later.
        updateVersion?.takeIf { com.hayeco.flipspaces.core.Support.MenuTop.UPDATE in top }?.let { v ->
            val update = card()
            update.addView(row(R.drawable.ic_settings_sliders, com.hayeco.flipspaces.core.UpdateCheck.bannerLine(v), subtitle = c.getString(R.string.pad_tap_to_download)) {
                closeDrawer()
                onUpdate?.invoke()
            }.apply { tag = MENU_UPDATE })
            drawerBody.addView(update, cardParams(gap))
            gap = 12f
        }
        val state = menuState()
        for ((section, items) in TrackpadMenu.sections(state)) {
            when (section) {
                TrackpadMenu.Section.QUICK -> {
                    val (main, rest) = items.partition { it in TrackpadMenu.MAIN }
                    if (main.isNotEmpty()) {
                        drawerBody.addView(mainTiles(main), cardParams(gap))
                        gap = 16f
                    }
                    if (rest.isNotEmpty()) drawerBody.addView(quickTiles(rest), cardParams(gap))
                }
                TrackpadMenu.Section.END -> {
                    // 1.1.10 (a tester: "an exit app button would be nice, as it stays active in the notification bar"): the
                    // Menu's last row quits Pocket XR. The tutorial's last page says it is here (IntroPages.EXIT_NOTE).
                    val exit = card()
                    exit.addView(row(R.drawable.ic_close, com.hayeco.flipspaces.core.pointer.IntroPages.EXIT_LABEL) {
                        closeDrawer()
                        host.exitApp()
                    })
                    drawerBody.addView(exit, cardParams(12f).apply { bottomMargin = c.dp(30f) })
                }
                else -> {
                    val open = !section.collapsible || sectionOpen(section)
                    val header = sectionHeader(section, open)
                    if (section == TrackpadMenu.Section.TRACKPAD) trackpadHeading = header
                    drawerBody.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(if (open) SECTION_GAP - 6f else 12f) })
                    if (open) addSection(items, state)
                }
            }
            gap = SECTION_GAP
        }
    }

    /**
     * Unreleased (panel redesign; it was the wordmark alone): the app's icon and name, and how things stand under it: the
     * Space open and its windows, the glasses connected and waiting, or the glasses to plug in.
     */
    private fun menuHeader(): View {
        val c = context
        val active = host.spaceActive()
        val connected = host.glassesConnected()
        val open = c.getString(R.string.pad_space_open)
        val n = host.windowCount()
        val status = when {
            active && n > 0 -> resources.getQuantityString(R.plurals.pad_preset_windows_apps, n, n, open)
            active -> open
            connected -> c.getString(R.string.find_space_ready)
            else -> c.getString(R.string.find_plug_in)
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_launcher) }, LinearLayout.LayoutParams(c.dp(44f), c.dp(44f)))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(c.padText("Pocket XR", 19f, WHITE, bold = true))
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(c).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(if (active) Look.PALM else if (connected) Look.ACCENT else Look.INK_3)
                        }
                    }, LinearLayout.LayoutParams(c.dp(7f), c.dp(7f)))
                    addView(c.padText(status, 12f, TEXT_B3),
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(7f) })
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(5f) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = c.dp(13f) })
        }
    }

    /** 1.2.6: what [TrackpadMenu] needs to know, asked of the host each time the Menu is built. */
    private fun menuState(): TrackpadMenu.State {
        val sideBySide = host.focusedSideBySide()
        val air = host.airDisplayOffered()
        return TrackpadMenu.State(
            cover = cover,
            spaceActive = host.spaceActive(),
            phoneLocked = host.phoneLocked(),
            steadyOffered = host.steadyOffered(),
            gameKeysOn = host.gameKeysOn(),
            recording = host.recordingGlasses(),
            controllerMode = host.controllerMode(),
            textSizeShown = host.focusedTextSize() != null,
            shapeShown = host.focusedShape() != null,
            ai3dShown = host.focusedAi3d() != null,
            sideBySideShown = sideBySide != null,
            sideBySideOn = sideBySide?.second == true,
            swipeScrollShown = host.focusedSwipeScroll() != null,
            windowCount = host.windowCount(),
            glassesKnown = host.glassesCheckAvailable(),
            airOffered = air,
            airOn = air && host.airDisplayOn(),
            xbxShown = host.xbxDisplayShown(),
            directionApplies = com.hayeco.flipspaces.core.pointer.TrackpadSettings.directionApplies(settings.mode),
            developerShown = developerShown,
            glassesConnected = host.glassesConnected(),
            playBuild = BuildConfig.PLAY_BUILD,
        )
    }

    /** 1.2.6: whether a collapsible section is open, kept with the trackpad's preferences under the section's own key. */
    private fun sectionOpen(section: TrackpadMenu.Section): Boolean =
        context.getSharedPreferences("trackpad", Context.MODE_PRIVATE).getBoolean(section.key, section.opensByDefault)

    private fun setSectionOpen(section: TrackpadMenu.Section, open: Boolean) =
        context.getSharedPreferences("trackpad", Context.MODE_PRIVATE).edit().putBoolean(section.key, open).apply()

    /**
     * 1.2.6: a section's heading, 48 tall at least: the 14 sp title, and while closed a quieter line of what is inside.
     * A collapsible one has a chevron (down closed, up open) and opens or closes on a tap.
     */
    private fun sectionHeader(section: TrackpadMenu.Section, open: Boolean): View {
        val c = context
        // Unreleased (panel redesign): closed, a section is a card of its own; open, a plain heading over its cards.
        val closed = section.collapsible && !open
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(if (closed) 66f else 48f)
            if (closed) {
                background = GlassDrawable(c, Fill.CARD, CARD_RADIUS_DP)
                setPadding(c.dp(14f), c.dp(11f), c.dp(16f), c.dp(11f))
                sectionIcon(section)?.let { addView(well(it)) }
            } else {
                setPadding(c.dp(6f), c.dp(6f), c.dp(16f), c.dp(6f))
            }
            val text = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(c.padText(section.title.orEmpty(), if (closed) 15f else 16f, WHITE, bold = true))
                if (closed) {
                    addView(c.padText(section.summary, 12f, TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(3f) })
                }
            }
            addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (closed) marginStart = c.dp(12f) })
            tag = "menu:section:${section.name.lowercase()}"
            if (section.collapsible) {
                addView(ImageView(c).apply {
                    setImageResource(R.drawable.ic_right_arrow)
                    rotation = if (open) -90f else 90f
                    alpha = 0.7f
                }, LinearLayout.LayoutParams(c.dp(20f), c.dp(20f)))
                contentDescription = c.getString(if (open) R.string.pad_section_open else R.string.pad_section_closed, section.title.orEmpty())
                for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.Button::class.java.name
                    }
                }
                pressLight(this, if (closed) CARD_RADIUS_DP else 14f)
                setOnClickListener {
                    tick(this)
                    setSectionOpen(section, !open)
                    buildDrawer()
                }
            }
        }
    }

    private fun sectionIcon(section: TrackpadMenu.Section): Int? = when (section) {
        TrackpadMenu.Section.SPACE -> R.drawable.ic_open_space
        TrackpadMenu.Section.TRACKPAD -> R.drawable.ic_cursor_speed
        TrackpadMenu.Section.WINDOWS_GLASSES -> R.drawable.ic_cover_view
        TrackpadMenu.Section.HELP -> R.drawable.ic_usage_intro
        else -> null
    }

    /** Unreleased (panel redesign): a row's icon in the accent's ink on a faint rounded square of it, 36 dp. */
    private fun well(iconRes: Int): View = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = context.dpf(11f)
            setColor(Look.alpha(Look.ACCENT, 0.15f))
        }
        addView(ImageView(context).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setColorFilter(Look.ACCENT_INK)
        }, FrameLayout.LayoutParams(context.dp(20f), context.dp(20f), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(context.dp(36f), context.dp(36f))
    }

    /**
     * 1.2.6: a section's rows in cards, a hairline between rows. An item with a [subheading] (Arrange, Window presets,
     * Game controller, Glasses, Developer) starts a card of its own under a quiet 12 sp line.
     */
    private fun addSection(items: List<TrackpadMenu.Item>, state: TrackpadMenu.State) {
        val c = context
        var card: LinearLayout? = null
        for (item in items) {
            val sub = subheading(item, state)
            if (card == null || sub != null) {
                if (sub != null) {
                    drawerBody.addView(c.padText(sub, 12f, TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = c.dp(if (card == null) 4f else 16f)
                        marginStart = c.dp(4f)
                    })
                }
                card = card()
                drawerBody.addView(card, cardParams(if (sub != null) 8f else 2f))
            }
            for (v in itemViews(item, state)) {
                if (card.childCount > 0) card.addView(c.divider(CARD_PAD_DP))
                card.addView(v)
            }
        }
    }

    /** 1.2.6: the small line over the items that start their own card, or null. */
    private fun subheading(item: TrackpadMenu.Item, state: TrackpadMenu.State): String? = when (item) {
        TrackpadMenu.Item.ARRANGE -> resources.getQuantityString(R.plurals.pad_arrange_windows, state.windowCount, state.windowCount)
        TrackpadMenu.Item.PRESETS -> context.getString(R.string.pad_window_presets)
        TrackpadMenu.Item.GAME_CONTROLLER -> context.getString(R.string.pad_games)
        TrackpadMenu.Item.GLASSES_CHECK -> context.getString(R.string.pad_glasses)
        TrackpadMenu.Item.DEVELOPER_CARD -> context.getString(R.string.pad_developer)
        else -> null
    }

    /** 1.2.6: the rows that draw [item] below the quick tiles, top down. Each keeps its label, stored key and action. */
    private fun itemViews(item: TrackpadMenu.Item, state: TrackpadMenu.State): List<View> {
        val c = context
        return when (item) {
            MenuItem.OPEN_SPACE, MenuItem.STEADY, MenuItem.POCKET_MODE, MenuItem.GAME_KEYS, MenuItem.CONTROL_CENTER, MenuItem.RECORD, MenuItem.UNLOCK, MenuItem.WALLPAPER, MenuItem.PHONE_HOME, MenuItem.SETTINGS, MenuItem.EXIT -> emptyList()
            // 1.2.3 (issue 57): the focused window's text size, remembered for its app.
            MenuItem.SHAPE -> host.focusedShape()?.let { (label, aspect) ->
                val presets = com.hayeco.flipspaces.core.spatial.WindowShape.Preset.entries
                val now = com.hayeco.flipspaces.core.spatial.WindowShape.current(aspect)
                listOf(segmented(R.drawable.ic_cover_resize, c.getString(R.string.pad_shape_of, label), presets.map { it.label to it.small }, presets.indexOf(now)) { i ->
                    host.shapeChosen(presets[i].ratio)
                    postDelayed({ buildDrawer() }, SHAPE_REFRESH_MS)
                })
            }.orEmpty()
            MenuItem.TEXT_SIZE -> host.focusedTextSize()?.let { (label, percent) -> listOf(textSizeRow(label, percent, host.textSizeBusy()).apply { tag = MENU_TEXT_SIZE }) }.orEmpty()
            MenuItem.AI_3D -> host.focusedAi3d()?.let { (label, on) ->
                listOf(row(R.drawable.ic_cover_view, c.getString(R.string.pad_ai_3d_in, label), tick = on, subtitle = c.getString(R.string.pad_ai_3d_subtitle)) {
                    closeDrawer()
                    host.ai3dChosen(!on)
                })
            }.orEmpty()
            // 1.2.3 (issue 58): Side by side 3D for the focused window's app.
            MenuItem.SIDE_BY_SIDE -> host.focusedSideBySide()?.let { (label, on) ->
                listOf(row(R.drawable.ic_cover_view, c.getString(R.string.pad_side_by_side_in, label), tick = on, subtitle = c.getString(R.string.pad_side_by_side_subtitle)) {
                    closeDrawer()
                    host.sideBySideChosen(!on)
                }.apply { tag = MENU_SIDE_BY_SIDE })
            }.orEmpty()
            // Unreleased (discussion 303): half or full side by side, while the window shows Side by side 3D.
            MenuItem.SIDE_BY_SIDE_FORMAT -> {
                val full = host.focusedSideBySideFull()
                listOf(row(R.drawable.ic_cover_view, c.getString(R.string.pad_side_by_side_full), tick = full, subtitle = c.getString(R.string.pad_side_by_side_full_subtitle)) {
                    host.sideBySideFormatChosen(!full)
                    postDelayed({ buildDrawer() }, SHAPE_REFRESH_MS)
                })
            }
            // 1.6.0 (issue 119): Scroll by swiping for the focused window's app.
            MenuItem.SWIPE_SCROLL -> host.focusedSwipeScroll()?.let { (label, on) ->
                listOf(row(R.drawable.ic_scroll_right, c.getString(R.string.pad_swipe_scroll_in, label), tick = on, subtitle = c.getString(R.string.pad_swipe_scroll_subtitle)) {
                    host.swipeScrollChosen(!on)
                    postDelayed({ buildDrawer() }, SHAPE_REFRESH_MS)
                }.apply { tag = MENU_SWIPE_SCROLL })
            }.orEmpty()
            // 1.2.3 (issue 58): 2D while moving, offered while the window shows Side by side 3D; off by default.
            MenuItem.SIDE_BY_SIDE_FLAT -> {
                val flat = host.sideBySideFlatOn()
                listOf(row(R.drawable.ic_cover_view, com.hayeco.flipspaces.core.spatial.SideBySideMotion.MENU_ROW, tick = flat, subtitle = com.hayeco.flipspaces.core.spatial.SideBySideMotion.MENU_SUBTITLE) {
                    host.sideBySideFlatChosen(!flat)
                    buildDrawer()
                })
            }
            // The tracking mode is in the glasses' Control panel too. 1.2.6: the modes side by side; Space locked (6DoF),
            // which no glasses have yet, is left out rather than greyed.
            MenuItem.SPACE_TRACKING -> {
                val modes = FollowMode.entries.filter { it.available }
                val now = host.currentFollow()
                listOf(segmented(R.drawable.ic_follow_mode, c.getString(R.string.pad_tracking), modes.map { it.label to it.dof }, modes.indexOf(now)) { i ->
                    host.followChosen(modes[i])
                    buildDrawer()
                })
            }
            // 1.1.15 (John Davis: a "lock screens" option): Lock screens, also the Lock button by the window keys.
            MenuItem.LOCK_SCREENS -> {
                val lockedOn = host.windowsLockedOn()
                listOf(row(R.drawable.ic_cover_lock, com.hayeco.flipspaces.core.spatial.WindowLock.LABEL, tick = lockedOn, subtitle = com.hayeco.flipspaces.core.spatial.WindowLock.SUBTITLE) {
                    host.windowsLockedChosen(!lockedOn)
                    refreshCover()
                    buildDrawer()
                }.apply { tag = LockKey.MENU_TAG })
            }
            // 1.4.6 (John Davis): Head scroll, with where it works under it.
            MenuItem.HEAD_SCROLL -> {
                val on = host.headScrollOn()
                listOf(row(R.drawable.ic_scroll_right, c.getString(R.string.pad_head_scroll), tick = on, subtitle = c.getString(R.string.pad_head_scroll_subtitle)) {
                    host.headScrollChosen(!on)
                    buildDrawer()
                })
            }
            // Unreleased (John Davis: "accessible via a toggle ( traditional or AR keyboard )").
            MenuItem.SPATIAL_KEYBOARD -> {
                val on = host.spatialKeyboardOn()
                listOf(row(R.drawable.ic_cover_keyboard, com.hayeco.flipspaces.core.spatial.SpaceKeyboard.LABEL, tick = on, subtitle = com.hayeco.flipspaces.core.spatial.SpaceKeyboard.SUBTITLE) {
                    host.spatialKeyboardChosen(!on)
                    buildDrawer()
                })
            }
            // 0.5.32 (Mike: more premade Arrange Windows layouts, knowing how many windows are open): the layouts that fit.
            MenuItem.ARRANGE -> listOf(arrangeTiles(com.hayeco.flipspaces.core.spatial.ArrangeLayouts.forCount(state.windowCount)))
            // 0.5.88 (Mike: "a simple way to do this with trackpad and spatial mouse cursor dot"): every window held together.
            MenuItem.ADJUST_ALL -> listOf(row(R.drawable.ic_arrange, c.getString(R.string.pad_adjust_all_windows)) {
                closeDrawer()
                host.arrange(ArrangeKind.ADJUST_ALL)
            })
            // 0.5.37 (Mike: save preset app windows, reopened exactly as they were). 1.2.6: Save shows while windows are open.
            MenuItem.PRESETS -> {
                val out = ArrayList<View>()
                val presets = host.presets()
                presets.forEach { p ->
                    out += PresetRow(c, p, onOpen = {
                        closeDrawer()
                        host.openPreset(p)
                    }, onDelete = {
                        host.deletePreset(p)
                        buildDrawer()
                    }, onRename = {
                        host.renamePreset(p) { buildDrawer() }
                    })
                }
                if (presets.isEmpty()) {
                    out += c.padText(
                        if (state.windowCount > 0) c.getString(R.string.pad_presets_empty_with_windows)
                        else c.getString(R.string.pad_presets_empty_no_windows),
                        12f, TEXT_99,
                    ).apply { setPadding(c.dp(20f), c.dp(14f), c.dp(20f), c.dp(14f)) }
                }
                if (state.windowCount > 0) out += row(R.drawable.ic_arrange, c.getString(R.string.pad_save_preset)) {
                    host.savePreset()
                    buildDrawer()
                }
                // 1.4.5 (a Reddit user: do layouts carry over to the Steam Deck?): the presets as a file both apps read.
                if (presets.isNotEmpty()) out += row(R.drawable.ic_arrange, c.getString(R.string.pad_share_layouts), subtitle = c.getString(R.string.pad_share_layouts_subtitle)) {
                    closeDrawer()
                    host.shareLayouts()
                }
                out += row(R.drawable.ic_arrange, c.getString(R.string.pad_import_layouts), subtitle = c.getString(R.string.pad_import_layouts_subtitle)) {
                    closeDrawer()
                    host.importLayouts()
                }
                out
            }
            MenuItem.CURSOR_SPEED -> {
                val speed = speedRow(c.getString(R.string.pad_cursor_speed), settings.cursorSpeed) { host.speedChanged(it) }
                speedSlider = (speed as ViewGroup).getChildAt(1) as SpeedSlider
                listOf(speed)
            }
            // 0.5.83 (Mike: "two finger scroll and trackpad scroll speed should be adjustable in settings").
            MenuItem.SCROLL_SPEED -> listOf(speedRow(c.getString(R.string.pad_scroll_speed), settings.scrollSpeed) { host.scrollSpeedChanged(it) })
            MenuItem.STRIP_SPEED -> listOf(speedRow(c.getString(R.string.pad_strip_speed), settings.stripSpeed) { host.stripSpeedChanged(it) })
            // 1.1.10 (issue 35): one finger scrolls on Spatial Mouse, on by default.
            MenuItem.ONE_FINGER_SCROLL -> {
                val oneFinger = settings.oneFingerScroll
                listOf(row(R.drawable.ic_scroll_right, c.getString(R.string.pad_one_finger_scroll), tick = oneFinger) {
                    host.oneFingerScrollChosen(!oneFinger)
                    buildDrawer()
                })
            }
            // 0.5.21: the thin scroll strip's side on the main screen.
            MenuItem.STRIP_SIDE -> listOf(choice(
                c.getString(R.string.pad_scroll_strip),
                listOf(Triple(R.drawable.ic_scroll_left, c.getString(R.string.pad_left_side), settings.stripSide == StripSide.LEFT), Triple(R.drawable.ic_scroll_right, c.getString(R.string.pad_right_side), settings.stripSide == StripSide.RIGHT)),
                24f, 41f,
            ) { i -> host.stripChosen(if (i == 0) StripSide.LEFT else StripSide.RIGHT) })
            // 0.5.17 cover screen: which side the window buttons are on, for the thumb in use.
            MenuItem.COVER_BUTTONS_SIDE -> listOf(choice(
                c.getString(R.string.pad_cover_buttons_side),
                listOf(Triple(R.drawable.ic_scroll_left, c.getString(R.string.pad_left_side), settings.coverControls == StripSide.LEFT), Triple(R.drawable.ic_scroll_right, c.getString(R.string.pad_right_side), settings.coverControls == StripSide.RIGHT)),
                24f, 41f,
            ) { i -> host.coverControlsChosen(if (i == 0) StripSide.LEFT else StripSide.RIGHT) })
            // 0.5.41: on the cover the strip is opposite the window buttons, so choosing its side moves the buttons.
            MenuItem.COVER_STRIP_SIDE -> {
                val stripNow = com.hayeco.flipspaces.core.pointer.ScrollStrip.coverSide(settings.coverControls)
                listOf(choice(
                    c.getString(R.string.pad_cover_strip_side),
                    listOf(Triple(R.drawable.ic_scroll_left, c.getString(R.string.pad_left_side), stripNow == StripSide.LEFT), Triple(R.drawable.ic_scroll_right, c.getString(R.string.pad_right_side), stripNow == StripSide.RIGHT)),
                    24f, 41f,
                ) { i -> host.coverControlsChosen(if (i == 0) StripSide.RIGHT else StripSide.LEFT) })
            }
            // 1.2.3 (issue 56): only on the Horizontal Trackpad, the one page it turns.
            MenuItem.SIDEWAYS_DIRECTION -> listOf(choice(
                c.getString(R.string.pad_sideways_direction),
                listOf(Triple(R.drawable.svg_orientation_default, c.getString(R.string.pad_direction_default), settings.direction == PadDirection.DEFAULT), Triple(R.drawable.svg_orientation_flip, c.getString(R.string.pad_direction_inverted), settings.direction == PadDirection.INVERTED)),
                60f, 60f,
            ) { i -> host.directionChosen(if (i == 0) PadDirection.DEFAULT else PadDirection.INVERTED) })
            // 0.5.37 (Mike: the Cursor follows head toggle in the Menu, not on the trackpad).
            MenuItem.CURSOR_FOLLOWS_HEAD -> {
                val follows = host.cursorFollowsHeadOn()
                listOf(row(R.drawable.ic_cursor_speed, c.getString(R.string.pad_cursor_follows_head), tick = follows) {
                    host.cursorFollowsHeadChosen(!follows)
                    buildDrawer()
                })
            }
            // 0.5.51 (Mike: the cover screen never goes dark): off lets the phone's screen sleep while the glasses are used.
            MenuItem.KEEPS_SCREEN_ON -> {
                val keeps = host.keepsScreenOnOn()
                listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_keeps_screen_on), tick = keeps) {
                    host.keepsScreenOnChosen(!keeps)
                    buildDrawer()
                })
            }
            // 1.2.3 (issue 59): the Game controller, cycling Off, Gamepad and Touch.
            MenuItem.GAME_CONTROLLER -> {
                val mode = host.controllerMode()
                val sub = when (mode) {
                    com.hayeco.flipspaces.core.pointer.GameControllerMode.OFF -> com.hayeco.flipspaces.core.pointer.GameControllerMode.OFF_SUBTITLE
                    com.hayeco.flipspaces.core.pointer.GameControllerMode.GAMEPAD -> com.hayeco.flipspaces.core.pointer.GameControllerMode.GAMEPAD_SUBTITLE
                    com.hayeco.flipspaces.core.pointer.GameControllerMode.TOUCH -> com.hayeco.flipspaces.core.pointer.GameControllerMode.TOUCH_SUBTITLE
                }
                listOf(row(R.drawable.ic_cover_keyboard, c.getString(R.string.pad_label_value, com.hayeco.flipspaces.core.pointer.GameControllerMode.MENU_ROW, mode.label), subtitle = c.getString(R.string.pad_controller_subtitle, sub, mode.next().label)) {
                    closeDrawer()
                    host.controllerModeChosen(mode.next())
                })
            }
            // 1.2.3 (issue 59): in Touch, its spots.
            MenuItem.TOUCH_SPOTS -> {
                val setting = host.touchSpotSetting()
                listOf(row(R.drawable.ic_cover_keyboard, c.getString(R.string.pad_set_touch_spots), tick = setting, subtitle = c.getString(R.string.pad_set_touch_spots_subtitle)) {
                    closeDrawer()
                    host.touchSpotSettingChosen(!setting)
                })
            }
            MenuItem.CLEAR_TOUCH_SPOTS -> listOf(row(R.drawable.ic_cover_keyboard, c.getString(R.string.pad_clear_touch_spots)) {
                closeDrawer()
                host.clearTouchSpots()
            })
            // 0.5.37 (Mike: a setting for window snapping; the "Open a new instance" switch in the Menu).
            MenuItem.SNAP_WINDOWS -> {
                val snapOn = host.snapWindowsOn()
                listOf(row(R.drawable.ic_arrange, c.getString(R.string.pad_snap_windows), tick = snapOn) {
                    host.snapWindowsChosen(!snapOn)
                    buildDrawer()
                })
            }
            MenuItem.NEW_INSTANCE -> {
                val newOn = host.newInstanceOn()
                listOf(row(R.drawable.ic_arrange, com.hayeco.flipspaces.core.spatial.NewInstanceSwitch.LABEL, tick = newOn, subtitle = com.hayeco.flipspaces.core.spatial.NewInstanceSwitch.SUBTITLE) {
                    host.newInstanceChosen(!newOn)
                    buildDrawer()
                })
            }
            // 0.5.36 (Mike: one slider instead of four curve choices): the curve new windows open with, 0 to 100 % of the
            // strongest ([com.hayeco.flipspaces.core.spatial.PanelCurve.MAX]).
            // 1.6.61 (issue 12): and their size and distance, saved, so each new window need not be resized.
            MenuItem.NEW_WINDOWS_CURVE -> listOf(curveRow(), newSizeRow(), newDistanceRow())
            MenuItem.IMMERSIVE_FLAT -> {
                val flat = host.immersiveFlatOn()
                listOf(row(R.drawable.ic_cover_view, c.getString(R.string.pad_immersive_flat), tick = flat, subtitle = c.getString(R.string.pad_immersive_flat_subtitle)) {
                    host.immersiveFlatChosen(!flat)
                    buildDrawer()
                })
            }
            // 1.1.9 (issue 31), 1.1.16 (issue 12): the glasses' own settings the Space needs, with the head turn check.
            MenuItem.GLASSES_CHECK -> listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_glasses_check_row), subtitle = c.getString(R.string.pad_glasses_check_subtitle)) {
                closeDrawer()
                host.openGlassesCheck()
            }.apply { tag = MENU_GLASSES_CHECK })
            // Unreleased (the Beam Pro tester: the Beam Pro's own Air Casting stopped while Pocket XR was installed): off,
            // Pocket XR stays closed when the glasses are plugged in and its ready notification goes.
            MenuItem.OPEN_ON_PLUG_IN -> {
                val on = host.openOnPlugInOn()
                listOf(row(R.drawable.ic_cover_view, com.hayeco.flipspaces.core.OpenOnPlugIn.LABEL, tick = on, subtitle = com.hayeco.flipspaces.core.OpenOnPlugIn.SUBTITLE) {
                    host.openOnPlugInChosen(!on)
                    buildDrawer()
                })
            }
            // 1.2.3 (issue 54): an Air's display mode, behind a switch that is off by default (untested on Air glasses).
            MenuItem.AIR_DISPLAY -> {
                val on = host.airDisplayOn()
                listOf(row(R.drawable.ic_cover_view, com.hayeco.flipspaces.core.spatial.AirDisplayMode.SWITCH_ROW, tick = on, subtitle = com.hayeco.flipspaces.core.spatial.AirDisplayMode.SWITCH_SUBTITLE) {
                    host.airDisplayChosen(!on)
                    buildDrawer()
                })
            }
            MenuItem.AIR_DISPLAY_MODE -> listOf(row(R.drawable.ic_cover_view, c.getString(R.string.pad_glasses_display, host.airDisplayLine()), subtitle = host.airDisplayAction()) {
                closeDrawer()
                host.airDisplaySwitch()
            })
            MenuItem.TOUR -> listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.tour_row), subtitle = c.getString(R.string.tour_row_detail)) {
                closeDrawer()
                host.openTour()
            }.apply { tag = MENU_TOUR }, row(R.drawable.ic_whats_new, c.getString(R.string.whats_new_row), subtitle = c.getString(R.string.whats_new_row_detail)) {
                closeDrawer()
                host.openWhatsNew()
            }.apply { tag = MENU_WHATS_NEW })
            MenuItem.HOW_TO -> listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_how_to_use)) {
                closeDrawer()
                showIntro(host.introPages())
            })
            // Unreleased (Mike, 12 Dec 2026): the Play build's Rate row opens Pocket XR's Play page, never Play's in-app sheet,
            // which Play's quota may leave unshown ([com.hayeco.flipspaces.core.ReviewAsk]).
            MenuItem.RATE -> listOf(row(R.drawable.ic_star, com.hayeco.flipspaces.core.ReviewAsk.RATE_ROW, subtitle = com.hayeco.flipspaces.core.ReviewAsk.RATE_SUBTITLE) {
                closeDrawer()
                ReviewMoment.openPlayPage(c)
            }.apply { tag = MENU_RATE })
            // 1.6.38 (Mike, 28 Nov 2026): the button guide again, as it showed the first time; not while Game keys or the
            // Game controller take the place of the buttons it explains.
            MenuItem.BUTTON_GUIDE -> if (gameKeysShown || controllerShown) emptyList() else listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_button_guide)) {
                closeDrawer()
                showButtonGuide()
            })
            // 0.5.101 (Mike: each settings screen needs "a way to reset to Pocket XR default settings"): asks first.
            MenuItem.BACKUP_SETTINGS -> listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_backup_settings), subtitle = c.getString(R.string.pad_backup_settings_subtitle)) {
                closeDrawer()
                host.backupSettings()
            })
            MenuItem.RESTORE_SETTINGS -> listOf(row(R.drawable.ic_usage_intro, c.getString(R.string.pad_restore_settings), subtitle = c.getString(R.string.pad_restore_settings_subtitle)) {
                closeDrawer()
                host.restoreSettings()
            })
            MenuItem.RESET -> listOf(row(R.drawable.ic_follow_mode, c.getString(R.string.pad_reset_settings)) {
                android.app.AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(c.getString(R.string.pad_reset_title))
                    .setMessage(c.getString(R.string.pad_reset_message))
                    .setPositiveButton(c.getString(R.string.pad_reset)) { _, _ ->
                        host.resetSettings()
                        buildDrawer()
                    }
                    .setNegativeButton(c.getString(R.string.pad_cancel), null)
                    .show()
            })
            // 0.5.30, 1.1.6: the Developer card, shown by its own switch, remembered.
            MenuItem.DEVELOPER -> listOf(row(R.drawable.ic_follow_mode, c.getString(R.string.pad_developer_settings), tick = developerShown) {
                developerShown = !developerShown
                buildDrawer()
            })
            MenuItem.DEVELOPER_CARD -> developerRows()
        }
    }

    /** 0.5.30 onward: the Developer card's switches, each an A/B or a test. */
    private fun developerRows(): List<View> {
        val c = context
        val out = ArrayList<View>()
        fun switch(label: String, on: Boolean, chosen: (Boolean) -> Unit) {
            out += row(R.drawable.ic_follow_mode, label, tick = on) {
                chosen(!on)
                buildDrawer()
            }
        }
        // 0.5.32: the still head's lock, on by default; off for an A/B against 0.5.31's tremor.
        switch(c.getString(R.string.pad_dev_still_lock), host.stillLockOn()) { host.stillLockChosen(it) }
        // 0.5.64: the drawn orientation's One Euro filter, on by default; off for an A/B.
        switch(c.getString(R.string.pad_dev_draw_smoothing), host.drawSmoothingOn()) { host.drawSmoothingChosen(it) }
        // 0.5.65: the glasses switched to the Space's view at plug-in, on by default.
        switch(c.getString(R.string.pad_dev_auto_glasses_view), host.autoGlassesViewOn()) { host.autoGlassesViewChosen(it) }
        // 0.5.65: the glasses' factory calibration in the head tracking, on by default; off for an A/B.
        switch(c.getString(R.string.pad_dev_factory_calibration), host.factoryCalibrationOn()) { host.factoryCalibrationChosen(it) }
        // 1.6.84: the magnetometer's slow yaw hold, off by default until testers judge it.
        switch(c.getString(R.string.pad_dev_mag_yaw), host.magYawOn()) { host.magYawChosen(it) }
        // 0.5.43: the hand models on the Exynos 2500's NPU, MediaPipe behind them.
        switch(c.getString(R.string.pad_dev_npu_hands), host.npuHandsOn()) { host.npuHandsChosen(it) }
        // 0.5.52: window displays on a virtual device, in a display group of their own (applies to windows opened after).
        switch(c.getString(R.string.pad_dev_device_windows), host.deviceWindowsOn()) { host.deviceWindowsChosen(it) }
        // 0.5.55: off draws the trackpad in its window again, scaled by SurfaceFlinger on the cover.
        switch(c.getString(R.string.pad_dev_native_buffer), host.nativeBufferOn()) { host.nativeBufferChosen(it) }
        // 0.5.54: the glasses set the Space's frame clock (sfdo force-pacesetter). 0.5.58: OFF gives the phone its clock
        // back and checks it, and the last outcome shows under it.
        val clock = host.frameClockOn()
        val clockLabel = c.getString(R.string.pad_dev_frame_clock)
        out += row(R.drawable.ic_follow_mode, host.frameClockUnavailable()?.let { c.getString(R.string.pad_dev_frame_clock_cannot_run, clockLabel, it) } ?: clockLabel, tick = clock) {
            host.frameClockChosen(!clock)
            buildDrawer()
        }
        host.frameClockState()?.let { out += c.padText(it, 12f, WHITE).apply { setPadding(c.dp(20f), c.dp(8f), c.dp(20f), c.dp(12f)) } }
        return out
    }

    /** 0.5.36: the new windows' curve slider, Flat to Strong. */
    private fun curveRow(): View {
        val c = context
        val curveBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, c.dp(20f), 0, c.dp(14f))
        }
        val curvePercent = com.hayeco.flipspaces.core.spatial.PanelCurve.percent(host.currentCurveDefault())
        fun curveText(pct: Int) = if (pct == 0) c.getString(R.string.pad_new_windows_curve_flat) else c.getString(R.string.pad_new_windows_curve_percent, pct)
        val curveLabel = c.padText(curveText(curvePercent), 14f, TEXT_B3)
        curveBox.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(20f), 0, c.dp(20f), 0)
            addView(c.icon(R.drawable.ic_cover_curve, 20f))
            addView(curveLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8f) })
        })
        curveBox.addView(SpeedSlider(c) { pct ->
            host.curveDefaultChosen(pct / 100f * com.hayeco.flipspaces.core.spatial.PanelCurve.MAX)
            curveLabel.text = curveText(pct)
        }.apply { progress = curvePercent }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(40f)).apply { topMargin = c.dp(6f) })
        curveBox.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(c.dp(20f), 0, c.dp(20f), 0)
            addView(c.padText(c.getString(R.string.pad_curve_flat), 12f, TEXT_B3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(c.padText(c.getString(R.string.pad_curve_strong), 12f, TEXT_B3))
        })
        return curveBox
    }

    /** 1.6.61 (issue 12): a slider row like [curveRow]: an icon and a label over the slider, the ends' names under it. */
    private fun sliderRow(icon: Int, text: String, progress: Int, low: String, high: String, onLift: (Int, TextView) -> Unit): View {
        val c = context
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, c.dp(14f), 0, c.dp(14f))
        }
        val label = c.padText(text, 14f, TEXT_B3)
        box.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(20f), 0, c.dp(20f), 0)
            addView(c.icon(icon, 20f))
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8f) })
        })
        box.addView(SpeedSlider(c) { pos -> onLift(pos, label) }.apply { this.progress = progress }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(40f)).apply { topMargin = c.dp(6f) })
        box.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(c.dp(20f), 0, c.dp(20f), 0)
            addView(c.padText(low, 12f, TEXT_B3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(c.padText(high, 12f, TEXT_B3))
        })
        return box
    }

    /** 1.6.61 (issue 12): the size new windows open at, 50 to 200 % of the built-in size. */
    private fun newSizeRow(): View {
        val c = context
        val now = host.currentNewWindowSize()
        return sliderRow(R.drawable.ic_cover_resize, c.getString(R.string.pad_new_windows_size, now), com.hayeco.flipspaces.core.spatial.NewWindowSize.sizeSlider(now), c.getString(R.string.pad_smaller), c.getString(R.string.pad_bigger)) { pos, label ->
            val pct = com.hayeco.flipspaces.core.spatial.NewWindowSize.sizeFromSlider(pos)
            host.newWindowSizeChosen(pct)
            label.text = c.getString(R.string.pad_new_windows_size, pct)
        }
    }

    /** 1.6.61 (issue 12): the distance new windows open at, 0.5 to 5 m. */
    private fun newDistanceRow(): View {
        val c = context
        val now = host.currentNewWindowDistance()
        return sliderRow(R.drawable.ic_cover_further, c.getString(R.string.pad_new_windows_distance, com.hayeco.flipspaces.core.spatial.NewWindowSize.distanceText(now)), com.hayeco.flipspaces.core.spatial.NewWindowSize.distanceSlider(now), c.getString(R.string.core_cover_closer), c.getString(R.string.core_cover_further)) { pos, label ->
            val m = com.hayeco.flipspaces.core.spatial.NewWindowSize.distanceFromSlider(pos)
            host.newWindowDistanceChosen(m)
            label.text = c.getString(R.string.pad_new_windows_distance, com.hayeco.flipspaces.core.spatial.NewWindowSize.distanceText(m))
        }
    }

    /**
     * 1.2.6: the quick tiles, [TrackpadMenu.TILES_ACROSS] to a row: what a session uses most, one tap each. A switch's
     * tile is lit in the accent while on.
     */
    private fun quickTiles(items: List<TrackpadMenu.Item>): View {
        val c = context
        val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val tiles = items.map { item ->
            when (item) {
                MenuItem.STEADY -> {
                    val on = host.steadyOn()
                    tile(item, R.drawable.ic_cover_steady, c.getString(R.string.pad_steady_mode), on, c.getString(R.string.pad_steady_mode)) {
                        host.coverButton(CoverButton.STEADY, true)
                        host.coverButton(CoverButton.STEADY, false)
                        postDelayed({ refreshDrawer() }, QUICK_REFRESH_MS)
                    }
                }
                // 1.2.3 (issue 59): Game keys on the open phone.
                MenuItem.GAME_KEYS -> {
                    val game = host.gameKeysOn()
                    tile(item, R.drawable.ic_cover_keyboard, com.hayeco.flipspaces.core.pointer.GameKeyLayout.MENU_ROW, game, "${com.hayeco.flipspaces.core.pointer.GameKeyLayout.MENU_ROW}. ${com.hayeco.flipspaces.core.pointer.GameKeyLayout.MENU_SUBTITLE}") {
                        closeDrawer()
                        host.gameKeysChosen(!game)
                    }
                }
                // 0.5.99 (Mike: record the glasses as the Aura's puck does): the Space records what the left eye sees.
                MenuItem.RECORD -> {
                    val recordingNow = host.recordingGlasses()
                    tile(item, R.drawable.ic_record, c.getString(if (recordingNow) R.string.pad_stop_recording else R.string.pad_record), recordingNow, c.getString(if (recordingNow) R.string.pad_stop_recording_glasses else R.string.pad_record_glasses)) {
                        closeDrawer()
                        host.recordGlasses(!recordingNow)
                    }
                }
                // 0.5.17 cover screen: the trackpad runs over the lock screen; this asks for the phone to unlock.
                MenuItem.UNLOCK -> tile(item, R.drawable.ic_unlock_icon, c.getString(R.string.pad_unlock_phone), null, c.getString(R.string.pad_unlock_phone)) {
                    closeDrawer()
                    host.unlockPhone()
                }
                // 1.6.75 (Mike: wallpapers far easier to find): the picker straight away.
                MenuItem.WALLPAPER -> tile(item, R.drawable.ic_wallpaper, c.getString(R.string.wallpaper_title), null, c.getString(R.string.find_wallpaper_description)) {
                    closeDrawer()
                    host.openWallpaper()
                }
                MenuItem.PHONE_HOME -> tile(item, R.drawable.ic_back_home, c.getString(R.string.pad_phone_home), null, c.getString(R.string.pad_phone_home_description)) { host.returnHome() }
                // 0.5.87, 0.5.103: the app's settings home.
                MenuItem.SETTINGS -> tile(item, R.drawable.ic_settings_sliders, c.getString(R.string.pad_settings), null, c.getString(R.string.pad_settings)) { host.openSettings() }
                else -> null
            }
        }.filterNotNull()
        // Even rows, rather than one full and one nearly empty.
        val across = when (tiles.size) {
            3, 5 -> tiles.size
            6 -> 3
            else -> TrackpadMenu.TILES_ACROSS
        }
        tiles.chunked(across).forEachIndexed { r, rowTiles ->
            val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; isBaselineAligned = false; minimumHeight = c.dp(QUICK_TILE_DP) }
            for (i in 0 until across) {
                val v = rowTiles.getOrNull(i) ?: android.widget.Space(c)
                line.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = c.dp(4f) })
            }
            grid.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (r > 0) topMargin = c.dp(6f) })
        }
        return grid
    }

    /**
     * 1.2.6: one quick tile. Unreleased (panel redesign): a round glass button, 54 dp, lit while [on], over its 11 sp label
     * of two lines at most.
     */
    private fun tile(item: TrackpadMenu.Item, iconRes: Int, label: String, on: Boolean?, description: String, onClick: () -> Unit): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            addView(FrameLayout(c).apply {
                background = GlassDrawable(c, Fill.RAISED, haloDp = 8f).apply { this.lit = on == true }
                isDuplicateParentStateEnabled = true
                pressMotion(this)
                addView(ImageView(c).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, FrameLayout.LayoutParams(c.dp(23f), c.dp(23f), Gravity.CENTER))
            }, LinearLayout.LayoutParams(c.dp(54f), c.dp(54f)))
            addView(c.padText(label, 11.5f, if (on == true) WHITE else TEXT_B3).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                fitWords(this)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(7f) })
            asTile(this, item, on, description, onClick)
        }
    }

    /**
     * Unreleased (panel redesign): the session's main actions ([TrackpadMenu.MAIN]) as two large buttons: Open the Space,
     * lit and across the whole Menu while the glasses wait for it, or the Control Center, lit, and Pocket mode.
     */
    private fun mainTiles(items: List<TrackpadMenu.Item>): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            items.forEachIndexed { i, item ->
                val v = when (item) {
                    // 1.6.75 (a YouTube viewer could not find how to start the Space): first, in the accent, while the
                    // glasses wait for it.
                    MenuItem.OPEN_SPACE -> mainTile(item, R.drawable.ic_open_space, c.getString(R.string.home_open_space), true, c.getString(R.string.find_open_space_description)) {
                        closeDrawer()
                        host.openSpace()
                    }
                    // 1.2.3 (issue 50): the Control panel without a swipe.
                    MenuItem.CONTROL_CENTER -> mainTile(item, R.drawable.ic_control_panel, com.hayeco.flipspaces.core.pointer.IntroPages.CONTROL_PANEL_ROW, true, com.hayeco.flipspaces.core.pointer.IntroPages.CONTROL_PANEL_ROW) {
                        closeDrawer()
                        host.openControlPanel()
                    }
                    else -> mainTile(item, R.drawable.ic_cover_lock, com.hayeco.flipspaces.core.pointer.PocketMode.MENU_ROW, false, "${com.hayeco.flipspaces.core.pointer.PocketMode.MENU_ROW}. ${com.hayeco.flipspaces.core.pointer.PocketMode.MENU_SUBTITLE}") {
                        closeDrawer()
                        host.pocketMode()
                    }
                }
                v.minimumHeight = c.dp(MAIN_TILE_DP)
                addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = c.dp(10f) })
            }
        }
    }

    private fun mainTile(item: TrackpadMenu.Item, iconRes: Int, label: String, accent: Boolean, description: String, onClick: () -> Unit): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(16f), c.dp(14f), c.dp(12f), c.dp(13f))
            background = GlassDrawable(c, Fill.RAISED, 24f, haloDp = 9f).apply { lit = accent }
            pressMotion(this, 0.97f)
            addView(c.icon(iconRes, 24f))
            addView(android.widget.Space(c), LinearLayout.LayoutParams(1, 0, 1f))
            addView(c.padText(label, 15f, WHITE, bold = true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                fitWords(this)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            asTile(this, item, null, description, onClick)
        }
    }

    /** What every tile shares: its tag, its tap, and TalkBack reading [description] as one button, or a switch while [on] has a state. */
    private fun asTile(tile: ViewGroup, item: TrackpadMenu.Item, on: Boolean?, description: String, onClick: () -> Unit) = with(tile) {
            contentDescription = description
            for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (on == null) {
                        info.className = android.widget.Button::class.java.name
                    } else {
                        info.className = android.widget.Switch::class.java.name
                        info.isCheckable = true
                        @Suppress("DEPRECATION")
                        info.isChecked = on
                    }
                }
            }
            tag = "$MENU_TILE${item.name.lowercase()}"
            setOnClickListener {
                tick(this)
                onClick()
            }
        }

    /**
     * Unreleased (Mike's Flip 7 with a large font: "Wallpap / er", "Pocket XR Se..."): a tile's label made smaller, down to
     * [MIN_TILE_LABEL_SP], until its longest word fits on one line and the whole label in its two, so no word is broken
     * in the middle. Worked out again whenever the tile's width changes (a language with longer words, the cover screen).
     */
    private fun fitWords(t: android.widget.TextView) {
        val full = t.textSize
        var fittedWidth = -1
        t.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            if (r - l == fittedWidth) return@addOnLayoutChangeListener
            fittedWidth = r - l
            val avail = (r - l - t.paddingLeft - t.paddingRight).toFloat()
            if (avail <= 0f) return@addOnLayoutChangeListener
            val min = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, MIN_TILE_LABEL_SP, context.resources.displayMetrics)
            val paint = android.text.TextPaint(t.paint)
            var size = full
            fun fits(px: Float): Boolean {
                paint.textSize = px
                val words = t.text.split(' ').filter { it.isNotEmpty() }
                if (words.any { paint.measureText(it) > avail }) return false
                var lines = 1
                var used = 0f
                val space = paint.measureText(" ")
                for (w in words) {
                    val wpx = paint.measureText(w)
                    if (used == 0f) used = wpx
                    else if (used + space + wpx <= avail) used += space + wpx
                    else { lines++; used = wpx }
                }
                return lines <= 2
            }
            while (size > min && !fits(size)) size = maxOf(min, size * 0.92f)
            if (size != t.textSize) v.post { t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size) }
        }
    }

    /**
     * 1.2.6: a titled row of side by side choices, the chosen one in the accent's faint fill and rim (the tracking mode:
     * its name over its DoF).
     */
    private fun segmented(iconRes: Int, title: String, options: List<Pair<String, String>>, selected: Int, onPick: (Int) -> Unit): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(20f), c.dp(16f), c.dp(20f), c.dp(16f))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(c.icon(iconRes, 20f))
                addView(c.padText(title, 14f, TEXT_B3), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(10f) })
            })
            val buttons = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            options.forEachIndexed { i, (label, small) ->
                val chosen = i == selected
                buttons.addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(c.dp(6f), c.dp(8f), c.dp(6f), c.dp(8f))
                    background = GlassDrawable(c, Fill.WASH, 14f, rim = false).apply { lit = chosen }
                    addView(c.padText(label, 13f, if (chosen) WHITE else TEXT_B3).apply { gravity = Gravity.CENTER })
                    addView(c.padText(small, 11f, if (chosen) 0xD9FFFFFF.toInt() else TEXT_80).apply { gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(2f) })
                    contentDescription = "$label ($small)"
                    for (k in 0 until childCount) getChildAt(k).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    accessibilityDelegate = object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.className = android.widget.RadioButton::class.java.name
                            info.isCheckable = true
                            @Suppress("DEPRECATION")
                            info.isChecked = chosen
                        }
                    }
                    pressLight(this, 10f)
                    setOnClickListener {
                        tick(this)
                        if (!chosen) onPick(i)
                    }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) marginStart = c.dp(8f)
                    height = c.dp(52f)
                })
            }
            addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
        }
    }

    /** 0.5.30: the hidden Developer card is shown (a long press on the wordmark); not kept past the Menu's view. */
    /** 1.1.6: the Developer card's switch, remembered across starts. */
    private var developerShown: Boolean
        get() = context.getSharedPreferences("trackpad", Context.MODE_PRIVATE).getBoolean("developer_shown", false)
        set(value) = context.getSharedPreferences("trackpad", Context.MODE_PRIVATE).edit().putBoolean("developer_shown", value).apply()

    /** 0.5.27: whether the picture adjust is open under the edge check, and which eye it adjusts (0 left, 1 right). */
    private var adjustOpen = false
    private var adjustEye = 0

    /**
     * 0.5.27: the per-eye picture adjust: which eye, "Same for both eyes", a shift across and up or down in steps of
     * [com.hayeco.flipspaces.core.spatial.PictureAdjust.STEP_PX] px, the size in steps of 1 %, and a reset. Each change
     * is saved for these glasses and shown on the glasses at once.
     */
    private fun addPictureAdjust(card: LinearLayout, adjust: com.hayeco.flipspaces.core.spatial.PictureAdjust) {
        val c = context
        val step = com.hayeco.flipspaces.core.spatial.PictureAdjust.STEP_PX
        card.addView(c.padText(c.getString(R.string.pad_adjust_explain), 12f, TEXT_99).apply { setPadding(c.dp(20f), c.dp(4f), c.dp(20f), c.dp(8f)) })
        card.addView(row(R.drawable.ic_follow_mode, c.getString(R.string.pad_adjust_same), tick = adjust.same) {
            host.pictureAdjustChanged(adjust.withSame(!adjust.same), "same for both eyes ${if (adjust.same) "off" else "on"}")
            buildDrawer()
        })
        if (!adjust.same) {
            card.addView(c.divider(20f))
            for ((i, name) in listOf(c.getString(R.string.pad_adjust_left_eye), c.getString(R.string.pad_adjust_right_eye)).withIndex()) {
                card.addView(row(R.drawable.ic_follow_mode, name, tick = adjustEye == i) {
                    adjustEye = i
                    buildDrawer()
                })
            }
        }
        val eye = if (adjust.same) 0 else adjustEye
        val who = if (adjust.same) "both eyes" else if (eye == 0) "left eye" else "right eye"
        val e = adjust.eye(eye)
        fun change(axis: com.hayeco.flipspaces.core.spatial.AdjustAxis, dir: Int) {
            val next = adjust.step(eye, axis, dir)
            if (next != adjust) host.pictureAdjustChanged(next, "$who ${axis.label} ${if (dir > 0) "+" else "-"}")
            buildDrawer()
        }
        card.addView(c.divider(20f))
        card.addView(stepper(c.getString(if (e.dxPx < 0) R.string.pad_adjust_across_left else R.string.pad_adjust_across_right, kotlin.math.abs(e.dxPx)), c.getString(R.string.pad_adjust_step_left, step), c.getString(R.string.pad_adjust_step_right, step), { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SHIFT_X, -1) }, { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SHIFT_X, 1) }))
        card.addView(stepper(c.getString(if (e.dyPx < 0) R.string.pad_adjust_vertical_up else R.string.pad_adjust_vertical_down, kotlin.math.abs(e.dyPx)), c.getString(R.string.pad_adjust_step_up, step), c.getString(R.string.pad_adjust_step_down, step), { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SHIFT_Y, -1) }, { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SHIFT_Y, 1) }))
        card.addView(stepper(c.getString(R.string.pad_adjust_size, e.scalePct), "-1 %", "+1 %", { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SCALE, -1) }, { change(com.hayeco.flipspaces.core.spatial.AdjustAxis.SCALE, 1) }))
        card.addView(c.divider(20f))
        card.addView(row(R.drawable.ic_follow_mode, c.getString(R.string.pad_adjust_reset), enabled = !adjust.neutral || adjust.same) {
            host.pictureAdjustChanged(com.hayeco.flipspaces.core.spatial.PictureAdjust.NONE, "reset")
            buildDrawer()
        })
    }

    /** 0.5.27: a label with two buttons, for the picture adjust's steps. */
    private fun stepper(label: String, less: String, more: String, onLess: () -> Unit, onMore: () -> Unit): View {
        val c = context
        fun button(text: String, onClick: () -> Unit) = c.padText(text, 13f, WHITE).apply {
            gravity = Gravity.CENTER
            background = GlassDrawable(c, Fill.WASH, rim = false)
            setPadding(c.dp(10f), c.dp(8f), c.dp(10f), c.dp(8f))
            minWidth = c.dp(64f)
            contentDescription = c.getString(R.string.pad_label_value, label, text)
            setOnClickListener { onClick() }
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(20f), c.dp(6f), c.dp(20f), c.dp(6f))
            minimumHeight = c.dp(52f)
            addView(c.padText(label, 14f, TEXT_B3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(button(less, onLess))
            addView(button(more, onMore), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8f) })
        }
    }

    /** 0.5.83: a titled Slow to Fast slider like Cursor Speed's, sending its value on the lift. */
    private fun speedRow(title: String, value: Int, onLift: (Int) -> Unit): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, c.dp(20f), 0, c.dp(14f))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(c.dp(20f), 0, c.dp(20f), 0)
                addView(c.icon(R.drawable.ic_cursor_speed, 20f))
                addView(c.padText(title, 14f, TEXT_B3), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8f) })
            })
            addView(SpeedSlider(c, onLift).apply { progress = value }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(40f)).apply { topMargin = c.dp(6f) })
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(c.dp(20f), 0, c.dp(20f), 0)
                addView(c.padText(c.getString(R.string.pad_slow), 12f, TEXT_B3), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(c.padText(c.getString(R.string.pad_fast), 12f, TEXT_B3))
            })
        }
    }

    private fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GlassDrawable(context, Fill.CARD, CARD_RADIUS_DP)
    }

    /**
     * 1.1.15: the Menu's "Buy me a beer" pill: 48 tall, the cards' own fill and rim, an 18 beer, the 14 sp line, and a quiet
     * "Ko-fi" at its end. Opens Ko-fi in the browser. 1.2.6 (Mike): the theme's blue, faint ([com.hayeco.flipspaces.core.Support.FILL]),
     * so it reads as Pocket XR's own rather than an ad: the line in white, the beer and "Ko-fi" in the accent.
     */
    private fun supportPill(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(18f), 0, context.dp(18f), 0)
        minimumHeight = context.dp(48f)
        background = GradientDrawable().apply {
            cornerRadius = context.dpf(24f)
            setColor(com.hayeco.flipspaces.core.Support.FILL)
            setStroke(context.dp(1f), com.hayeco.flipspaces.core.Support.RIM)
        }
        addView(context.icon(R.drawable.ic_beer, 18f).apply { setColorFilter(com.hayeco.flipspaces.core.Support.WHERE_TEXT) })
        addView(context.padText(com.hayeco.flipspaces.core.Support.LABEL, 14f, com.hayeco.flipspaces.core.Support.TEXT).apply { setSingleLine(true) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(10f) })
        // 1.6.26: in the Play build the tip's price, once Play has said it (TipJar)
        addView(context.padText(com.hayeco.flipspaces.core.Support.where(BuildConfig.PLAY_BUILD, TipJar.price), 12f, com.hayeco.flipspaces.core.Support.WHERE_TEXT, bold = true))
        // TalkBack reads one button, not its parts.
        contentDescription = com.hayeco.flipspaces.core.Support.description(BuildConfig.PLAY_BUILD)
        for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        }
        tag = MENU_KO_FI
        pressLight(this, 24f)
        setOnClickListener {
            tick(this)
            closeDrawer()
            // 1.6.26: the Play build tips through Play's own purchase sheet; the others open Ko-fi
            val activity = context as? android.app.Activity
            if (!(BuildConfig.PLAY_BUILD && activity != null && TipJar.tip(activity))) SupportLink.open(context)
        }
    }

    /** Unreleased: where the Play card's state is kept ([TrackpadPrefs.playMove]). */
    private val padPrefs by lazy { TrackpadPrefs(context) }

    /**
     * Unreleased (Mike, 12 Dec 2026): "Pocket XR is on Google Play", a soft blue card with the Ko-fi pill's round corners,
     * fill and rim ([com.hayeco.flipspaces.core.Support.FILL], [com.hayeco.flipspaces.core.Support.RIM]). Open Google Play
     * opens Pocket XR's Play page and ends the card; Not now hides it for 7 days, Don't show again for good
     * ([com.hayeco.flipspaces.core.PlayMove]).
     */
    private fun playMoveCard(): View {
        val c = context
        val t = com.hayeco.flipspaces.core.PlayMove
        fun save(change: (com.hayeco.flipspaces.core.PlayMove.State) -> com.hayeco.flipspaces.core.PlayMove.State) {
            padPrefs.playMove = change(padPrefs.playMove)
            buildDrawer()
        }
        fun pill(label: String, primary: Boolean, tagged: String, onClick: () -> Unit) = c.padText(label, 14f, if (primary) DARK_TEXT else WHITE, bold = primary).apply {
            gravity = Gravity.CENTER
            minHeight = c.dp(40f)
            setPadding(c.dp(14f), 0, c.dp(14f), 0)
            if (primary) setBackgroundResource(R.drawable.bg_pad_button_light)
            tag = tagged
            setOnClickListener { tick(this); onClick() }
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(18f), c.dp(14f), c.dp(12f), c.dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = c.dpf(24f)
                setColor(com.hayeco.flipspaces.core.Support.FILL)
                setStroke(c.dp(1f), com.hayeco.flipspaces.core.Support.RIM)
            }
            tag = MENU_PLAY_MOVE
            addView(c.padText(t.TITLE, 14f, WHITE, bold = true))
            addView(c.padText(t.BODY, 12f, TEXT_B3), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(4f); marginEnd = c.dp(6f) })
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(pill(t.OPEN_PLAY, primary = true, tagged = MENU_PLAY_MOVE_OPEN) {
                    SupportLink.openUrl(c, t.PLAY_URL)
                    save { t.opened(it) }
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(pill(t.NOT_NOW, primary = false, tagged = MENU_PLAY_MOVE_NOT_NOW) { save { t.notNow(it, System.currentTimeMillis()) } })
                addView(pill(t.HIDE, primary = false, tagged = MENU_PLAY_MOVE_HIDE) { save { t.hide(it) } })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(4f) })
        }
    }

    /** 1.1.15: the tags of the Menu's tagged rows, top down (the tests). */
    internal fun menuRowTags(): List<String> {
        val out = ArrayList<String>()
        fun walk(v: View) {
            (v.tag as? String)?.let { out += it }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(drawerBody)
        return out
    }

    /** 1.1.15: the Menu row tagged [tag], for the tests. */
    internal fun menuRow(tag: String): View? = drawerBody.findViewWithTag(tag)

    private fun cardParams(topDp: Float) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(topDp) }

    /** The switches as last drawn, by their labels, so one just changed slides over ([SwitchView]). */
    private val switchShown = HashMap<String, Boolean>()

    /**
     * A 60 tall row: its icon in a well, a 15 sp label, then the right chevron. 1.1.10: a [subtitle] is a quieter 12 sp
     * line under the label, and the row grows to fit it. Unreleased (panel redesign): with [tick], a switch at its end (it
     * was ": ON" in the label and a tick), and TalkBack reads the row as that switch.
     */
    private fun row(iconRes: Int, label: String, tick: Boolean? = null, enabled: Boolean = true, subtitle: String? = null, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(CARD_PAD_DP), context.dp(11f), context.dp(CARD_PAD_DP), context.dp(11f))
        minimumHeight = context.dp(60f)
        alpha = if (enabled) 1f else 0.4f
        addView(well(iconRes))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.padText(label, 15f, Look.INK))
            if (subtitle != null) {
                addView(context.padText(subtitle, 12f, TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(3f) })
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(12f) })
        if (tick == null) {
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_right_arrow); alpha = 0.6f }, LinearLayout.LayoutParams(context.dp(20f), context.dp(20f)).apply { marginStart = context.dp(8f) })
        } else {
            val was = switchShown.put(label, tick) ?: tick
            addView(SwitchView(context, tick, was), LinearLayout.LayoutParams(context.dp(46f), context.dp(28f)).apply { marginStart = context.dp(12f) })
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    @Suppress("DEPRECATION")
                    info.isChecked = tick
                }
            }
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (enabled) {
            pressLight(this, CARD_RADIUS_DP)
            setOnClickListener { tick(this); onClick() }
        }
    }

    /** Unreleased (panel redesign): the Arrange layouts as pictures of where the windows go, three across. */
    private fun arrangeTiles(choices: List<com.hayeco.flipspaces.core.spatial.ArrangeLayouts.Choice>): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(10f), c.dp(10f), c.dp(10f), c.dp(10f))
            choices.chunked(3).forEachIndexed { r, line ->
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    for (i in 0 until 3) {
                        val v = line.getOrNull(i)?.let { arrangeTile(it) } ?: android.widget.Space(c)
                        v.minimumHeight = c.dp(94f)
                        addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = c.dp(8f) })
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (r > 0) topMargin = c.dp(8f) })
            }
        }
    }

    private fun arrangeTile(choice: com.hayeco.flipspaces.core.spatial.ArrangeLayouts.Choice): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(c.dp(6f), c.dp(12f), c.dp(6f), c.dp(4f))
            background = GlassDrawable(c, Fill.WASH, 16f, rim = false)
            pressMotion(this)
            addView(object : View(c) {
                private val glyph = com.hayeco.flipspaces.ui.LayoutGlyph()
                private val box = RectF()
                override fun onDraw(canvas: Canvas) {
                    box.set(0f, 0f, width.toFloat(), height.toFloat())
                    glyph.draw(canvas, choice.kind, box, 0x52FFFFFF, Look.HELD)
                }
            }, LinearLayout.LayoutParams(c.dp(64f), c.dp(36f)))
            addView(c.padText(choice.label, 11.5f, TEXT_B3).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                fitWords(this)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = c.dp(4f) })
            contentDescription = choice.label
            for (i in 0 until childCount) getChildAt(i).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener {
                tick(this)
                closeDrawer()
                host.arrange(choice.kind)
            }
        }
    }

    /**
     * 0.5.73 (the survey: most Menu rows gave no sign of a press): a light that blooms from the finger while pressed (the
     * framework's ripple, white at 12 %), clipped to [radiusDp] corners, on any of the Menu's pressable views.
     */
    private fun pressLight(v: View, radiusDp: Float) {
        val mask = GradientDrawable().apply {
            setColor(WHITE)
            cornerRadius = context.dpf(radiusDp)
        }
        v.foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x1FFFFFFF), null, mask)
    }

    /**
     * 1.2.3 (issue 57: "a density slider for each window ... remembered per app"): the focused window's text size, with
     * smaller and larger steps and a reset to 100 %. Smaller fits more on the window (a browser's desktop layout), larger
     * makes text easier to read; the window keeps its size and place.
     *
     * 1.2.7 (Mike: tapping smaller and larger a lot, the window kept reloading at each size long after): while [busy], a
     * tap still being laid out in the glasses, the three keys are off and dimmed, with Resizing under them, and a tap
     * does nothing; they come back once the window drew at its new size, or after 3 s.
     */
    private fun textSizeRow(label: String, percent: Int, busy: Boolean = false): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(20f), c.dp(14f), c.dp(20f), c.dp(14f))
            addView(c.padText(c.getString(R.string.pad_text_size_in, label), 14f, WHITE))
            addView(c.padText(c.getString(R.string.pad_text_size_explain), 12f, TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(2f) })
            val buttons = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                alpha = if (busy) TEXT_SIZE_BUSY_ALPHA else 1f
                fun key(text: String, usable: Boolean, steps: Int) = (usable && !busy).let { enabled ->
                    c.padText(text, 16f, if (usable) WHITE else 0xFF666666.toInt(), bold = true).apply {
                        gravity = Gravity.CENTER
                        background = GlassDrawable(c, Fill.WASH, rim = false)
                        isEnabled = enabled
                        if (enabled) pressMotion(this)
                        contentDescription = when {
                            steps < 0 -> c.getString(R.string.pad_text_smaller)
                            steps > 0 -> c.getString(R.string.pad_text_larger)
                            else -> c.getString(R.string.pad_text_size_reset)
                        }
                        setOnClickListener {
                            // A tap while the last one is still being laid out is dropped, never queued.
                            if (host.textSizeBusy()) return@setOnClickListener
                            tick(this)
                            host.textSizeStep(steps)
                            // The keys dim at once, not on the next tick.
                            refreshDrawerForFocus()
                        }
                    }
                }
                val minus = com.hayeco.flipspaces.core.spatial.AppTextSize.MIN
                val plus = com.hayeco.flipspaces.core.spatial.AppTextSize.MAX
                addView(key("A-", percent > minus, -1), LinearLayout.LayoutParams(0, c.dp(44f), 1f))
                addView(key("$percent %", percent != com.hayeco.flipspaces.core.spatial.AppTextSize.DEFAULT, 0), LinearLayout.LayoutParams(0, c.dp(44f), 1.2f).apply { marginStart = c.dp(8f); marginEnd = c.dp(8f) })
                addView(key("A+", percent < plus, 1), LinearLayout.LayoutParams(0, c.dp(44f), 1f))
            }
            addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
            if (busy) addView(c.padText(c.getString(R.string.pad_text_size_busy), 12f, TEXT_99).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6f) })
        }
    }

    /** 0.5.73: the trackpad's light tick on a Menu press, as its other keys have. */
    private fun tick(v: View) {
        v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }

    /** Two tiles with pictures over their labels, under a title; the chosen one lit. */
    private fun choice(title: String, options: List<Triple<Int, String, Boolean>>, picW: Float, picH: Float, onPick: (Int) -> Unit): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(c.dp(20f), c.dp(20f), c.dp(20f), c.dp(16f))
            addView(c.padText(title, 15f, Look.INK))
            val tiles = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            options.forEachIndexed { i, (res, label, checked) ->
                val column = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    val tile = FrameLayout(c).apply {
                        // Unreleased (panel redesign): the chosen one in the accent, in place of a radio button under each.
                        background = GlassDrawable(c, Fill.WASH, 18f, rim = false).apply { lit = checked }
                        addView(ImageView(c).apply { setImageResource(res); scaleType = ImageView.ScaleType.FIT_CENTER; if (checked) setColorFilter(WHITE) }, FrameLayout.LayoutParams(c.dp(picW), c.dp(picH), Gravity.CENTER))
                    }
                    addView(tile, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(78f)))
                    addView(c.padText(label, 12f, if (checked) WHITE else TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8f) })
                    tile.isDuplicateParentStateEnabled = true
                    pressMotion(tile)
                    contentDescription = label
                    accessibilityDelegate = object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.className = android.widget.RadioButton::class.java.name
                            info.isCheckable = true
                            @Suppress("DEPRECATION")
                            info.isChecked = checked
                        }
                    }
                    setOnClickListener {
                        tick(this)
                        onPick(i)
                        buildDrawer()
                    }
                }
                tiles.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = c.dp(10f) })
            }
            addView(tiles, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
        }
    }

    // ---- 1.6.38: the button guide ----

    /**
     * 1.6.38 (Mike, 28 Nov 2026: "a helpful visual guide on their trackpad screen just showing what each button does"):
     * nothing else is in front, so the guide can open by itself: the open phone's page with its buttons showing, no tour
     * card, dialog, Menu, typing or screen lock.
     */
    val guideReady: Boolean
        get() = !cover && width > 0 && !textOpen && !introOpen && !dialogOpen && !drawerOpen && popup.visibility != View.VISIBLE &&
            lock.visibility != View.VISIBLE && guide.visibility != View.VISIBLE && !gameKeysShown && !controllerShown

    val guideOpen: Boolean get() = guide.visibility == View.VISIBLE

    /** Dims the trackpad and labels each button; false where its buttons are not shown (the cover, Game keys). */
    fun showButtonGuide(): Boolean {
        if (cover || gameKeysShown || controllerShown) return false
        closePopup()
        if (textOpen) showText(false)
        guide.visibility = View.VISIBLE
        requestLayout()
        return true
    }

    private fun closeGuide() {
        guide.visibility = View.GONE
    }

    /**
     * The buttons the guide explains, where they are now: landscape's row (Back, Lock screens, Keyboard, Curve, Recentre,
     * Home), or portrait's Keyboard at the top, Curve and Lock screens in the window keys' row and the bar's Back,
     * Recentre and Home.
     */
    private fun guideTargets(): List<ButtonGuideView.Target> {
        val c = context
        val out = ArrayList<ButtonGuideView.Target>()
        fun add(v: View?, text: Int) {
            if (v == null || v.visibility != View.VISIBLE) return
            val rc = rects[v] ?: return
            if (rc[2] <= 0 || rc[3] <= 0) return
            out += ButtonGuideView.Target(android.graphics.RectF(rc[0].toFloat(), rc[1].toFloat(), (rc[0] + rc[2]).toFloat(), (rc[1] + rc[3]).toFloat()), c.getString(text))
        }
        fun addInBar(v: View, text: Int) {
            val rc = rects[bar] ?: return
            if (bar.visibility != View.VISIBLE || v.visibility != View.VISIBLE || v.width <= 0) return
            val left = (rc[0] + v.left).toFloat()
            val top = (rc[1] + v.top).toFloat()
            out += ButtonGuideView.Target(android.graphics.RectF(left, top, left + v.width, top + v.height), c.getString(text))
        }
        if (landscapeLayout) {
            add(sideBack, R.string.pad_guide_back)
            add(sideHome, R.string.pad_guide_home)
        } else {
            addInBar(barBack, R.string.pad_guide_back)
            addInBar(barRecentre, R.string.pad_guide_recentre)
            addInBar(barHome, R.string.pad_guide_home)
        }
        add(lockKey, R.string.pad_guide_lock)
        add(mainKeys[CoverButton.KEYBOARD], R.string.pad_guide_keyboard)
        add(curveKey, R.string.pad_guide_curve)
        if (landscapeLayout) add(mainKeys[CoverButton.RECENTRE], R.string.pad_guide_recentre)
        return out
    }

    // ---- the usage instructions ----

    private var introPage = 0
    private var introDownX = 0f

    /** 1.1.9: the pages shown now: first run's, the Menu's trackpad pages, or the glasses setup page alone. */
    private var introPages: List<com.hayeco.flipspaces.core.pointer.IntroPage> = com.hayeco.flipspaces.core.pointer.IntroPages.GESTURES

    fun showIntro(pages: List<com.hayeco.flipspaces.core.pointer.IntroPage>) {
        if (pages.isEmpty()) return
        closePopup()
        introPages = pages
        introPage = 0
        buildIntro()
        mask.visibility = View.VISIBLE
        intro.visibility = View.VISIBLE
        requestLayout()
    }

    /**
     * 1.1.16 (issue 12): the glasses setup check ([GlassesCheckCard], built by the activity) in the tutorial's frame. It
     * closes itself through [closeIntro].
     */
    fun showGlassesCheck(build: (close: () -> Unit) -> View) {
        closePopup()
        intro.removeAllViews()
        intro.background = null
        intro.addView(build { closeIntro() }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        mask.visibility = View.VISIBLE
        intro.visibility = View.VISIBLE
        requestLayout()
    }

    /** 1.1.16: the glasses check open now, or null (the tests). */
    internal val glassesCheck: GlassesCheckCard? get() = intro.getChildAt(0) as? GlassesCheckCard

    private fun closeIntro() {
        intro.visibility = View.GONE
        intro.removeAllViews()
        if (dialog.visibility != View.VISIBLE && popup.visibility != View.VISIBLE) mask.visibility = View.GONE
    }

    val introOpen: Boolean get() = intro.visibility == View.VISIBLE

    @SuppressLint("ClickableViewAccessibility")
    private fun buildIntro() {
        val c = context
        intro.removeAllViews()
        val shown = introPages[introPage]
        val n = introPages.size
        fun turn(by: Int) {
            introPage = ((introPage + by) % n + n) % n
            buildIntro()
        }
        // 0.5.78: a dark glass card like the dialog's (it was white and light grey).
        intro.setBackgroundResource(R.drawable.bg_pad_dialog)
        intro.clipToOutline = true
        val page = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            // 1.1.2 (a Retroid in landscape, 432 dp tall: the last line and the dots were cut off): on a short screen the
            // picture goes and the words get the card. 1.1.9: the words take what they need and the picture the rest, so
            // a page with more words (the glasses setup) still fits.
            val picture = resources.configuration.screenHeightDp >= 500
            if (picture) addView(IntroCover(c, shown.art), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            val text = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Look.CARD)
                setPadding(c.dp(20f), c.dp(16f), c.dp(20f), c.dp(10f))
                // The title clears the close mark at the card's top right when there is no picture above it.
                addView(c.padText(shown.title, 20f, Look.INK, bold = true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (!picture) marginEnd = c.dp(24f)
                })
                shown.items.forEachIndexed { i, item ->
                    addView(LinearLayout(c).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(c.padText("${i + 1}", 10f, WHITE).apply {
                            setBackgroundResource(R.drawable.bg_intro_number)
                            gravity = Gravity.CENTER
                        }, LinearLayout.LayoutParams(c.dp(15f), c.dp(15f)).apply { topMargin = c.dp(2f) })
                        addView(c.padText(item, 14f, Look.INK_2), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = c.dp(8f) })
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(10f) })
                }
                // 1.2.1: the add-on's page has its Install button (or its setup, once installed) under the lines.
                if (shown.art == com.hayeco.flipspaces.core.pointer.IntroArt.ADDON) {
                    addView(AddonPanel(c), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
                }
                // 1.1.9: a quieter line under the steps (the glasses setup's self-check).
                shown.note?.let { note ->
                    addView(c.padText(note, 13f, TEXT_99), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12f) })
                }
                if (!picture) addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
                // Page dots: the accent selected, faint white the others (0.5.78: 6 dp, they were 16 raw px). 1.1.9: with
                // Next (Done on the last page), so a page can be skipped without knowing the swipe; none for a single page.
                addView(FrameLayout(c).apply {
                    if (n > 1) addView(LinearLayout(c).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        for (k in 0 until n) {
                            addView(View(c).apply {
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(if (k == introPage) Look.ACCENT else 0x33FFFFFF)
                                }
                            }, LinearLayout.LayoutParams(c.dp(6f), c.dp(6f)).apply {
                                marginStart = c.dp(4f)
                                marginEnd = c.dp(4f)
                            })
                        }
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                    val last = introPage == n - 1
                    addView(c.padText(c.getString(if (last) R.string.pad_done else R.string.pad_next), 14f, Look.ACCENT, bold = true).apply {
                        gravity = Gravity.CENTER
                        setPadding(c.dp(12f), 0, c.dp(4f), 0)
                        setOnClickListener { if (last) closeIntro() else turn(1) }
                    }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(32f)).apply { topMargin = c.dp(8f) })
            }
            addView(text, if (picture) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // A looping pager: a swipe sideways turns the page.
        page.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> introDownX = e.x
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - introDownX
                    if (n > 1 && kotlin.math.abs(dx) > c.dp(40f)) {
                        turn(if (dx < 0) 1 else -1)
                        intro.getChildAt(0)?.let { it.translationX = if (dx < 0) v.width.toFloat() else -v.width.toFloat(); it.animate().translationX(0f).setDuration(220L).start() }
                    }
                }
            }
            true
        }
        intro.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        intro.addView(ImageView(c).apply {
            setImageResource(R.drawable.ic_close)
            // 0.5.78: light on the dark card (its art is a dark grey for the old white page).
            setColorFilter(Look.INK_2)
            contentDescription = c.getString(R.string.pad_close)
            setOnClickListener { closeIntro() }
        }, FrameLayout.LayoutParams(c.dp(30f), c.dp(30f), Gravity.TOP or Gravity.END).apply {
            topMargin = c.dp(10f)
            marginEnd = c.dp(10f)
        })
    }

    // ---- the dialog and the toast ----

    fun showDialog(message: String, ok: String = context.getString(R.string.pad_ok), cancel: String = context.getString(R.string.pad_cancel), onOk: () -> Unit) {
        val c = context
        dialog.removeAllViews()
        dialog.addView(c.padText(message, 16f, WHITE).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(40f) })
        val buttons = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(c.padText(cancel, 16f, WHITE).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pad_button_dark)
            setOnClickListener { closeDialog() }
        }, LinearLayout.LayoutParams(0, c.dp(52f), 1f))
        buttons.addView(c.padText(ok, 16f, DARK_TEXT).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pad_button_light)
            setOnClickListener {
                closeDialog()
                onOk()
            }
        }, LinearLayout.LayoutParams(0, c.dp(52f), 1f).apply { marginStart = c.dp(12f) })
        dialog.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(40f) })
        mask.visibility = View.VISIBLE
        dialog.visibility = View.VISIBLE
        requestLayout()
    }

    fun closeDialog() {
        dialog.visibility = View.GONE
        if (popup.visibility != View.VISIBLE && intro.visibility != View.VISIBLE) mask.visibility = View.GONE
    }

    val dialogOpen: Boolean get() = dialog.visibility == View.VISIBLE

    private val hideToast = Runnable {
        toast.visibility = View.GONE
        toast.setOnClickListener(null)
        toast.isClickable = false
    }

    /**
     * 0.5.28: the toast with a one-tap action ([action] on a second line): a tap on it runs [onTap] and hides it.
     * Shown for [ACTION_TOAST_MS] (the wrapped Space's Curve note).
     */
    fun showAction(text: String, action: String, millis: Long = ACTION_TOAST_MS, onTap: () -> Unit) {
        toast.text = "$text\n$action"
        toast.visibility = View.VISIBLE
        toast.setOnClickListener {
            removeCallbacks(hideToast)
            hideToast.run()
            onTap()
        }
        removeCallbacks(hideToast)
        postDelayed(hideToast, millis)
        requestLayout()
    }

    /** The toast: hides after [TOAST_MS] 2 s. */
    fun showToast(text: String) {
        toast.setOnClickListener(null)
        toast.isClickable = false
        toast.text = text
        toast.visibility = View.VISIBLE
        removeCallbacks(hideToast)
        postDelayed(hideToast, TOAST_MS)
        requestLayout()
    }

    // ---- the screen-lock overlay ----

    /** 1.2.3 (issue 52): the lock is up as Pocket mode ([com.hayeco.flipspaces.core.pointer.PocketMode]). */
    var pocket = false
        private set

    fun showLock(show: Boolean, pocket: Boolean = false) {
        this.pocket = show && pocket
        lock.visibility = if (show) View.VISIBLE else View.GONE
        lockText.text = com.hayeco.flipspaces.core.pointer.PocketMode.hint(this.pocket)
        // 1.6.29: Pocket mode shows its way out for a few seconds as it comes on.
        pocketHintUntilMs = if (this.pocket) android.os.SystemClock.uptimeMillis() + com.hayeco.flipspaces.core.pointer.PocketMode.HINT_ON_ENTRY_MS else 0L
        lockProgress(0f, false)
        removeCallbacks(pocketHintEnd)
        if (this.pocket) postDelayed(pocketHintEnd, com.hayeco.flipspaces.core.pointer.PocketMode.HINT_ON_ENTRY_MS)
        requestLayout()
    }

    private var pocketHintUntilMs = 0L
    private val pocketHintEnd = Runnable { if (pocket) lockProgress(0f, false) }

    val locked: Boolean get() = lock.visibility == View.VISIBLE

    /** The hold's progress: the gradient brightens while pressed, the icon fills in. 1.2.3: in Pocket mode all black until held. */
    fun lockProgress(progress: Float, pressed: Boolean) {
        val hint = com.hayeco.flipspaces.core.pointer.PocketMode.showsHint(pocket, pressed, android.os.SystemClock.uptimeMillis() < pocketHintUntilMs)
        lockGlow.visibility = if (hint) View.VISIBLE else View.INVISIBLE
        lockText.visibility = if (hint) View.VISIBLE else View.INVISIBLE
        lockGradient.colors = intArrayOf(0x00FFFFFF, if (pressed) 0x40FFFFFF else 0x33FFFFFF)
        lockIcon.alpha = com.hayeco.flipspaces.core.pointer.PocketMode.iconAlpha(pocket, progress, pressed)
        lockIcon.scaleX = 1f + 0.1f * progress
        lockIcon.scaleY = 1f + 0.1f * progress
    }

    /** Closes the topmost overlay; false when none is open. */
    fun closeTop(): Boolean = when {
        guide.visibility == View.VISIBLE -> { closeGuide(); true }
        textOpen -> { showText(false); true }
        dialog.visibility == View.VISIBLE -> { closeDialog(); true }
        intro.visibility == View.VISIBLE -> { glassesCheck?.skip() ?: closeIntro(); true }
        popup.visibility == View.VISIBLE -> { closePopup(); true }
        drawer.visibility == View.VISIBLE -> { closeDrawer(); true }
        else -> false
    }

    companion object {
        const val DRAWER_MS = 320L

        /** Unreleased (panel redesign): the selector's words, sp; the page's side margin, its round buttons and the bar's discs, dp. */
        private const val SELECTOR_SP = 16f
        private const val SIDE_DP = 20f
        private const val ROUND_DP = 50f
        private const val DISC_DP = 60f
        const val TOAST_MS = 2000L

        /** 1.1.15: the Menu's Ko-fi pill and update row ([menuRowTags]). */
        const val MENU_KO_FI = "menu:ko-fi"
        const val MENU_UPDATE = "menu:update"
        const val MENU_GLASSES_CHECK = "menu:glasses-check"

        /** 1.5.0: the Menu's "Tour of Pocket XR" row. */
        const val MENU_TOUR = "menu:tour"
        const val MENU_WHATS_NEW = "menu:whats-new"

        /** 1.2.6: a quick tile's tag is this and its item's name ("menu:tile:pocket_mode"). */
        const val MENU_TILE = "menu:tile:"

        /** 1.6.75: the trackpad prompt's Open the Space button. */
        const val SPACE_PROMPT_OPEN = "pad:space-prompt:open"

        /** 1.2.6: the room above a section's heading, a quick tile's height, and the wait before a Steady tile shows its state. */
        private const val SECTION_GAP = 24f
        private const val QUICK_TILE_DP = 92f
        private const val MAIN_TILE_DP = 92f

        /** Unreleased (panel redesign): the Menu's width, its right corners, its cards' corners and side padding, dp. */
        private const val DRAWER_DP = 372f
        private const val DRAWER_RADIUS_DP = 32f
        private const val CARD_RADIUS_DP = 22f
        private const val CARD_PAD_DP = 14f
        private const val ARRIVE_PARTS = 9
        private val DRAWER_EASE = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)

        /** The smallest a quick tile's label goes to keep its words whole ([fitWords]). */
        private const val MIN_TILE_LABEL_SP = 8f
        private const val QUICK_REFRESH_MS = 200L

        /** Unreleased: the "Pocket XR is on Google Play" card and its buttons, and the Play build's Rate row. */
        const val MENU_PLAY_MOVE = "menu:play-move"
        const val MENU_PLAY_MOVE_OPEN = "menu:play-move:open"
        const val MENU_PLAY_MOVE_NOT_NOW = "menu:play-move:not-now"
        const val MENU_PLAY_MOVE_HIDE = "menu:play-move:hide"
        const val MENU_RATE = "menu:rate"

        /** Unreleased (John Davis): This window's Text size and Side by side 3D rows. */
        const val MENU_TEXT_SIZE = "menu:text-size"
        const val SHAPE_REFRESH_MS = 300L

        /**
         * 1.2.7: under the Text size keys while a tap is still being laid out, the keys dimmed to this. The label shown is
         * R.string.pad_text_size_busy; this is its English, for the tests.
         */
        const val TEXT_SIZE_BUSY_LABEL = "Resizing"
        const val TEXT_SIZE_BUSY_ALPHA = 0.4f
        const val MENU_SIDE_BY_SIDE = "menu:side-by-side"
        const val MENU_SWIPE_SCROLL = "menu:swipe-scroll"

        /** 0.5.28: a toast with a one-tap action stays this long. */
        const val ACTION_TOAST_MS = 5000L

        // 1.1.9: the intro's pages moved to core ([com.hayeco.flipspaces.core.pointer.IntroPages]), with the glasses setup
        // and Spatial Mouse pages.
    }
}
