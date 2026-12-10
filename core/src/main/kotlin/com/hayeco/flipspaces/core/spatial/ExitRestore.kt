package com.hayeco.flipspaces.core.spatial

/**
 * 6doftest3 (MrPopkorn, XREAL One on a Galaxy S23 Ultra, 9 December 2026: "when closing the app, the glasses setup goes
 * back to normal, as at the moment dex come back with the screen size offside, I need to change the glass settings
 * manually to ultrawide"): on Exit, the glasses' 2D / 3D and Ultrawide go back to what they were the first time Pocket XR
 * read them this run. Only those two; the screen size and Spatial Anchor are left as they are. Not tried on glasses yet.
 */
object ExitRestore {
    enum class Step { WAIT, TO_2D, ULTRAWIDE_ON, DONE }

    /** The longest Exit waits for the glasses: each change re-plugs their display. */
    const val GIVE_UP_MS = 15_000L

    /** The one thing to do next, from the first read ([firstStereo], [firstUltrawide]) and the latest. */
    fun next(firstStereo: Int?, firstUltrawide: Int?, stereo: Int?, ultrawide: Int?): Step = when {
        firstStereo == null -> Step.DONE
        stereo == null -> Step.WAIT
        firstStereo == 0 && stereo == 1 -> Step.TO_2D
        firstUltrawide == 1 && stereo == 0 && ultrawide == null -> Step.WAIT
        firstUltrawide == 1 && stereo == 0 && ultrawide == 0 -> Step.ULTRAWIDE_ON
        else -> Step.DONE
    }
}
