package com.hayeco.flipspaces.spatial

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceControl
import com.hayeco.flipspaces.core.spatial.MirrorFit

/**
 * Unreleased, experimental, off unless switched on ([SpaceStore.protectedWindows]): protected video in a window. One app window drawn by Android's compositor instead of
 * by the Space. The panel service asks the window manager for a live layer of the window's display
 * ([IPanelHost.mirrorDisplay]); it goes over the Space's own surface on the glasses and is moved with the head. Pocket XR
 * never gets its pixels: Android decides what may show there, as it does for the app's own window, and a screenshot or
 * recording still gets black. Up to [TILES] layers an eye. Render thread only.
 */
internal class MirrorWindow(val displayId: Int, private val parent: SurfaceControl, layers: List<SurfaceControl>) {
    /**
     * One live copy of the window. [placed] holds its size and place, [tilted] inside it the tilt (Android strips a tilt an
     * app sets, so the panel service sets that one) and the crop to the tile's part of the window, and [part0] the top
     * left corner of what is drawn at 0, 0. So a tile that gets another part needs nearly the same tilt, which arrives a little later.
     */
    private class Tile(val placed: SurfaceControl, val tilted: SurfaceControl, val part0: SurfaceControl, val mirror: SurfaceControl) {
        var part = MirrorFit.Part(0f, 0f, 0f, 0f)
        /** [part] and its overlap with the parts next to it ([MirrorFit.drawn]). */
        var drawn = part
        var fit: MirrorFit.Affine? = null
        var on = false
    }

    /** One black bar over the picture's edge ([MirrorFit.bars]): a small black picture, [black], stretched to its size. */
    private class Bar(val placed: SurfaceControl, val tilted: SurfaceControl, val black: SurfaceControl) {
        var on = false
    }

    /** One eye: [root] is cropped to the eye's part of the surface. The first tiles, as many as [grid] has parts, are in use. */
    private class Eye(val root: SurfaceControl, val tiles: List<Tile>, val bars: List<Bar>, val cursor: SurfaceControl) {
        var viewport = MirrorFit.Viewport(0, 0, 0, 0, 0)
        var grid = MirrorFit.GRIDS.last()
        var cutFor: Triple<Int, Int, MirrorFit.Grid>? = null
    }

    private val transaction = SurfaceControl.Transaction()
    private var shown = false
    private val eyes: List<Eye> = layers.chunked(TILES).mapIndexed { i, mirrors ->
        val root = layer("eye $i", parent)
        val tiles = mirrors.mapIndexed { n, mirror ->
            val placed = layer("window $i.$n", root)
            val tilted = layer("tilt $i.$n", placed)
            val part0 = layer("part $i.$n", tilted)
            transaction.setLayer(placed, 0).reparent(mirror, part0).setVisibility(mirror, true).setVisibility(part0, true).setVisibility(tilted, true)
                .setVisibility(placed, false)
            Tile(placed, tilted, part0, mirror)
        }
        val cursor = SurfaceControl.Builder().setName("Pocket XR cursor $i").setParent(root)
            .setBufferSize(CURSOR_PX, CURSOR_PX).setFormat(PixelFormat.TRANSLUCENT).build()
        drawCursor(cursor)
        val bars = (0 until MirrorFit.BARS).map { n ->
            val placed = layer("edge $i.$n", root)
            val tilted = layer("edge tilt $i.$n", placed)
            val black = SurfaceControl.Builder().setName("Pocket XR edge black $i.$n").setParent(tilted)
                .setBufferSize(BLACK_PX, BLACK_PX).setFormat(PixelFormat.OPAQUE).build()
            fillBlack(black)
            transaction.setLayer(placed, 1).setVisibility(black, true).setVisibility(tilted, true).setVisibility(placed, false)
            Bar(placed, tilted, black)
        }
        transaction.setLayer(root, 1).setLayer(cursor, 2)
        Eye(root, tiles, bars, cursor)
    }

    val eyeCount: Int get() = eyes.size

