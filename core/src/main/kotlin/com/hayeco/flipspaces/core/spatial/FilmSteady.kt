package com.hayeco.flipspaces.core.spatial

/**
 * An app that protects its video, opened from the normal Space (Mike, 31 December 2026: users "would expect the netflix
 * window to open in Space along with their other windows"). Android only shows such a picture on the glasses' own display,
 * which can sit beside the Space's windows in Steady mode alone ([FilmBeside]). So Steady mode comes on for the app. Once
 * the app is open there it is the user's own: it stays when the app closes, until they press Steady mode, "so they arent
 * shocked that the mode switched again" (Mike, the same day), and the next plug-in starts in it as after any other use.
 */
object FilmSteady {
    /** What the choice depends on as the app is opened. */
    data class Now(
        /** The glasses have Steady mode, and Pocket XR may switch their view. */
        val offered: Boolean,
        /** The panel service and the add-on's pointer are there: without them the app has no window beside the others. */
        val ready: Boolean,
        /** Steady mode is on, or on its way in or out, already. */
        val steady: Boolean,
        /** The wide picture did not come up earlier in this run. */
        val refused: Boolean,
    )

    /** Whether Steady mode comes on for the app; otherwise it opens full screen, as before. */
    fun comesOn(n: Now): Boolean = n.offered && n.ready && !n.steady && !n.refused

    enum class Wait { STAY, OPEN, FULL_SCREEN, DROP }

    /**
     * The app waiting for the wide picture, [sinceMs] after it was asked for. [active] is Steady mode on or on its way in,
     * [changing] any change under way. The glasses' display goes and comes back meanwhile, and the Space with it.
     */
    fun waiting(ultrawide: Boolean, active: Boolean, changing: Boolean, ready: Boolean, sinceMs: Long): Wait = when {
        sinceMs > DROP_MS -> Wait.DROP
        ultrawide && active && !changing && ready -> Wait.OPEN
        sinceMs > WAIT_MS -> Wait.FULL_SCREEN
        sinceMs > ASK_MS && !active && !changing -> Wait.FULL_SCREEN
        else -> Wait.STAY
    }

    enum class After { STAY, LEAVE, FORGET }

    /**
     * Steady mode that came on for an app which then never opened beside the windows, with that app [open] some other way or
     * not for [awayMs]: left once the app is gone, forgotten when the glasses left it some other way.
     */
    fun after(open: Boolean, active: Boolean, changing: Boolean, awayMs: Long): After = when {
        open || changing || awayMs < AWAY_MS -> After.STAY
        active -> After.LEAVE
        else -> After.FORGET
    }

    /** The message on the glasses is up this long before their picture goes. */
    const val READ_MS = 1_800L

    /** By now Steady mode has been asked for, so neither on nor changing is a refusal. */
    const val ASK_MS = READ_MS + 1_500L
    const val WAIT_MS = 30_000L

    /** The user has gone on to something else: glasses pulled out and put back later. */
    const val DROP_MS = 60_000L

    /** Longer than a fresh start of the app takes to be known as open. */
    const val AWAY_MS = 6_000L
}
