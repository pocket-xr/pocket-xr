package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * Unreleased (Mike, 19 December 2026: in the Aura's own anchor mode the Space's windows moved the opposite way to his
 * head): when the glasses hold the picture still in the room themselves, the Space draws head locked, so it is not
 * moved twice (their hold and Pocket XR's head tracking, the cause of issue 31).
 *
 * The Aura's anchor mode, from its own button, is space mode hover (10284 = 0, read as 10421 = 0): it holds its one
 * screen as the head turns (3DoF), in 3D side by side too. Spatial Anchor (10404, 6DoF, its menu) holds the Space in 2D
 * (Mike's Aura, 10 November 2026) but read on and did not hold in 3D (anchortest1, 19 December 2026).
 *
 * Test builds on Mike's Flip 7 + Aura (19 December 2026) settled what Pocket XR does with it:
 * - Turning the glasses' hold on itself (anchortest1 Spatial Anchor, anchortest2 hover) held the windows still, "but its
 *   as if its steady mode because i cant put the floating app windows all around me".
 * - Moving the glasses' screen after big head turns with their recenter (anchortest3) "feels terrible and not seemless".
 * Mike chose Pocket XR's own tracking with windows all around, as before, and the glasses' anchor only when he presses
 * their button. So Pocket XR never turns the hold on for the Space's windows (only for an app full screen over the
 * Space, [CinemaHold]). It reads both settings every [POLL_MS] while a Space is up; hover
 * that appears while the link is settled ([userChose]) is the user's button, and is left alone (no follow sent) while
 * the Space draws head locked. Hover found when a link opens, or left by Steady mode or a 2D / 3D change, is still put
 * back to follow as before.
 */
object GlassesHold {
    /** How often Spatial Anchor and the space mode are read while a Space is up on the Aura. */
    const val POLL_MS = 1_000L

    /**
     * Glasses whose own hold Pocket XR reads (space mode 10421, Spatial Anchor 10404): the Aura, and the One series.
     * Unreleased (Mike, 19 December 2026: "can this fix work for xreal one series as well?"): the One series has the same
     * double turn in its own Anchor mode (issue 31, a One Pro) and answers on the same link, but whether it answers these
     * two reads, and what its Anchor button shows as, has never been seen. So there it is [userOnly].
     */
    fun offeredOn(model: GlassesModel?): Boolean = model == GlassesModel.AURA || oneSeries(model)

    /**
     * On glasses not yet seen ([offeredOn] beyond the Aura) only a change from follow to hover while a Space is up is
     * taken as the glasses holding: a value read once could mean something else there. Spatial Anchor is only logged.
     */
    fun userOnly(model: GlassesModel?): Boolean = oneSeries(model)

    private fun oneSeries(model: GlassesModel?): Boolean =
        model == GlassesModel.ONE || model == GlassesModel.ONE_PRO || model == GlassesModel.ONE_PRO_PLUS || model == GlassesModel.ONE_S

    /**
     * [holding] for [userOnly] glasses: only the user's own hover ([user]), and not in Ultrawide, which these glasses
     * are not asked for unless Steady mode is used.
     */
    fun holdingUserOnly(spaceMode: Int?, ultrawide: Int?, user: Boolean): Boolean =
        user && spaceMode == GlassesControl.SPACE_HOVER && ultrawide != 1

    /**
     * The glasses hold the picture in the room now, so the Space must not turn it again: hover, or Spatial Anchor on in 2D
     * ([stereo] 0), and not in Ultrawide (Steady mode's canvas is drawn still already).
     */
    fun holding(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?, stereo: Int?): Boolean =
        ultrawide == 0 && (spaceMode == GlassesControl.SPACE_HOVER || (spatialAnchor == 1 && stereo == 0))

    /**
     * Hover that is the user's own choice: the glasses went from follow ([before]) to hover ([now]) on a settled link
     * ([settled]), with no Steady mode change or hold ([steadyBusy]) and no 2D / 3D change under way ([stereoChanging]),
     * which can leave hover behind by themselves.
     */
    fun userChose(before: Int?, now: Int?, settled: Boolean, steadyBusy: Boolean, stereoChanging: Boolean): Boolean =
        before == GlassesControl.SPACE_FOLLOW && now == GlassesControl.SPACE_HOVER && settled && !steadyBusy && !stereoChanging

    /** The log line for a change in what the glasses say. */
    fun line(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?, stereo: Int?, user: Boolean, userOnly: Boolean = false): String {
        val how = when {
            userOnly && holdingUserOnly(spaceMode, ultrawide, user) -> "hover after follow (the user's button, not yet seen on these glasses), so the Space draws head locked"
            userOnly -> "not held: on these glasses only hover after follow is taken as their anchor; the Space keeps its own tracking"
            !holding(spatialAnchor, spaceMode, ultrawide, stereo) -> "the Space follows the head with Pocket XR's own tracking"
            spaceMode == GlassesControl.SPACE_HOVER -> "the glasses hold the windows (their anchor mode, hover${if (user) ", the user's button" else ", left over: follow is sent"}), so the Space draws head locked"
            else -> "the glasses hold the windows in 6DoF (Spatial Anchor on in 2D), so the Space draws head locked"
        }
        return "the glasses' hold: Spatial Anchor ${spatialAnchor ?: "unread"}, space mode ${spaceMode ?: "unread"}, " +
            "Ultrawide ${ultrawide ?: "unread"}, ${if (stereo == 1) "3D" else if (stereo == 0) "2D" else "2D / 3D unread"}; $how"
    }

    /** Said on the glasses when the user's anchor mode starts holding the windows. */
    val HOLDING: String get() = UiText.get("spatial_glasses_hold_on", "Your glasses' anchor mode holds the windows still. Press their button again for windows all around you")
}