    /** The panel service has the tilt layers; until then, and when it won't, the window stays upright. */
    @Volatile private var tilts = false
    private val sent = FloatArray(eyes.size * (MirrorFit.BARS + TILES) * 6)
    private val next = FloatArray(eyes.size * (MirrorFit.BARS + TILES) * 6)

    /** The window is up here, so the Space's own copy of it, larger than this one, is drawn black. */
    val showing: Boolean get() = shown

    init {
        transaction.apply()
        // The bars first: the tiles after them are sent only as far as they are in use.
        val held = (0 until MirrorFit.BARS).flatMap { n -> eyes.map { it.bars[n].tilted } } + (0 until TILES).flatMap { n -> eyes.map { it.tiles[n].tilted } }
        PanelHost.holdLayers(displayId, held) { why ->
            tilts = why == null
            Log.i(TAG, "mirrored window: display $displayId tilts with the head: ${why ?: "yes"}")
        }
    }

    fun on(surface: SurfaceControl): Boolean = parent === surface && parent.isValid

    private fun layer(name: String, parent: SurfaceControl) = SurfaceControl.Builder().setName("Pocket XR mirrored $name").setParent(parent).build()

    private fun tileAt(e: Eye, x: Float, y: Float): Tile? =
        e.tiles.take(e.grid.size).let { tiles -> tiles.firstOrNull { it.part.holds(x, y) } ?: tiles.first() }

    /**
     * Where window pixel ([x], [y]) was last shown on the surface, in the first eye that has it in view, or null. Android
     * drops every touch on a protected window's own display, where it is blacked out, and takes them where it is shown.
     */
    fun shownAt(x: Float, y: Float): Pair<Float, Float>? {
        if (!shown) return null
        for (e in eyes) {
            val fit = tileAt(e, x, y)?.fit ?: continue
            val at = Pair(fit.x(x, y), fit.y(x, y))
            if (e.viewport.holds(at.first, at.second)) return at
        }
        return null
    }

    /** The part and crop of each tile, again after the window or the grid changed. They overlap, which hides the seams. */
    private fun cut(e: Eye, w: Int, h: Int) {
        val cut = Triple(w, h, e.grid)
        if (e.cutFor == cut) return
        e.cutFor = cut
        MirrorFit.parts(w, h, e.grid.columns, e.grid.rows).forEachIndexed { n, p ->
            val t = e.tiles[n]
            t.part = p
            val d = MirrorFit.drawn(p, w, h)
            t.drawn = d
            transaction.setPosition(t.part0, -d.left, -d.top)
            if (Build.VERSION.SDK_INT >= 33) {
                transaction.setCrop(t.tilted, Rect(0, 0, (d.right - d.left).toInt(), (d.bottom - d.top).toInt()))
            }
        }
    }

    private var partsLogged = ""
    private var partsLoggedMs = 0L

    /** How many parts are drawn, when it changes, at most once a second: to read next to the Space's fps. */
    private fun logParts() {
        val now = android.os.SystemClock.uptimeMillis()
        val parts = eyes.joinToString("+") { "${it.grid.size}" }
        if (parts == partsLogged || now - partsLoggedMs < 1_000L) return
        partsLogged = parts
        partsLoggedMs = now
        Log.i(TAG, "mirrored window: display $displayId drawn in $parts parts")
    }

