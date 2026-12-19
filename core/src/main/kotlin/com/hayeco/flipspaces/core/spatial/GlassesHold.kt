package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * Unreleased (Mike, 19 December 2026: in the Aura's own anchor mode the Space's windows moved the opposite way to his
 * head; "whatever makes it automatic so the user doesn't have to press it"): the glasses hold the picture still in the
 * room, and the Space draws head locked so it is not moved twice.
 *
 * The Aura can hold the picture itself in two ways, both read on its control link: Spatial Anchor (10404, 6DoF, its
 * menu; Mike's Aura held the normal Space in 6DoF with it on 10 November 2026, docs/6DOF-PLAN.md 2.2) and space mode
 * hover (10421 = 0, 3DoF, its own mode button). Either one with Pocket XR's head tracking turns the windows twice, the
 * cause of issue 31. Before this, Pocket XR turned Spatial Anchor off once per link and only read the settings when a
 * link opened, so a change made on the glasses while a Space was open was never seen.
 *
 * Now, on the Aura with Settings' "Glasses hold the windows" on (the default), Pocket XR turns Spatial Anchor on itself
 * ([turnOn]), reads both settings every [POLL_MS] while a Space is up, and while the glasses say they hold ([holding])
 * the Space draws head locked. Steady mode (Ultrawide) keeps its own canvas and is left alone. Whether Spatial Anchor
 * holds in 3D side by side is not known (on 10 November it read off in 3D): it is asked for in 3D too, and the Space
 * draws head locked only once the glasses read it back as on.
 */
object GlassesHold {
    /** How often Spatial Anchor and the space mode are read while a Space is up on the Aura. */
    const val POLL_MS = 1_000L

    /** Spatial Anchor ons sent per link before Pocket XR leaves the glasses as they are (some modes may refuse it). */
    const val ON_TRIES = 3

    /** Time between two Spatial Anchor ons, so a read back comes in between. */
    const val ON_RETRY_MS = 4_000L

    /** Glasses whose own hold Pocket XR reads and sets: the Aura only (Spatial Anchor 10404/10405, space mode 10421). */
    fun offeredOn(model: GlassesModel?): Boolean = model == GlassesModel.AURA

    /**
     * The glasses hold the picture in the room now, so the Space must not turn it again: Spatial Anchor read on, or the
     * glasses in hover, and not in Ultrawide (Steady mode's canvas is drawn still already).
     */
    fun holding(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?): Boolean =
        ultrawide == 0 && (spatialAnchor == 1 || spaceMode == GlassesControl.SPACE_HOVER)

    /**
     * Whether Pocket XR turns Spatial Anchor on now: the setting is on ([wanted]) on managed glasses, the glasses read it
     * off and are not in Ultrawide, no Steady mode change runs or is held ([steadyBusy]), and the tries for this link are
     * not used up ([tries], the last sent [sinceLastMs] ago).
     */
    fun turnOn(wanted: Boolean, managed: Boolean, spatialAnchor: Int?, ultrawide: Int?, steadyBusy: Boolean, tries: Int, sinceLastMs: Long): Boolean =
        wanted && managed && spatialAnchor == 0 && ultrawide == 0 && !steadyBusy && tries < ON_TRIES && sinceLastMs >= ON_RETRY_MS

    /** The log line for a change in what the glasses say. */
    fun line(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?, stereo: Int?): String {
        val held = holding(spatialAnchor, spaceMode, ultrawide)
        val how = when {
            !held -> "the Space follows the head with Pocket XR's own tracking"
            spatialAnchor == 1 -> "the glasses hold the windows in 6DoF (Spatial Anchor on), so the Space draws head locked"
            else -> "the glasses hold the windows (their own hover mode), so the Space draws head locked"
        }
        return "the glasses' hold: Spatial Anchor ${spatialAnchor ?: "unread"}, space mode ${spaceMode ?: "unread"}, " +
            "Ultrawide ${ultrawide ?: "unread"}, ${if (stereo == 1) "3D" else if (stereo == 0) "2D" else "2D / 3D unread"}; $how"
    }

    /** Said on the glasses the first time they hold the windows in a Space. */
    val HOLDING: String get() = UiText.get("spatial_glasses_hold_on", "Your glasses now hold the windows still. Recenter brings them in front of you")
}
