package com.hayeco.flipspaces.core.pointer

/**
 * 1.6.75 (a YouTube viewer: "home button says please launch a space, but went thru all the menu, option just can't find
 * it"): what the open phone's trackpad says across its top while no Space is running. The trackpad alone gives a toast
 * at most, and Open the Space was only under Pocket XR Settings, Spatial windows. Now the page itself says what is
 * missing and, when it can, opens it at one tap.
 */
enum class SpacePrompt {
    /** Nothing to say: the Space is up, or this screen has no room or no say over the glasses. */
    NONE,

    /** The glasses are in but the Space is not on them: a line and an Open the Space button. */
    OPEN,

    /** No glasses: a plain line to plug them in. */
    PLUG_IN,

    /**
     * Unreleased (a tester, Galaxy S23 Ultra, 25 Dec 2026: "tapping the screen it showed the Track pad, but phone stayed
     * locked, and I need to go to menu, unlock the phone"): the trackpad shows over the lock screen on purpose, so
     * nothing said the phone was locked. A line and an Unlock phone button, the same unlock as the Menu's.
     */
    PHONE_LOCKED,
    ;

    companion object {
        /**
         * The prompt for the trackpad's state. [cover]: the Flip's cover screen, which has no room for it (its Menu has
         * the tile). [systemOwnsGlasses]: an Android XR device, whose glasses' display is the system's own and where
         * Pocket XR never opens the Space itself.
         * [phoneLocked]: before anything else, with the Space up too, since the phone's own screens stay out of reach.
         */
        fun of(cover: Boolean, spaceActive: Boolean, glassesConnected: Boolean, systemOwnsGlasses: Boolean = false, phoneLocked: Boolean = false): SpacePrompt = when {
            phoneLocked && !cover && !systemOwnsGlasses -> PHONE_LOCKED
            cover || spaceActive || systemOwnsGlasses -> NONE
            glassesConnected -> OPEN
            else -> PLUG_IN
        }
    }
}