    /**
     * What eye [i] shows, for the next [apply], in as few parts as its perspective needs ([MirrorFit.grid]).
     * [fitOf] says where a part goes, the picture that many pixels smaller on each side, null hides it. [split]: see
     * [MirrorFit.bars]. [cursorAt] is in the window's [w] by [h] pixels.
     */
    fun place(i: Int, w: Int, h: Int, v: MirrorFit.Viewport, alpha: Float, cursorAt: Pair<Float, Float>?, split: Boolean, fitOf: (MirrorFit.Part, Float) -> MirrorFit.Fit?) {
        val e = eyes.getOrNull(i) ?: return
        e.viewport = v
        val top = v.surfaceHeight - v.y - v.height
        if (Build.VERSION.SDK_INT >= 33) transaction.setCrop(e.root, Rect(v.x, top, v.x + v.width, top + v.height))
        // A lone upright picture (no tilt to be had) has no steps to cover.
        val inset = if (tilts) MirrorFit.INSET_PX else 0f
        val whole = fitOf(MirrorFit.Part(0f, 0f, w.toFloat(), h.toFloat()), inset)
        // Without the tilt or a crop (Android 12 and older) parts would not meet.
        e.grid = if (tilts && Build.VERSION.SDK_INT >= 33) MirrorFit.grid(whole, e.grid) else MirrorFit.GRIDS.first()
        cut(e, w, h)
        var any = false
        e.tiles.forEachIndexed { n, t ->
            val fit = if (n >= e.grid.size) null else if (e.grid.size == 1) whole else fitOf(t.part, inset)
            // From here in the pixels of what the tile draws, its top left corner at 0, 0.
            val (left, top0) = t.drawn
            val full = fit?.affine?.let { it.copy(tx = it.x(left, top0), ty = it.y(left, top0)) }
            val up = full?.upright((t.part.left + t.part.right) / 2f - left, (t.part.top + t.part.bottom) / 2f - top0)
            val tilt = up?.let { full.within(it) }?.takeIf { tilts && (e.grid.size > 1 || it.lean > MIN_LEAN) }
            t.fit = if (tilt != null) fit.affine else up?.let { it.copy(tx = it.x(-left, -top0), ty = it.y(-left, -top0)) }
            if (t.on != (up != null)) {
                t.on = up != null
                transaction.setVisibility(t.placed, t.on)
            }
            if (up == null) return@forEachIndexed
            any = true
            transaction.setScale(t.placed, up.a, up.d)
            transaction.setPosition(t.placed, up.tx, up.ty)
            transaction.setAlpha(t.placed, alpha.coerceIn(0f, 1f))
            tilt(MirrorFit.BARS + n, i, tilt ?: UPRIGHT)
        }
        val bars = if (tilts && any) MirrorFit.bars(w, h, split) else emptyList()
        e.bars.forEachIndexed { n, bar ->
            val part = bars.getOrNull(n)
            val fit = part?.let { fitOf(it, 0f) }?.affine
            if (bar.on != (fit != null)) {
                bar.on = fit != null
                transaction.setVisibility(bar.placed, bar.on)
            }
            if (part == null || fit == null) return@forEachIndexed
            val wide = part.right - part.left
            val tall = part.bottom - part.top
            val full = fit.copy(tx = fit.x(part.left, part.top), ty = fit.y(part.left, part.top))
            val up = full.upright(wide / 2f, tall / 2f)
            transaction.setScale(bar.placed, up.a, up.d)
            transaction.setPosition(bar.placed, up.tx, up.ty)
            transaction.setAlpha(bar.placed, alpha.coerceIn(0f, 1f))
            transaction.setScale(bar.black, wide / BLACK_PX, tall / BLACK_PX)
            tilt(n, i, full.within(up))
        }
        transaction.setVisibility(e.root, any)
        val spot = cursorAt?.let { (x, y) -> tileAt(e, x, y)?.fit?.let { Pair(it.x(x, y), it.y(x, y)) } }
        transaction.setVisibility(e.cursor, spot != null)
        spot?.let { transaction.setPosition(e.cursor, it.first + CURSOR_GAP_PX, it.second + CURSOR_GAP_PX) }
        if (any) shown = true
    }

    /** The tilt of held layer [n] of eye [i], sent with [apply]. */
    private fun tilt(n: Int, i: Int, t: MirrorFit.Affine) {
        val at = (n * eyes.size + i) * 6
        next[at] = t.a; next[at + 1] = t.b; next[at + 2] = t.c; next[at + 3] = t.d; next[at + 4] = t.tx; next[at + 5] = t.ty
    }

