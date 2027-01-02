package com.hayeco.flipspaces.platform

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.hayeco.flipspaces.core.spatial.NeckbandProbe
import com.hayeco.flipspaces.spatial.PanelHost

/**
 * Test build neckband5 (#273, a VITURE Neckband Pro): Pocket XR was closed by force stops "from pid N" and the add-on's
 * pointer service kept being turned off, with nothing in the log saying who did either. This logs, as far as the app
 * can see: which process had the pid named by the last force stops (asked of the panel service, which runs as the
 * shell and may list every process), and each time the pointer service leaves Android's list of turned on services,
 * with the list as it is then and the add-on's last exit record. Who wrote the setting is not something Android tells
 * an app, so that part stays unknown.
 */
object NeckbandWatch {
    private const val TAG = "FlipSpaces/Neckband"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var callers: List<Int> = emptyList()
    private var started = false
    private var pointerOn: Boolean? = null

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        PanelHost.onReady += { lookUpCallers() }
        pointerOn = pointerOn(app)
        Log.i(TAG, "the pointer service is ${if (pointerOn == true) "on" else "off"} at the start")
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) = check(app)
        }
        runCatching {
            app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, observer)
        }.onFailure { Log.w(TAG, "could not watch the pointer service's switch: $it") }
    }

    /** From [ExitHistory]: the exit records' descriptions, read on its own thread. */
    fun exitRecords(descriptions: List<String?>) {
        callers = NeckbandProbe.callerPids(descriptions)
        if (callers.isNotEmpty() && PanelHost.ready) lookUpCallers()
    }

    private fun lookUpCallers() {
        val pids = callers
        callers = emptyList()
        for (pid in pids) {
            PanelHost.processOf(pid) { line ->
                Log.i(TAG, "the last force stops came from pid $pid; that pid now: $line (a pid can be used again after a restart)")
            }
        }
    }

    private fun check(app: Context) {
        val on = pointerOn(app)
        if (on == pointerOn) return
        pointerOn = on
        val list = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val enabled = runCatching { Settings.Secure.getInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED) }.getOrNull()
        if (on) {
            Log.i(TAG, "the pointer service was turned on again")
            return
        }
        Log.w(TAG, "the pointer service was turned off: accessibility_enabled $enabled, turned on services now '${list.take(300)}'")
        PanelHost.exitReason(AddonLink.PACKAGE) { r -> Log.i(TAG, "the last exit record of ${AddonLink.PACKAGE}, which holds the pointer service: $r") }
    }

    private fun pointerOn(app: Context): Boolean {
        val list = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return list.split(':').any { it.equals(AddonLink.POINTER.flattenToString(), true) || it.equals(AddonLink.POINTER.flattenToShortString(), true) }
    }
}
