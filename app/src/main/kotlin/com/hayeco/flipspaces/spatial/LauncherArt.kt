package com.hayeco.flipspaces.spatial

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.spatial.DpRect
import com.hayeco.flipspaces.core.spatial.LauncherButton
import com.hayeco.flipspaces.core.spatial.LauncherGrid
import com.hayeco.flipspaces.core.spatial.PhoneStatus
import com.hayeco.flipspaces.core.spatial.TextFit
import com.hayeco.flipspaces.pcvr.PcVrTileStatus
import com.hayeco.flipspaces.ui.Glass
import com.hayeco.flipspaces.ui.LookType

/**
 * What [LauncherGl] bakes into the launcher's textures, painted with Android's Canvas alone (no GL, so a test can draw
 * it too). Everything is laid out in dp and drawn at px pixels a dp.
 *
 * Unreleased (Mike, 23 Dec 2026: "give the pocket xr ... app launcher a massive UI enhancement"): the date and status on
 * a small glass pill, a larger clock lit from above, the round buttons on a glass dock with their names under them, lit
 * in the accent while what they switch is on. The launcher itself keeps no background: the room or wallpaper shows
 * between and around everything.
 */
internal class LauncherArt {
    private val glass = Glass()

    /**
     * 0.5.100 (Mike: "battery percentage with a battery bar in a well designed way", cell bars, and Wi-Fi when on it):
     * the date, a soft dot, then Wi-Fi's fan, the cell bars, the percent and the battery, centred as one line in the
     * tray's text colour. Bars the signal does not reach are faint; the battery's fill is green while charging (with a
     * bolt) and red when low.
     */
    fun dateStatus(c: Canvas, px: Float, wDp: Float, hDp: Float, date: String, s: PhoneStatus) {
        val ink = LauncherGrid.TRAY_TEXT_COLOR
        val faint = Color.argb(77, Color.red(ink), Color.green(ink), Color.blue(ink))
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = LookType.regular
            textSize = LauncherGrid.DATE_SP * px
            color = ink
        }
        val pctText = s.batteryPct?.let { "$it%" }
        val pctPaint = TextPaint(text).apply { textSize = LauncherGrid.DATE_SP * 0.9f * px }
        val gap = 10f * px
        val sep = 30f * px
        val wifiW = 22f * px
        val cellW = 21f * px
        val battW = 29f * px
        var w = text.measureText(date)
        val icons = mutableListOf<Float>()
        if (s.wifiBars != null) icons += wifiW
        if (s.cellBars != null) icons += cellW
        if (pctText != null) icons += pctPaint.measureText(pctText)
        if (s.batteryPct != null) icons += battW
        if (icons.isNotEmpty()) w += sep + icons.sum() + gap * (icons.size - 1)

