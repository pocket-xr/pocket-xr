package com.hayeco.flipspaces.spatial

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.hayeco.flipspaces.FlipSpacesApp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.spatial.ArrangeKind
import com.hayeco.flipspaces.core.spatial.ControlCenterLayout
import com.hayeco.flipspaces.core.spatial.ControlCenterState
import com.hayeco.flipspaces.core.spatial.ControlItem
import com.hayeco.flipspaces.core.spatial.ControlPage
import com.hayeco.flipspaces.core.spatial.ControlZone
import com.hayeco.flipspaces.core.spatial.FollowMode
import com.hayeco.flipspaces.core.spatial.TextFit
import com.hayeco.flipspaces.ui.Glass

/**
 * 0.5.37 (Mike: "the Control Panel design looks ugly, greatly improve it"): the Control Center card, painted with Android's
 * Canvas into one texture. A dark glass card with rounded corners; a segmented control for the tracking mode; the arrange
 * layouts as chips, each with a small drawing of its layout; the quick settings as toggle tiles in the accent blue when
 * on; the cursor speed as a bar between minus and plus; Recenter across the bottom. The control under the pointer is lit.
 */
/*
 * 0.5.71 ("Light on glass", docs/VISUAL-DIRECTION.md; Mike asked for the Control Center to get the same look): the tokens'
 * glass, rim and one accent ([Look]). The card is painted with no control lit: the renderer lifts the control under the
 * pointer out of the card in 3D ([SpaceRenderer.drawControls]), so a hover no longer repaints and uploads the whole card.
 */
/*
 * Unreleased (Mike, 23 Dec 2026: "give the pocket xr control panel ... a massive UI enhancement"): every surface is the
 * shared lit glass ([Glass]); what is on glows in the accent; the arrange layouts are pictures; the cursor speed fills
 * its bar; the header carries the time, the date and the battery.
 */
internal object ControlCenterPainter {
    private fun t(id: Int, vararg args: Any): String = FlipSpacesApp.text(id, *args)

    private const val WHITE = 0xFFFFFFFF.toInt()
    private val glass = Glass()
    private val layoutGlyph = com.hayeco.flipspaces.ui.LayoutGlyph()

    /** The rim's width on a control, canvas pixels (the card's own is a little wider). */
    private const val RIM = 1.8f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    // 0.5.68: the bundled Inter ([com.hayeco.flipspaces.ui.LookType]).
    private val bold: Typeface get() = com.hayeco.flipspaces.ui.LookType.medium
    private val regular: Typeface get() = com.hayeco.flipspaces.ui.LookType.regular

    private fun white(alpha: Float) = Color.argb((alpha * 255).toInt().coerceIn(0, 255), 255, 255, 255)

    /** 0.5.46: an app's icon by package, for the notifications (null draws its initial). */
    var iconOf: (String) -> android.graphics.Bitmap? = { null }

    fun paint(c: Canvas, l: ControlCenterLayout.Layout, s: ControlCenterState, hot: ControlItem?) {
        val w = ControlCenterLayout.WIDTH_PX
        val h = l.heightPx
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.SRC)
        // The glass: a dark, slightly blue body with a soft light falling from the top, and a rim lit from the top left.
        // 0.5.73: nearly opaque, so the windows behind never read through it.
        val card = RectF(1f, 1f, w - 1f, h - 1f)
        val radius = ControlCenterLayout.CARD_RADIUS
        glass.fill(c, card, radius, 0, LinearGradient(0f, 0f, 0f, h, Color.argb(248, 32, 39, 56), Color.argb(248, 15, 18, 26), Shader.TileMode.CLAMP))
        glass.rim(c, card, radius, 3f)
        l.strip?.let { b ->
            val strip = RectF(b[0], b[1], b[2], b[3])
            glass.fill(c, strip, STRIP_RADIUS, white(0.035f))
            glass.rim(c, strip, STRIP_RADIUS, RIM, 0.6f)
        }

