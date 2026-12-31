package com.hayeco.flipspaces.core.spatial

/**
 * Sound stops while the glasses change their view (Mike's XREAL Aura and Flip 7, 31 December 2026: Steady mode came on well
 * with nothing playing; with YouTube playing the glasses went silent once and showed no picture once). The glasses are the
 * sound output too, so whatever plays is paused first, and goes on once the picture and the head tracking are back.
 */
class SoundHold {
    enum class Phase { IDLE, STOPPING, HELD }

    enum class Act { NONE, PAUSE, RESUME, DROP }

    var phase = Phase.IDLE
        private set
    private var passed = false

    /** Nothing paused and no change being followed. */
    val idle: Boolean get() = phase == Phase.IDLE && !passed

    private var askedMs = 0L
    private var quietSinceMs: Long? = null
    private var endedMs: Long? = null

    /** What the last [mayChange] wants done. */
    var act = Act.NONE
        private set

    /**
     * A change of view is wanted: whether it may be sent now. [playing] is sound going to the glasses. Once let through, a
     * change is not held again until [after] has seen it end, as it takes several commands and a re-plug.
     */
    fun mayChange(nowMs: Long, playing: Boolean): Boolean {
        act = Act.NONE
        endedMs = null
        if (passed) return true
        if (phase == Phase.IDLE) {
            if (!playing) {
                passed = true
                return true
            }
            phase = Phase.STOPPING
            askedMs = nowMs
            quietSinceMs = null
            act = Act.PAUSE
            return false
        }
        if (playing) quietSinceMs = null else if (quietSinceMs == null) quietSinceMs = nowMs
        val quiet = quietSinceMs?.let { nowMs - it >= QUIET_MS } == true
        if (!quiet && nowMs - askedMs < MOST_MS) return false
        phase = Phase.HELD
        passed = true
        return true
    }

    /**
     * No change is wanted. [back]: the glasses' picture has been up for a moment and their head tracking is there.
     * [plugged]: the glasses are still on the phone. Sound never starts again out of the phone's own speaker.
     */
    fun after(nowMs: Long, back: Boolean, plugged: Boolean): Act {
        val since = endedMs ?: nowMs.also { endedMs = it }
        val done = when {
            phase == Phase.IDLE -> if (nowMs - since >= SETTLE_MS) Act.NONE else return Act.NONE
            !plugged && nowMs - since >= AWAY_MS -> Act.DROP
            back && nowMs - since >= SETTLE_MS -> Act.RESUME
            nowMs - since >= GIVE_UP_MS -> if (plugged) Act.RESUME else Act.DROP
            else -> return Act.NONE
        }
        phase = Phase.IDLE
        passed = false
        endedMs = null
        return done
    }

    companion object {
        /** Android closes an output about 3 s after its last sound. */
        const val QUIET_MS = 3_500L
        /** An app that plays on regardless does not stop the change. */
        const val MOST_MS = 7_000L
        const val SETTLE_MS = 2_000L
        /** The glasses leave USB for some seconds as they change. */
        const val AWAY_MS = 12_000L
        const val GIVE_UP_MS = 20_000L
    }
}
