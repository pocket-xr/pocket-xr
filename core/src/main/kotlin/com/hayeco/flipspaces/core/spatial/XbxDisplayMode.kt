package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (a Galaxy Z Flip 6 tester's XBX A01+, 23 Dec 2026: "3D toggle doesn't work still"): the 2D / 3D switch of the
 * XBX A01 and A01+, on the same MCU link as their heartbeat ([AirMcuHeartbeat]). The tester found the command with an app
 * of their own; Pocket XR has not been run with it on these glasses yet.
 *
 * It is the Air's command ([AirDisplayMode.CMD_SET_MODE]), but with a payload of four bytes, the mode first; the Air's one
 * byte is refused (status 1). An answer to [AirDisplayMode.CMD_GET_MODE] is a status byte, then the mode.
 *
 * In [MODE_HALF_SBS] the display stays 1920 x 1080 and the glasses stretch each half of it across one eye, where the
 * other XREAL glasses change to a 3840 x 1080 display. So Android's modes do not say that 3D is on, and the Space draws two
 * full size eyes on a surface twice as wide, which Android squeezes into the display ([ViewPlan.half]).
 */
object XbxDisplayMode {
    const val MODE_2D = 0x11
    const val MODE_HALF_SBS = 0x13

    fun of(sideBySide: Boolean): Int = if (sideBySide) MODE_HALF_SBS else MODE_2D

    /** The payload that sets [mode]: only [MODE_2D] and [MODE_HALF_SBS] are ever sent. */
    fun payload(mode: Int): ByteArray {
        require(mode == MODE_2D || mode == MODE_HALF_SBS) { "mode $mode is not one Pocket XR sets" }
        return byteArrayOf(mode.toByte(), 0, 0, 0)
    }

    /** The mode in the answer to get mode, or null when the glasses did not give one. */
    fun modeOf(payload: ByteArray): Int? = if (AirDisplayMode.setTaken(payload)) AirDisplayMode.modeOf(payload) else null
}

/**
 * Whether the XBX glasses are asked for 2D or 3D now. Only on the user's own press, or to undo the 3D Pocket XR finds them
 * in: the Space's view is 3D from the start, and people who use these glasses in 2D must not find them switched.
 * Not thread safe.
 */
class XbxStereoAsk {
    private var byUser = false
    private var last: Boolean? = null

    /** The user pressed for 2D or 3D: the next [ask] goes out even if the same was asked before. */
    fun userAsked() {
        byUser = true
        last = null
    }

    /** True once for each ask that is to be sent: [sideBySide] is what the Space wants, [half] what the glasses are in. */
    fun ask(sideBySide: Boolean, half: Boolean): Boolean {
        if (last == sideBySide || !(byUser || (half && !sideBySide))) return false
        last = sideBySide
        return true
    }

    /** The Space closed and 2D went back to the glasses: the next Space may ask for the user's 3D again. */
    fun left() {
        last = null
    }

    /** The glasses left USB: a new plug-in starts in the glasses' own mode. */
    fun unplugged() {
        byUser = false
        last = null
    }
}
