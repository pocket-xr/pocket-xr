package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * Unreleased (Mike, 19 December 2026: in the Aura's own anchor mode the Space's windows moved the opposite way to his
 * head; "whatever makes it automatic so the user doesn't have to press it"): the glasses hold the picture still in the
 * room, and the Space draws head locked so it is not moved twice.
 *
 * The Aura's anchor mode, from its own button, is space mode hover (10284 = 0, read as 10421 = 0): it holds the picture
 * as the head turns (3DoF). Pocket XR used to answer hover with follow, and its head tracking turned the windows a
 * second time while hover held (the cause of issue 31). Spatial Anchor (10404, 6DoF, its menu) holds the normal Space in
 * 2D (Mike's Aura, 10 November 2026), but anchortest1 (19 December) showed it does not hold in 3D side by side: hover with
 * Spatial Anchor off and 3D on worked "for a moment" for Mike, until anchortest1 turned Spatial Anchor on again.
 *
 * So on the Aura with Settings' "Glasses hold the windows" on (the default), Pocket XR keeps Spatial Anchor off as before
 * and puts the glasses in hover itself once its 2D / 3D change has settled ([turnHover]); hover is never sent while a
 * 3D change waits, as hover refuses one. Both settings are read every [POLL_MS] while a Space is up, and while the
 * glasses hold ([holding]) the Space draws head locked. Steady mode (Ultrawide) keeps its own canvas and is left alone.
 */
object GlassesHold {
    /** How often Spatial Anchor and the space mode are read while a Space is up on the Aura. */
    const val POLL_MS = 1_000L

    /** Hovers sent per link before Pocket XR leaves the glasses as they are. */
    const val HOVER_TRIES = 3

    /** Time between two hovers, so a read back comes in between. */
    const val HOVER_RETRY_MS = 4_000L

    /** Glasses whose own hold Pocket XR reads and sets: the Aura only (space mode 10284/10421, Spatial Anchor 10404). */
    fun offeredOn(model: GlassesModel?): Boolean = model == GlassesModel.AURA

    /**
     * The glasses hold the picture in the room now, so the Space must not turn it again: hover, or Spatial Anchor on in 2D
     * ([stereo] 0; it did not hold in 3D on 19 December 2026), and not in Ultrawide (Steady mode's canvas is drawn still
     * already).
     */
    fun holding(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?, stereo: Int?): Boolean =
        ultrawide == 0 && (spaceMode == GlassesControl.SPACE_HOVER || (spatialAnchor == 1 && stereo == 0))

    /**
     * Whether Pocket XR puts the glasses in hover now: the setting is on ([wanted]) on managed glasses, they read follow
     * and not Ultrawide, no Steady mode change runs or is held ([steadyBusy]), no 2D / 3D change waits ([stereoChanging]),
     * and the tries for this link are not used up ([tries], the last sent [sinceLastMs] ago).
     */
    fun turnHover(wanted: Boolean, managed: Boolean, spaceMode: Int?, ultrawide: Int?, steadyBusy: Boolean, stereoChanging: Boolean, tries: Int, sinceLastMs: Long): Boolean =
        wanted && managed && spaceMode == GlassesControl.SPACE_FOLLOW && ultrawide == 0 && !steadyBusy && !stereoChanging &&
            tries < HOVER_TRIES && sinceLastMs >= HOVER_RETRY_MS

    /** The log line for a change in what the glasses say. */
    fun line(spatialAnchor: Int?, spaceMode: Int?, ultrawide: Int?, stereo: Int?): String {
        val how = when {
            !holding(spatialAnchor, spaceMode, ultrawide, stereo) -> "the Space follows the head with Pocket XR's own tracking"
            spaceMode == GlassesControl.SPACE_HOVER -> "the glasses hold the windows (their anchor mode, hover), so the Space draws head locked"
            else -> "the glasses hold the windows in 6DoF (Spatial Anchor on in 2D), so the Space draws head locked"
        }
        return "the glasses' hold: Spatial Anchor ${spatialAnchor ?: "unread"}, space mode ${spaceMode ?: "unread"}, " +
            "Ultrawide ${ultrawide ?: "unread"}, ${if (stereo == 1) "3D" else if (stereo == 0) "2D" else "2D / 3D unread"}; $how"
    }

    /** Said on the glasses the first time they hold the windows in a Space. */
    val HOLDING: String get() = UiText.get("spatial_glasses_hold_on", "Your glasses now hold the windows still. Recenter brings them in front of you")
}

/**
 * Unreleased (Mike, 19 December 2026, anchortest2: "it works but its as if its steady mode because i cant put the
 * floating app windows all around me"; he chose the mix): while the glasses hold their one screen in the room, the Space
 * is drawn as if the head still looked where that screen is ([pose], the head's heading and pitch when the screen was
 * last put in front, level). A head turned more than [edgeDeg] from it (or [pitchEdgeDeg] up or down) puts the glasses'
 * screen in front again with their own recenter ([Update.recenter]) and the Space is drawn for the new heading, so the
 * windows keep their places all around and come into view as the head turns. At most one recenter per [gapMs].
 *
 * Whether the Aura's recenter (10279) moves its screen in hover, and how its slide looks, is not known yet.
 */
class GlassesHoldTurn(
    private val edgeDeg: Float = EDGE_DEG,
    private val pitchEdgeDeg: Float = PITCH_EDGE_DEG,
    private val gapMs: Long = GAP_MS,
) {
    data class Update(val pose: Quat?, val recenter: Boolean)

    /** Where the glasses' screen is, as a level head pose; null until the hold starts. */
    var pose: Quat? = null
        private set
    private var poseAngles: Angles? = null
    private var lastMs = Long.MIN_VALUE / 2

    /** Recenters asked for since the hold started, for the log. */
    var recenters = 0
        private set

    fun update(head: Quat?, nowMs: Long): Update {
        val h = HeadView.usable(head) ?: return Update(pose, false)
        val a = Angles.of(h.forward)
        val at = poseAngles
        if (at == null) {
            set(a)
            lastMs = nowMs
            return Update(pose, false)
        }
        val off = kotlin.math.abs(wrapDegrees(a.yawDeg - at.yawDeg)) > edgeDeg || kotlin.math.abs(a.pitchDeg - at.pitchDeg) > pitchEdgeDeg
        if (!off || nowMs - lastMs < gapMs) return Update(pose, false)
        set(a)
        lastMs = nowMs
        recenters++
        return Update(pose, true)
    }

    /** The hold ended, or the user recentered: the next head pose is where the screen is. */
    fun reset() {
        pose = null
        poseAngles = null
    }

    private fun set(a: Angles) {
        poseAngles = a
        pose = Quat.fromYawPitch(a.yawDeg, a.pitchDeg)
    }

    companion object {
        const val EDGE_DEG = 25f
        const val PITCH_EDGE_DEG = 20f
        const val GAP_MS = 600L
    }
}
