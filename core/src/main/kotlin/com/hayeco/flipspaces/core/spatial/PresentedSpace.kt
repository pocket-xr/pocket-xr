package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (an Oppo Find N5 on ColorOS with XREAL glasses): some phones only ever mirror their screen to the glasses.
 * The glasses' display is there, but no task may open on it, so Android refuses the Space ("Permission Denial ...
 * launchDisplayId"), and the phone offers no setting for an extended screen. A Presentation is still allowed there.
 *
 * Presentation mode: the Space's activity opens on the phone's own screen, with a see-through trackpad over it in the
 * same task. It draws the Space into a Presentation on the glasses. The glasses show the Space and the phone shows the
 * trackpad. The Space keeps running while the trackpad is in front, and stops when Pocket XR leaves the phone's screen,
 * as a Presentation is a window of its activity.
 */
object PresentedSpace {
    /** No display: the Space is not presented. */
    const val NONE = -1

    /**
     * Whether the Space is presented on a display instead of opened on it. [mirror] is the hosting assessment's mirror
     * mode, [refused] an open there that Android just refused for the display (FailureKind.DISPLAY_DENIED),
     * [flags] the display's flags. The display has to take a Presentation ([DisplayFlags.takesPresentation]), or
     * Android refuses that too.
     */
    fun wanted(mirror: Boolean, refused: Boolean, flags: Int): Boolean = (mirror || refused) && DisplayFlags.takesPresentation(flags)

    /** The display the Space draws on: [presentedOn] in Presentation mode, otherwise its activity's own display. */
    fun drawnOn(activityDisplay: Int?, presentedOn: Int): Int? = if (presentedOn >= 0) presentedOn else activityDisplay

    /**
     * The display whose tasks the Space holds, lowers and closes on the glasses (its task hold, DeX windows, the
     * root task left on close). None in Presentation mode: the Space's task is on the phone, and moving it would take
     * the phone's screen with it.
     */
    fun taskDisplay(openedOn: Int, presentedOn: Int): Int = if (presentedOn >= 0) NONE else openedOn

    /**
     * The shell command that starts the Space on the phone's screen ([SpaceUnplug.PHONE_DISPLAY]), presented on [displayId]: the
     * plug-in check's background start through Shizuku. [extra] is the activity's int extra for the glasses display.
     */
    fun shellCommand(displayId: Int, spaceComponent: String, extra: String): List<String> =
        listOf("am", "start", "--user", "current", "--display", SpaceUnplug.PHONE_DISPLAY.toString(), "-f", "0x10000000", "-n", spaceComponent, "--ei", extra, displayId.toString())

    /** The FlipSpaces/Mode line for a Space presented on [displayId] from the phone, and [why]. */
    fun line(displayId: Int, why: String): String =
        "the Space opens on the phone's screen and is drawn in a Presentation on display $displayId ($why): the phone shows the trackpad"
}