        val h = hDp * px
        val mid = h / 2f
        val iconH = 15f * px
        val base = mid + iconH / 2f
        var x = (wDp * px - w) / 2f
        // Its own small pill of glass, so the line reads over a bright wallpaper or room.
        val pill = RectF(x - 24f * px, px, x + w + 24f * px, h - px)
        glass.fill(c, pill, pill.height() / 2f, Look.alpha(Look.GLASS, 0.78f))
        glass.rim(c, pill, pill.height() / 2f, 1.2f * px, 0.8f)
        val fm = text.fontMetrics
        c.drawText(date, x, mid - (fm.ascent + fm.descent) / 2f, text)
        x += text.measureText(date)
        if (icons.isEmpty()) return
        c.drawCircle(x + sep / 2f, mid, 2f * px, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = faint })
        x += sep
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        s.wifiBars?.let { bars ->
            // A fan of three arcs over a dot, opening upward.
            val cx = x + wifiW / 2f
            val cy = base - 0.5f * px
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.4f * px
                strokeCap = Paint.Cap.ROUND
            }
            fill.color = ink
            c.drawCircle(cx, cy - 1f * px, 1.9f * px, fill)
            for (i in 1..PhoneStatus.WIFI_BARS) {
                val r = (1.9f + 4.6f * i) * px
                arc.color = if (i <= bars) ink else faint
                c.drawArc(RectF(cx - r, cy - 1f * px - r, cx + r, cy - 1f * px + r), 225f, 90f, false, arc)
            }
            x += wifiW + gap
        }
        s.cellBars?.let { bars ->
            // Four bars rising left to right.
            val barW = 3.6f * px
            val step = (cellW - barW) / (PhoneStatus.CELL_BARS - 1)
            for (i in 0 until PhoneStatus.CELL_BARS) {
                val bh = iconH * (i + 1) / PhoneStatus.CELL_BARS
                fill.color = if (i < bars) ink else faint
                c.drawRoundRect(RectF(x + i * step, base - bh, x + i * step + barW, base), 1.2f * px, 1.2f * px, fill)
            }
            x += cellW + gap
        }
        pctText?.let {
            val pm = pctPaint.fontMetrics
            c.drawText(it, x, mid - (pm.ascent + pm.descent) / 2f, pctPaint)
            x += pctPaint.measureText(it) + gap
        }
        if (s.batteryPct != null) {
            // The body's outline, its terminal, and the fill inside.
            val bodyW = battW - 3f * px
            val bodyH = 14f * px
            val top = mid - bodyH / 2f
            val body = RectF(x, top, x + bodyW, top + bodyH)
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * px
                color = Color.argb(150, Color.red(ink), Color.green(ink), Color.blue(ink))
            }
            c.drawRoundRect(body, 4f * px, 4f * px, outline)
            fill.color = outline.color
            c.drawRoundRect(RectF(body.right + 1.2f * px, mid - 3f * px, body.right + 3f * px, mid + 3f * px), 1f * px, 1f * px, fill)
            val inset = 2.6f * px
            val inner = RectF(body.left + inset, body.top + inset, body.right - inset, body.bottom - inset)
            fill.color = when {
                s.charging -> Look.PALM
                s.batteryLow -> Look.DANGER
                else -> ink
            }
            val fw = inner.width() * s.batteryFill.coerceAtLeast(0.06f)
            c.drawRoundRect(RectF(inner.left, inner.top, inner.left + fw, inner.bottom), 1.8f * px, 1.8f * px, fill)
            if (s.charging) {
                // A bolt over the middle, white with a dark edge so it reads on the fill and on the empty part.
                val bx = body.centerX()
                val bolt = Path().apply {
                    moveTo(bx + 1.2f * px, top - 1.5f * px)
                    lineTo(bx - 3.4f * px, mid + 0.8f * px)
                    lineTo(bx - 0.2f * px, mid + 0.8f * px)
                    lineTo(bx - 1.2f * px, top + bodyH + 1.5f * px)
                    lineTo(bx + 3.4f * px, mid - 0.8f * px)
                    lineTo(bx + 0.2f * px, mid - 0.8f * px)
                    close()
                }
                c.drawPath(bolt, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.6f * px
                    strokeJoin = Paint.Join.ROUND
                    color = Look.PAGE
                })
                fill.color = Color.WHITE
                c.drawPath(bolt, fill)
            }
        }
    }

    /** The clock: large, white at the top falling to a pale blue. */
    fun clock(c: Canvas, px: Float, wDp: Float, hDp: Float, value: String) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = LookType.regular
            textSize = LauncherGrid.CLOCK_SP * px
            textAlign = Paint.Align.CENTER
            letterSpacing = -0.035f
        }
        // Centred on the figures' own height, not the line's.
        val base = hDp * px / 2f + p.textSize * 0.363f
        p.shader = LinearGradient(0f, base - p.textSize * 0.73f, 0f, base, Color.WHITE, Color.rgb(0xB9, 0xCE, 0xFF), Shader.TileMode.CLAMP)
        c.drawText(value, wDp * px / 2f, base, p)
    }

    /** The dock [r] (its own top left at the canvas' origin): glass, a lit rim, and [names] under where the buttons go. */
    fun dock(c: Canvas, px: Float, r: DpRect, names: List<String>) {
        val box = RectF(px, px, r.w * px - px, r.h * px - px)
        val radius = LauncherGrid.DOCK_RADIUS * px
        glass.fill(c, box, radius, 0, LinearGradient(0f, 0f, 0f, box.bottom, Color.argb(222, 35, 42, 59), Color.argb(222, 19, 23, 32), Shader.TileMode.CLAMP))
        glass.rim(c, box, radius, 1.4f * px)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = LookType.regular
            textAlign = Paint.Align.CENTER
            color = Color.argb(214, 255, 255, 255)
        }
        LauncherGrid.buttons(names.size).forEachIndexed { i, b ->
            val f = TextFit.fit(names[i], LauncherGrid.BUTTON_NAME_SP * px, (LauncherGrid.BUTTON + LauncherGrid.BUTTON_GAP - 8f) * px) { line, size ->
                p.textSize = size
                p.measureText(line)
            }
            p.textSize = f.size
            c.drawText(f.text, (b.cx - r.x) * px, (LauncherGrid.BUTTON_NAME_Y - r.y) * px + f.size * 0.36f, p)
        }
    }

    /** A round button, [sizeDp] across: glass with a lit rim and a white glyph, filled with the accent while [on]. */
    fun button(c: Canvas, px: Float, sizeDp: Float, b: LauncherButton, on: Boolean, pcvr: PcVrTileStatus.State?) {
        val sz = sizeDp * px
        val inset = BUTTON_INSET * px
        val box = RectF(inset, inset, sz - inset, sz - inset)
        val radius = box.width() / 2f
        if (on) {
            glass.glow(c, sz / 2f, sz / 2f, sz / 2f, Look.ACCENT, 0.75f)
            glass.on(c, box, radius)
        } else {
            glass.fill(c, box, radius, Color.argb(30, 255, 255, 255))
        }
        glass.rim(c, box, radius, 1.4f * px)
        val g = Glyph(c, sz / 2f, sz / 2f, sizeDp * 0.36f * px)
        when (b) {
            LauncherButton.RECENTRE -> g.crosshair()
            LauncherButton.STEADY -> g.steady()
            LauncherButton.VIEW -> g.layers()
            LauncherButton.NOTIFICATIONS -> g.bell()
            LauncherButton.CONTROLS -> g.sliders()
            LauncherButton.PC_SCREEN -> g.monitor()
            LauncherButton.PC_VR -> {
                g.headset()
                // How the PC is: a small dot at the top right, green when SteamVR is ready, amber while it starts.
                val dot = when (pcvr) {
                    PcVrTileStatus.State.READY -> Color.rgb(0x5B, 0xD9, 0x8B)
                    PcVrTileStatus.State.STARTING -> Color.rgb(0xF2, 0xB8, 0x4B)
                    else -> null
                }
                if (dot != null) {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dot }
                    c.drawCircle(sz * 0.74f, sz * 0.26f, 6f * px, p)
                }
            }
        }
    }

    /** The current page's mark, a pill of the lit accent, [wDp] by [hDp]. */
    fun pagePill(c: Canvas, px: Float, wDp: Float, hDp: Float) = glass.on(c, RectF(0f, 0f, wDp * px, hDp * px), hDp * px / 2f)

    /** A page's edge button: a round glass with a chevron, toward the next page or the one before. */
    fun turn(c: Canvas, px: Float, sizeDp: Float, next: Boolean) {
        val sz = sizeDp * px
        val box = RectF(px, px, sz - px, sz - px)
        glass.fill(c, box, box.width() / 2f, Look.alpha(Look.GLASS, 0.7f))
        glass.rim(c, box, box.width() / 2f, 1.4f * px)
        val k = sizeDp * 0.13f * px * if (next) 1f else -1f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * px
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.WHITE
        }
        val m = sz / 2f
        c.drawPath(Path().apply {
            moveTo(m - k * 0.5f, m - kotlin.math.abs(k))
            lineTo(m + k * 0.6f, m)
            lineTo(m - k * 0.5f, m + kotlin.math.abs(k))
        }, p)
    }

    /** The lit edge on an app's icon, along its own [shape] in a [size] square. */
    fun iconRim(c: Canvas, shape: Path, size: Int) {
        val whole = RectF(0f, 0f, size.toFloat(), size.toFloat())
        c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            // Half of it falls outside and is cut with the icon.
            strokeWidth = size * 0.03f
            shader = Glass.across(whole, ICON_RIM, Look.RIM_STOPS)
        })
    }

    /** A white glyph in a [box] px square centred on ([cx], [cy]). */
    private class Glyph(val c: Canvas, val cx: Float, val cy: Float, val box: Float) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = box * 0.09f
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        /** PC screen: a monitor on its stand. */
        fun monitor() {
            val w = box * 0.78f
            val h = box * 0.5f
            val top = cy - box * 0.36f
            c.drawRoundRect(RectF(cx - w / 2f, top, cx + w / 2f, top + h), box * 0.06f, box * 0.06f, stroke)
            c.drawLine(cx, top + h, cx, top + h + box * 0.16f, stroke)
            c.drawLine(cx - box * 0.2f, top + h + box * 0.16f, cx + box * 0.2f, top + h + box * 0.16f, stroke)
        }

        /** Recentre: a ring with four ticks and a centre dot. */
        fun crosshair() {
            val r = box * 0.3f
            c.drawCircle(cx, cy, r, stroke)
            c.drawLine(cx, cy - box / 2f, cx, cy - r * 0.55f, stroke)
            c.drawLine(cx, cy + r * 0.55f, cx, cy + box / 2f, stroke)
            c.drawLine(cx - box / 2f, cy, cx - r * 0.55f, cy, stroke)
            c.drawLine(cx + r * 0.55f, cy, cx + box / 2f, cy, stroke)
            c.drawCircle(cx, cy, box * 0.07f, fill)
        }

        /** Control panel: two sliders, as Quick Settings' glyph. */
        fun sliders() {
            val y1 = cy - box * 0.22f
            val y2 = cy + box * 0.22f
            c.drawLine(cx - box / 2f, y1, cx + box / 2f, y1, stroke)
            c.drawLine(cx - box / 2f, y2, cx + box / 2f, y2, stroke)
            c.drawCircle(cx + box * 0.2f, y1, box * 0.12f, fill)
            c.drawCircle(cx - box * 0.2f, y2, box * 0.12f, fill)
        }

        /** 0.5.46, Notifications: a bell with its clapper. */
        /** A headset seen from the front: the visor with two lenses, and the strap at the sides. */
        fun headset() {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val w = box
            val h = box * 0.5f
            val r = h * 0.3f
            c.drawRoundRect(cx - w / 2f + w * 0.1f, cy - h / 2f, cx + w / 2f - w * 0.1f, cy + h / 2f, r, r, fill)
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0x1D, 0x20, 0x24) }
            c.drawCircle(cx - w * 0.17f, cy, h * 0.22f, cut)
            c.drawCircle(cx + w * 0.17f, cy, h * 0.22f, cut)
            val nose = Path().apply {
                moveTo(cx - w * 0.07f, cy + h / 2f)
                lineTo(cx, cy + h * 0.18f)
                lineTo(cx + w * 0.07f, cy + h / 2f)
                close()
            }
            c.drawPath(nose, cut)
            val strap = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 255, 255, 255) }
            c.drawRoundRect(cx - w / 2f, cy - h * 0.2f, cx - w / 2f + w * 0.1f, cy + h * 0.2f, 2f, 2f, strap)
            c.drawRoundRect(cx + w / 2f - w * 0.1f, cy - h * 0.2f, cx + w / 2f, cy + h * 0.2f, 2f, 2f, strap)
        }

        fun bell() {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = box * 0.07f
                color = Color.WHITE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val w = box * 0.36f
            val top = cy - box * 0.40f
            val rim = cy + box * 0.22f
            val path = Path().apply {
                moveTo(cx - w, rim)
                quadTo(cx - w * 0.75f, rim - box * 0.08f, cx - w * 0.75f, cy - box * 0.05f)
                cubicTo(cx - w * 0.75f, top, cx + w * 0.75f, top, cx + w * 0.75f, cy - box * 0.05f)
                quadTo(cx + w * 0.75f, rim - box * 0.08f, cx + w, rim)
                close()
            }
            c.drawPath(path, p)
            c.drawLine(cx, top - box * 0.04f, cx, top + box * 0.02f, p)
            p.style = Paint.Style.FILL
            c.drawCircle(cx, rim + box * 0.11f, box * 0.07f, p)
        }

        /** Steady mode: one wide screen, held still over its stand. */
        fun steady() {
            c.drawRoundRect(RectF(cx - box * 0.48f, cy - box * 0.3f, cx + box * 0.48f, cy + box * 0.14f), box * 0.1f, box * 0.1f, stroke)
            c.drawLine(cx - box * 0.2f, cy + box * 0.36f, cx + box * 0.2f, cy + box * 0.36f, stroke)
        }

        /** Depth: three sheets one behind another. */
        fun layers() {
            stroke.strokeJoin = Paint.Join.ROUND
            val w = box * 0.46f
            val h = box * 0.23f
            val top = cy - box * 0.2f
            c.drawPath(Path().apply {
                moveTo(cx, top - h)
                lineTo(cx + w, top)
                lineTo(cx, top + h)
                lineTo(cx - w, top)
                close()
            }, stroke)
            for (k in 1..2) {
                val y = top + box * 0.2f * k
                c.drawPath(Path().apply {
                    moveTo(cx - w, y)
                    lineTo(cx, y + h)
                    lineTo(cx + w, y)
                }, stroke)
            }
        }
    }

    companion object {
        /** The clear ring round a button's circle in its texture, for its glow. */
        const val BUTTON_INSET = 5f
        private val ICON_RIM = intArrayOf(0x8CFFFFFF.toInt(), 0x24FFFFFF, 0x14FFFFFF, 0x3DFFFFFF)
    }
}
