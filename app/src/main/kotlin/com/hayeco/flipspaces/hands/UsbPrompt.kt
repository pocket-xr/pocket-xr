package com.hayeco.flipspaces.hands

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.hayeco.flipspaces.core.hands.GlassesUsb
import com.hayeco.flipspaces.core.hands.UsbAsk
import com.hayeco.flipspaces.core.hands.UsbAskStep
import com.hayeco.flipspaces.core.hands.UsbPlug

/**
 * 0.5.1: the one place that asks for the glasses camera's USB access, after Android's own
 * "Open Pocket XR to handle XREAL Aura?" plug-in prompt ([UsbAsk]). A plug-in ([UsbPlug]) starts with
 * USB_DEVICE_ATTACHED, received for the whole process ([register]), or the first sight of the device, and ends
 * with USB_DEVICE_DETACHED.
 */
object UsbPrompt {
    private const val TAG = "FlipSpacesHands"

    private val plug = UsbPlug()
    @Volatile private var lastLine: String? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) return detached(device.deviceName)
            if (!GlassesUsb.isXreal(device.vendorId) && !GlassesUsbAccess.hasVideo(device)) return
            // 1.1.12: Air family glasses stream head tracking over USB: the tracker looks at once.
            if (com.hayeco.flipspaces.core.spatial.AirImuProtocol.isAir(device.vendorId, device.productId)) {
                com.hayeco.flipspaces.spatial.HeadTracker.kick("Air family glasses plugged in on USB")
            }
            com.hayeco.flipspaces.spatial.OneNetworkLink.attached(device.vendorId, device.productId)
            attached(device.deviceName)
        }
    }

    /** Hears every plug-in while the process lives (FlipSpacesApp). */
    fun register(context: Context) {
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext, receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure { Log.w(TAG, "USB attach receiver: ${it.message}") }
    }

    /** The glasses (USB device [deviceName]) were plugged in now. */
    @Synchronized
    fun attached(deviceName: String) {
        if (!plug.attached(deviceName, SystemClock.uptimeMillis())) return
        lastLine = null
        Log.i(TAG, "Glasses plugged in on USB ($deviceName): the hand camera waits ${UsbAsk.ATTACH_PROMPT_MS / 1000} s for Android's plug-in prompt before asking for access")
    }

    /** USB device [deviceName] was unplugged: if it was the glasses, the next plug-in starts over, even under the same name. */
    @Synchronized
    private fun detached(deviceName: String) {
        if (!plug.detached(deviceName)) return
        lastLine = null
        Log.i(TAG, "Glasses unplugged from USB ($deviceName): the next plug-in asks for access afresh")
    }

    /** MainActivity was opened by USB_DEVICE_ATTACHED for [deviceName]: its OK carried the grant. */
    @Synchronized
    fun openedByAttach(deviceName: String?) {
        if (!plug.openedByAttach(deviceName, SystemClock.uptimeMillis())) return
        Log.i(TAG, "Pocket XR was opened by the glasses' plug-in prompt: USB access comes with it, nothing more is asked")
    }

    /**
     * XREAL Eye test build (MrPopkorn, 1 December 2026): [deviceName] came back on USB because Pocket XR itself turned
     * the Eye's camera on, so there is no plug-in prompt worth waiting for. Waiting the usual 12 s gave the USB camera
     * app Android opened for the new camera time to take it; access is asked for at once instead.
     */
    @Synchronized
    fun ownReplug(deviceName: String) {
        newPlug(deviceName, SystemClock.uptimeMillis() - UsbAsk.ATTACH_PROMPT_MS)
        Log.i(TAG, "Glasses back on USB ($deviceName) after Pocket XR turned the XREAL Eye camera on: USB access is asked for at once")
    }

    private fun newPlug(deviceName: String, nowMs: Long) {
        plug.start(deviceName, nowMs)
        lastLine = null
    }

    /**
     * Asks for access to [device] if [UsbAsk] says it is time, and logs the decision when it
     * changes. Returns the step, so a caller can wait and try again.
     */
    @Synchronized
    fun askIfDue(context: Context, device: UsbDevice, where: String): UsbAskStep {
        val now = SystemClock.uptimeMillis()
        // Not heard plugging in (the process started after it): the plug counts from first sight.
        if (device.deviceName != plug.device) newPlug(device.deviceName, now)
        val facts = plug.facts(GlassesUsbAccess.hasPermission(context, device), now)
        val step = UsbAsk.decide(facts)
        if (step == UsbAskStep.ASK) {
            plug.noteAsked()
            GlassesUsbAccess.requestPermission(context, device)
        }
        val line = UsbAsk.line(step, facts)
        val key = "$step"
        if (key != lastLine) {
            lastLine = key
            Log.i(TAG, "$line (from $where)")
        }
        return step
    }

    /** The glasses were unplugged: the next plug-in starts over. */
    @Synchronized
    fun reset() {
        plug.reset()
        lastLine = null
    }

    /** RECORD_AUDIO, which makes Android offer "Always" on the plug-in prompt. */
    fun recordAudioGranted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
}
