package com.hayeco.flipspaces.phone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.ClassicHidRecovery
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.platform.ShizukuBridge
import com.hayeco.flipspaces.platform.helper.BuiltInShell
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App-process counterpart to [com.hayeco.flipspaces.platform.helper.HelperClassicHidWatch], for users who run Shizuku
 * instead of Pocket XR's built-in helper (when [BuiltInShell] is active and alive, the helper's `uid 2000` daemon
 * already watches Classic HID connections directly, even without `BLUETOOTH_CONNECT` granted to Pocket XR).
 */
object BluetoothHidWatch {
    private const val TAG = "FlipSpaces/BtHidWatch"
    private const val ACTION_HID_STATE_CHANGED = "android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED"
    private const val HID_HOST = 4
    private const val FOLLOW_UP_MS = 1_000L
    private const val FOLLOW_UP_TICKS = 6
    private const val ENABLE_TRIES = 4

    private val started = AtomicBoolean(false)
    private val reloading = AtomicBoolean(false)
    private val tracker = ClassicHidRecovery.Tracker()
    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "bt-classic-hid-watch").apply { isDaemon = true }
    }

    @Volatile private var followUp: ScheduledFuture<*>? = null

    /** Android XR devices only: a phone's Bluetooth does not have the fault, and a reload would drop its watch or ring. */
    fun start(context: Context) {
        if (!com.hayeco.flipspaces.XrHomeActivity.isAndroidXr(context)) return
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_HID_STATE_CHANGED)
        }
        val actions = setOf(
            BluetoothAdapter.ACTION_STATE_CHANGED,
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            ACTION_HID_STATE_CHANGED,
        )
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent?) {
                if (intent?.action in actions) scheduleFollowUp(app)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }
        // One initial check shortly after startup in case a controller is already stuck in the 30 s SDP loop.
        worker.schedule({ scheduleFollowUp(app) }, 2_000L, TimeUnit.MILLISECONDS)
    }

    private fun scheduleFollowUp(app: Context) {
        worker.execute {
            followUp?.cancel(false)
            var remaining = FOLLOW_UP_TICKS
            checkOnce(app)
            followUp = worker.scheduleWithFixedDelay({
                checkOnce(app)
                remaining -= 1
                if (remaining <= 0) followUp?.cancel(false)
            }, FOLLOW_UP_MS, FOLLOW_UP_MS, TimeUnit.MILLISECONDS)
        }
    }

    @Suppress("MissingPermission")
    private fun checkOnce(app: Context) {
        if (reloading.get()) return
        // Built-in helper running -> HelperClassicHidWatch (uid 2000) owns monitoring 24/7.
        if (ShellAccess.builtIn(app) && BuiltInShell.alive()) return
        if (ShizukuBridge.status(app) != ShizukuStatus.READY) return
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return

        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) {
            tracker.step(SystemClock.elapsedRealtime(), ClassicHidRecovery.Snapshot(false, false, emptyList()))
            return
        }
        val candidates = readClassicCandidates(adapter)
        if (candidates.none { it.second }) return

        val hidConnectedSet = queryConnectedHidAddresses(app, adapter) ?: return
        val audioActive = isAudioActive(adapter)
        val readings = candidates.map { (dev, isClassic) -> buildReading(dev, isClassic, hidConnectedSet) }
        when (val decision = tracker.step(SystemClock.elapsedRealtime(), ClassicHidRecovery.Snapshot(true, audioActive, readings))) {
            ClassicHidRecovery.Decision.None -> Unit
            is ClassicHidRecovery.Decision.ReloadBrEdr -> reloadViaShell(app, decision)
        }
    }

    @Suppress("MissingPermission")
    private fun readClassicCandidates(adapter: BluetoothAdapter): List<Pair<BluetoothDevice, Boolean>> {
        val bonded = runCatching { adapter.bondedDevices?.toList().orEmpty() }.getOrDefault(emptyList())
        return bonded.map { dev ->
            val type = runCatching { dev.type }.getOrDefault(0)
            val major = runCatching { dev.bluetoothClass?.majorDeviceClass ?: 0 }.getOrDefault(0)
            val uuids = runCatching { dev.uuids?.mapNotNull { it?.uuid?.toString() }.orEmpty() }.getOrDefault(emptyList())
            dev to ClassicHidRecovery.isClassicHid(type, major, uuids)
        }
    }

    @Suppress("MissingPermission")
    private fun isAudioActive(adapter: BluetoothAdapter): Boolean =
        listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO).any { p ->
            val s = runCatching { adapter.getProfileConnectionState(p) }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
            s == BluetoothProfile.STATE_CONNECTED || s == BluetoothProfile.STATE_CONNECTING
        }

    private fun buildReading(
        dev: BluetoothDevice,
        isClassic: Boolean,
        hidConnectedSet: Set<String>,
    ): ClassicHidRecovery.DeviceReading {
        val acl = if (isClassic) {
            runCatching { BluetoothDevice::class.java.getMethod("isConnected").invoke(dev) as? Boolean ?: false }
                .getOrDefault(false)
        } else {
            false
        }
        return ClassicHidRecovery.DeviceReading(
            address = dev.address,
            isClassicHid = isClassic,
            aclConnected = acl,
            hidConnected = isClassic && dev.address in hidConnectedSet,
        )
    }

    @Suppress("MissingPermission")
    private fun queryConnectedHidAddresses(app: Context, adapter: BluetoothAdapter): Set<String>? {
        val out = java.util.Collections.synchronizedSet(HashSet<String>())
        val latch = CountDownLatch(1)
        val asked = runCatching {
            adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    runCatching { proxy.connectedDevices.forEach { d -> out += d.address } }
                    runCatching { adapter.closeProfileProxy(profile, proxy) }
                    latch.countDown()
                }

                override fun onServiceDisconnected(profile: Int) = Unit
            }, HID_HOST)
        }.getOrDefault(false)
        if (!asked) return null
        if (!latch.await(1, TimeUnit.SECONDS)) return null
        return out.toSet()
    }

    private fun reloadViaShell(app: Context, decision: ClassicHidRecovery.Decision.ReloadBrEdr) {
        if (!reloading.compareAndSet(false, true)) return
        try {
            Log.i(TAG, "Classic HID recovery (${decision.trigger}) for ${decision.address}: reloading HidHostService")
            val dis = ShizukuBridge.shell(listOf("cmd", "bluetooth_manager", "disable"), timeoutSeconds = 6)
            Thread.sleep(1_200L)
            // Bluetooth must not stay off: enabled again until it says it is on.
            var tries = 0
            var on = false
            while (!on && tries < ENABLE_TRIES) {
                Thread.sleep(500L * tries)
                tries++
                ShizukuBridge.shell(listOf("cmd", "bluetooth_manager", "enable"), timeoutSeconds = 6)
                ShizukuBridge.shell(listOf("cmd", "bluetooth_manager", "wait-for-state:STATE_ON"), timeoutSeconds = 6)
                on = app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
            }
            Log.i(TAG, "Classic HID recovery (${decision.trigger}) finished: disable=${dis.exitCode}, Bluetooth on: $on after $tries tries")
            PhoneConnections.refresh(app)
        } catch (t: Throwable) {
            Log.w(TAG, "Classic HID recovery failed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            reloading.set(false)
        }
    }
}