    /**
     * Sends what [place] set: with the Space's own frame through [withFrame] (Mike: the window moved wrongly with the
     * head), else for the same refresh where Android can be told it (15 and later).
     */
    fun apply(presentNs: Long, withFrame: (SurfaceControl.Transaction) -> Boolean) {
        logParts()
        // Only the tiles in use: the service sets as many layers as it is sent.
        val used = (MirrorFit.BARS + eyes.maxOf { it.grid.size }) * eyes.size * 6
        if (tilts && (0 until used).any { kotlin.math.abs(next[it] - sent[it]) > if (it % 6 >= 4) 0.1f else 1e-4f }) {
            next.copyInto(sent)
            PanelHost.tiltLayers(displayId, sent.copyOf(used))
        }
        send { frame ->
            withFrame(frame).also { if (!it && Build.VERSION.SDK_INT >= 35 && presentNs > 0L) frame.setDesiredPresentTimeNanos(presentNs) }
        }
    }

    /** Goes the same way as [apply], so a frame still waiting to be shown can't bring the window back after it. */
    fun hide(withFrame: (SurfaceControl.Transaction) -> Boolean) {
        if (!shown) return
        shown = false
        eyes.forEach { transaction.setVisibility(it.root, false) }
        send(withFrame)
    }

    private fun send(withFrame: (SurfaceControl.Transaction) -> Boolean) {
        val frame = SurfaceControl.Transaction().merge(transaction)
        if (!withFrame(frame)) frame.apply()
        frame.close()
    }

    fun release() {
        runCatching {
            PanelHost.holdLayers(displayId, emptyList()) {}
            val all = eyes.flatMap { e -> e.tiles.flatMap { listOf(it.mirror, it.part0, it.tilted, it.placed) } + e.bars.flatMap { listOf(it.black, it.tilted, it.placed) } + e.cursor + e.root }
            all.forEach { if (it.isValid) transaction.reparent(it, null) }
            transaction.apply()
            all.forEach { it.release() }
        }.onFailure { Log.w(TAG, "mirrored window of display $displayId: not all released: ${it.message}") }
    }

    private fun fillBlack(sc: SurfaceControl) {
        runCatching {
            val surface = Surface(sc)
            surface.lockCanvas(null).also { it.drawColor(Color.BLACK); surface.unlockCanvasAndPost(it) }
            surface.release()
        }.onFailure { Log.w(TAG, "mirrored window: no edge over it: ${it.message}") }
    }

    private fun drawCursor(sc: SurfaceControl) {
        runCatching {
            val surface = Surface(sc)
            val canvas = surface.lockCanvas(null)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            // An arrow with its tip in the top left corner.
            val end = CURSOR_PX.toFloat()
            val arrow = Path().apply {
                moveTo(1f, 1f)
                lineTo(1f, end * 0.8f)
                lineTo(end * 0.24f, end * 0.6f)
                lineTo(end * 0.58f, end * 0.58f)
                close()
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = Color.WHITE
            canvas.drawPath(arrow, paint)
            paint.color = Color.BLACK
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            canvas.drawPath(arrow, paint)
            surface.unlockCanvasAndPost(canvas)
            surface.release()
        }.onFailure { Log.w(TAG, "mirrored window: no cursor over it: ${it.message}") }
    }

    companion object {
        private const val TAG = "FlipSpaces/Panel"
        /** Android 14 and later: a layer can move with the Space's own frame. Tried on Android 17 only (Galaxy Z Flip 7). */
        val SUPPORTED = Build.VERSION.SDK_INT >= 34
        private const val CURSOR_PX = 32
        private const val BLACK_PX = 16

        /** The live copies kept for an eye: the most parts its window is ever cut into. The ones not in use are hidden. */
        val TILES = MirrorFit.GRIDS.last().size
        private val UPRIGHT = MirrorFit.Affine(1f, 0f, 0f, 1f, 0f, 0f)

        /** About a sixth of a degree: less tilt than this is not worth a turned layer, which only the GPU can draw. */
        private const val MIN_LEAN = 0.003f

        /**
         * The arrow starts this far off the spot it points at. Android refuses a touch with another app's layer over it,
         * and a dot right on the spot had 34 of Mike's 35 clicks refused (29 December 2026).
         */
        private const val CURSOR_GAP_PX = 3f
    }
}
