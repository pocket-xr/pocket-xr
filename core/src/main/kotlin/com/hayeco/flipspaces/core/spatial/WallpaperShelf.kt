package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (C. R.'s Galaxy S20: "The result is not cached. If I choose a different scene and switch back it starts over"):
 * the scenes this phone has finished making and shows no more, kept for a while so switching back shows them at once. A
 * scene takes that phone 9 to 30 seconds to make, and everything was given back the moment another was picked.
 *
 * What is kept is graphics memory, so it is bounded three ways: [budgetFor] the phone's memory, the oldest going first;
 * [KEEP_MS] each; and the app empties it when the phone runs short or a picture of the user's own is shown.
 * [free] gives back what one entry holds. Not thread safe: the GL thread only.
 */
class WallpaperShelf<K : Any, T : Any>(private val budget: Long, private val free: (T) -> Unit) {
    private class Kept<T>(val item: T, val bytes: Long, val sinceMs: Long)

    private val kept = LinkedHashMap<K, Kept<T>>()

    val size: Int get() = kept.size
    val bytes: Long get() = kept.values.sumOf { it.bytes }

    /** Keeps [item], [bytes] large, as [key]'s; what no longer fits is freed, oldest first. False (and freed) if it never fits. */
    fun put(key: K, item: T, bytes: Long, nowMs: Long): Boolean {
        kept.remove(key)?.let { free(it.item) }
        if (bytes > budget) {
            free(item)
            return false
        }
        while (this.bytes + bytes > budget) drop(kept.keys.first())
        kept[key] = Kept(item, bytes, nowMs)
        return true
    }

    /** [key]'s entry, taken off the shelf: the caller has it now. Null if there is none. */
    fun take(key: K): T? = kept.remove(key)?.item

    /** Frees what has been kept for [KEEP_MS]. Once a frame. */
    fun expire(nowMs: Long) {
        if (kept.isEmpty()) return
        kept.filterValues { nowMs - it.sinceMs >= KEEP_MS }.keys.forEach(::drop)
    }

    fun clear() = kept.keys.toList().forEach(::drop)

    /** The GPU's things went with their context: forgotten, nothing to free. */
    fun forget() = kept.clear()

    private fun drop(key: K) {
        kept.remove(key)?.let { free(it.item) }
    }

    companion object {
        /** Long enough to try the scenes one after the other and go back; then the memory is given back. */
        const val KEEP_MS = 5 * 60_000L

        private const val MB = 1024L * 1024

        /** A moving scene's pictures: the still one and the skylines in half floats, and its living layer's. */
        fun movingBytes(living: Boolean, light: Boolean = false): Long =
            (Wallpaper.Live.SKY_W.toLong() * Wallpaper.Live.SKY_H + Wallpaper.Live.RIDGE_W) * 8 +
                if (living) Wallpaper.Live.LIVING_W.toLong() * Wallpaper.Live.LIVING_H * Wallpaper.Live.LIVING_LAYERS * 8 / (if (light) 4 else 1) else 0L

        /** The still picture of a scene too heavy to move: 10 bits a colour. */
        val stillBytes: Long = Wallpaper.Live.SKY_W.toLong() * Wallpaper.Live.SKY_H * 4

        /**
         * How much may be kept on a phone with [totalRam] bytes: one moving scene or four still ones from 7 GB as Android
         * counts it (sold as 8), two still ones from 5 GB (sold as 6), nothing below. A panorama of the user's own takes
         * about 170 MB.
         */
        fun budgetFor(totalRam: Long): Long = when {
            totalRam >= 7000 * MB -> 140 * MB
            totalRam >= 5000 * MB -> 70 * MB
            else -> 0L
        }
    }
}

/** Unreleased (C. R.: "You don't see that something is in progress"): how far a scene's making has got, for the line under the view. */
object WallpaperProgress {
    /** Quicker than this and nothing is said: Studio takes the S20 1.5 seconds. */
    const val QUIET_MS = 2000L

    /** The still parts are the slowest a row on the S20 (one row can take a whole frame), so they are most of it. */
    private const val SKY = 0.6
    private const val SKY_HELD = 0.45
    private const val LIVING_HELD = 0.25

    /**
     * 0 to 95, in steps of 5, from the parts done, each 0 to 1. [held]: the scene is too heavy to move, so one picture of its
     * living layer is made and then the still picture of it all.
     */
    fun percent(sky: Double, living: Double, still: Double, held: Boolean): Int {
        fun part(v: Double) = if (v.isFinite()) v.coerceIn(0.0, 1.0) else 0.0
        val done = if (held) part(sky) * SKY_HELD + part(living) * LIVING_HELD + part(still) * (1 - SKY_HELD - LIVING_HELD)
        else part(sky) * SKY + part(living) * (1 - SKY)
        return ((done * 100 + 1e-6).toInt() / 5 * 5).coerceIn(0, 95)
    }
}
