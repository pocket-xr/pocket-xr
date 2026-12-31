package com.hayeco.flipspaces.core.spatial

/**
 * Cinema mode (test build; Mike, 29 December 2026: protected video should play normally from the Space). An app full
 * screen on the glasses' own display is out of Pocket XR's hands: nothing of the Space can keep it still in the room. The
 * Aura's own anchor (hover, 10284 = 0, see [GlassesHold]) can, so while such an app is open Pocket XR turns it on, and
 * puts the glasses back to follow once the app is gone, before the Space asks for 3D again (hover refuses that change).
 *
 * Only in 2D and outside Ultrawide, and it never argues with the user: once the anchor came on, their own button decides
 * until the app closes, and an anchor they had on before the app opened is theirs afterwards too. Kept apart from the
 * Android code so it can be tested; one step a tick.
 */
class CinemaHold {
    enum class Send { NOTHING, HOVER, RESET_FOLLOW }

    /** [film]: an app is full screen over the Space. [ready]: a settled link in 2D, with no other change of the glasses under way. */
    data class Now(val film: Boolean, val ready: Boolean, val spaceMode: Int?, val userHover: Boolean, val nowMs: Long)

    /** An app is full screen over the Space, so its hover is not taken for something left over. */
    var active = false
        private set

    /** Pocket XR asked for the anchor for this app, so Pocket XR takes it off again. */
    var ours = false
        private set

    /** The anchor came on, was the user's already, or did not come after [TRIES] asks: nothing more is asked for this app. */
    var settled = false
        private set
    private var tries = 0
    private var sentMs = 0L

    fun step(n: Now): Send {
        if (!n.film) {
            val back = active && ours
            clear()
            return if (back) Send.RESET_FOLLOW else Send.NOTHING
        }
        active = true
        if (settled || !n.ready || n.spaceMode == null) return Send.NOTHING
        if (n.spaceMode == GlassesControl.SPACE_HOVER) {
            // On already with nothing asked: the user's own stays theirs, one left over from before is Pocket XR's to end.
            if (tries == 0) ours = !n.userHover
            settled = true
            return Send.NOTHING
        }
        if (tries > 0 && n.nowMs - sentMs < RETRY_MS) return Send.NOTHING
        if (tries >= TRIES) {
            settled = true
            return Send.NOTHING
        }
        tries++
        sentMs = n.nowMs
        ours = true
        return Send.HOVER
    }

    /** The link closed: an ask that went with it is made again on the next one; what was settled stays so. */
    fun linkClosed() {
        tries = 0
    }

    private fun clear() {
        active = false
        ours = false
        settled = false
        tries = 0
    }

    companion object {
        const val TRIES = 3

        /** The Aura's screen sizes in 2D, as it answered 10396 (0.80 to 1.30), and one press's step. */
        const val SIZE_MIN = 0.8f
        const val SIZE_MAX = 1.3f
        const val SIZE_STEP = 0.1f

        /** The screen size one press [bigger] or smaller goes to from [now] (as read), up to [max] as read, or null at the end. */
        fun nextSize(now: Float?, max: Float?, bigger: Boolean): Float? {
            val from = now ?: return null
            val top = (max ?: SIZE_MAX).coerceIn(SIZE_MIN, SIZE_MAX)
            val to = (Math.round((from + if (bigger) SIZE_STEP else -SIZE_STEP) * 100f) / 100f).coerceIn(SIZE_MIN, top)
            return to.takeIf { kotlin.math.abs(it - from) > 0.005f }
        }

        /** The glasses' own screen distance, metres, as their maker gives it: 1 to 10 m in steps of 1 m, 4 m at first. */
        const val DISTANCE_MIN = 1f
        const val DISTANCE_MAX = 10f
        const val DISTANCE_START = 4f
        const val DISTANCE_STEP = 1f

        /** The distance one press [further] or closer goes to from [now] (their first one if unread), or null at the end. */
        fun nextDistance(now: Float?, min: Float?, max: Float?, further: Boolean): Float? {
            val low = min ?: DISTANCE_MIN
            val high = (max ?: DISTANCE_MAX).coerceAtLeast(low)
            val from = (now ?: DISTANCE_START).coerceIn(low, high)
            val to = Math.round(from + if (further) DISTANCE_STEP else -DISTANCE_STEP).toFloat().coerceIn(low, high)
            return to.takeIf { kotlin.math.abs(it - from) > 0.05f }
        }

        /** Longer than [GlassesHold.POLL_MS], so an ask is read back before the next one. */
        const val RETRY_MS = 3_000L
    }
}
