package com.hayeco.flipspaces.core.hands

/**
 * What is known about the glasses camera's plug-in now, for [UsbAsk]: which USB device it is, since when, and whether its
 * access was asked for. Android can give glasses the same device name again after a replug, so the name alone does not say
 * a plug-in is new: [detached] forgets the old one. Not thread safe; its owner locks.
 */
class UsbPlug {
    var device: String? = null
        private set
    var attachedAtMs: Long? = null
        private set
    var launchedByAttach = false
        private set
    var asked = false
        private set

    /** [name] was plugged in at [atMs]. False when this plug-in was known already. */
    fun attached(name: String, atMs: Long): Boolean {
        if (name == device && attachedAtMs != null) return false
        start(name, atMs)
        return true
    }

    /** [name] left USB. True when it was this plug-in, which is then forgotten. */
    fun detached(name: String): Boolean {
        if (name != device) return false
        reset()
        return true
    }

    /** Pocket XR was opened by the plug-in prompt for [name] (null: not said). False when that was known already. */
    fun openedByAttach(name: String?, nowMs: Long): Boolean {
        if (launchedByAttach && (name == null || name == device)) return false
        if (name != null && name != device) start(name, nowMs)
        launchedByAttach = true
        return true
    }

    /** A new plug-in of [name], whatever was known of it. */
    fun start(name: String, atMs: Long) {
        reset()
        device = name
        attachedAtMs = atMs
    }

    /** Its access was asked for. */
    fun noteAsked() {
        asked = true
    }

    fun facts(granted: Boolean, nowMs: Long) = UsbAskFacts(granted, attachedAtMs, launchedByAttach, asked, nowMs)

    fun reset() {
        device = null
        attachedAtMs = null
        launchedByAttach = false
        asked = false
    }
}
