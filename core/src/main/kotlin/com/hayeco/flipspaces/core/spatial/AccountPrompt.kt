package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (Mike, 31 December 2026: Google's "Are you trying to sign in?" stood over Steady mode's windows): Google Play
 * services opens that question by itself on whichever screen is in use, the glasses' own included, where it can't be read
 * in 3D and doesn't move with the windows. It belongs on the phone. Pocket XR never answers or closes it.
 */
object AccountPrompt {
    const val PACKAGE = "com.google.android.gms"

    /** The screen seen in Mike's log. Only this one: other Google screens may be ones the user opened. */
    private const val SCREEN = "com.google.android.gms.octarine.ui.OctarineActivity"

    /** How often the glasses' tasks are looked at for one. */
    const val EVERY_MS = 3_000L

    /** [base] and [top]: the class names of a task's first and top screens. One opened from inside another app stays there. */
    fun isOne(base: String?, top: String?): Boolean = base == SCREEN && (top == null || top.startsWith("$PACKAGE."))
}
