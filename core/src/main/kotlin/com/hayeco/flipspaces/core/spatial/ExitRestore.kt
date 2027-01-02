package com.hayeco.flipspaces.core.spatial

/**
 * 6doftest3 (MrPopkorn, XREAL One on a Galaxy S23 Ultra, 9 December 2026: "when closing the app, the glasses setup goes
 * back to normal, as at the moment dex come back with the screen size offside, I need to change the glass settings
 * manually to ultrawide"): on Exit, the glasses' 2D / 3D and Ultrawide go back to what they were the first time Pocket XR
 * read them this run.
 *
 * 6doftest4 (Mike's Aura on the Flip 7, 13 December 2026): Exit from Steady mode in 6DoF left Ultrawide and Spatial Anchor
 * on, because only Ultrawide back on was ever put back. Now Spatial Anchor goes back off first (only when it was read
 * off at the start: one the user had on stays on), then Ultrawide off, then 2D, then Ultrawide on, as Steady mode's own
 * off does. The screen size is left as it is.
 */
object ExitRestore {
    enum class Step { WAIT, ANCHOR_OFF, ULTRAWIDE_OFF, TO_2D, ULTRAWIDE_ON, DONE }

    /** The longest Exit waits for the glasses: each change re-plugs their display. */
    const val GIVE_UP_MS = 15_000L

    /** The one thing to do next, from the first reads ([firstStereo], [firstUltrawide], [firstAnchor]) and the latest. */
    fun next(
        firstStereo: Int?,
        firstUltrawide: Int?,
        stereo: Int?,
        ultrawide: Int?,
        firstAnchor: Int? = null,
        anchor: Int? = null,
    ): Step = when {
        firstStereo == null -> Step.DONE
        firstAnchor == 0 && anchor == null -> Step.WAIT
        firstAnchor == 0 && anchor == 1 -> Step.ANCHOR_OFF
        firstUltrawide == 0 && ultrawide == null -> Step.WAIT
        firstUltrawide == 0 && ultrawide == 1 -> Step.ULTRAWIDE_OFF
        stereo == null -> Step.WAIT
        firstStereo == 0 && stereo == 1 -> Step.TO_2D
        firstUltrawide == 1 && stereo == 0 && ultrawide == null -> Step.WAIT
        firstUltrawide == 1 && stereo == 0 && ultrawide == 0 -> Step.ULTRAWIDE_ON
        else -> Step.DONE
    }
}
