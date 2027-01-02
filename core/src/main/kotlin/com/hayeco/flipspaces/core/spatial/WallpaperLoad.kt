package com.hayeco.flipspaces.core.spatial

import java.util.Locale

/**
 * Unreleased (C. R.'s Galaxy S20, 1.8.0: the moving wallpapers "eat performance my S20 can't spare. Especially Polarlichter
 * and Seide ... It doesn't detect this and doesn't stop the animation"): what one of Pocket XR's own scenes costs this
 * phone's GPU, and whether that is too much for it to move.
 *
 * Their log: with their own picture the Space drew 60 frames a second, with Aurora about 30 and with Silk 10 to 13. The
 * bands of the living layer took 60 to 100 ms each, and a late frame owed more rows, so the next band was bigger still.
 * Only a severe thermal status held a scene still, and the phone never went past moderate.
 *
 * Two things here. [rows] sizes each band from what the last ones cost, so making a scene never takes the Space's frames.
 * [tooHeavy] is the verdict: the scene can only be shown as a still picture on this phone ([WallpaperGl] in the app). It is
 * reached either before the scene shows, when one picture of its living layer costs more GPU time than there is between
 * two, or once it shows, when the Space falls behind and its own drawing is the reason. One of these for each scene shown.
 */
class WallpaperLoad(private val livingS: Int, private val livingRows: Int = Wallpaper.Live.LIVING_H) {
    /** What a band is part of: the still parts, the living layer, or the still picture of the whole scene. */
    enum class Band { SKY, LIVING, STILL }

    private class Cost {
        /** GPU time a row, ms; 0 until one is measured. */
        var rowMs = 0.0
        var lastRows = 0
        var unanswered = 0
    }

    private val costs = Band.entries.associateWith { Cost() }

    /** GPU time spent on the living layer before the scene shows, ms, up to the first picture's end. */
    private var firstMs = 0.0
    private var firstRows = 0

    private var windowMs = -1L
    private var lastMs = -1L
    private var frames = 0
    private var gpuMs = 0.0
    private var gpuFrames = 0
    /** When the scene began to be shown, or the Space came back: [SETTLE_MS] from here. */
    private var sinceMs = -1L
    private var behind = 0
    private var short = 0

    /** Why this phone cannot keep the scene moving, for the log; null while it can, or nothing says otherwise. */
    var tooHeavy: String? = null
        private set

    /** How many rows of [band] to draw this frame, at most [most]: about [BAND_MS] of GPU time, from what rows cost so far. */
    fun rows(band: Band, most: Int): Int {
        val c = costs.getValue(band)
        val n = when {
            c.rowMs > 0.0 -> minOf((BAND_MS / c.rowMs).toInt(), c.lastRows * 2)
            // A driver that gives no GPU times: as large as allowed, as before.
            c.unanswered >= NO_ANSWER -> most
            else -> FIRST_ROWS
        }.coerceIn(1, most.coerceAtLeast(1))
        c.unanswered++
        return n
    }

    /** A band of [rows] rows took the GPU [ms]. Results come a few frames late. */
    fun onBand(band: Band, rows: Int, ms: Double) {
        if (rows <= 0 || !ms.isFinite() || ms < 0.0) return
        val c = costs.getValue(band)
        val row = maxOf(ms / rows, 1e-4)
        // Rows get dearer all at once (the horizon, a curtain's hem): believed at once. Cheaper, bit by bit.
        c.rowMs = if (row > c.rowMs) row else c.rowMs * 0.6 + row * 0.4
        c.lastRows = rows
        c.unanswered = 0
        if (band != Band.LIVING || livingS <= 0 || firstRows >= livingRows) return
        firstMs += ms
        firstRows += rows
        if (firstMs >= livingS * 1000.0 && tooHeavy == null) {
            tooHeavy = "one picture of its living layer takes over %.0f ms of GPU time, and it needs one every %d s".format(Locale.ROOT, firstMs, livingS)
        }
    }

    /** One frame with the scene showing, at [nowMs]; [refreshMs] is the glasses' refresh. */
    fun onFrame(nowMs: Long, refreshMs: Double) {
        // The Space was hidden or paused: that is not a slow frame.
        if (windowMs < 0L || nowMs - lastMs > GAP_MS || nowMs < lastMs) {
            restart(nowMs)
            sinceMs = nowMs
            behind = 0
            short = 0
            return
        }
        lastMs = nowMs
        frames++
        val spent = nowMs - windowMs
        if (spent < WINDOW_MS) return
        // Glasses faster than 60 Hz: 60 frames a second is still a smooth Space, so a scene is not given up for less.
        val refresh = if (refreshMs.isFinite()) maxOf(refreshMs, REF_MS) else REF_MS
        val share = frames * refresh / spent
        val gpu = if (gpuFrames >= MIN_RESULTS) gpuMs / gpuFrames else 0.0
        val its = gpu >= refresh * GPU_SHARE
        // The Space itself is still starting: only far behind counts yet, and not from one window.
        val settling = nowMs - sinceMs <= SETTLE_MS
        behind = if (share < (if (settling) FAR_BEHIND else BEHIND) && its) behind + 1 else 0
        short = if (share < SHORT && its) short + 1 else 0
        if (tooHeavy == null && (behind >= 2 || !settling && behind == 1 && share < FAR_BEHIND || short >= SHORT_WINDOWS)) {
            tooHeavy = "the Space drew %.0f frames a second with it, at %.1f ms of GPU time a frame".format(Locale.ROOT, frames * 1000.0 / spent, gpu)
        }
        restart(nowMs)
    }

    /**
     * The GPU time of one frame with the scene showing, ms: the longest of its passes, not their sum. On the S20 (Mali) a
     * pass with nothing of its own to draw reports the time of the one it was merged with, so the sum counts it up to
     * three times.
     */
    fun onFrameGpu(ms: Double) {
        if (!ms.isFinite() || ms < 0.0) return
        gpuMs += ms
        gpuFrames++
    }

    private fun restart(nowMs: Long) {
        windowMs = nowMs
        lastMs = nowMs
        frames = 0
        gpuMs = 0.0
        gpuFrames = 0
    }

    companion object {
        /** GPU time a band may take while a scene is being made: half a 60 Hz frame, the windows have the other half. */
        const val BAND_MS = 8.0

        /** Rows in a band before anything is known, and how many bands without a result mean none will come. */
        const val FIRST_ROWS = 4
        const val NO_ANSWER = 12

        /** Two windows this long, one after the other, with under [BEHIND] of the frames; one is enough under [FAR_BEHIND]. */
        const val WINDOW_MS = 2000L
        const val BEHIND = 0.85
        const val FAR_BEHIND = 0.7

        /**
         * Unreleased (C. R.'s S20, 2 January 2027): after Netflix closed, the Space started again and read Aurora back at
         * once. 4 seconds later Aurora was given up at 50 frames a second, which the Space's own start had cost as well.
         */
        const val SETTLE_MS = 10_000L

        /**
         * Only a little short of the frames, it has to stay so for this many windows. Until 1.9.13 two were enough, and C.
         * R.'s S20 gave up Night sky for good after 4 seconds at 52 frames a second, when it had drawn 55 to 59 for half a
         * minute.
         */
        const val SHORT = 0.9
        const val SHORT_WINDOWS = 6

        /** And the Space's own drawing taking at least this share of a refresh: slow for another reason is not the scene's. */
        const val GPU_SHARE = 0.8
        private const val MIN_RESULTS = 5
        private const val GAP_MS = 700L
        private const val REF_MS = 1000.0 / 60
    }
}
