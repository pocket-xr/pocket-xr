package com.hayeco.flipspaces

import com.hayeco.flipspaces.spatial.SpaceActivity

/**
 * Unreleased (Presentation mode, [com.hayeco.flipspaces.core.spatial.PresentedSpace]): the trackpad, started by a
 * Space that draws on the glasses from the phone, in the Space's own task. Its theme is see-through to Android, so
 * the Space under it stays started and its Presentation stays on the glasses; the page itself is drawn as always.
 *
 * Android takes the screen's orientation from the opaque activity under a see-through one, so each orientation the
 * trackpad asks for is asked of the Space too.
 */
class PresentedTrackpadActivity : TrackpadActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isFinishing) CoverTrackpad.presentedOpened(this)
    }

    override fun setRequestedOrientation(requestedOrientation: Int) {
        super.setRequestedOrientation(requestedOrientation)
        SpaceActivity.alive()?.takeIf { it.presented }?.requestedOrientation = requestedOrientation
    }
}
