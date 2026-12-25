package com.hayeco.flipspaces.core

/**
 * Qualcomm's `libbluetooth_qti.so` on Android XR (`axrpuck`, Android 14) calls `bta_hh_clean_up_kdev(p_cb)` on every
 * normal Classic BR/EDR HID disconnect (`bta_hh_close_act`), zeroing `p_cb->app_id` and the cached HID descriptor in
 * RAM while leaving the device marked as added in `btif_hh`. On the next wake, `bta_hh_open_act` sees `app_id == 0`
 * and runs back-to-back Classic SDP queries instead of skipping SDP for a known bonded device. Controllers built on
 * Zhuhai Jieli BR/EDR chips (such as the Flydigi Vader 5 Pro in Xbox mode) answer the second SDP channel's L2CAP
 * Config_Req with a shifted signaling ID (`Exp: N Got: N+5`), hanging in `W4_SDP` for 30 s per retry with a solid
 * controller LED (`aclConnected = true`, `hidConnected = false`, no `/dev/input` node).
 *
 * Restarting `HidHostService` via a quick BR/EDR cycle (`disable` -> `BLE_ON`/`OFF` -> `enable`) runs
 * `btif_storage_load_bonded_hid_info` -> `BTA_HhAddDev`, putting `app_id` and the 306-byte descriptor back in RAM so
 * the next wake skips SDP and opens `/dev/input` in ~35 ms, while BLE HOGP keyboards and mice reconnect by themselves.
 */
object ClassicHidRecovery {
    /** Classic BR/EDR HumanInterfaceDeviceServiceClass (`0x1124`). */
    const val UUID_CLASSIC_HID = "00001124-0000-1000-8000-00805f9b34fb"

    /** BLE HOGP Human Interface Device Service (`0x1812`). */
    const val UUID_LE_HOGP = "00001812-0000-1000-8000-00805f9b34fb"

    /** `BluetoothDevice.DEVICE_TYPE_CLASSIC` (1) and `DEVICE_TYPE_DUAL` (3); `DEVICE_TYPE_LE` (2) never uses BR/EDR SDP. */
    const val DEVICE_TYPE_CLASSIC = 1
    const val DEVICE_TYPE_LE = 2
    const val DEVICE_TYPE_DUAL = 3

    /** `BluetoothClass.Device.Major.PERIPHERAL` (`0x0500`). */
    const val MAJOR_CLASS_PERIPHERAL = 0x0500

    /** How long a connected Classic HID device must stay fully disconnected before reloading `HidHostService`. */
    const val DISCONNECT_SETTLE_MS = 1_500L

    /** How long a Classic HID device's ACL link must stay up with `HidHost` still disconnected to count as hung in SDP. */
    const val ZOMBIE_ACL_MS = 3_500L

    /** Minimum time between two BR/EDR reloads. */
    const val COOLDOWN_MS = 20_000L

    /** Maximum consecutive zombie-ACL reload attempts without seeing `hidConnected = true` in between. */
    const val MAX_ZOMBIE_ATTEMPTS = 2

    /** Whether a bonded device is a Classic BR/EDR HID peripheral rather than a BLE HOGP peripheral or audio device. */
    fun isClassicHid(deviceType: Int, majorDeviceClass: Int, uuids: Collection<String>): Boolean {
        if (deviceType != DEVICE_TYPE_CLASSIC && deviceType != DEVICE_TYPE_DUAL) return false
        var hasClassicHid = false
        var hasLeHogp = false
        for (u in uuids) {
            if (u.equals(UUID_CLASSIC_HID, ignoreCase = true)) hasClassicHid = true
            if (u.equals(UUID_LE_HOGP, ignoreCase = true)) hasLeHogp = true
        }
        if (hasClassicHid) return true
        return !hasLeHogp && majorDeviceClass == MAJOR_CLASS_PERIPHERAL
    }

    data class DeviceReading(
        val address: String,
        val isClassicHid: Boolean,
        val aclConnected: Boolean,
        val hidConnected: Boolean,
    )

    data class Snapshot(
        val adapterOn: Boolean,
        val audioOrCallActive: Boolean,
        val devices: List<DeviceReading>,
    )

