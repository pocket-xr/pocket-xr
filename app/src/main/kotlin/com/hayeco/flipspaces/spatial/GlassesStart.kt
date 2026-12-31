package com.hayeco.flipspaces.spatial

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import com.hayeco.flipspaces.core.hands.GlassesUsb

/**
 * XREAL glasses are left alone for [SETTLE_MS] after they come up on USB: no connection to them of any kind.
 *
 * Mike's Aura on the Flip 7, 28 and 29 December 2026: connected to 0.8 and 1.05 s after USB, the glasses took the head
 * tracking connection and never sent a byte, whatever was tried after, until a re-plug (2 of 2). Connected to after 1.3 s
 * or more they sent it (7 of 7), but the two plug-ins at 1.3 to 1.4 s were also the two that lost the picture for good when
 * 3D was asked for. That the early connection is what upsets them is not proven.
 */
internal object GlassesStart {
    private const val TAG = "FlipSpaces/Head"
    private const val SETTLE_MS = 5_000L

    /**
     * After an unplug, how long a connection waits for the glasses to show on USB. Their network comes up first: at 08:59:45
     * on 29 December the head reader left from the last Space connected 0.04 s before Android had the USB device (refused).
     */
    private const val USB_WAIT_MS = 2_000L

    /** The glasses' USB device as Android names it, a new name at each plug-in, and when it was first seen. */
    private var device: String? = null
    private var sinceMs = 0L

    /** They were unplugged, and have not been seen on USB since. */
    private var unplugged = false

    /** Glasses came up on USB, or are there: starts the wait when they were not known. */
    @Synchronized
    fun seen(context: Context, name: String) {
        if (name == device) return
        device = name
        unplugged = false
        sinceMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "XREAL glasses on USB ($name): nothing is sent to them for ${SETTLE_MS / 1000} s while they start")
        GlassesNoPicture.attached(context)
    }

    @Synchronized
    fun gone() {
        device = null
        unplugged = true
    }

    @Synchronized
    private fun missing(): Boolean = unplugged

    @Synchronized
    private fun leftMs(): Long = if (device == null) 0L else sinceMs + SETTLE_MS - SystemClock.elapsedRealtime()

    /** Before any connection to the glasses, on the thread that opens it: waits out what is left. */
    fun await(context: Context) {
        val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        val usbByMs = SystemClock.elapsedRealtime() + USB_WAIT_MS
        while (true) {
            runCatching { usb?.deviceList?.values?.firstOrNull { GlassesUsb.isXreal(it.vendorId) } }.getOrNull()?.let { seen(context, it.deviceName) }
            if (!missing() || SystemClock.elapsedRealtime() >= usbByMs) break
            Thread.sleep(50L)
        }
        while (true) {
            val left = leftMs()
            if (left <= 0L) return
            Thread.sleep(left.coerceIn(1L, 250L))
        }
    }
}