        for (hd in l.headings) {
            val title = hd.title
            if (title && s.page == ControlPage.MAIN) {
                header(c, hd, s, l)
                continue
            }
            text.typeface = if (title) bold else regular
            text.textSize = if (title) 40f else 24f
            text.color = if (title) WHITE else if (hd.message) white(0.78f) else white(0.55f)
            text.letterSpacing = if (title || hd.message) 0f else 0.04f
            // 1.6.80: up to the next control or heading on its line (the title stops before Record), else the card's edge.
            val size = text.textSize
            val next = (l.zones.filter { it.left > hd.x && it.top <= hd.baseline && it.bottom >= hd.baseline - size }.map { it.left } +
                l.headings.filter { it !== hd && it.x > hd.x && kotlin.math.abs(it.baseline - hd.baseline) < size }.map { it.x })
                .minOrNull()?.let { it - ControlCenterLayout.GAP } ?: (w - ControlCenterLayout.PAD)
            fitted(c, hd.text, hd.x, hd.baseline, size, next - hd.x, text.color, text.typeface)
        }
        text.letterSpacing = 0f

        val follows = l.zones.filter { it.item is ControlItem.Follow }
        if (follows.isNotEmpty()) {
            // The segmented control's track, then each segment.
            surface(c, RectF(follows.first().left, follows.first().top, follows.last().right, follows.last().bottom), ControlCenterLayout.TILE_RADIUS, false)
        }
        // The bar under minus and plus, before them.
        if (s.page == ControlPage.MAIN) speedBar(c, l, s)
        for (z in l.zones) paintZone(c, z, s, hot == z.item, l)
    }

    /** The clock, then the title over the date and the battery; the title alone when there is no clock. */
    private fun header(c: Canvas, hd: com.hayeco.flipspaces.core.spatial.ControlHeading, s: ControlCenterState, l: ControlCenterLayout.Layout) {
        val right = (l.zones.firstOrNull { it.item == ControlItem.Record }?.left ?: ControlCenterLayout.WIDTH_PX) - 24f
        var x = hd.x
        val top = ControlCenterLayout.PAD
        if (s.clock.isNotEmpty()) {
            text.letterSpacing = -0.03f
            text.typeface = regular
            text.textSize = 78f
            text.color = WHITE
            c.drawText(s.clock, x, top + 70f, text)
            x += text.measureText(s.clock) + 28f
            text.letterSpacing = 0f
        }
        val under = listOfNotNull(s.date.ifEmpty { null }, s.batteryPct?.let { "$it%" }).joinToString("  \u00B7  ")
        fitted(c, hd.text, x, if (under.isEmpty()) top + 54f else hd.baseline, 30f, right - x, WHITE, bold)
        if (under.isNotEmpty()) fitted(c, under, x, hd.baseline + 34f, 23f, right - x, white(0.62f), regular)
    }

    /** One control's glass: its fill, lit when [hot], and its rim. */
    private fun surface(c: Canvas, r: RectF, radius: Float, hot: Boolean, alpha: Float = 0.06f) {
        glass.fill(c, r, radius, white(if (hot) alpha + 0.09f else alpha))
        glass.rim(c, r, radius, RIM, 0.85f)
    }

    /** The cursor speed: a wide bar filled to the speed, its name and value over it, between minus and plus. */
    private fun speedBar(c: Canvas, l: ControlCenterLayout.Layout, s: ControlCenterState) {
        val b = l.speedBar
        val r = RectF(b[0], b[1], b[2], b[3])
        val radius = ControlCenterLayout.TILE_RADIUS
        glass.fill(c, r, radius, white(0.06f))
        val x = b[0] + (b[2] - b[0]) * s.cursorSpeed / 100f
        glass.level(c, r, radius, x)
        if (s.cursorSpeed in 1..99) {
            // The level's edge, a bright line, so it reads on the glasses over the gradient.
            fill.color = white(0.85f)
            c.drawRoundRect(RectF(x - 5f, r.top + 26f, x - 1f, r.bottom - 26f), 2f, 2f, fill)
        }
        glass.rim(c, r, radius, RIM, 0.85f)
        val left = r.left + ControlCenterLayout.TILE_H
        val right = r.right - ControlCenterLayout.TILE_H
        val value = "${s.cursorSpeed}"
        text.typeface = bold
        text.textSize = 34f
        val valueW = text.measureText(value)
        text.color = WHITE
        c.drawText(value, right - valueW, r.centerY() + 12f, text)
        val name = com.hayeco.flipspaces.core.UiText.get("spatial_cursor_speed", "Cursor speed")
        label(c, name, null, left, r.centerY(), right - valueW - 18f - left, 25f, WHITE, 0)
    }

    /** [name] on one or two lines with [sub] under it, the block's middle at [cy], from [x] or centred on it. */
    private fun label(c: Canvas, name: String, sub: String?, x: Float, cy: Float, maxW: Float, size: Float, color: Int, subColor: Int, centre: Boolean = false) {
        val measure = { line: String, sz: Float ->
            text.typeface = bold
            text.textSize = sz
            text.measureText(line)
        }
        val f = TextFit.lines(name, size, maxW, measure)
        val lineH = f.size * 1.14f
        // What is under it: one line beside a name on two, else up to two, so a reason is read whole.
        val under = if (sub == null) null else {
            val small = { line: String, sz: Float ->
                text.typeface = regular
                text.textSize = sz
                text.measureText(line)
            }
            if (f.lines.size > 1) TextFit.fit(sub, 19f, maxW, small).let { TextFit.Lines(listOf(it.text), it.size) } else TextFit.lines(sub, 21f, maxW, small)
        }
        val subLineH = if (under == null) 0f else under.size * 1.16f
        val subH = if (under == null) 0f else subLineH * under.lines.size + 4f
        var base = cy - (lineH * f.lines.size + subH) / 2f + f.size * 0.92f
        for (line in f.lines) {
            text.typeface = bold
            text.textSize = f.size
            text.color = color
            c.drawText(line, if (centre) x - text.measureText(line) / 2f else x, base, text)
            base += lineH
        }
        if (under == null) return
        base += under.size * 0.92f + 4f - f.size * 0.92f
        text.typeface = regular
        text.textSize = under.size
        text.color = subColor
        for (line in under.lines) {
            c.drawText(line, if (centre) x - text.measureText(line) / 2f else x, base, text)
            base += subLineH
        }
    }

    private fun rect(z: ControlZone, inset: Float = 0f) = RectF(z.left + inset, z.top + inset, z.right - inset, z.bottom - inset)

    private fun centred(c: Canvas, s: String, cx: Float, baseline: Float, size: Float, color: Int, face: Typeface = bold, maxW: Float = Float.MAX_VALUE) =
        fitted(c, s, cx, baseline, size, maxW, color, face, centre = true)

    /**
     * 1.6.80 (a vivo X300 Ultra in Russian: text went past the frames' edges): [s] drawn no wider than [maxW], smaller or
     * cut if it must be ([TextFit]), from [x] or centred on it. A smaller line is moved up so its middle stays put.
     */
    private fun fitted(c: Canvas, s: String, x: Float, baseline: Float, size: Float, maxW: Float, color: Int, face: Typeface, centre: Boolean = false) {
        val f = TextFit.fit(s, size, maxW) { line, sz ->
            text.typeface = face
            text.textSize = sz
            text.measureText(line)
        }
        text.typeface = face
        text.textSize = f.size
        text.color = color
        val lineW = text.measureText(f.text)
        c.drawText(f.text, if (centre) x - lineW / 2f else x, baseline - (size - f.size) * 0.36f, text)
    }

    private fun paintZone(c: Canvas, z: ControlZone, s: ControlCenterState, hot: Boolean, l: ControlCenterLayout.Layout) {
        val r = rect(z)
        val cx = r.centerX()
        val cy = r.centerY()
        val dim = if (z.enabled) 1f else 0.32f
        when (val item = z.item) {
            ControlItem.Close -> {
                surface(c, r, r.width() / 2f, hot, 0.08f)
                stroke.color = WHITE
                stroke.strokeWidth = 4f
                stroke.strokeCap = Paint.Cap.ROUND
                val k = r.width() * 0.135f
                c.drawLine(cx - k, cy - k, cx + k, cy + k, stroke)
                c.drawLine(cx + k, cy - k, cx - k, cy + k, stroke)
            }
            is ControlItem.Follow -> {
                val selected = s.follow == item.mode
                val pill = rect(z, 9f)
                if (selected) {
                    glass.halo(c, pill, 26f, 20f, Look.HELD, 0.16f)
                    glass.fill(c, pill, 26f, Color.rgb(243, 246, 255))
                } else if (hot && z.enabled) {
                    glass.fill(c, pill, 26f, white(0.14f))
                }
                val sub = if (item.mode == FollowMode.SPACE_LOCKED && !item.mode.available) t(R.string.space_cc_6dof_unavailable) else item.mode.dof
                label(
                    c, item.mode.label, sub, cx, cy, pill.width() - SEGMENT_TEXT_PAD, 23f,
                    if (selected) Color.rgb(16, 19, 27) else white(0.92f * dim), if (selected) Look.ACCENT_DEEP else white(0.56f * dim), centre = true,
                )
            }
            is ControlItem.Arrange -> {
                // A picture of the layout, the main window in the accent, over its name.
                surface(c, r, ControlCenterLayout.PICTURE_RADIUS, hot, 0.055f)
                val pw = minOf(r.width() * 0.62f, 148f)
                val picture = RectF(cx - pw / 2f, r.top + 16f, cx + pw / 2f, r.top + 16f + 62f)
                layoutGlyph.draw(c, item.kind, picture, white(0.32f), Look.HELD)
                label(c, item.label, null, cx, r.bottom - 27f, r.width() - 24f, 21f, white(0.94f), 0, centre = true)
            }
            ControlItem.SpatialMouse, ControlItem.Hands, ControlItem.CursorFollowsHead, ControlItem.Snap, ControlItem.Wifi, ControlItem.Bluetooth -> {
                val on = when (item) {
                    ControlItem.SpatialMouse -> s.spatialMouse
                    ControlItem.Hands -> s.hands
                    ControlItem.CursorFollowsHead -> s.cursorFollowsHead
                    ControlItem.Wifi -> s.wifi.enabled
                    ControlItem.Bluetooth -> s.bt.enabled
                    else -> s.snap
                }
                if (on && z.enabled) {
                    glass.fill(c, r, ControlCenterLayout.TILE_RADIUS, 0, Glass.across(r, TILE_ON, TILE_ON_STOPS))
                    glass.rim(c, r, ControlCenterLayout.TILE_RADIUS, RIM)
                } else {
                    surface(c, r, ControlCenterLayout.TILE_RADIUS, hot && z.enabled)
                }
                // A round well with the toggle's mark at the left, lit while on.
                val wr = 32f
                val bx = r.left + 18f + wr
                val well = RectF(bx - wr, cy - wr, bx + wr, cy + wr)
                if (on && z.enabled) {
                    glass.glow(c, bx, cy, wr * 1.6f, Look.ACCENT, 0.55f)
                    glass.on(c, well, wr)
                } else {
                    glass.fill(c, well, wr, white(0.11f * (0.4f + 0.6f * dim)))
                }
                drawToggleGlyph(c, item, bx, cy, white(0.95f * dim))
                val name = when (item) {
                    ControlItem.SpatialMouse -> t(R.string.space_cc_spatial_mouse)
                    ControlItem.Hands -> t(R.string.space_cc_hand_tracking)
                    ControlItem.CursorFollowsHead -> t(R.string.space_cc_cursor_follows_head)
                    ControlItem.Wifi -> t(R.string.space_wifi)
                    ControlItem.Bluetooth -> t(R.string.space_bluetooth)
                    else -> t(R.string.space_cc_snap_windows)
                }
                val status = when (item) {
                    // 0.5.46: what each is connected to, and a chevron: a press opens its page.
                    ControlItem.Wifi -> if (!s.wifi.available) t(R.string.space_cc_tap_for_details) else s.wifi.connected ?: if (s.wifi.enabled) t(R.string.space_cc_not_connected) else t(R.string.space_off)
                    ControlItem.Bluetooth -> if (!s.bt.permitted) t(R.string.space_cc_tap_for_details) else s.bt.devices.count { it.connected }.let { n -> if (!s.bt.enabled) t(R.string.space_off) else if (n == 0) t(R.string.space_cc_no_devices) else if (n == 1) s.bt.devices.first { it.connected }.name else FlipSpacesApp.plural(R.plurals.space_cc_devices_connected, n, n) }
                    // 0.5.91: hands need the glasses' camera (the Aura's); the One has none.
                    ControlItem.Hands -> if (!z.enabled) t(R.string.space_cc_no_camera) else if (on) t(R.string.space_on) else t(R.string.space_off)
                    else -> if (!z.enabled) t(R.string.space_cc_not_with_spatial_mouse) else if (on) t(R.string.space_on) else t(R.string.space_off)
                }
                val opens = item == ControlItem.Wifi || item == ControlItem.Bluetooth
                val tx = bx + wr + 16f
                label(c, name, status, tx, cy, r.right - (if (opens) 42f else 16f) - tx, 24f, white(dim), if (on && z.enabled) Look.ACCENT_INK else white(0.6f * dim))
                if (opens) chevron(c, r.right - 26f, cy, white(0.55f))
            }
            ControlItem.SpeedDown, ControlItem.SpeedUp -> {
                // On the bar's ends, over its fill.
                val k = 13f
                fill.color = white(if (hot && z.enabled) 0.26f else 0.14f * dim)
                c.drawCircle(cx, cy, 34f, fill)
                stroke.color = white(dim)
                stroke.strokeWidth = 4.5f
                stroke.strokeCap = Paint.Cap.ROUND
                c.drawLine(cx - k, cy, cx + k, cy, stroke)
                if (item == ControlItem.SpeedUp) c.drawLine(cx, cy - k, cx, cy + k, stroke)
            }
            // Painted first, under minus and plus ([speedBar]).
            is ControlItem.SpeedBar -> Unit
            ControlItem.Recentre -> {
                surface(c, r, r.height() / 2f, hot, 0.08f)
                iconLabel(c, r, t(R.string.space_cc_recenter_view), 25f, WHITE) { x -> crosshair(c, x, cy, 15f, WHITE) }
            }
            // 0.5.99: a red dot and Record; while recording, a red pill with a white square and Stop.
            ControlItem.Record -> {
                val rec = s.recording
                if (rec) {
                    glass.fill(c, r, r.height() / 2f, Color.rgb(214, 48, 48))
                    glass.rim(c, r, r.height() / 2f, RIM)
                } else {
                    surface(c, r, r.height() / 2f, hot, 0.08f)
                }
                iconLabel(c, r, if (rec) t(R.string.space_cc_stop) else t(R.string.space_cc_record), 25f, WHITE) { x ->
                    if (rec) {
                        fill.color = WHITE
                        c.drawRoundRect(RectF(x - 10f, cy - 10f, x + 10f, cy + 10f), 4f, 4f, fill)
                    } else {
                        glass.glow(c, x, cy, 24f, Look.DANGER, 0.7f)
                        fill.color = Color.rgb(255, 77, 77)
                        c.drawCircle(x, cy, 10f, fill)
                    }
                }
            }
            ControlItem.PageBack -> {
                surface(c, r, r.width() / 2f, hot, 0.08f)
                stroke.color = WHITE
                stroke.strokeWidth = 5f
                stroke.strokeCap = Paint.Cap.ROUND
                val k = r.width() * 0.13f
                c.drawLine(cx + k * 0.5f, cy - k, cx - k * 0.6f, cy, stroke)
                c.drawLine(cx - k * 0.6f, cy, cx + k * 0.5f, cy + k, stroke)
            }
            ControlItem.Power -> {
                // 0.5.46: the page's switch, a pill with its knob at the right while on.
                val on = if (s.page == com.hayeco.flipspaces.core.spatial.ControlPage.WIFI) s.wifi.enabled else s.bt.enabled
                if (on) {
                    glass.on(c, r, r.height() / 2f)
                    glass.rim(c, r, r.height() / 2f, RIM)
                } else {
                    surface(c, r, r.height() / 2f, hot, 0.10f)
                }
                fill.color = WHITE
                val knobR = r.height() / 2f - 8f
                c.drawCircle(if (on) r.right - r.height() / 2f else r.left + r.height() / 2f, cy, knobR, fill)
                centred(c, if (on) t(R.string.space_on) else t(R.string.space_off), if (on) r.left + (r.width() - r.height()) / 2f else r.right - (r.width() - r.height()) / 2f, cy + 9f, 25f, WHITE)
            }
            is ControlItem.NoteOpen -> {
                val n = s.notes.getOrNull(item.index) ?: return
                surface(c, r, ControlCenterLayout.PICTURE_RADIUS, hot)
                // The app's icon in a circle at the left.
                val ix = r.left + 18f + 30f
                drawIcon(c, n.packageName, n.app, ix, cy, 30f)
                val tx = ix + 30f + 22f
                val right = r.right - 24f
                text.typeface = regular
                text.textSize = 20f
                text.color = white(0.6f)
                val ago = com.hayeco.flipspaces.core.spatial.ControlSheets.ago(n.postedMs, System.currentTimeMillis())
                val agoW = text.measureText(ago)
                c.drawText(ago, right - agoW, r.top + 30f, text)
                c.drawText(ellipsized(n.app, right - agoW - 24f - tx), tx, r.top + 30f, text)
                text.typeface = bold
                text.textSize = 26f
                text.color = WHITE
                c.drawText(ellipsized(n.title.ifBlank { n.app }, right - tx), tx, r.top + 62f, text)
                text.typeface = regular
                text.textSize = 22f
                text.color = white(0.75f)
                c.drawText(ellipsized(n.text.replace('\n', ' '), right - tx), tx, r.top + 89f, text)
            }
            is ControlItem.NoteDismiss -> {
                surface(c, r, ControlCenterLayout.PICTURE_RADIUS, hot)
                stroke.color = white(0.85f)
                stroke.strokeWidth = 4f
                stroke.strokeCap = Paint.Cap.ROUND
                val k = 12f
                c.drawLine(cx - k, cy - k, cx + k, cy + k, stroke)
                c.drawLine(cx + k, cy - k, cx - k, cy + k, stroke)
            }
            ControlItem.NotesClearAll -> outlineButton(c, z, hot, t(R.string.space_cc_clear_all))
            ControlItem.NotesGrant -> filledButton(c, z, hot, t(R.string.space_cc_allow_notification_access))
            ControlItem.BtGrant -> filledButton(c, z, hot, t(R.string.space_cc_allow_bluetooth_access))
            ControlItem.WifiAdd -> filledButton(c, z, hot, if (s.wifi.available) t(R.string.space_cc_add_network) else t(R.string.space_cc_open_wifi_settings))
            ControlItem.BtPair -> filledButton(c, z, hot, t(R.string.space_cc_pair_device))
            is ControlItem.WifiForget -> outlineButton(c, z, hot, if (r.width() > 300f) t(R.string.space_cc_forget_named, item.ssid) else t(R.string.space_cc_forget))
            ControlItem.WifiCurrent -> {
                val linked = s.wifi.connected != null
                if (linked) glass.fill(c, r, ControlCenterLayout.PICTURE_RADIUS, 0, Glass.across(r, TILE_ON, TILE_ON_STOPS)) else glass.fill(c, r, ControlCenterLayout.PICTURE_RADIUS, white(0.06f))
                glass.rim(c, r, ControlCenterLayout.PICTURE_RADIUS, RIM)
                val gx = r.left + 52f
                drawWifiGlyph(c, gx, cy + 12f, if (s.wifi.connected != null) s.wifi.bars else 0, if (linked) Look.HELD else white(0.4f))
                text.typeface = bold
                text.textSize = 28f
                text.color = WHITE
                c.drawText(ellipsized(s.wifi.connected ?: if (s.wifi.enabled) t(R.string.space_cc_not_connected) else t(R.string.space_cc_wifi_off), r.right - gx - 70f), gx + 46f, cy - 2f, text)
                text.typeface = regular
                text.textSize = 21f
                text.color = white(0.65f)
                c.drawText(ellipsized(if (s.wifi.connected != null) s.wifi.detail else t(R.string.space_cc_pick_network), r.right - gx - 70f), gx + 46f, cy + 28f, text)
            }
            is ControlItem.WifiSaved -> {
                surface(c, r, ControlCenterLayout.PICTURE_RADIUS, false, 0.04f)
                val gx = r.left + 46f
                drawWifiGlyph(c, gx, cy + 10f, 4, white(0.45f))
                text.typeface = bold
                text.textSize = 25f
                text.color = white(0.9f)
                c.drawText(ellipsized(item.ssid, r.right - gx - 60f), gx + 40f, cy + 9f, text)
            }
            is ControlItem.BtDeviceRow -> {
                val d = s.bt.devices.firstOrNull { it.address == item.address }
                val on = d?.connected == true
                surface(c, r, ControlCenterLayout.PICTURE_RADIUS, hot)
                val gx = r.left + 44f
                val well = RectF(gx - 24f, cy - 24f, gx + 24f, cy + 24f)
                if (on) {
                    glass.glow(c, gx, cy, 36f, Look.ACCENT, 0.5f)
                    glass.on(c, well, 24f)
                } else {
                    glass.fill(c, well, 24f, white(0.12f))
                }
                drawBtGlyph(c, gx, cy, WHITE)
                text.typeface = bold
                text.textSize = 25f
                text.color = WHITE
                c.drawText(ellipsized(item.name, r.right - gx - 70f), gx + 40f, cy - 3f, text)
                fitted(c, if (on) t(R.string.space_cc_connected) else t(R.string.space_cc_paired), gx + 40f, cy + 24f, 20f, r.right - gx - 70f, if (on) Look.ACCENT else white(0.55f), regular)
            }
            is ControlItem.Preset -> {
                // 0.5.45: a saved preset, its name; a press opens its windows.
                surface(c, r, r.height() / 2f, hot)
                iconLabel(c, r, item.name, 24f, WHITE) { x -> layoutGlyph.draw(c, ArrangeKind.GRID, RectF(x - 16f, cy - 13f, x + 16f, cy + 13f), white(0.5f), Look.HELD) }
            }
            ControlItem.SavePreset -> {
                // 0.5.45: save the windows open now, in the accent, so it reads apart from the presets.
                val pill = r.height() / 2f
                glass.fill(c, r, pill, Look.alpha(Look.ACCENT, (if (hot && z.enabled) 0.28f else 0.13f) * dim))
                glass.rim(c, r, pill, RIM, dim)
                centred(c, if (s.presets.isEmpty()) t(R.string.space_cc_save_windows) else t(R.string.space_cc_save_current), cx, cy + 9f, 24f, Look.alpha(Look.ACCENT_INK, dim), maxW = r.width() - PILL_TEXT_PAD)
            }
        }
    }

    /** 0.5.46: a pill filled in the accent with [label]. */
    private fun filledButton(c: Canvas, z: ControlZone, hot: Boolean, label: String) {
        val r = rect(z)
        glass.halo(c, r, r.height() / 2f, 16f, Look.ACCENT, 0.18f)
        glass.on(c, r, r.height() / 2f)
        glass.rim(c, r, r.height() / 2f, RIM)
        centred(c, label, r.centerX(), r.centerY() + 9f, 25f, WHITE, maxW = r.width() - 40f)
    }

    /** 0.5.46: an outlined pill with [label]. */
    private fun outlineButton(c: Canvas, z: ControlZone, hot: Boolean, label: String) {
        val r = rect(z)
        surface(c, r, r.height() / 2f, hot, 0.05f)
        centred(c, label, r.centerX(), r.centerY() + 9f, 24f, WHITE, maxW = r.width() - 40f)
    }

    /** A mark and [name] centred together in the pill [r]; [mark] is drawn at the x given to it. */
    private fun iconLabel(c: Canvas, r: RectF, name: String, size: Float, color: Int, mark: (Float) -> Unit) {
        val room = r.width() - ICON_TEXT_PAD
        val f = TextFit.fit(name, size, room) { line, sz ->
            text.typeface = bold
            text.textSize = sz
            text.measureText(line)
        }
        text.typeface = bold
        text.textSize = f.size
        val w = text.measureText(f.text)
        val left = r.centerX() - (w + ICON_STEP) / 2f
        mark(left + 13f)
        fitted(c, name, left + ICON_STEP, r.centerY() + 9f, size, room, color, bold)
    }

    /** Recenter's mark: a ring, four ticks and a dot. */
    private fun crosshair(c: Canvas, x: Float, y: Float, k: Float, color: Int) {
        stroke.color = color
        stroke.strokeWidth = 3.2f
        stroke.strokeCap = Paint.Cap.ROUND
        val ring = k * 0.66f
        c.drawCircle(x, y, ring, stroke)
        c.drawLine(x, y - k, x, y - ring, stroke)
        c.drawLine(x, y + ring, x, y + k, stroke)
        c.drawLine(x - k, y, x - ring, y, stroke)
        c.drawLine(x + ring, y, x + k, y, stroke)
        fill.color = color
        c.drawCircle(x, y, 2.6f, fill)
    }

    private const val STRIP_RADIUS = 40f

    /** A tile that is on: the accent's light across dark glass, its well carrying the full colour. */
    private val TILE_ON = intArrayOf(0x4D5A93FF, 0x265A93FF, 0x175A5CF0)
    private val TILE_ON_STOPS = floatArrayOf(0f, 0.6f, 1f)

    /** What the controls' marks and ends take from their width; the rest is text's (TextFitLocalesTest measures with these). */
    private const val SEGMENT_TEXT_PAD = 14f
    private const val PILL_TEXT_PAD = 40f
    private const val ICON_STEP = 40f
    private const val ICON_TEXT_PAD = 84f

    private fun chevron(c: Canvas, x: Float, y: Float, color: Int) {
        stroke.color = color
        stroke.strokeWidth = 4f
        stroke.strokeCap = Paint.Cap.ROUND
        c.drawLine(x - 6f, y - 10f, x + 4f, y, stroke)
        c.drawLine(x + 4f, y, x - 6f, y + 10f, stroke)
    }

    /** 0.5.46: the notification's app icon in a circle, or its first letter on a colour from its name. */
    private fun drawIcon(c: Canvas, pkg: String, app: String, x: Float, y: Float, radius: Float) {
        val bmp = runCatching { iconOf(pkg) }.getOrNull()
        if (bmp != null) {
            c.drawBitmap(bmp, null, RectF(x - radius, y - radius, x + radius, y + radius), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            return
        }
        val hue = (app.hashCode() and 0x7fffffff) % 360
        fill.color = Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.55f, 0.75f))
        c.drawCircle(x, y, radius, fill)
        centred(c, app.take(1).uppercase(), x, y + 10f, 28f, WHITE)
    }

    /** 0.5.46: Wi-Fi's fan, [bars] of 4 lit, its point at [x], [y]. */
    private fun drawWifiGlyph(c: Canvas, x: Float, y: Float, bars: Int, color: Int) {
        stroke.strokeWidth = 4.5f
        stroke.strokeCap = Paint.Cap.ROUND
        for (i in 1..3) {
            stroke.color = if (bars > i) color else Color.argb(70, 255, 255, 255)
            val rr = 9f * i + 4f
            c.drawArc(RectF(x - rr, y - rr, x + rr, y + rr), 225f, 90f, false, stroke)
        }
        fill.color = if (bars > 0) color else Color.argb(70, 255, 255, 255)
        c.drawCircle(x, y, 4f, fill)
    }

    /** 0.5.46: the Bluetooth rune, centred on [x], [y]. */
    private fun drawBtGlyph(c: Canvas, x: Float, y: Float, color: Int) {
        stroke.color = color
        stroke.strokeWidth = 3.5f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        val h = 13f
        val w = 7f
        val path = android.graphics.Path().apply {
            moveTo(x - w, y - h / 2f)
            lineTo(x + w, y + h / 2f)
            lineTo(x, y + h)
            lineTo(x, y - h)
            lineTo(x + w, y - h / 2f)
            lineTo(x - w, y + h / 2f)
        }
        c.drawPath(path, stroke)
    }

    /** [s] cut to [maxW] pixels at the current text size, with an ellipsis when cut. */
    private fun ellipsized(s: String, maxW: Float): String {
        if (text.measureText(s) <= maxW) return s
        var n = s.length
        while (n > 1 && text.measureText(s.take(n) + "\u2026") > maxW) n--
        return s.take(n) + "\u2026"
    }

    /** The toggle tiles' marks: a phone for Spatial Mouse, an open hand, a head with a dot, a magnet like snap. */
    private fun drawToggleGlyph(c: Canvas, item: ControlItem, x: Float, y: Float, color: Int) {
        stroke.color = color
        stroke.strokeWidth = 4f
        stroke.strokeCap = Paint.Cap.ROUND
        fill.color = color
        when (item) {
            // 0.5.46: Wi-Fi's fan and the Bluetooth rune.
            ControlItem.Wifi -> {
                c.save()
                c.scale(0.74f, 0.74f, x, y)
                drawWifiGlyph(c, x, y + 15f, 4, color)
                c.restore()
            }
            ControlItem.Bluetooth -> drawBtGlyph(c, x, y, color)
            ControlItem.SpatialMouse -> {
                c.drawRoundRect(RectF(x - 9f, y - 15f, x + 9f, y + 15f), 5f, 5f, stroke)
                c.drawCircle(x, y - 22f + 4f, 0f, fill)
                c.drawLine(x + 13f, y - 18f, x + 19f, y - 24f, stroke)
            }
            ControlItem.Hands -> {
                val hand = FlipSpacesApp.app.getDrawable(R.drawable.ic_gesture_on)?.mutate() ?: return
                hand.setTint(color)
                hand.setBounds((x - 19f).toInt(), (y - 19f).toInt(), (x + 19f).toInt(), (y + 19f).toInt())
                hand.draw(c)
            }
            ControlItem.CursorFollowsHead -> {
                c.drawCircle(x, y, 13f, stroke)
                c.drawCircle(x, y, 4f, fill)
            }
            else -> {
                c.drawRoundRect(RectF(x - 15f, y - 10f, x - 2f, y + 10f), 3f, 3f, stroke)
                c.drawRoundRect(RectF(x + 2f, y - 10f, x + 15f, y + 10f), 3f, 3f, fill)
            }
        }
    }
}
