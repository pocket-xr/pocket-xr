package com.hayeco.flipspaces.spatial

import android.content.Context
import android.util.Log
import com.hayeco.flipspaces.core.spatial.AirDisplayMode
import com.hayeco.flipspaces.core.spatial.AirMcuHeartbeat
import com.hayeco.flipspaces.core.spatial.GlassesView
import com.hayeco.flipspaces.core.spatial.XbxDisplayMode
import com.hayeco.flipspaces.core.spatial.XbxStereoAsk
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Unreleased (a Galaxy Z Flip 6 tester's XBX A01+): switches the XBX A01 and A01+ between 2D and half side by side 3D
 * ([XbxDisplayMode]) over the link their heartbeat holds ([McuHeartbeat.ask]), and keeps which of the two they are in, as
 * Android cannot tell. **Not tried on these glasses by the project.**
 */
object XbxStereo {
    private const val TAG = "FlipSpaces/XbxStereo"

    /** One thread, so a 2D sent as one Space closes never overtakes the next Space's 3D. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "PocketXR-XBX-3D").apply { isDaemon = true } }

    /** The glasses are in half side by side: they took it, or said so. */
    @Volatile var half = false
        private set

    /** Guarded by itself. */
    private val asks = XbxStereoAsk()

    fun connected(context: Context): Boolean = AirImuLink.find(context)?.let { AirMcuHeartbeat.required(it.productId) } == true

    /** The user pressed for 2D or 3D (or opened something that needs one). */
    fun userAsked() = synchronized(asks) { asks.userAsked() }

    /** The Space wants 3D ([sideBySide]) or 2D and the glasses do not show it. [failed] gets the reason, on a worker thread. */
    fun request(context: Context, sideBySide: Boolean, failed: (String) -> Unit) {
        if (!synchronized(asks) { asks.ask(sideBySide, half) }) return
        val app = context.applicationContext
        worker.execute {
            runCatching { set(link(app), sideBySide) }.onFailure {
                Log.w(TAG, "the XBX glasses were asked for ${name(sideBySide)}: ${it.message}")
                failed(it.message.orEmpty())
            }
        }
    }

    /** The Menu's Air display mode row: the mode the glasses report. Blocking. */
    fun mode(context: Context): Int = read(link(context))

    /** The Menu's Air display mode row: the user's own choice, so the Space's view goes with it. Blocking. */
    fun setByUser(context: Context, mode: Int) {
        val sideBySide = AirDisplayMode.isSideBySide(mode)
        SpaceStore(context).view = if (sideBySide) GlassesView.SBS_3D else GlassesView.FLAT_2D
        synchronized(asks) {
            asks.userAsked()
            asks.ask(sideBySide, half)
        }
        set(link(context), sideBySide)
    }

    /** The heartbeat has just started: which mode the glasses are in. Head tracking does not wait for this or depend on it. */
    internal fun linkOpened() = worker.execute {
        val mcu = McuHeartbeat.beatingNow() ?: return@execute
        runCatching { read(mcu) }.onFailure { Log.i(TAG, "the XBX glasses' 2D / 3D mode could not be read: ${it.message}") }
    }

    /** The Space closed with the glasses still there: Android's own picture is not made for 3D, so they go back to 2D. */
    fun spaceClosed() = worker.execute { leave("the Space closed") }

    /** As [spaceClosed], for Exit Pocket XR: blocking, before the heartbeat ends. */
    fun leave(why: String) {
        synchronized(asks) { asks.left() }
        if (!half) return
        // Never a new link: after Exit it would leave a heartbeat behind.
        val mcu = McuHeartbeat.beatingNow() ?: return
        runCatching { set(mcu, false) }
            .onSuccess { Log.i(TAG, "2D sent back to the XBX glasses: $why") }
            .onFailure { Log.w(TAG, "2D could not be sent back to the XBX glasses ($why): ${it.message}") }
    }

    fun usbUnplugged() {
        synchronized(asks) { asks.unplugged() }
        half = false
    }

    private fun link(context: Context): McuHeartbeat {
        val device = AirImuLink.find(context) ?: throw IOException("no glasses plugged in")
        if (!AirImuLink.manager(context).hasPermission(device)) throw IOException("no USB permission for ${AirImuLink.glassesName(device)}")
        return McuHeartbeat.ensure(context, device)
    }

    private fun read(mcu: McuHeartbeat): Int {
        val answer = mcu.ask(AirDisplayMode.CMD_GET_MODE)
        val mode = XbxDisplayMode.modeOf(answer) ?: throw IOException("the glasses gave no mode (answer ${hex(answer)})")
        Log.i(TAG, "the XBX glasses report mode 0x%02X (${AirDisplayMode.label(mode)})".format(java.util.Locale.ROOT, mode))
        now(mode == XbxDisplayMode.MODE_HALF_SBS)
        return mode
    }

    private fun set(mcu: McuHeartbeat, sideBySide: Boolean) {
        val answer = mcu.ask(AirDisplayMode.CMD_SET_MODE, XbxDisplayMode.payload(XbxDisplayMode.of(sideBySide)))
        if (!AirDisplayMode.setTaken(answer)) throw IOException("the glasses refused ${name(sideBySide)} (answer ${hex(answer)})")
        Log.i(TAG, "the XBX glasses took ${name(sideBySide)}")
        now(sideBySide)
    }

    private fun now(sideBySide: Boolean) {
        if (half == sideBySide) return
        half = sideBySide
        SpaceActivity.alive()?.let { a -> a.runOnUiThread { a.glassesStereoChanged() } }
    }

    private fun name(sideBySide: Boolean) = if (sideBySide) "3D half side by side" else "2D"

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(java.util.Locale.ROOT, it) }.ifEmpty { "empty" }
}
