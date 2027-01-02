package com.hayeco.flipspaces.spatial

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLUtils
import com.hayeco.flipspaces.core.spatial.Mat4
import com.hayeco.flipspaces.core.spatial.SceneFile
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.core.spatial.Wallpaper
import com.hayeco.flipspaces.core.spatial.WallpaperLoad
import com.hayeco.flipspaces.core.spatial.WallpaperProgress
import com.hayeco.flipspaces.core.spatial.WallpaperShelf
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 1.6.37: draws the wallpaper ([Wallpaper]) behind everything in each eye's pass, first, as a sky at infinity: only the
 * head's turn moves it (not its position, and not the eye's offset, so both eyes see it at the same place, as far away as
 * it can be). It is one pass over the whole eye: each pixel's direction comes from the inverse of the turn and the
 * projection, so it needs no mesh and has no seams; the per-row pose blends a top and a bottom direction like every
 * other draw.
 *
 * Unreleased: a scene of Pocket XR's own is drawn by its shader ([Wallpaper.Live]) at the glasses' own pixels. Once, its
 * skylines are baked into a strip and what stays still into a picture round the sphere, a band of rows a frame. From then on
 * the next picture of its living layer (clouds, aurora) is made a few rows a frame ([Wallpaper.LivingLayer]), and every
 * frame its live pass puts them together with what is near and what moves. Your picture is drawn as before.
 *
 * Unreleased (C. R.'s Galaxy S20: Aurora at 30 frames a second, Silk at 10, and nothing stopped them): what the scene costs
 * the GPU is measured ([WallpaperLoad]). Bands are sized by it, and a
 * scene too heavy for the phone is drawn once, whole, into a still picture that takes over from the live pass: one read a
 * pixel, like your own panorama.
 *
 * GL thread only. [WallpaperLoader] reads or decodes off it; [prepare] uploads what it made on the next frame and does the
 * frame's baking, before the frame waits for its late pose; [draw] only draws.
 */
class WallpaperGl(private val context: Context) {
    private var sky = 0
    private var texture = 0

    /** A scene of Pocket XR's own: its live program, its baked picture and skyline strip, and how far baking has got. */
    private var liveProg = 0
    private var bakeSkyProg = 0
    private var skyTex = 0
    private var ridgeTex = 0
    private var bakeFbo = 0
    private var bakedRows = 0
    private var bakeStartMs = 0L
    private var noiseTex = 0
    private var livingProg = 0
    private var livingTex = 0
    private var bakeUtime = -1

    /** The living layer's timetable and the scene's clock; when [prepare] last moved it, and when the scene first showed. */
    private var living: Wallpaper.LivingLayer? = null
    private var steppedMs = 0L

    /** The living layer is made lighter here ([Wallpaper.Scene.lightens]), and why, for the log. */
    private var light = false
    private var lightWhy: String? = null
    private val livingW get() = if (light) Wallpaper.Live.LIGHT_W else Wallpaper.Live.LIVING_W
    private val livingH get() = if (light) Wallpaper.Live.LIGHT_H else Wallpaper.Live.LIVING_H
    private var shownMs = 0L

    /** What the scene costs this phone, and its still picture once it is too heavy to move: wanted, then made, then shown. */
    private var load = WallpaperLoad(0)
    private var wantStill = false
    private var stillFailed = false
    private var stillShown = false
    private var stillRows = 0
    private var stillTex = 0
    private var stillProg = 0
    private var bakeStillProg = 0

    /** Unreleased: the scene's picture made beforehand ([WallpaperLoader.Sources.first]), shown while this phone makes its own. */
    private var firstTex = 0
    private var firstShown = false

    /**
     * Unreleased (C. R.'s Galaxy S20: a finished scene "starts over" when they switch back): what a finished scene has on the
     * GPU, moved here from the fields above when another is shown and back when it is picked again ([WallpaperShelf]).
     */
    private class Finished(
        val programs: IntArray, val textures: IntArray, val fbo: Int, val living: Wallpaper.LivingLayer?, val load: WallpaperLoad,
        val uniforms: IntArray, val still: Boolean, val stillFailed: Boolean, val wantStill: Boolean, val light: Boolean,
    )

    private val shelf by lazy { WallpaperShelf<Wallpaper.Scene, Finished>(WallpaperShelf.budgetFor(memory().totalMem), ::free) }

    private fun memory() = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }

    /** Unreleased ([WallpaperStore]): the scene being read back from its file, or, once made, being written to it. */
    private var restorer: WallpaperStore.Restorer? = null
    private var saver: WallpaperStore.Saver? = null

    /** The furthest [makingPercent] has said for this scene, so it never goes back when the scene turns out too heavy to move. */
    private var saidPercent = 0

    /** Which scene a GPU result is of (a note holds it), so a result late from the last scene is not taken for this one's. */
    private var epoch = 0
    private var bandNote = 0
    private var lUinvTop = -1
    private var lUinvBottom = -1
    private var lUrowBlend = -1
    private var lUgain = -1
    private var lUtime = -1
    private var lUlive = -1
    private var lUeye = -1

    // Sky uniforms.
    private var uInvTop = -1
    private var uInvBottom = -1
    private var uRowBlend = -1
    private var uTex = -1
    private var uMode = -1
    private var uGain = -1
    private var uHalf = -1
    private var uAmbient = -1

    /** What is on the GPU now, and what the loader made last; uploaded when they differ. */
    private var shown: WallpaperLoader.Loaded? = null

    /** The wallpaper's line for the log, once a change is drawn. */
    var line: String? = null
        private set

    /** Call from onSurfaceCreated: a new context has none of the old one's programs or textures. */
    fun init() {
        sky = link(SKY_VS, SKY_FS)
        uInvTop = GLES30.glGetUniformLocation(sky, "uInvTop")
        uInvBottom = GLES30.glGetUniformLocation(sky, "uInvBottom")
        uRowBlend = GLES30.glGetUniformLocation(sky, "uRowBlend")
        uTex = GLES30.glGetUniformLocation(sky, "uTex")
        uMode = GLES30.glGetUniformLocation(sky, "uMode")
        uGain = GLES30.glGetUniformLocation(sky, "uGain")
        uHalf = GLES30.glGetUniformLocation(sky, "uHalf")
        uAmbient = GLES30.glGetUniformLocation(sky, "uAmbient")
        texture = 0
        liveProg = 0
        bakeSkyProg = 0
        skyTex = 0
        ridgeTex = 0
        bakeFbo = 0
        noiseTex = 0
        livingProg = 0
        livingTex = 0
        living = null
        stillTex = 0
        stillProg = 0
        bakeStillProg = 0
        stillShown = false
        wantStill = false
        firstTex = 0
        firstShown = false
        shown = null
        shelf.forget()
        restorer?.cancel()
        restorer = null
        saver?.forget()
        saver = null
    }

    /** How far this phone has got with a scene that isn't ready yet, or null: nothing is being made, or it only just began. */
    fun makingPercent(nowMs: Long): Int? {
        val clock = living ?: return null
        if (shownMs != 0L || liveProg == 0 || restorer != null || nowMs - bakeStartMs < WallpaperProgress.QUIET_MS) return null
        val pictures = if (wantStill) 1 else 2
        val made = if (clock.ready) 1.0 else clock.rowsMade.toDouble() / (pictures * livingH)
        val now = WallpaperProgress.percent(bakedRows.toDouble() / Wallpaper.Live.SKY_H, made, stillRows.toDouble() / Wallpaper.Live.SKY_H, wantStill && !stillFailed)
        saidPercent = maxOf(saidPercent, now)
        return saidPercent
    }

    /**
     * Once a frame, before the eyes are drawn and before the frame sleeps until its late pose, so none of this is in the
     * time from the pose to the glasses: a new wallpaper uploaded, or the frame's band of baking. [moving] false holds a
     * scene still whatever its Motion switch says (the phone is too hot). [refreshMs] is the glasses' refresh; [onBand] is
     * called just before a band is drawn, for the GPU timer. Returns the note [onGpu] wants back with this frame's times.
     */
    fun prepare(moving: Boolean, refreshMs: Double, onBand: () -> Unit): Int {
        bandNote = 0
        step(moving, refreshMs, onBand)
        return bandNote
    }

    /** A frame's GPU times are in, a few frames late: its [note] from [prepare], its band's ms and its longest pass's. */
    fun onGpu(note: Int, bandMs: Double, longestMs: Double) {
        if (note ushr EPOCH_SHIFT != epoch || stillShown) return
        val rows = note and ROWS_MASK
        if (rows > 0) load.onBand(WallpaperLoad.Band.entries[(note shr BAND_SHIFT) and 3], rows, bandMs)
        if (shownMs != 0L) load.onFrameGpu(longestMs)
    }

    private fun note(band: WallpaperLoad.Band, rows: Int) {
        bandNote = (epoch shl EPOCH_SHIFT) or (band.ordinal shl BAND_SHIFT) or rows
    }

    private fun step(moving: Boolean, refreshMs: Double, onBand: () -> Unit) {
        val loaded = WallpaperLoader.loaded
        if (loaded !== shown) upload(loaded)
        shelf.expire(android.os.SystemClock.uptimeMillis())
        val l = shown as? WallpaperLoader.Loaded.Painted ?: return
        // While it is saved its frames say nothing of what the scene itself costs. Before the clock is asked for: a scene
        // shown as its still picture has none, and up to 1.9.13 its saving never got past the start here (C. R.'s S20 made
        // Aurora and Night sky again every time).
        saver?.let { if (!it.step(living)) saver = null }
        val clock = living ?: return
        if (liveProg == 0) return
        bandNote = epoch shl EPOCH_SHIFT
        val now = android.os.SystemClock.uptimeMillis()
        val dt = (now - steppedMs) / 1000f
        steppedMs = now
        restorer?.let { r ->
            restore(r, l, clock, now)
            return
        }
        if (shownMs != 0L && saver == null) load.onFrame(now, refreshMs)
        if (!wantStill && load.tooHeavy != null) {
            if (goLight(l)) return
            wantStill = true
            WallpaperLoader.hold(l.scene)
            line = l.line + "; too heavy for this phone to move, a still picture of it next: ${load.tooHeavy}"
        }
        if (bakedRows < Wallpaper.Live.SKY_H) {
            val rows = load.rows(WallpaperLoad.Band.SKY, minOf(Wallpaper.Live.BAKE_ROWS, Wallpaper.Live.SKY_H - bakedRows))
            onBand()
            note(WallpaperLoad.Band.SKY, rows)
            bake(bakeSkyProg, Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H, bakedRows, rows, skyReadable = false) {
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, skyTex, 0)
            }
            bakedRows += rows
            return
        }
        if (wantStill && !stillFailed && clock.firstMade) {
            stepStill(l, clock, now, onBand)
            return
        }
        val wasReady = clock.ready
        val firstRows = if (wasReady) Wallpaper.LivingLayer.FIRST_ROWS else load.rows(WallpaperLoad.Band.LIVING, Wallpaper.LivingLayer.FIRST_ROWS)
        clock.step(dt, moving && l.motion && !wantStill, firstRows)?.let { b ->
            onBand()
            note(WallpaperLoad.Band.LIVING, b.count)
            bake(livingProg, livingW, livingH, b.row, b.count, skyReadable = true) {
                GLES30.glFramebufferTextureLayer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, livingTex, 0, b.layer)
                GLES30.glUniform1f(bakeUtime, b.timeS)
            }
        }
        if (shownMs == 0L && clock.ready) {
            shownMs = now
            freeFirst()
            val err = GLES30.glGetError()
            line = shown?.line + "; ready in ${now - bakeStartMs} ms (still ${Wallpaper.Live.SKY_W}x${Wallpaper.Live.SKY_H}" +
                (if (wasReady) ")" else ", living ${livingW}x$livingH every ${l.scene.livingS} s)") +
                (lightWhy?.let { ", made lighter: $it" } ?: "") +
                if (err != GLES30.GL_NO_ERROR) ", GL error 0x${Integer.toHexString(err)}" else ""
            if (err == GLES30.GL_NO_ERROR) save(l, now)
        }
    }

    /**
     * The scene's living layer is more than this phone can make in time: made lighter from here on, if the scene looks right
     * that way. Its pictures start over. Unreleased: also once it is shown, when the Space falls behind with it (C. R.'s S20:
     * Aurora went straight to a still picture); its first picture shows until the lighter one is ready. False if it has to be
     * held still instead.
     */
    private fun goLight(l: WallpaperLoader.Loaded.Painted): Boolean {
        if (light || !l.motion || !l.scene.lightens) return false
        val why = load.tooHeavy
        if (shownMs != 0L) {
            WallpaperLoader.lighten(l.scene)
            freeLive()
            line = makeLive(l) + "; started over with its living layer made lighter: $why"
            lightWhy = why
            return true
        }
        light = true
        try {
            makeLiving(l)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }
        } catch (e: Exception) {
            // What is left of it can't be drawn: the next frame starts the scene over, held still.
            com.hayeco.flipspaces.Log.w("FlipSpaces/Space", "wallpaper: ${l.scene.key} not made lighter: ${e.message}")
            WallpaperLoader.hold(l.scene)
            freeLive()
            line = makeLive(l)
            return true
        }
        lightWhy = why
        WallpaperLoader.lighten(l.scene)
        line = l.line + "; its living layer made lighter, ${livingW}x$livingH: $why"
        return true
    }

    /** The scene just finished goes to its file, if making it took long enough to be worth that. A still picture or a lighter scene always: it also says what this phone can't do. */
    private fun save(l: WallpaperLoader.Loaded.Painted, now: Long) {
        if (!stillShown && !light && now - bakeStartMs < SceneFile.WORTH_MS) return
        saver?.cancel()
        val kind = if (stillShown) SceneFile.Kind.STILL else if (light) SceneFile.Kind.LIGHT else SceneFile.Kind.MOVING
        saver = l.store.Saver(l.scene, l.sources.key, kind) { part ->
            when (part) {
                SceneFile.Part.STILL -> readable(stillTex)
                SceneFile.Part.SKY -> readable(skyTex)
                // As they were made first: layers n and n + 1, n the moment the scene starts at ([Wallpaper.LivingLayer]).
                SceneFile.Part.LIVING_FIRST, SceneFile.Part.LIGHT_FIRST -> readable(livingTex, Wallpaper.LivingLayer(l.scene.livingS).firstLayer)
                SceneFile.Part.LIVING_SECOND, SceneFile.Part.LIGHT_SECOND -> readable(livingTex, Wallpaper.LivingLayer(l.scene.livingS).secondLayer)
            }
        }
    }

    private fun readable(tex: Int) = GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0)

    private fun readable(tex: Int, layer: Int) = GLES30.glFramebufferTextureLayer(GLES30.GL_READ_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, tex, 0, layer)

    /** The next band from the scene's file into its picture. The file missing or damaged, the scene is made as before. */
    private fun restore(r: WallpaperStore.Restorer, l: WallpaperLoader.Loaded.Painted, clock: Wallpaper.LivingLayer, now: Long) {
        when (r.step { band, pixels -> fill(band, pixels, clock) }) {
            WallpaperStore.Step.READING -> Unit
            WallpaperStore.Step.FAILED -> {
                restorer = null
                if (stillTex != 0) GlKit.deleteTexture(stillTex)
                stillTex = 0
                bakeStartMs = now
                r.why?.let { com.hayeco.flipspaces.Log.i("FlipSpaces/Space", "wallpaper: ${l.scene.key}'s file not used, made again: $it") }
            }
            WallpaperStore.Step.DONE -> {
                restorer = null
                if (stillTex != 0) {
                    freeMoving()
                    stillShown = true
                } else {
                    bakedRows = Wallpaper.Live.SKY_H
                    clock.restored()
                }
                shownMs = now
                freeFirst()
                val err = GLES30.glGetError()
                line = l.line + "; read from storage in ${r.tookMs} ms" + WallpaperStore.said(r.kind) +
                    if (err != GLES30.GL_NO_ERROR) ", GL error 0x${Integer.toHexString(err)}" else ""
            }
        }
    }

    private fun fill(band: SceneFile.Band, pixels: ByteBuffer, clock: Wallpaper.LivingLayer) {
        val p = band.part
        val layer = when (p) {
            SceneFile.Part.LIVING_FIRST, SceneFile.Part.LIGHT_FIRST -> clock.firstLayer
            SceneFile.Part.LIVING_SECOND, SceneFile.Part.LIGHT_SECOND -> clock.secondLayer
            else -> -1
        }
        if (layer >= 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, livingTex)
            GLES30.glTexSubImage3D(GLES30.GL_TEXTURE_2D_ARRAY, 0, 0, band.row, layer, p.w, band.rows, 1, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, pixels)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            return
        }
        val still = p == SceneFile.Part.STILL
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (still) stillTex else skyTex)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, band.row, p.w, band.rows, GLES30.GL_RGBA, if (still) GLES30.GL_UNSIGNED_INT_2_10_10_10_REV else GLES30.GL_HALF_FLOAT, pixels)
    }

    /**
     * The next band of the still picture: the whole scene as it is at this moment, so nothing jumps when the picture takes
     * over (what is near only loses its depth). Then all the moving scene needed is given back. If it cannot be made, the
     * live pass stays, held still.
     */
    private fun stepStill(l: WallpaperLoader.Loaded.Painted, clock: Wallpaper.LivingLayer, now: Long, onBand: () -> Unit) {
        val w = Wallpaper.Live.SKY_W
        val h = Wallpaper.Live.SKY_H
        if (stillTex == 0) {
            try {
                bakeStillProg = link(l.sources.bakeVertex, l.sources.bakeStill).also(::units)
                if (stillProg == 0) stillProg = link(l.sources.liveVertex, l.sources.still).also(::units)
                stillTex = target(w, h, GLES30.GL_RGB10_A2)
                val err = GLES30.glGetError()
                check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }
            } catch (e: Exception) {
                freeStill()
                stillFailed = true
                line = l.line + "; held still, no still picture: ${e.message}"
                return
            }
            stillRows = 0
        }
        val rows = load.rows(WallpaperLoad.Band.STILL, minOf(STILL_ROWS, h - stillRows))
        onBand()
        note(WallpaperLoad.Band.STILL, rows)
        bake(bakeStillProg, w, h, stillRows, rows, skyReadable = true, livingReadable = true) {
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, stillTex, 0)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(bakeStillProg, "uSize"), w.toFloat(), h.toFloat())
            GLES30.glUniform1f(GLES30.glGetUniformLocation(bakeStillProg, "uTime"), clock.timeS)
            // Before two pictures of the living layer are there, the first one alone.
            val second = if (clock.ready) clock.secondLayer else clock.firstLayer
            GLES30.glUniform4f(GLES30.glGetUniformLocation(bakeStillProg, "uLive"), clock.firstLayer.toFloat(), second.toFloat(), clock.blend, clock.spacingS)
            GLES30.glUniform3f(GLES30.glGetUniformLocation(bakeStillProg, "uEye"), 0f, 0f, 0f)
        }
        stillRows += rows
        if (stillRows < h) return
        freeMoving()
        stillShown = true
        if (shownMs == 0L) shownMs = now
        freeFirst()
        val err = GLES30.glGetError()
        line = l.line + "; shown as a still picture ${w}x$h, too heavy for this phone to move" +
            (load.tooHeavy?.let { ": $it" } ?: " (found before)") + "; ready in ${now - bakeStartMs} ms" +
            if (err != GLES30.GL_NO_ERROR) ", GL error 0x${Integer.toHexString(err)}" else ""
        if (err == GLES30.GL_NO_ERROR) save(l, now)
    }

    /**
     * One eye's wallpaper, before its windows. [projection] is the eye's (cropped as it is placed), [view] and
     * [viewBottom] the head's at the top and bottom row (null: one pose for the whole eye), [eye] this eye's offset from the
     * head's middle: what is near in a scene is drawn from there ([Wallpaper.Live.eyeAt]).
     */
    fun draw(projection: Mat4, view: Mat4, viewBottom: Mat4?, turn: Mat4? = null, eye: Vec3 = Vec3.ZERO) {
        val l = shown ?: return
        if (l is WallpaperLoader.Loaded.None) return
        // Unreleased (Crr66): the wallpaper turned around you ([Wallpaper.turn]).
        val top = projection * turnOnly(view).let { if (turn == null) it else it * turn }
        val bottom = viewBottom?.let { b -> projection * turnOnly(b).let { if (turn == null) it else it * turn } }
        if (l is WallpaperLoader.Loaded.Painted) {
            if (stillShown) drawStill(l, stillTex, top, bottom, fadeIn())
            else if (firstTex != 0 && stillProg != 0) drawStill(l, firstTex, top, bottom, 1f)
            else drawLive(l, top, bottom, Wallpaper.Live.eyeAt(if (turn == null) view else view * turn, eye))
            return
        }
        if (texture == 0) return
        GLES30.glUseProgram(sky)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uTex, 0)
        GLES30.glUniformMatrix4fv(uInvTop, 1, false, top.inverse().m, 0)
        GLES30.glUniformMatrix4fv(uInvBottom, 1, false, (bottom ?: top).inverse().m, 0)
        GLES30.glUniform1f(uRowBlend, if (bottom != null) 1f else 0f)
        GLES30.glUniform1f(uGain, l.gain)
        if (l is WallpaperLoader.Loaded.Picture) {
            GLES30.glUniform1i(uMode, if (l.panorama) MODE_PANORAMA else MODE_FRAMED)
            GLES30.glUniform2f(uHalf, Math.toRadians(l.frame.widthDeg / 2.0).toFloat(), Math.toRadians(l.frame.heightDeg / 2.0).toFloat())
            GLES30.glUniform3f(uAmbient, l.ambient[0], l.ambient[1], l.ambient[2])
        }
        // Premultiplied blending everywhere: an opaque pixel (alpha 1) simply replaces what the clear left.
        GlKit.drawQuad()
    }

    /** How far a scene has come up out of the dark since it was first shown, 0 to 1. */
    private fun fadeIn(): Float {
        // It took over from its own first picture: nothing goes dark in between.
        if (firstShown) return 1f
        val up = ((android.os.SystemClock.uptimeMillis() - shownMs) / 1000f / Wallpaper.Live.FADE_S).coerceIn(0f, 1f)
        return up * up * (3f - 2f * up)
    }

    /** A whole picture of the scene over the eye: the still one of a scene too heavy to move, or the first one. */
    private fun drawStill(l: WallpaperLoader.Loaded.Painted, tex: Int, top: Mat4, bottom: Mat4?, up: Float) {
        GLES30.glUseProgram(stillProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(stillProg, "uInvTop"), 1, false, top.inverse().m, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(stillProg, "uInvBottom"), 1, false, (bottom ?: top).inverse().m, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(stillProg, "uRowBlend"), if (bottom != null) 1f else 0f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(stillProg, "uGain"), l.gain * up)
        GlKit.drawQuad()
    }

    /** A scene of Pocket XR's own: its live pass over the eye, once its pictures are ready, coming up out of the dark. */
    private fun drawLive(l: WallpaperLoader.Loaded.Painted, top: Mat4, bottom: Mat4?, eye: FloatArray) {
        val clock = living ?: return
        if (liveProg == 0 || shownMs == 0L) return
        GLES30.glUseProgram(liveProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, livingTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ridgeTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, skyTex)
        GLES30.glUniformMatrix4fv(lUinvTop, 1, false, top.inverse().m, 0)
        GLES30.glUniformMatrix4fv(lUinvBottom, 1, false, (bottom ?: top).inverse().m, 0)
        GLES30.glUniform1f(lUrowBlend, if (bottom != null) 1f else 0f)
        GLES30.glUniform1f(lUgain, l.gain * fadeIn())
        GLES30.glUniform1f(lUtime, clock.timeS)
        GLES30.glUniform4f(lUlive, clock.firstLayer.toFloat(), clock.secondLayer.toFloat(), clock.blend, clock.spacingS)
        GLES30.glUniform3f(lUeye, eye[0], eye[1], eye[2])
        GlKit.drawQuad()
    }

    /**
     * [rows] rows from [first] of a [w] by [h] picture drawn by [prog] into what [attach] puts on the bake's framebuffer; the
     * framebuffer, viewport, blending and scissor are put back as they were. The scissor keeps a tiling GPU to those rows.
     */
    private inline fun bake(prog: Int, w: Int, h: Int, first: Int, rows: Int, skyReadable: Boolean, livingReadable: Boolean = false, attach: () -> Unit) {
        val fb = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING, it, 0) }[0]
        val vp = IntArray(4).also { GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, it, 0) }
        val box = IntArray(4).also { GLES30.glGetIntegerv(GLES30.GL_SCISSOR_BOX, it, 0) }
        val blend = GLES30.glIsEnabled(GLES30.GL_BLEND)
        val scissor = GLES30.glIsEnabled(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bakeFbo)
        GLES30.glUseProgram(prog)
        attach()
        // The picture being drawn is bound to no unit the bake reads.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, if (livingReadable) livingTex else 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ridgeTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (skyReadable) skyTex else 0)
        // The band alone is the viewport: gl_FragCoord still counts from the picture's own corner.
        GLES30.glViewport(0, first, w, rows)
        GLES30.glScissor(0, first, w, rows)
        GlKit.drawQuad()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
        GLES30.glViewport(vp[0], vp[1], vp[2], vp[3])
        GLES30.glScissor(box[0], box[1], box[2], box[3])
        if (blend) GLES30.glEnable(GLES30.GL_BLEND)
        if (!scissor) GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    private fun upload(l: WallpaperLoader.Loaded?) {
        // Only the brightness or the picture's width changed (a slider moving): the same pixels stay on the GPU.
        // A scene held as a still picture whose Motion was switched off and on is made again, to try once more.
        val again = wantStill && l is WallpaperLoader.Loaded.Painted && l.scene !in WallpaperLoader.held.value
        if ((texture != 0 || liveProg != 0 || stillShown) && !again && samePixels(shown, l)) {
            shown = l
            line = l?.line
            return
        }
        if (texture != 0) GlKit.deleteTexture(texture)
        texture = 0
        // Taken before the last scene is put away, which may need its room.
        val before = if (!again && l is WallpaperLoader.Loaded.Painted) shelf.take(l.scene) else null
        if (again || !putAway()) freeLive()
        shown = l
        // Your picture takes more graphics memory than any scene: nothing is kept beside it.
        if (l is WallpaperLoader.Loaded.Picture) shelf.clear()
        if (l == null || l is WallpaperLoader.Loaded.None) {
            line = l?.line
            return
        }
        if (l is WallpaperLoader.Loaded.Painted) {
            line = before?.let { bringBack(l, it) } ?: makeLive(l)
            return
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        when (l) {
            is WallpaperLoader.Loaded.Painted -> Unit
            is WallpaperLoader.Loaded.Picture -> {
                // OpenGL ES 3 promises only 2048 pixels a side; most phones take 8192 or more.
                val max = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
                val big = maxOf(l.bitmap.width, l.bitmap.height)
                val bmp = if (max in 1 until big) {
                    val k = max.toFloat() / big
                    android.graphics.Bitmap.createScaledBitmap(l.bitmap, (l.bitmap.width * k).toInt(), (l.bitmap.height * k).toInt(), true)
                } else {
                    l.bitmap
                }
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                if (bmp !== l.bitmap) bmp.recycle()
                // A picture can be finer than the glasses' pixels (a narrow screen of a big photo): mipmaps, and
                // the panorama's seam taken care of in the shader.
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, if (l.panorama) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                if (GlKit.maxAnisotropy > 1f) GLES30.glTexParameterf(GLES30.GL_TEXTURE_2D, GlKit.TEXTURE_MAX_ANISOTROPY_EXT, minOf(4f, GlKit.maxAnisotropy))
            }
            is WallpaperLoader.Loaded.None -> Unit
        }
        val err = GLES30.glGetError()
        line = if (err == GLES30.GL_NO_ERROR) l.line else "${l.line}; not drawn: GL error 0x${Integer.toHexString(err)}"
        if (err != GLES30.GL_NO_ERROR) {
            GlKit.deleteTexture(texture)
            texture = 0
        }
    }

    /**
     * [l]'s programs and textures: the live and bake programs compiled, the noise texture (once a context), the skyline
     * strip baked at once, the pictures made empty for [prepare] to fill. Returns the log line; on any failure the room
     * shows instead, and the line says why.
     */
    private fun makeLive(l: WallpaperLoader.Loaded.Painted): String {
        val src = l.sources
        val start = android.os.SystemClock.uptimeMillis()
        return try {
            liveProg = link(src.liveVertex, src.live)
            bakeSkyProg = link(src.bakeVertex, src.bakeSky)
            val every = l.scene.livingS
            // Found too heavy before: straight to its still picture.
            wantStill = l.scene in WallpaperLoader.held.value
            val from = l.store.toRead(l.scene, src.key, wantStill, l.scene in WallpaperLoader.lightened)
            light = from == SceneFile.Kind.LIGHT || from != SceneFile.Kind.MOVING && l.scene in WallpaperLoader.lightened
            val ridgeProg = link(src.bakeVertex, src.bakeRidges)
            for (p in listOf(liveProg, bakeSkyProg, livingProg, ridgeProg)) {
                if (p == 0) continue
                units(p)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(p, "uTime"), 0f)
            }
            GLES30.glUseProgram(bakeSkyProg)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(bakeSkyProg, "uSize"), Wallpaper.Live.SKY_W.toFloat(), Wallpaper.Live.SKY_H.toFloat())
            GLES30.glUseProgram(ridgeProg)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(ridgeProg, "uSize"), Wallpaper.Live.RIDGE_W.toFloat(), 1f)
            lUinvTop = GLES30.glGetUniformLocation(liveProg, "uInvTop")
            lUinvBottom = GLES30.glGetUniformLocation(liveProg, "uInvBottom")
            lUrowBlend = GLES30.glGetUniformLocation(liveProg, "uRowBlend")
            lUgain = GLES30.glGetUniformLocation(liveProg, "uGain")
            lUtime = GLES30.glGetUniformLocation(liveProg, "uTime")
            lUlive = GLES30.glGetUniformLocation(liveProg, "uLive")
            lUeye = GLES30.glGetUniformLocation(liveProg, "uEye")
            if (noiseTex == 0) noiseTex = makeNoise()
            ridgeTex = target(Wallpaper.Live.RIDGE_W, 1, GLES30.GL_RGBA16F)
            skyTex = target(Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H, GLES30.GL_RGBA16F)
            makeLiving(l)
            bakeFbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
            // The skylines now (8192 pixels); the picture a band a frame from the next draw on.
            val fb = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_DRAW_FRAMEBUFFER_BINDING, it, 0) }[0]
            val vp = IntArray(4).also { GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, it, 0) }
            val blend = GLES30.glIsEnabled(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bakeFbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, ridgeTex, 0)
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glUseProgram(ridgeProg)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, noiseTex)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glViewport(0, 0, Wallpaper.Live.RIDGE_W, 1)
                GlKit.drawQuad()
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb)
            GLES30.glViewport(vp[0], vp[1], vp[2], vp[3])
            if (blend) GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glDeleteProgram(ridgeProg)
            check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "this GPU cannot draw into half float pictures (framebuffer status 0x${Integer.toHexString(status)})" }
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }
            bakedRows = 0
            bakeStartMs = android.os.SystemClock.uptimeMillis()
            steppedMs = bakeStartMs
            shownMs = 0L
            showFirst(src)
            if (from == SceneFile.Kind.STILL) {
                if (stillProg == 0) stillProg = link(src.liveVertex, src.still).also(::units)
                stillTex = target(Wallpaper.Live.SKY_W, Wallpaper.Live.SKY_H, GLES30.GL_RGB10_A2)
            }
            restorer = from?.let { l.store.Restorer(l.scene, src.key, it) }
            "${l.line}; compiled in ${bakeStartMs - start} ms, baking" + if (firstTex != 0) ", its first picture shown until then" else ""
        } catch (e: Exception) {
            freeLive()
            "${l.line}; not drawn, the room shows instead: ${e.message}"
        }
    }

    /** The scene's living layer, empty, as large as [light] says: its program, pictures, timetable and measure. */
    private fun makeLiving(l: WallpaperLoader.Loaded.Painted) {
        if (livingProg != 0) GLES30.glDeleteProgram(livingProg)
        livingProg = 0
        if (livingTex != 0) GLES30.glDeleteTextures(1, intArrayOf(livingTex), 0)
        livingTex = 0
        val every = l.scene.livingS
        if (every > 0) {
            val p = link(l.sources.bakeVertex, if (light) Wallpaper.Live.light(l.sources.bakeLiving) else l.sources.bakeLiving)
            livingProg = p
            units(p)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(p, "uSize"), livingW.toFloat(), livingH.toFloat())
            bakeUtime = GLES30.glGetUniformLocation(p, "uTime")
        }
        // A scene without a living layer still has the sampler: it gets one pixel, never read.
        livingTex = if (every > 0) floatLayers(livingW, livingH) else floatLayers(1, 1)
        living = Wallpaper.LivingLayer(every, livingH)
        load = WallpaperLoad(every, livingH)
        epoch = epoch % EPOCHS + 1
    }

    /** The scene's picture made beforehand on the GPU, to show until the scene is ready. Without it nothing shows until then. */
    private fun showFirst(src: WallpaperLoader.Sources) {
        val bmp = src.first ?: return
        try {
            stillProg = link(src.liveVertex, src.still).also(::units)
            val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
            firstTex = id
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            val err = GLES30.glGetError()
            check(err == GLES30.GL_NO_ERROR) { "GL error 0x${Integer.toHexString(err)}" }
            firstShown = true
        } catch (e: Exception) {
            freeFirst()
            com.hayeco.flipspaces.Log.w("FlipSpaces/Space", "wallpaper: its first picture not shown: ${e.message}")
        }
    }

    private fun freeFirst() {
        if (firstTex != 0) GlKit.deleteTexture(firstTex)
        firstTex = 0
    }

    /** Which texture unit each of [prog]'s samplers reads, the same in every pass; [prog] is left in use. */
    private fun units(prog: Int) {
        GLES30.glUseProgram(prog)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uSky"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uRidges"), 1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uNoise"), 2)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uLiving"), 3)
    }

    /** An empty picture [w] by [h] of [format], filtered and wrapping left to right, to bake into. */
    private fun target(w: Int, h: Int, format: Int): Int {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, format, w, h)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return id
    }

    /** The living layer's pictures ([Wallpaper.Live.LIVING_LAYERS]), empty, filtered and wrapping left to right. */
    private fun floatLayers(w: Int, h: Int): Int {
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, id)
        GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_RGBA16F, w, h, Wallpaper.Live.LIVING_LAYERS)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return id
    }

    /** The noise texture ([Wallpaper.Live.noiseLattice]): 64 cubed half floats, filtered, wrapping every way. */
    private fun makeNoise(): Int {
        val n = Wallpaper.Live.NOISE
        val lattice = Wallpaper.Live.noiseLattice()
        val buf = ByteBuffer.allocateDirect(lattice.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (v in lattice) buf.put(Wallpaper.Live.half(v))
        buf.position(0)
        val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, id)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_R16F, n, n, n, 0, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, buf)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        for (p in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, p, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        return id
    }

    /**
     * The finished scene shown now put on the [shelf], its fields left empty for the next one. False if it isn't finished or
     * the phone is short of memory, and then it is still here to free. Its still picture, once shown, is all it needs.
     */
    private fun putAway(): Boolean {
        val l = shown as? WallpaperLoader.Loaded.Painted ?: return false
        // Between moving and still (its still picture half made) both sets are there: made again, that is rare and short.
        if (shownMs == 0L || !stillShown && (liveProg == 0 || stillTex != 0)) return false
        if (memory().lowMemory) {
            shelf.clear()
            com.hayeco.flipspaces.Log.i("FlipSpaces/Space", "wallpaper: ${l.scene.key} not kept, the phone is short of memory")
            return false
        }
        freeFirst()
        stopStorage()
        val f = Finished(
            intArrayOf(liveProg, bakeSkyProg, livingProg, stillProg, bakeStillProg), intArrayOf(skyTex, ridgeTex, livingTex, stillTex), bakeFbo, living, load,
            intArrayOf(lUinvTop, lUinvBottom, lUrowBlend, lUgain, lUtime, lUlive, lUeye, bakeUtime, bakedRows), stillShown, stillFailed, wantStill, light,
        )
        val bytes = if (stillShown) WallpaperShelf.stillBytes else WallpaperShelf.movingBytes(l.scene.livingS > 0, light)
        liveProg = 0
        bakeSkyProg = 0
        livingProg = 0
        stillProg = 0
        bakeStillProg = 0
        skyTex = 0
        ridgeTex = 0
        livingTex = 0
        stillTex = 0
        bakeFbo = 0
        living = null
        stillShown = false
        // Nothing of it is in the fields now; the rest is set as for any new scene.
        freeLive()
        val kept = shelf.put(l.scene, f, bytes, android.os.SystemClock.uptimeMillis())
        com.hayeco.flipspaces.Log.i("FlipSpaces/Space", "wallpaper: ${l.scene.key} ${if (kept) "kept for switching back" else "not kept, too large for this phone"}; ${shelf.size} kept, ${shelf.bytes shr 20} MB")
        return true
    }

    /** [l]'s scene as it was put away ([putAway]), [f], shown at once; its line for the log, or null if it has to be made. */
    private fun bringBack(l: WallpaperLoader.Loaded.Painted, f: Finished): String? {
        // Motion was switched off and on for it since: it is made again, to try once more.
        if (f.wantStill && l.scene !in WallpaperLoader.held.value) {
            free(f)
            return null
        }
        liveProg = f.programs[0]
        bakeSkyProg = f.programs[1]
        livingProg = f.programs[2]
        stillProg = f.programs[3]
        bakeStillProg = f.programs[4]
        skyTex = f.textures[0]
        ridgeTex = f.textures[1]
        livingTex = f.textures[2]
        stillTex = f.textures[3]
        bakeFbo = f.fbo
        living = f.living
        load = f.load
        lUinvTop = f.uniforms[0]
        lUinvBottom = f.uniforms[1]
        lUrowBlend = f.uniforms[2]
        lUgain = f.uniforms[3]
        lUtime = f.uniforms[4]
        lUlive = f.uniforms[5]
        lUeye = f.uniforms[6]
        bakeUtime = f.uniforms[7]
        bakedRows = f.uniforms[8]
        stillShown = f.still
        stillFailed = f.stillFailed
        wantStill = f.wantStill
        light = f.light
        // GPU times still on their way are the last scene's.
        epoch = epoch % EPOCHS + 1
        steppedMs = android.os.SystemClock.uptimeMillis()
        shownMs = steppedMs
        // As with a first picture: nothing goes dark in between.
        firstShown = true
        // Put away before it was written.
        if (f.still && !l.store.file(l.scene, l.sources.key, SceneFile.Kind.STILL).exists()) save(l, shownMs)
        return "${l.line}; made before and kept, shown at once${if (f.still) " as its still picture" else ""}"
    }

    private fun free(f: Finished) {
        for (p in f.programs) if (p != 0) GLES30.glDeleteProgram(p)
        val t = f.textures.filter { it != 0 }.toIntArray()
        if (t.isNotEmpty()) GLES30.glDeleteTextures(t.size, t, 0)
        if (f.fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(f.fbo), 0)
    }

    /** Before any of the scene's pictures leave the fields: nothing reads or fills them any more. */
    private fun stopStorage() {
        restorer?.cancel()
        restorer = null
        saver?.cancel()
        saver = null
    }

    /** The scene gone, moving or still (the noise texture stays for the next one). */
    private fun freeLive() {
        stopStorage()
        freeMoving()
        freeStill()
        freeFirst()
        firstShown = false
        shownMs = 0L
        wantStill = false
        stillFailed = false
        stillRows = 0
        saidPercent = 0
        light = false
        lightWhy = null
    }

    private fun freeStill() {
        for (p in listOf(stillProg, bakeStillProg)) if (p != 0) GLES30.glDeleteProgram(p)
        stillProg = 0
        bakeStillProg = 0
        if (stillTex != 0) GlKit.deleteTexture(stillTex)
        stillTex = 0
        stillShown = false
    }

    /** What the moving scene needs gone: its programs, textures and framebuffer. */
    private fun freeMoving() {
        stopStorage()
        for (p in listOf(liveProg, bakeSkyProg, livingProg)) if (p != 0) GLES30.glDeleteProgram(p)
        livingProg = 0
        living = null
        // Not GlKit.deleteTexture: that is for the app's 2D pictures.
        if (livingTex != 0) GLES30.glDeleteTextures(1, intArrayOf(livingTex), 0)
        livingTex = 0
        liveProg = 0
        bakeSkyProg = 0
        for (t in listOf(skyTex, ridgeTex)) if (t != 0) GlKit.deleteTexture(t)
        skyTex = 0
        ridgeTex = 0
        if (bakeFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(bakeFbo), 0)
        bakeFbo = 0
        bakedRows = 0
    }

    private fun samePixels(a: WallpaperLoader.Loaded?, b: WallpaperLoader.Loaded?): Boolean = when {
        a is WallpaperLoader.Loaded.Painted && b is WallpaperLoader.Loaded.Painted -> a.sources === b.sources
        a is WallpaperLoader.Loaded.Picture && b is WallpaperLoader.Loaded.Picture -> a.bitmap === b.bitmap
        else -> false
    }

    /** [view] without its position: the wallpaper is at infinity, so only the head's turn moves it. */
    private fun turnOnly(view: Mat4): Mat4 = Mat4(view.m.copyOf().also { it[12] = 0f; it[13] = 0f; it[14] = 0f })

    private fun link(vs: String, fs: String): Int {
        val v = compile(GLES30.GL_VERTEX_SHADER, vs)
        val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, v)
        GLES30.glAttachShader(p, f)
        GLES30.glBindAttribLocation(p, 0, "aPos")
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "wallpaper program: ${GLES30.glGetProgramInfoLog(p)}" }
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "wallpaper shader: ${GLES30.glGetShaderInfoLog(s)}" }
        return s
    }

    companion object {
        const val MODE_PANORAMA = 1
        const val MODE_FRAMED = 2

        /** The most rows of the still picture in a band: it is one live pass a row, far lighter than a living one. */
        private const val STILL_ROWS = 64

        /** A frame's note: its band's rows, which band, and which scene ([epoch], 1 to [EPOCHS]). */
        private const val ROWS_MASK = 0xFFFF
        private const val BAND_SHIFT = 16
        private const val EPOCH_SHIFT = 20
        private const val EPOCHS = 1000

        /**
         * The quad (8 strips, -0.5 to 0.5) stretched over the whole eye. Each corner's direction through the inverse
         * turn and projection: it is linear across the screen (the projection's w is the same at every pixel for a
         * fixed depth), so the interpolated direction is exact.
         */
        private const val SKY_VS = """#version 300 es
uniform mat4 uInvTop;
uniform mat4 uInvBottom;
uniform float uRowBlend;
layout(location = 0) in vec2 aPos;
out vec3 vTop;
out vec3 vBottom;
out float vRow;
void main() {
    vec2 ndc = aPos * 2.0;
    vec4 a = uInvTop * vec4(ndc, 1.0, 1.0);
    vec4 b = uInvBottom * vec4(ndc, 1.0, 1.0);
    vTop = a.xyz / a.w;
    vBottom = b.xyz / b.w;
    vRow = clamp((1.0 - ndc.y) * 0.5, 0.0, 1.0) * uRowBlend;
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"""

        /**
         * Painted: the scene's picture (wrapping left to right). Panorama: the same with the photo, its mipmaps chosen
         * from derivatives that do not jump where the picture wraps. Framed: the photo as a curved screen ahead (part of a cylinder around you), its edge
         * smoothed over a few hundredths of a degree, and around it the photo's own colour, darker, glowing near the
         * edge so the picture seems to light the space. A little noise breaks the 8 bit steps of the glasses' panels.
         */
        private const val SKY_FS = """#version 300 es
precision highp float;
uniform sampler2D uTex;
uniform int uMode;
uniform float uGain;
uniform vec2 uHalf;
uniform vec3 uAmbient;
in vec3 vTop;
in vec3 vBottom;
in float vRow;
out vec4 fragColor;
const float PI = 3.14159265;
void main() {
    vec3 d = normalize(mix(vTop, vBottom, vRow));
    float yaw = atan(d.x, -d.z);
    float pitch = asin(clamp(d.y, -1.0, 1.0));
    vec3 c;
    if (uMode == 2) {
        // On a cylinder around you: across, the arc; up, the height where the direction meets it.
        float up = d.y / max(length(d.xz), 1e-4);
        vec2 uv = vec2(yaw / (2.0 * uHalf.x) + 0.5, 0.5 - up / (2.0 * tan(uHalf.y)));
        float e = max(abs(yaw) - uHalf.x, abs(pitch) - uHalf.y);
        vec3 pic = texture(uTex, clamp(uv, 0.0, 1.0)).rgb;
        float inside = 1.0 - smoothstep(-0.0015, 0.0015, e);
        vec3 around = uAmbient * (0.3 + 0.7 * exp(-max(e, 0.0) * 4.0));
        c = mix(around, pic, inside);
    } else {
        vec2 uv = vec2(yaw / (2.0 * PI) + 0.5, 0.5 - pitch / PI);
        if (uMode == 1) {
            vec2 uv2 = vec2(fract(uv.x + 0.5), uv.y);
            vec2 dx = dFdx(uv);
            vec2 dy = dFdy(uv);
            vec2 dx2 = dFdx(uv2);
            vec2 dy2 = dFdy(uv2);
            if (abs(dx2.x) < abs(dx.x)) dx.x = dx2.x;
            if (abs(dy2.x) < abs(dy.x)) dy.x = dy2.x;
            c = textureGrad(uTex, uv, dx, dy).rgb;
        } else {
            c = texture(uTex, uv).rgb;
        }
    }
    float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(max(c * uGain + (n - 0.5) / 255.0, 0.0), 1.0);
}
"""
    }
}
