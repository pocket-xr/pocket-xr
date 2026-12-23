package com.hayeco.flipspaces.spatial

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.spatial.DpRect
import com.hayeco.flipspaces.core.spatial.LauncherButton
import com.hayeco.flipspaces.core.spatial.LauncherGrid
import com.hayeco.flipspaces.core.spatial.LauncherIconShape
import com.hayeco.flipspaces.core.spatial.LauncherItem
import com.hayeco.flipspaces.core.spatial.LauncherMenuItem
import com.hayeco.flipspaces.core.spatial.LauncherMenuLook
import com.hayeco.flipspaces.core.spatial.Mat4
import com.hayeco.flipspaces.core.spatial.PhoneStatus
import com.hayeco.flipspaces.core.spatial.XrLauncher
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.LookTween
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 0.5.25 (Mike: "The app launcher must look exactly like, and work exactly like, the Android XR app
 * launcher, with a perfectly transparent background"): draws [XrLauncher] on its panel plane. Nothing
 * behind it: no backing, plate, blur, border or scrim; icons, labels and the clock float in the room.
 * Each app's own icon is drawn in the phone's icon shape (adaptive
 * icons' layers cut by its mask, 1.2.10: older and icon pack icons fitted to it, never on white); every glyph here (the indicator's
 * pin, the menu's info and pin icons, the buttons, the magnifier) is drawn with Canvas strokes, no copied
 * artwork. Text and icons are baked into textures at [PX_PER_DP] and only uploaded (no framebuffer or
 * viewport changes, so it is safe inside the eye passes). GL thread only, except the icon loader.
 */
internal class LauncherGl(private val context: Context) {
    /** Baked textures by content, least recently used first; ids belong to [glContext]. */
    private val textures = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean {
            if (size <= MAX_TEXTURES) return false
            GlKit.deleteTexture(eldest.value)
            return true
        }
    }
    private var glContext: EGLContext? = null

    private val icons = ConcurrentHashMap<String, Bitmap>()
    private val iconsLoading = ConcurrentHashMap.newKeySet<String>()
    private val iconLoader = Executors.newSingleThreadExecutor { Thread(it, "launcher-icons") }

    // 0.5.68: the bundled Inter ([com.hayeco.flipspaces.ui.LookType]) in place of the system sans-serif.
    private val medium: Typeface get() = com.hayeco.flipspaces.ui.LookType.medium
    private val regular: Typeface get() = com.hayeco.flipspaces.ui.LookType.regular

    /** New textures this frame may still bake ([UPLOADS_PER_FRAME]); the rest come on the next frames. */
    private var uploadsLeft = 0
    private var budgetMs = -1L

    private var clockKeyMs = -1L
    private var dateText = ""
    private var clockText = ""

    /** Draws the launcher for this eye; [rowFix] is the renderer's per-row pose fix (null: one pose). */
    fun draw(l: XrLauncher, viewProj: Mat4, nowMs: Long, rowFix: FloatArray?, viewOn: Boolean) {
        if (!l.visible(nowMs)) return
        checkContext()
        // Both eyes of a frame share one budget, so they draw the same set.
        if (nowMs != budgetMs) {
            budgetMs = nowMs
            uploadsLeft = UPLOADS_PER_FRAME
        }
        val panelAlpha = l.alpha(nowMs)
        if (panelAlpha <= 0.002f) return
        val s = l.scale(nowMs)
        val at = l.placement
        fun mvp(r: DpRect) = viewProj * at.model(r, s)
        // Unreleased (launcher redesign): as it opens, each thing arrives a moment after the one above it, coming forward
        // from a little further away ([XrLauncher.arrival]).
        fun away(r: DpRect) = 1f - l.arrival(r, nowMs)
        fun arriving(r: DpRect, gone: Float) = lifted(viewProj, at.model(if (gone > 0f) r.scaled(1f - ARRIVE_SHRINK * gone) else r, s), -ARRIVE_DEPTH * gone)

        // The home tray's date and clock go with page 0's look.
        val tray = l.trayLook()
        if (tray.alpha > 0.01f) {
            updateClock()
            // 0.5.100: the date line also carries the phone's status: Wi-Fi, cell bars, battery percent and bar.
            val dateRect = tray.apply(DpRect(LauncherGrid.PANEL_W / 2f - STATUS_W / 2f, LauncherGrid.DATE_Y - STATUS_H / 2f, STATUS_W, STATUS_H))
            val clockRect = tray.apply(DpRect(LauncherGrid.PANEL_W / 2f - CLOCK_W / 2f, LauncherGrid.CLOCK_Y - CLOCK_H / 2f, CLOCK_W, CLOCK_H))
            if (dateRect.cx <= tray.clipRight) {
                val gone = away(dateRect)
                val trayAlpha = panelAlpha * tray.alpha
                texture(arriving(dateRect, gone), dateStatusTexture(dateText, status.current()), trayAlpha * (1f - gone), rowFix)
                val clockGone = away(clockRect)
                glow(arriving(clockRect.scaled(1.15f), clockGone), Look.ACCENT, trayAlpha * 0.10f * (1f - clockGone), rowFix)
                texture(arriving(clockRect, clockGone), baked("clock:$clockText", CLOCK_W, CLOCK_H) { c, px -> art.clock(c, px, CLOCK_W, CLOCK_H, clockText) }, trayAlpha * (1f - clockGone), rowFix)
                if (l.buttons.isNotEmpty()) {
                    val dockRect = tray.apply(LauncherGrid.dock(l.buttons.size))
                    val dockGone = away(dockRect)
                    texture(arriving(dockRect, dockGone), dockTexture(l.buttons.map { nameOf(it, viewOn) }), trayAlpha * (1f - dockGone), rowFix)
                }
            }
        }

        val focus = l.focusKey
        val pressedKey = l.hovered
        for (p in l.placed()) {
            val gone = away(p.rect)
            val a = panelAlpha * p.alpha * (1f - gone)
            if (a <= 0.002f) continue
            when (val item = p.item) {
                is LauncherItem.App -> {
                    // Keyboard focus, a 16 dp rounded cell: 1.6.78, a light tile with a bright rim (it was near-black, which
                    // the glasses show as clear).
                    val keyed = item.key == focus
                    if (keyed) color(mvp(p.rect), LauncherGrid.FOCUS_COLOR, a, LauncherGrid.FOCUS_RADIUS * p.scale, p.rect, rowFix, rim = LauncherGrid.FOCUS_RIM)
                    // Hover scales the icon alone to 1.1.
                    val iconScale = l.iconScale(item.key, nowMs)
                    val icon = p.icon.scaled(iconScale * (1f - ARRIVE_SHRINK * gone))
                    // 0.5.72 (Mike: "more amazing depth effects", and the same look for the menu the palm and pinch open): the
                    // hovered icon also rises toward the eyes, real depth in side by side 3D, with a soft bloom of light behind it;
                    // its label rises half as far. The layout and the transparent background stay as in 0.5.25.
                    // 1.6.78: the keyboard's focus rises and glows as a hover does.
                    val hov = if (keyed) 1f else ((iconScale - 1f) / ICON_HOVER_GROWTH).coerceIn(0f, 1f)
                    if (hov > 0.01f) glow(lifted(viewProj, at.model(icon.scaled(ICON_GLOW), s), Look.DEPTH_CONTROLS * hov), Look.HELD, a * ICON_GLOW_ALPHA * hov, rowFix)
                    iconTexture(item.app)?.let { texture(lifted(viewProj, at.model(icon, s), Look.DEPTH_CONTROLS * hov - ARRIVE_DEPTH * gone), it, a, rowFix) }
                    val label = XrLauncher.labelOf(item.app)
                    texture(lifted(viewProj, at.model(p.label, s), Look.DEPTH_CONTROLS * hov / 2f - ARRIVE_DEPTH * gone), labelTexture(label), a, rowFix)
                }
                is LauncherItem.Button -> {
                    // The ripple's hover and focus layer (white). 0.5.72: eased, and the button rises and glows.
                    val lit = item.key in pressedKey || item.key == focus
                    // Asked by both eyes with the frame's time, it steps once ([LookTween]).
                    val hov = buttonLooks.getOrPut(item.key) { LookTween() }.at(lit, nowMs)
                    val lift = Look.DEPTH_HOVER * 2f * hov - ARRIVE_DEPTH * gone
                    val face = p.rect.scaled((1f + BUTTON_HOVER_GROWTH * hov) * (1f - ARRIVE_SHRINK * gone))
                    if (hov > 0.01f) glow(lifted(viewProj, at.model(p.rect.scaled(ICON_GLOW), s), lift), Look.INK, a * ICON_GLOW_ALPHA * hov, rowFix)
                    // PC VR: a soft blue glow that slowly breathes behind it, so it reads as Pocket XR's own doorway.
                    if (item.button == LauncherButton.PC_VR) {
                        val breath = 0.5f + 0.5f * kotlin.math.sin(nowMs * (2.0 * Math.PI / PcVrButtonLook.PC_VR_BREATH_MS)).toFloat()
                        glow(lifted(viewProj, at.model(p.rect.scaled(PcVrButtonLook.PC_VR_GLOW_SCALE), s), lift), PcVrButtonLook.PC_VR_GLOW, a * (PcVrButtonLook.PC_VR_GLOW_MIN + PcVrButtonLook.PC_VR_GLOW_RANGE * breath), rowFix)
                    }
                    texture(lifted(viewProj, at.model(face, s), lift), buttonTexture(item.button, stateOf(item.button, viewOn) == true), a, rowFix)
                    if (hov > 0.01f) {
                        val disc = face.scaled(1f - 2f * LauncherArt.BUTTON_INSET / LauncherGrid.BUTTON)
                        color(lifted(viewProj, at.model(disc, s), lift), Color.WHITE, a * BUTTON_HOVER_ALPHA * hov, disc.w / 2f, disc, rowFix, rim = Look.alpha(Look.RIM_FOCUS, a * hov))
                    }
                }
            }
        }

        // Search found nothing: say so where the grid would be.
        if (l.query.isNotEmpty() && l.matches().isEmpty() && l.searchAlpha() > 0.01f) {
            val r = DpRect(LauncherGrid.PANEL_W / 2f - 300f, LauncherGrid.MARGIN_TOP + 60f, 600f, 40f)
            texture(mvp(r), text("none", context.getString(R.string.space_launcher_no_apps), 600f, 40f, LauncherGrid.LABEL_SP, LauncherGrid.LABEL_COLOR, medium), panelAlpha * l.searchAlpha(), rowFix)
        }

        // The search card on the All apps pages.
        val searchA = l.searchAlpha() * panelAlpha
        if (searchA > 0.01f) {
            val r = LauncherGrid.search()
            // 0.5.83 (Mike: the search input "needs depth design update"): a raised glass field, half a control's lift off
            // the grid at rest, rising the rest of the way on hover with a soft bloom; its rim brightens on hover and turns
            // the accent while it holds a search.
            val hov = searchLook.at(l.searchHovered, nowMs)
            val lift = Look.DEPTH_CONTROLS * (0.5f + 0.5f * hov)
            val m = lifted(viewProj, at.model(r, s), lift)
            if (hov > 0.01f) glow(lifted(viewProj, at.model(r.scaled(1.25f), s), lift), Look.INK, searchA * 0.12f * hov, rowFix)
            val rim = when {
                l.query.isNotEmpty() -> Look.ACCENT
                else -> Look.mix(Look.RIM, Look.RIM_FOCUS, hov)
            }
            color(m, SEARCH_COLOR, searchA * (SEARCH_FILL_ALPHA + 0.15f * hov), r.h / 2f, r, rowFix, rim = Look.alpha(rim, searchA))
            texture(m, searchTexture(l.query), searchA, rowFix)
        }

        // The page indicator.
        val dots = LauncherGrid.dots(l.pageCount())
        dots.forEachIndexed { i, r ->
            // Unreleased (launcher redesign): the page shown is a lit pill, which grows out of its dot as the pages move.
            val at01 = l.dotShare(i)
            val rest = panelAlpha * LauncherGrid.DOT_INACTIVE_ALPHA * (1f - at01)
            if (rest > 0.01f) if (i == 0) texture(mvp(r), pinTexture(), rest, rowFix) else color(mvp(r), INDICATOR_COLOR, rest, r.w / 2f, r, rowFix)
            if (at01 > 0.01f) {
                val w = LauncherGrid.DOT + (LauncherGrid.DOT_ACTIVE_W - LauncherGrid.DOT) * at01
                val pill = DpRect(r.cx - w / 2f, r.cy - LauncherGrid.DOT / 2f, w, LauncherGrid.DOT)
                glow(mvp(DpRect(pill.cx - w, pill.cy - w * 0.6f, 2f * w, 1.2f * w)), Look.ACCENT, panelAlpha * 0.35f * at01, rowFix)
                texture(mvp(pill), baked("pagepill", LauncherGrid.DOT_ACTIVE_W, LauncherGrid.DOT) { c, px -> art.pagePill(c, px, LauncherGrid.DOT_ACTIVE_W, LauncherGrid.DOT) }, panelAlpha * at01, rowFix)
            }
        }

        // The edge buttons that turn a page, for a hand or a pointer that would rather press than swipe.
        for (next in listOf(false, true)) {
            val look = (if (next) turnNext else turnBack).at(l.turnOffered(next), nowMs)
            if (look < 0.01f) continue
            val hov = (if (next) turnNextHover else turnBackHover).at(l.turnHovered == next, nowMs)
            val r = LauncherGrid.turn(next)
            val gone = away(r)
            val a = panelAlpha * look * (1f - gone) * (TURN_REST_ALPHA + (1f - TURN_REST_ALPHA) * hov)
            val lift = Look.DEPTH_HOVER * 2f * hov - ARRIVE_DEPTH * gone
            if (hov > 0.01f) glow(lifted(viewProj, at.model(r.scaled(ICON_GLOW), s), lift), Look.HELD, a * ICON_GLOW_ALPHA * hov, rowFix)
            texture(lifted(viewProj, at.model(r.scaled(1f + BUTTON_HOVER_GROWTH * hov), s), lift), baked("turn:$next", r.w, r.h) { c, px -> art.turn(c, px, r.w, next) }, a, rowFix)
        }

        // The long press menu.
        l.menu?.let { m ->
            val ma = m.alpha(nowMs) * panelAlpha
            if (ma > 0.002f) {
                // 0.5.72: the long press menu's card in the tokens' glass rim, lifted off the grid.
                color(lifted(viewProj, at.model(m.card, s), Look.DEPTH_DIALOG), LauncherMenuLook.COLOR, ma, LauncherMenuLook.RADIUS, m.card, rowFix, rim = Look.alpha(Look.RIM_FOCUS, ma))
                m.items.forEachIndexed { i, item ->
                    val row = m.row(i)
                    if (l.menuHoverRow == i) color(lifted(viewProj, at.model(row, s), Look.DEPTH_DIALOG), LauncherGrid.LABEL_COLOR, ma * LauncherMenuLook.HOVER_ALPHA, row.h / 2f, row, rowFix)
                    texture(lifted(viewProj, at.model(row, s), Look.DEPTH_DIALOG), menuRowTexture(item), ma, rowFix)
                }
            }
        }

        // Depth's tooltip after 700 ms, under the dock: what the short name under the button leaves out.
        l.tooltip(nowMs)?.takeIf { it == LauncherButton.VIEW }?.let { b ->
            val button = l.placed().firstOrNull { (it.item as? LauncherItem.Button)?.button == b } ?: return@let
            val w = tooltipWidthDp(b.label)
            val r = DpRect(button.rect.cx - w / 2f, LauncherGrid.DOCK_BOTTOM + 4f, w, 32f)
            color(mvp(r), LauncherMenuLook.COLOR, panelAlpha * 0.95f, r.h / 2f, r, rowFix, rim = Look.alpha(Look.RIM, panelAlpha))
            texture(mvp(r), text("tip:${b.label}", b.label, w, 32f, LauncherMenuLook.TEXT_SP, Color.WHITE, regular), panelAlpha, rowFix)
        }
        GLES30.glBlendFunc(GlKit.BLEND_SRC, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    /** The name under a round button, with its state where it has one ("3D", a dot, "On"). */
    private fun nameOf(b: LauncherButton, viewOn: Boolean): String {
        val name = if (b == LauncherButton.VIEW) context.getString(R.string.space_launcher_depth) else b.label
        val on = stateOf(b, viewOn) ?: return name
        return "$name \u00B7 ${context.getString(if (on) R.string.space_on else R.string.space_off)}"
    }

    /** The Space ends (any thread): the icon loader stops; the textures go with the GL context. */
    fun stop() {
        iconLoader.shutdownNow()
        status.stop()
    }

    private val art = LauncherArt()

    /** 0.5.100: the phone's battery, cell and Wi-Fi, read off the GL thread. */
    private val status = PhoneStatusReader(context)

    private fun dateStatusTexture(date: String, s: PhoneStatus): Int =
        baked("datestatus:$date:${s.key}", STATUS_W, STATUS_H) { c, px -> art.dateStatus(c, px, STATUS_W, STATUS_H, date, s) }

    // ---- drawing ----

    /** A premultiplied bitmap texture (what GLUtils uploads), so its edges blend without a dark fringe. */
    private fun texture(mvp: Mat4, id: Int, alpha: Float, rowFix: FloatArray?) {
        if (id == 0) return
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        val prog = GlKit.flat
        GLES30.glUseProgram(prog.id)
        GlKit.applyRow(prog, rowFix)
        GLES30.glUniformMatrix4fv(prog.mvp, 1, false, mvp.m, 0)
        GLES30.glUniformMatrix4fv(prog.tex, 1, false, GlKit.FLIP_Y, 0)
        GLES30.glUniform4f(prog.tint, alpha, alpha, alpha, alpha)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glUniform1i(prog.sampler, 0)
        GlKit.drawQuad()
    }

    /** A flat colour over [r], its corners rounded by [radiusDp] (half the height: a pill; half a square: a circle). */
    private fun color(mvp: Mat4, argb: Int, alpha: Float, radiusDp: Float, r: DpRect, rowFix: FloatArray?, rim: Int = 0) {
        GLES30.glBlendFunc(GlKit.BLEND_SRC, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        val prog = GlKit.color
        GLES30.glUseProgram(prog.id)
        GlKit.applyRow(prog, rowFix)
        GlKit.applyRound(prog, radiusDp, r.w, r.h)
        // 0.5.72: the tokens' hairline rim, about 1.5 of the glasses' pixels at the launcher's 1 m (1 dp is 0.7 mm there).
        if (rim ushr 24 != 0) GlKit.applyRim(prog, rim, 1f)
        GLES30.glUniformMatrix4fv(prog.mvp, 1, false, mvp.m, 0)
        GLES30.glUniformMatrix4fv(prog.tex, 1, false, GlKit.IDENTITY, 0)
        GLES30.glUniform4f(prog.color, Color.red(argb) / 255f, Color.green(argb) / 255f, Color.blue(argb) / 255f, Color.alpha(argb) / 255f * alpha)
        GLES30.glUniform1f(prog.circle, 0f)
        GlKit.drawQuad()
    }

    /** 0.5.72: a soft bloom of light ([GlKit.CIRCLE_GLOW]) in the quad of [mvp]. */
    private fun glow(mvp: Mat4, argb: Int, alpha: Float, rowFix: FloatArray?) {
        GLES30.glBlendFunc(GlKit.BLEND_SRC, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        val prog = GlKit.color
        GLES30.glUseProgram(prog.id)
        GlKit.applyRow(prog, rowFix)
        GLES30.glUniformMatrix4fv(prog.mvp, 1, false, mvp.m, 0)
        GLES30.glUniformMatrix4fv(prog.tex, 1, false, GlKit.IDENTITY, 0)
        GLES30.glUniform4f(prog.color, Color.red(argb) / 255f, Color.green(argb) / 255f, Color.blue(argb) / 255f, Color.alpha(argb) / 255f * alpha)
        GLES30.glUniform1f(prog.circle, GlKit.CIRCLE_GLOW)
        GlKit.drawQuad()
        GLES30.glUniform1f(prog.circle, 0f)
    }

    /**
     * 0.5.72: [viewProj] times [model] brought [share] of its distance nearer, scaled about the eyes' point (the room's origin)
     * as the windows' controls are (SpaceRenderer.lift): the same place and size, only nearer in 3D.
     */
    private fun lifted(viewProj: Mat4, model: Mat4, share: Float): Mat4 {
        if (share == 0f) return viewProj * model
        val k = 1f - share
        val m = model.m.copyOf()
        for (col in 0..3) for (row in 0..2) m[col * 4 + row] *= k
        return viewProj * Mat4(m)
    }

    /** 0.5.83: the search card's hover, eased. */
    private val searchLook = LookTween()

    /** The edge buttons coming and going, and their hover, eased. */
    private val turnBack = LookTween(Look.ENTER_MS, Look.EXIT_MS)
    private val turnNext = LookTween(Look.ENTER_MS, Look.EXIT_MS)
    private val turnBackHover = LookTween()
    private val turnNextHover = LookTween()

    /** 0.5.72: each round button's hover, eased. */
    private val buttonLooks = HashMap<String, LookTween>()

    // ---- textures ----

    /** A new EGL context (the surface was recreated): every texture id went with the old one. */
    private fun checkContext() {
        val now = EGL14.eglGetCurrentContext()
        if (now == glContext) return
        glContext = now
        // The ids belong to the old context: forget them without deleting.
        val ids = textures.keys.toList()
        ids.forEach { textures.remove(it) }
    }

    private fun upload(bitmap: Bitmap): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        return ids[0]
    }

    /** The texture baked for [key], drawing it with [paint] into a [wDp] x [hDp] transparent bitmap the first time. */
    private fun baked(key: String, wDp: Float, hDp: Float, paint: (Canvas, Float) -> Unit): Int {
        textures[key]?.let { return it }
        if (uploadsLeft <= 0) return 0
        uploadsLeft--
        val bmp = Bitmap.createBitmap((wDp * PX_PER_DP).toInt().coerceAtLeast(1), (hDp * PX_PER_DP).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        paint(Canvas(bmp), PX_PER_DP)
        val id = upload(bmp)
        bmp.recycle()
        textures[key] = id
        return id
    }

    /** One line of text centred in a [wDp] x [hDp] box. */
    private fun text(kind: String, value: String, wDp: Float, hDp: Float, sp: Float, argb: Int, face: Typeface): Int =
        baked("$kind:$value:$argb", wDp, hDp) { c, px ->
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = face
                textSize = sp * px
                color = argb
                textAlign = Paint.Align.CENTER
            }
            val fm = p.fontMetrics
            val y = hDp * px / 2f - (fm.ascent + fm.descent) / 2f
            c.drawText(TextUtils.ellipsize(value, p, wDp * px, TextUtils.TruncateAt.END).toString(), wDp * px / 2f, y, p)
        }

    /**
     * The label, 160 dp wide, 16 sp medium, 22 sp lines, centred, at most two lines with an end
     * ellipsis, near-white with no shadow or outline.
     */
    private fun labelTexture(label: String): Int =
        baked("label:$label", LauncherGrid.LABEL_W, LauncherGrid.LABEL_LINE_SP * LauncherGrid.LABEL_LINES) { c, px ->
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = medium
                textSize = LauncherGrid.LABEL_SP * px
                color = LauncherGrid.LABEL_COLOR
            }
            val lineH = LauncherGrid.LABEL_LINE_SP * px
            val natural = p.fontMetrics.let { it.descent - it.ascent }
            val layout = StaticLayout.Builder.obtain(label, 0, label.length, p, (LauncherGrid.LABEL_W * px).toInt())
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(LauncherGrid.LABEL_LINES)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .setLineSpacing(lineH - natural, 1f)
                .build()
            c.save()
            c.translate(0f, (lineH - natural) / 2f)
            layout.draw(c)
            c.restore()
        }

    /**
     * 1.2.8 (Discussion #24: icons "pixelated on the edges"): the size app icons are baked at, their size in the glasses' own
     * pixels ([com.hayeco.flipspaces.core.spatial.LauncherIconRaster], set by the renderer for each view). A new size
     * drops the icons baked at the old one. GL thread.
     */
    var iconPx: Int = (LauncherGrid.ICON * PX_PER_DP).toInt()
        set(value) {
            if (value == field || value <= 0) return
            field = value
            textures.keys.filter { it.startsWith("icon:") }.forEach { k -> textures.remove(k)?.let(GlKit::deleteTexture) }
            icons.values.forEach { it.recycle() }
            icons.clear()
            iconsLoading.clear()
        }

    /** The app's icon in the phone's icon shape, once loaded off the GL thread; null until then. */
    private fun iconTexture(app: AppEntry): Int? {
        val size = iconPx
        val key = "icon:$size:${app.key}"
        val loadKey = "${app.key}@$size"
        textures[key]?.let { return it }
        val bmp = if (uploadsLeft > 0) icons.remove(loadKey) else null
        if (bmp != null) {
            uploadsLeft--
            val id = upload(bmp)
            bmp.recycle()
            iconsLoading.remove(loadKey)
            textures[key] = id
            return id
        }
        if (!iconLoader.isShutdown && iconsLoading.add(loadKey)) {
            iconLoader.execute {
                runCatching { roundIcon(app, size) }.getOrNull()?.let { icons[loadKey] = it } ?: iconsLoading.remove(loadKey)
            }
        }
        return null
    }

    /**
     * 1.2.8: the activity's icon from the app's own resources at the highest density (xxxhdpi) when the phone's density
     * gives one smaller than [px], so a bitmap icon is not scaled up; else what Android gives (a theme's or icon pack's
     * replacement included).
     */
    private fun sourceIcon(app: AppEntry, px: Int): Drawable {
        val pm = context.packageManager
        val cn = ComponentName(app.packageName, app.activityName)
        val d = pm.getActivityIcon(cn)
        if (d is AdaptiveIconDrawable || d.intrinsicWidth >= px) return d
        return runCatching {
            val info = pm.getActivityInfo(cn, 0)
            pm.getResourcesForApplication(info.applicationInfo).getDrawableForDensity(info.iconResource, android.util.DisplayMetrics.DENSITY_XXXHIGH, null)
        }.getOrNull()?.takeIf { it.intrinsicWidth > d.intrinsicWidth } ?: d
    }

    /**
     * 1.2.10 (Discussion #24, second report: "some square, some icon pack icons sitting in a white circle"): every icon in
     * the phone's own icon shape ([iconShape]). An adaptive icon's background and foreground (108 x 108 dp layers whose
     * middle 72 dp is the visible icon) are drawn 1.5 times the shape and cut to it. A legacy or icon pack bitmap is no
     * longer put on a white disc: [LauncherIconShape] says whether it is already a solid shape, scaled to cover the shape
     * with its own edge colour behind it, or a glyph, fitted on a dimmed plate in its own hue. Either way it is drawn
     * straight from the drawable at its final size, not from a copy scaled again.
     *
     * 1.2.8 (Discussion #24: edges "pixelated"): the shape is cut with an anti-aliased mask (DST_IN), not clipPath, whose
     * edge is not anti-aliased; it stops a pixel short of the bitmap's edge so the texture's border is transparent and
     * filtering has nothing opaque to smear there; and the bitmap is [size] square, the icon's size on the glasses.
     */
    private fun roundIcon(app: AppEntry, size: Int): Bitmap? {
        val d: Drawable = sourceIcon(app, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val shape = iconShape(size)
        val box = ICON_EDGE_PX
        val side = size - 2f * ICON_EDGE_PX
        if (d is AdaptiveIconDrawable) {
            val inset = size / 4
            for (layer in listOf(d.background, d.foreground)) {
                layer ?: continue
                layer.setBounds(-inset, -inset, size + inset, size + inset)
                layer.draw(c)
            }
        } else {
            (d as? android.graphics.drawable.BitmapDrawable)?.setFilterBitmap(true)
            // Measured at the icon's own size, then drawn again at its place, so nothing is scaled twice.
            val probe = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size)
            d.draw(Canvas(probe))
            val px = IntArray(size * size)
            probe.getPixels(px, 0, size, 0, 0, size, size)
            probe.recycle()
            val fit = LauncherIconShape.legacy(px, size, size) ?: return bmp
            c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LauncherIconShape.backdrop(fit) })
            val dst = LauncherIconShape.destination(fit, box, box, side)
            val k = (dst[2] - dst[0]) / fit.width
            d.setBounds(
                Math.round(dst[0] - fit.left * k), Math.round(dst[1] - fit.top * k),
                Math.round(dst[0] + (size - fit.left) * k), Math.round(dst[1] + (size - fit.top) * k),
            )
            d.draw(c)
        }
        // Unreleased (launcher redesign): the same light along its edge as every other surface has.
        art.iconRim(c, shape, size)
        val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        c.drawPath(shape, mask)
        return bmp
    }

    /**
     * 1.2.10: the phone's adaptive icon shape (its icon mask, as its own launcher cuts icons) a pixel inside a [size]
     * square; a circle if the phone gives none.
     */
    private fun iconShape(size: Int): Path {
        val inner = (size - 2f * ICON_EDGE_PX).toInt().coerceAtLeast(1)
        val p = runCatching {
            val a = AdaptiveIconDrawable(ColorDrawable(Color.TRANSPARENT), ColorDrawable(Color.TRANSPARENT))
            a.setBounds(0, 0, inner, inner)
            Path(a.iconMask).takeUnless { it.isEmpty }
        }.getOrNull() ?: Path().apply { addCircle(inner / 2f, inner / 2f, inner / 2f, Path.Direction.CW) }
        p.offset(ICON_EDGE_PX, ICON_EDGE_PX)
        return p
    }

    /** A round button's glass and glyph; [on] when what it switches is on. */
    private fun buttonTexture(b: LauncherButton, on: Boolean): Int {
        val pcvr = com.hayeco.flipspaces.pcvr.PcVrTileStatus.state
        return baked("button:${b.name}:$on:$pcvr", LauncherGrid.BUTTON, LauncherGrid.BUTTON) { c, px -> art.button(c, px, LauncherGrid.BUTTON, b, on, pcvr) }
    }

    /** What the round button switches is on: Steady mode, or 3D ([viewOn]). Null for a button that only opens something. */
    private fun stateOf(b: LauncherButton, viewOn: Boolean): Boolean? = when (b) {
        LauncherButton.STEADY -> GlassesDisplayControl.steadyOn
        LauncherButton.VIEW -> viewOn
        else -> null
    }

    /** The glass behind the round buttons with each one's name under it, in one texture. */
    private fun dockTexture(names: List<String>): Int {
        val r = LauncherGrid.dock(names.size)
        return baked("dock:${names.joinToString("|")}", r.w, r.h) { c, px -> art.dock(c, px, r, names) }
    }

    /** Page 0's indicator, a 12 x 16 dp push pin, drawn as a filled outline. */
    private fun pinTexture(): Int = baked("pin", LauncherGrid.PIN_W, LauncherGrid.PIN_H) { c, px ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INDICATOR_COLOR }
        pinPath(c, p, 0f, 0f, px, px)
    }

    /** The search card's magnifier, then the query (or the hint) and, with a query, a clear cross. */
    private fun searchTexture(query: String): Int = baked("search:$query", LauncherGrid.SEARCH_W, LauncherGrid.SEARCH_H) { c, px ->
        val h = LauncherGrid.SEARCH_H * px
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * px
            strokeCap = Paint.Cap.ROUND
            color = LauncherGrid.LABEL_COLOR
        }
        // The magnifier, 24 dp, 20 dp from the left.
        val mx = 20f * px + 10f * px
        val my = h / 2f - 2f * px
        c.drawCircle(mx, my, 7f * px, stroke)
        c.drawLine(mx + 5f * px, my + 5f * px, mx + 11f * px, my + 11f * px, stroke)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = regular
            textSize = LauncherGrid.LABEL_SP * px
            color = if (query.isEmpty()) Color.argb(178, 0xC4, 0xC6, 0xCF) else LauncherGrid.LABEL_COLOR
        }
        val fm = p.fontMetrics
        val textLeft = 56f * px
        val textRight = (LauncherGrid.SEARCH_W - if (query.isEmpty()) 24f else LauncherGrid.SEARCH_H) * px
        val shown = if (query.isEmpty()) context.getString(R.string.space_launcher_search_apps) else TextUtils.ellipsize(query, p, textRight - textLeft, TextUtils.TruncateAt.START).toString()
        c.drawText(shown, textLeft, h / 2f - (fm.ascent + fm.descent) / 2f, p)
        if (query.isNotEmpty()) {
            val cx = (LauncherGrid.SEARCH_W - LauncherGrid.SEARCH_H / 2f) * px
            val r = 6f * px
            c.drawLine(cx - r, h / 2f - r, cx + r, h / 2f + r, stroke)
            c.drawLine(cx + r, h / 2f - r, cx - r, h / 2f + r, stroke)
        }
    }

    /** One menu row's outline icon (24 dp, 20 dp in from the card) and its white 14 sp label. */
    private fun menuRowTexture(item: LauncherMenuItem): Int {
        val w = LauncherMenuLook.WIDTH - 2 * LauncherMenuLook.ROW_MARGIN
        return baked("menu:${item.name}", w, LauncherMenuLook.ROW_H) { c, px ->
            val iconLeft = (LauncherMenuLook.PAD_LEFT - LauncherMenuLook.ROW_MARGIN) * px
            val cy = LauncherMenuLook.ROW_H * px / 2f
            val icon = LauncherMenuLook.ICON * px
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f * px
                strokeCap = Paint.Cap.ROUND
                color = Color.WHITE
            }
            when (item) {
                LauncherMenuItem.APP_INFO -> {
                    val cx = iconLeft + icon / 2f
                    c.drawCircle(cx, cy, 9f * px, stroke)
                    c.drawLine(cx, cy - 1f * px, cx, cy + 5f * px, stroke)
                    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                    c.drawCircle(cx, cy - 4.5f * px, 1.3f * px, dot)
                }
                LauncherMenuItem.PIN, LauncherMenuItem.UNPIN -> {
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                    // The 12 x 16 pin drawn at 1.25 times in the 24 dp box.
                    val k = 1.25f * px
                    pinPath(c, fill, iconLeft + (icon - 12f * k) / 2f, cy - 8f * k, k, k)
                    if (item == LauncherMenuItem.UNPIN) c.drawLine(iconLeft + 2f * px, cy - 10f * px, iconLeft + icon - 2f * px, cy + 10f * px, stroke)
                }
            }
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = regular
                textSize = LauncherMenuLook.TEXT_SP * px
                color = Color.WHITE
            }
            val fm = p.fontMetrics
            c.drawText(item.label, iconLeft + icon + LauncherMenuLook.ICON_GAP * px, cy - (fm.ascent + fm.descent) / 2f, p)
        }
    }

    private fun tooltipWidthDp(label: String): Float {
        val p = Paint().apply {
            typeface = regular
            textSize = LauncherMenuLook.TEXT_SP
        }
        return p.measureText(label) + 24f
    }

    /** The clock, the date and the phone's status, which the Control Center's header shows too. GL thread. */
    fun clock(): String {
        updateClock()
        return clockText
    }

    fun date(): String {
        updateClock()
        return dateText
    }

    fun phoneStatus(): PhoneStatus = status.current()

    private fun updateClock() {
        val minute = System.currentTimeMillis() / 60_000L
        if (minute == clockKeyMs) return
        clockKeyMs = minute
        val locale = java.util.Locale.getDefault()
        val now = java.util.Date()
        dateText = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale).format(now)
        val pattern = if (android.text.format.DateFormat.is24HourFormat(context)) "H:mm" else "h:mm"
        clockText = java.text.SimpleDateFormat(pattern, locale).format(now)
    }

    private object PcVrButtonLook {
        /** PC VR's breathing glow: one slow breath, a soft blue, low and never gone. */
        const val PC_VR_BREATH_MS = 3_200.0
        const val PC_VR_GLOW_SCALE = 1.55f
        const val PC_VR_GLOW_MIN = 0.10f
        const val PC_VR_GLOW_RANGE = 0.14f
        val PC_VR_GLOW = Color.rgb(0x4C, 0x8D, 0xFF)
    }

    companion object {
        /** 0.5.100: the date and status line's box, dp. */
        const val STATUS_W = 760f
        const val STATUS_H = 46f

        /** The clock's box, dp. */
        const val CLOCK_W = 600f
        const val CLOCK_H = 140f

        /** Opening: how much further away (a share of the distance) and smaller a thing starts. */
        const val ARRIVE_DEPTH = 0.10f
        const val ARRIVE_SHRINK = 0.12f

        /** A round button grows this much under the pointer. */
        const val BUTTON_HOVER_GROWTH = 0.08f

        /** An edge button while nothing points at it. */
        const val TURN_REST_ALPHA = 0.7f

        /** Texture pixels a dp: the glasses show about 1.5 px a dp at 1 m, so 2 with mipmaps stays sharp. */
        const val PX_PER_DP = 2f

        /** 1.2.8: the transparent ring around a baked app icon, so its texture's border is clear. */
        const val ICON_EDGE_PX = 1f
        const val MAX_TEXTURES = 160

        /** At most this many textures baked a frame (a new page's 15 icons and labels come over a few frames). */
        const val UPLOADS_PER_FRAME = 8

        /** The active dot's colour. */
        val INDICATOR_COLOR = Color.rgb(0xE1, 0xE2, 0xE8)

        /** The search card's dark fill, at 0.75. */
        val SEARCH_COLOR = Color.rgb(0x1D, 0x20, 0x24)
        const val SEARCH_FILL_ALPHA = 0.75f

        /** The button ripple's hover layer. */
        const val BUTTON_HOVER_ALPHA = 0.12f

        /** 0.5.72: the hover growth of an icon (to 1.1), so its hover can be read back from its scale. */
        const val ICON_HOVER_GROWTH = 0.1f

        /** 0.5.72: the bloom behind a hovered icon or button, its size against the icon's, and its strength. */
        const val ICON_GLOW = 2f
        const val ICON_GLOW_ALPHA = 0.42f

        /** A 12 x 16 push pin at ([x], [y]), [kx] and [ky] px a unit: a cap, a tapered body, a bar and the needle. */
        fun pinPath(c: Canvas, p: Paint, x: Float, y: Float, kx: Float, ky: Float) {
            val path = Path()
            path.addRoundRect(RectF(x + 3f * kx, y, x + 9f * kx, y + 2f * ky), 0.6f * kx, 0.6f * ky, Path.Direction.CW)
            path.moveTo(x + 4f * kx, y + 2f * ky)
            path.lineTo(x + 8f * kx, y + 2f * ky)
            path.lineTo(x + 9f * kx, y + 8f * ky)
            path.lineTo(x + 3f * kx, y + 8f * ky)
            path.close()
            path.addRoundRect(RectF(x + 1.5f * kx, y + 8f * ky, x + 10.5f * kx, y + 10f * ky), 0.6f * kx, 0.6f * ky, Path.Direction.CW)
            path.addRect(RectF(x + 5.4f * kx, y + 10f * ky, x + 6.6f * kx, y + 16f * ky), Path.Direction.CW)
            c.drawPath(path, p)
        }
    }
}
