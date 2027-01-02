package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.37 (Crr66: "Can the space have a wallpaper? So you have a virtual room"; Mike: "build it and make sure it's extremely
 * well made and designed"): what is drawn behind the windows. The glasses show only light, so black is the real room;
 * a wallpaper covers the room with a scene of Pocket XR's own, or a picture of yours, far away at infinity. It is off
 * ([Scene.NONE]) until chosen, and the windows sit in front of it as always.
 *
 * Unreleased (users: the wallpapers looked "low quality, bland and boring" in the Space; Mike: make them the most
 * stunning ones possible for the Aura): Pocket XR's own scenes are drawn by the phone's GPU at the glasses' own pixels
 * ([Live]), no longer painted on the CPU into one 2048 x 1024 picture round the whole sphere. That picture gave 5.7
 * pixels a degree against the Aura's 32, so every scene was soft, and the scenes were dark enough to vanish into the room
 * through clear lenses. Now each scene is a shader in the app's assets (assets/wallpaper): its soft, still parts are drawn
 * once into a picture, its sharp and moving parts live every frame. Nothing is downloaded and every pixel is still Pocket
 * XR's own. A scene covers the room ([Scene.darkens]), so the lenses are darkened with it where the glasses can.
 */
object Wallpaper {
    /** What is behind the windows. [key] is what is saved; never renamed. */
    enum class Scene(val key: String) {
        /** Nothing: the real room through the glasses (black is see-through). */
        NONE("none"),

        /** A clear night far from town: hills, the Milky Way and stars. */
        NIGHT_SKY("night_sky"),

        /** The last light after sunset over layered hills, a few first stars. */
        DUSK("dusk"),

        /** The northern lights over a snowfield. */
        AURORA("aurora"),

        /** A quiet dark studio: one smooth curve of floor and wall, warm pools of light, a beam from above. For films. */
        STUDIO("studio"),

        /**
         * Unreleased (Mike: "add 1 more extremely well made wallpaper thats much different than the rest"): a banded gas
         * giant with wide rings and a small moon, seen from an airless moon's surface.
         */
        RINGED_PLANET("ringed_planet"),

        /** Unreleased (Mike: "a major massive revamp"): sunrise over a sea of cloud, a few peaks standing out of it. */
        CLOUD_SEA("cloud_sea"),

        /** Unreleased (the same): a full moon through drifting cloud over slow open water. */
        MOONLIT_SEA("moonlit_sea"),

        /** Unreleased (the same): sheets of coloured light folding slowly in the dark; no place, only movement. */
        SILK("silk"),

        /** A picture of yours: a 360 panorama all around, any other picture as a big screen ahead. */
        PICTURE("picture"),
        ;

        /** One of Pocket XR's own scenes, drawn by its shader ([Live]). */
        val painted: Boolean get() = this != NONE && this != PICTURE

        /**
         * Unreleased: seconds between the pictures of the scene's living layer ([LivingLayer]); 0 for a scene without one.
         * The aurora, silk and the ice plumes change faster than clouds do. tools/wallpaper-preview/living.json has the same.
         */
        val livingS: Int
            get() = when (this) {
                AURORA, SILK, RINGED_PLANET -> 2
                NIGHT_SKY, DUSK, CLOUD_SEA, MOONLIT_SEA -> 4
                else -> 0
            }

        /**
         * Unreleased (C. R.'s Galaxy S20: "Polarlichter is never animated"): a phone that can't make the living layer's
         * pictures in time gets them lighter ([Live.LIGHT_W]) before the scene is held still. Only Aurora: its light is soft
         * enough. Silk's threads turn jagged at that size.
         */
        val lightens: Boolean get() = this == AURORA

        /** The scene's shader in the app's assets (wallpaper/<this>.glsl), null for none and your picture. */
        val shader: String? get() = if (painted) key else null

        /**
         * Unreleased: the scene covers the whole room, so it looks best with the lenses dark: with Darken the lenses on
         * ([Settings.darkenLenses]) the glasses' dimming film goes to its darkest while it shows, where the glasses let
         * Pocket XR set it (the Aura and the One series, over their control link). Your picture too.
         */
        val darkens: Boolean get() = this != NONE

        companion object {
            fun of(key: String?): Scene = entries.firstOrNull { it.key == key } ?: NONE

            /** The order the phone shows them in. */
            val SHOWN = listOf(NONE, AURORA, CLOUD_SEA, NIGHT_SKY, MOONLIT_SEA, DUSK, RINGED_PLANET, SILK, STUDIO, PICTURE)
        }
    }

    /**
     * Brightness in percent: the scene's light scaled down to this. Unreleased: full by default (was 70), as the scenes
     * are made for it and the old default dimmed them into the room. Saved under a new key, so everyone starts at full.
     */
    const val MIN_BRIGHTNESS = 10
    const val MAX_BRIGHTNESS = 100
    const val DEFAULT_BRIGHTNESS = 100

    fun brightness(percent: Int): Int = percent.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)

    /** A picture that is not a panorama is a screen ahead this many degrees wide, by default and at most. */
    const val MIN_PICTURE_DEG = 60
    const val MAX_PICTURE_DEG = 160
    const val DEFAULT_PICTURE_DEG = 110

    fun pictureDeg(deg: Int): Int = deg.coerceIn(MIN_PICTURE_DEG, MAX_PICTURE_DEG)

    /**
     * Unreleased (Crr66: a cinema panorama whose middle was the room's left wall): the wallpaper turned around you by this
     * many degrees, so another part of it is in front. Positive brings what was on your right to the front.
     */
    const val MIN_TURN_DEG = -180
    const val MAX_TURN_DEG = 180

    fun turnDeg(deg: Int): Int = deg.coerceIn(MIN_TURN_DEG, MAX_TURN_DEG)

    /**
     * What turns the wallpaper by [deg] ([turnDeg]): the view times this looks at the wallpaper turned, so a direction
     * [deg] degrees to the right of ahead is seen ahead. Null for no turn.
     */
    fun turn(deg: Int): Mat4? {
        val d = turnDeg(deg)
        if (d == 0) return null
        return Mat4.rotation(Quat.axisAngle(Vec3(0f, 1f, 0f), Math.toRadians(d.toDouble()).toFloat()))
    }

    /** A picture whose width is twice its height, within this, is a 360 by 180 degree panorama. */
    private const val PANORAMA_MIN = 1.9f
    private const val PANORAMA_MAX = 2.1f

    fun isPanorama(width: Int, height: Int): Boolean =
        height > 0 && (width.toFloat() / height) in PANORAMA_MIN..PANORAMA_MAX

    /**
     * Where a picture that is not a panorama sits: a curved screen ahead, part of a cylinder around you (like a curved
     * cinema screen seen from its middle), [widthDeg] of arc wide and [heightDeg] from its bottom edge to its top as you
     * look at it straight ahead. The picture keeps its shape on the cylinder: its arc and its height are in its own
     * proportion. Never taller than [MAX_PICTURE_HEIGHT_DEG] (a tall portrait is then narrower instead).
     */
    data class Frame(val widthDeg: Float, val heightDeg: Float)

    const val MAX_PICTURE_HEIGHT_DEG = 120f

    fun frame(width: Int, height: Int, widthDeg: Int): Frame {
        val aspect = if (height > 0) width.toFloat() / height else 1f
        // On a cylinder of radius 1: the arc is 2 x halfW long, the screen 2 x tan(halfH) tall.
        var halfW = Math.toRadians(pictureDeg(widthDeg) / 2.0)
        var halfH = kotlin.math.atan(halfW / aspect)
        val maxHalfH = Math.toRadians(MAX_PICTURE_HEIGHT_DEG / 2.0)
        if (halfH > maxHalfH) {
            halfH = maxHalfH
            halfW = kotlin.math.tan(halfH) * aspect
        }
        return Frame(Math.toDegrees(halfW * 2).toFloat(), Math.toDegrees(halfH * 2).toFloat())
    }

    /** The settings, as saved. */
    data class Settings(
        val scene: Scene = Scene.NONE,
        val brightness: Int = DEFAULT_BRIGHTNESS,
        val pictureDeg: Int = DEFAULT_PICTURE_DEG,
        /** Unreleased: how far the wallpaper is turned ([turnDeg]); 0 keeps it as it was. */
        val turnDeg: Int = 0,
        /** Unreleased: Pocket XR's scenes move gently (the aurora, stars, clouds, dust); off, they hold still. */
        val motion: Boolean = true,
        /** Unreleased: the lenses darkened while a wallpaper shows ([Scene.darkens]), where the glasses can. */
        val darkenLenses: Boolean = true,
    ) {
        val on: Boolean get() = scene != Scene.NONE

        /** Whether the lenses should be darkened for this wallpaper now. */
        val darkens: Boolean get() = darkenLenses && scene.darkens
    }

    /** The log line for [s], with what the picture is when there is one. */
    fun line(s: Settings, picture: String? = null): String = when (s.scene) {
        Scene.NONE -> "wallpaper: none (the room through the glasses)"
        Scene.PICTURE -> "wallpaper: your picture (${picture ?: "none chosen"}), brightness ${s.brightness} %" +
            (if (picture?.contains("panorama") == true) "" else ", ${s.pictureDeg} degrees wide") + darkenLine(s) + turnLine(s)
        else -> "wallpaper: ${s.scene.key}, drawn live by Pocket XR, brightness ${s.brightness} %, motion ${if (s.motion) "on" else "off"}" +
            darkenLine(s) + turnLine(s)
    }

    private fun darkenLine(s: Settings): String = if (s.darkens) ", the lenses darkened where the glasses can" else ", the lenses left as they are"

    private fun turnLine(s: Settings): String = if (s.turnDeg == 0) "" else ", turned ${s.turnDeg} degrees"

    /**
     * What the GPU needs to draw a scene of Pocket XR's own ([Scene.shader]). Each scene's shader gives four functions (see
     * assets/wallpaper/common.glsl): bakeRidges, drawn once into a [RIDGE_W] x 1 strip (skylines); bakeSky, drawn once into a
     * [SKY_W] x [SKY_H] picture round the sphere (what stays still: mountains, the Milky Way); bakeLiving, drawn again and
     * again a few rows a frame ([LivingLayer]); and live, drawn every frame at the glasses' own pixels.
     *
     * Unreleased (Mike: "a major massive revamp ... the most modern and latest design animation motion methods"): the living
     * layer is new. Clouds and aurora marched through as real volumes cost far too much for every pixel of every frame, so
     * each picture of them is made over seconds, and the live pass only reads two of them and moves them with the wind.
     * Near things (water, ice, the Studio's walls, sparks) are now drawn from each eye's own place ([eyeAt]), so they have
     * depth, and the pictures spend their rows near the horizon, where you look.
     */
    object Live {
        /** The still picture: 17 pixels a degree across, about 25 a degree up and down at the horizon. */
        const val SKY_W = 6144
        const val SKY_H = 1344

        /** A picture of the living layer (soft things, so fewer pixels), and how many there are: two shown, one being made. */
        const val LIVING_W = 2560
        const val LIVING_H = 1024
        const val LIVING_LAYERS = 3

        /** The same lighter, for a phone the full one is too much for ([Scene.lightens]): an eighth of the work in Aurora. */
        const val LIGHT_W = LIVING_W / 2
        const val LIGHT_H = LIVING_H / 2

        /** [source], a shader of the living layer, for that lighter picture (`#ifdef LIGHT` in the scene's file). */
        fun light(source: String): String = source.replaceFirst("\n", "\n#define LIGHT\n")

        /** The skyline strip: 23 samples a degree; the live pass cuts each skyline at the glasses' own pixels. */
        const val RIDGE_W = 8192

        /** Rows of the still picture baked a frame, so baking never holds a frame up for long: mountains are heavy. */
        const val BAKE_ROWS = 16

        /** How long the scene takes to come up out of the dark once it is ready, seconds. */
        const val FADE_S = 0.9f

        /** How far from the middle of a scene the head may be, metres: far enough for any lean, never under the water. */
        const val EYE_MAX_M = 0.9f

        /**
         * This eye's place in the scene from [view] (the head's, with the wallpaper's level and turn in it) and the eye's
         * [offset] from the head's middle: x, y and z in metres. The head's place is held within [EYE_MAX_M]; the eyes keep
         * their distance from each other there, or near things would jump to infinity for whoever sits further off.
         */
        fun eyeAt(view: Mat4, offset: Vec3): FloatArray {
            val inverse = view.inverse()
            val head = inverse.transform(Vec3.ZERO)
            val apart = inverse.transform(offset, 0f)
            return FloatArray(3) { i -> (head[i].coerceIn(-EYE_MAX_M, EYE_MAX_M) + apart[i]).takeIf { it.isFinite() } ?: 0f }
        }

        /** The noise texture's side: it wraps, as the shaders' lattice does (common.glsl, hashW). */
        const val NOISE = 64

        /**
         * The scenes' clock loops every this many seconds (common.glsl, LOOP), so it never grows past what a float holds
         * exactly; moving things move whole turns and whole noise cells a loop, so nothing jumps where it starts again.
         */
        const val LOOP_S = 4096f

        /** Where a scene's clock starts: a moment when every scene looks its best (and the phone's previews are made). */
        const val START_S = 96f

        /**
         * The least light round a picture of yours, of full. The glasses show black as the real room, so darker than this
         * would let the room show through. (Pocket XR's own scenes have theirs in common.glsl, tone.)
         */
        const val FLOOR = 0.022f

        /** 0 to 1 from integer-valued [x], [y] and [z]: the shaders' hash (common.glsl, hash), bit for bit. */
        fun hash(x: Int, y: Int, z: Int): Float {
            var h = x * 374761393 + y * 668265263 + z * 1274126177
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFFFF) / 16777216f
        }

        /** The noise texture: [NOISE] cubed lattice values, x fastest, as the shaders' hashW gives them. */
        fun noiseLattice(): FloatArray {
            val n = NOISE
            val out = FloatArray(n * n * n)
            for (z in 0 until n) for (y in 0 until n) for (x in 0 until n) out[(z * n + y) * n + x] = hash(x, y, z)
            return out
        }

        /** [f] (0 to 1) as an IEEE half float's bits, rounded to nearest. */
        fun half(f: Float): Short {
            if (f <= 0f) return 0
            val bits = java.lang.Float.floatToRawIntBits(f)
            val exp = ((bits ushr 23) and 0xFF) - 127 + 15
            val mant = bits and 0x7FFFFF
            return when {
                exp <= 0 -> (((mant or 0x800000) ushr (14 - exp)) + 1 ushr 1).toShort()
                exp >= 31 -> 0x7C00.toShort()
                else -> (((exp shl 10) or (mant ushr 13)) + ((mant ushr 12) and 1)).toShort()
            }
        }
    }

    /**
     * Unreleased: the timetable of a scene's living layer. Its pictures are of moments [everyS] seconds apart; the live pass
     * fades from one to the next while the one after is made, a band of rows at a time. [step] once a frame gives the band
     * to draw then, if any, and moves the scene's clock on. If the phone cannot keep up, the clock waits at the end of a
     * fade for the next picture, so the scene slows down and never jumps. With [everyS] 0 there is only the clock.
     */
    class LivingLayer(private val everyS: Int, private val rows: Int = Live.LIVING_H) {
        /** [count] rows from [row] of the picture for the moment [timeS], into layer [layer]. */
        data class Band(val layer: Int, val timeS: Float, val row: Int, val count: Int)

        /** The first moment shown, counted in pictures; the one being made; its rows done. */
        private var first = if (everyS > 0) (Live.START_S / everyS).toInt() else 0
        private var making = first
        private var row = 0
        private var owed = 0f
        private var phaseS = if (everyS > 0) 0f else Live.START_S

        /** Two pictures are there to fade between: the scene can be shown. */
        val ready: Boolean get() = everyS == 0 || making >= first + 2

        /** One picture is there: enough for the still picture of a scene too heavy to move ([WallpaperLoad]). */
        val firstMade: Boolean get() = everyS == 0 || making >= first + 1

        private val start = first

        /** The [n]th picture made (0 the first) is still in its layer, not drawn over by a later one ([SceneFile] reads the first two). */
        fun stillThere(n: Int): Boolean = making < start + n + Live.LIVING_LAYERS

        /** The first two pictures came from a file ([SceneFile]): on from there as if just made. Only before any band. */
        fun restored() {
            if (everyS > 0) making = first + 2
        }

        /** Rows made since the start, for how far along the first pictures are ([WallpaperProgress]). */
        val rowsMade: Int get() = (making - first) * rows + row

        /** The scene's clock, seconds, looping every [Live.LOOP_S]. */
        val timeS: Float get() = if (everyS == 0) phaseS % Live.LOOP_S else (first % loop()) * everyS + phaseS

        /** For the live pass: the two layers shown, how far from the first to the second, seconds between them. */
        val firstLayer: Int get() = first % Live.LIVING_LAYERS
        val secondLayer: Int get() = (first + 1) % Live.LIVING_LAYERS
        val blend: Float get() = if (everyS == 0) 0f else (phaseS / everyS).coerceIn(0f, 1f)
        val spacingS: Float get() = maxOf(everyS, 1).toFloat()

        private fun loop() = (Live.LOOP_S / everyS).toInt()

        /**
         * A frame [dtS] seconds after the last; [moving] false holds the scene still (Motion off, or the phone too hot).
         * [firstRows]: the most rows to draw while nothing is shown yet ([WallpaperLoad.rows]).
         */
        fun step(dtS: Float, moving: Boolean, firstRows: Int = FIRST_ROWS): Band? {
            val dt = if (moving && dtS.isFinite()) dtS.coerceIn(0f, MAX_STEP_S) else 0f
            if (everyS == 0) {
                phaseS = (phaseS + dt) % Live.LOOP_S
                return null
            }
            if (!ready) return band(firstRows.coerceIn(1, FIRST_ROWS))
            phaseS += dt
            if (phaseS >= everyS) {
                if (making >= first + 3) {
                    first++
                    phaseS -= everyS
                } else {
                    phaseS = everyS.toFloat()
                }
            }
            if (making >= first + 3) {
                owed = 0f
                return null
            }
            // A little faster than needed, so the next picture is there before the fade ends.
            owed = minOf(owed + rows * dt / everyS * AHEAD, FIRST_ROWS.toFloat())
            if (owed < LEAST_ROWS) return null
            val n = owed.toInt()
            owed -= n
            return band(n)
        }

        private fun band(most: Int): Band {
            val b = Band(making % Live.LIVING_LAYERS, ((making % loop()) * everyS).toFloat(), row, minOf(most, rows - row))
            row += b.count
            if (row >= rows) {
                row = 0
                making++
            }
            return b
        }

        companion object {
            /** Rows a frame while the first two pictures are made and nothing is shown yet, and the most at any time. */
            const val FIRST_ROWS = 32

            /** Rows are saved up to at least this many, as each band costs the GPU a change of target. */
            const val LEAST_ROWS = 8
            private const val AHEAD = 1.15f

            /** A longer gap between frames than this (the Space was hidden) does not move the scene on by all of it. */
            private const val MAX_STEP_S = 0.1f
        }
    }
}