    enum class Trigger {
        /** A working Classic HID controller just turned off or went to sleep: pre-restore `app_id` for its next wake. */
        AFTER_DISCONNECT,

        /** A Classic HID controller has held an open ACL link for [ZOMBIE_ACL_MS] with `HidHost` stuck disconnected. */
        ZOMBIE_ACL,
    }

    sealed interface Decision {
        data object None : Decision
        data class ReloadBrEdr(val trigger: Trigger, val address: String) : Decision
    }

    /** Stateful per-session tracker fed monotonic `nowMs` timestamps and [Snapshot] readings. */
    class Tracker {
        private data class Entry(
            var sawHidConnected: Boolean = false,
            var disconnectedSinceMs: Long? = null,
            var zombieAclSinceMs: Long? = null,
            var zombieAttempts: Int = 0,
        )

        private val entries = LinkedHashMap<String, Entry>()
        private var lastReloadMs: Long? = null

        fun step(nowMs: Long, snapshot: Snapshot): Decision {
            if (!snapshot.adapterOn) {
                resetEntries()
                return Decision.None
            }

            val classicDevices = snapshot.devices.filter { it.isClassicHid }
            val activeAddresses = HashSet<String>(classicDevices.size)
            val busy = snapshot.audioOrCallActive || classicDevices.any { it.hidConnected }
            val cooledDown = lastReloadMs?.let { nowMs - it >= COOLDOWN_MS } ?: true
            val canReload = !busy && cooledDown

            var candidate: Decision.ReloadBrEdr? = null
            for (dev in classicDevices) {
                val key = dev.address.uppercase()
                activeAddresses += key
                val e = entries.getOrPut(key) { Entry() }
                val decision = evaluateDevice(nowMs, key, dev, e, allowReload = candidate == null && canReload)
                if (decision != null) candidate = decision
            }

            entries.keys.retainAll(activeAddresses)
            if (candidate != null) {
                lastReloadMs = nowMs
                return candidate
            }
            return Decision.None
        }

        private fun resetEntries() {
            for (e in entries.values) {
                e.sawHidConnected = false
                e.disconnectedSinceMs = null
                e.zombieAclSinceMs = null
            }
        }

        private fun evaluateDevice(
            nowMs: Long,
            key: String,
            dev: DeviceReading,
            e: Entry,
            allowReload: Boolean,
        ): Decision.ReloadBrEdr? = when {
            dev.hidConnected -> {
                e.sawHidConnected = true
                e.disconnectedSinceMs = null
                e.zombieAclSinceMs = null
                e.zombieAttempts = 0
                null
            }
            dev.aclConnected -> evaluateZombieAcl(nowMs, key, e, allowReload)
            else -> evaluateDisconnect(nowMs, key, e, allowReload)
        }

        private fun evaluateZombieAcl(
            nowMs: Long,
            key: String,
            e: Entry,
            allowReload: Boolean,
        ): Decision.ReloadBrEdr? {
            // ACL is up while HidHost is still disconnected (either mid-handshake or stuck in 30 s W4_SDP).
            e.disconnectedSinceMs = null
            val start = e.zombieAclSinceMs ?: nowMs.also { e.zombieAclSinceMs = it }
            if (!allowReload || e.zombieAttempts >= MAX_ZOMBIE_ATTEMPTS || nowMs - start < ZOMBIE_ACL_MS) {
                return null
            }
            e.sawHidConnected = false
            e.zombieAclSinceMs = null
            e.zombieAttempts += 1
            return Decision.ReloadBrEdr(Trigger.ZOMBIE_ACL, key)
        }

        private fun evaluateDisconnect(
            nowMs: Long,
            key: String,
            e: Entry,
            allowReload: Boolean,
        ): Decision.ReloadBrEdr? {
            // Both ACL and HidHost are disconnected.
            e.zombieAclSinceMs = null
            if (!e.sawHidConnected) return null
            val start = e.disconnectedSinceMs ?: nowMs.also { e.disconnectedSinceMs = it }
            if (!allowReload || nowMs - start < DISCONNECT_SETTLE_MS) return null
            e.sawHidConnected = false
            e.disconnectedSinceMs = null
            return Decision.ReloadBrEdr(Trigger.AFTER_DISCONNECT, key)
        }
    }
}
