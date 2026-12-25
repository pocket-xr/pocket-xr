package com.hayeco.flipspaces.platform.helper

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.AttributionSource
import android.content.ComponentName
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import com.hayeco.flipspaces.core.ClassicHidRecovery
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs inside [HelperMain] (`uid 2000`, `com.android.shell`) so Classic BR/EDR HID controllers (such as the Flydigi
 * Vader 5 Pro in Xbox mode on the XREAL Aura puck) recover automatically even when Pocket XR's UI is closed or on
 * Android XR where [com.hayeco.flipspaces.GlassesReadyService] does not run.
 *
 * Android XR devices only ([com.hayeco.flipspaces.core.shell.HelperLaunch.CLASSIC_HID_ARGUMENT]): the recovery turns
 * Bluetooth off and on, which on a phone would drop a watch or a ring each time a controller goes to sleep.
 */
internal object HelperClassicHidWatch {
    private const val SHELL_PACKAGE = "com.android.shell"
    private const val PROFILE_HID_HOST = 4
    private const val STATE_OFF = 10
    private const val STATE_ON = 12
    private const val STATE_BLE_ON = 15
    private const val POLL_MS = 1_500L
    private const val ENABLE_TRIES = 4
    private const val PROFILE_CONN_DESCRIPTOR = "android.bluetooth.IBluetoothProfileServiceConnection"
    private const val TRANSACTION_ON_SERVICE_CONNECTED = 1
    private const val TRANSACTION_ON_SERVICE_DISCONNECTED = 2

    private val started = AtomicBoolean(false)
    private val reloading = AtomicBoolean(false)
    private val stateLock = Any()
    private val tracker = ClassicHidRecovery.Tracker()
    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "helper-classic-hid-watch").apply { isDaemon = true }
    }

    @Volatile private var iBtMgr: Any? = null
    @Volatile private var adapter: BluetoothAdapter? = null
    @Volatile private var attributionSource: Any? = null
    @Volatile private var hidHostService: Any? = null
    @Volatile private var bindingHidHost = false
    @Volatile private var bindAttemptMs = 0L
    @Volatile private var bindGeneration = 0L

    fun start() {
        if (!started.compareAndSet(false, true)) return
        HelperLog.line("classic HID recovery watcher started")
        worker.scheduleWithFixedDelay({ tick() }, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS)
    }

    private fun tick() {
        if (reloading.get()) return
        try {
            val snapshot = readSnapshot() ?: return
            when (val decision = tracker.step(SystemClock.elapsedRealtime(), snapshot)) {
                ClassicHidRecovery.Decision.None -> Unit
                is ClassicHidRecovery.Decision.ReloadBrEdr -> reloadBrEdr(decision)
            }
        } catch (t: Throwable) {
            // If system_server or com.android.bluetooth restarted, drop cached binders and re-acquire next tick.
            synchronized(stateLock) {
                bindGeneration += 1L
                hidHostService = null
                bindingHidHost = false
                adapter = null
                iBtMgr = null
            }
        }
    }

    @Suppress("MissingPermission")
    private fun readSnapshot(): ClassicHidRecovery.Snapshot? {
        val mgr = ensureBtManager() ?: return null
        val state = managerState(mgr)
        if (state != STATE_ON) {
            synchronized(stateLock) {
                bindGeneration += 1L
                hidHostService = null
                bindingHidHost = false
            }
            return ClassicHidRecovery.Snapshot(adapterOn = false, audioOrCallActive = false, devices = emptyList())
        }
        val btAdapter = ensureAdapter(mgr) ?: return null
        val bonded = runCatching { btAdapter.bondedDevices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (bonded.isEmpty()) {
            return ClassicHidRecovery.Snapshot(adapterOn = true, audioOrCallActive = false, devices = emptyList())
        }

        val candidates = bonded.map { dev ->
            val type = runCatching { dev.type }.getOrDefault(0)
            val major = runCatching { dev.bluetoothClass?.majorDeviceClass ?: 0 }.getOrDefault(0)
            val uuids = runCatching { dev.uuids?.mapNotNull { it?.uuid?.toString() }.orEmpty() }.getOrDefault(emptyList())
            dev to ClassicHidRecovery.isClassicHid(type, major, uuids)
        }
        if (candidates.none { it.second }) {
            return ClassicHidRecovery.Snapshot(adapterOn = true, audioOrCallActive = false, devices = emptyList())
        }

        val hid = ensureHidHost(mgr) ?: return null
        val audioActive = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.LE_AUDIO).any { p ->
            val s = runCatching { btAdapter.getProfileConnectionState(p) }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
            s == BluetoothProfile.STATE_CONNECTED || s == BluetoothProfile.STATE_CONNECTING
        }

        val readings = candidates.map { (dev, isClassic) ->
            val acl = if (isClassic) isAclConnected(dev) else false
            val hidConn = if (isClassic) queryHidState(hid, dev) == BluetoothProfile.STATE_CONNECTED else false
            ClassicHidRecovery.DeviceReading(
                address = dev.address,
                isClassicHid = isClassic,
                aclConnected = acl,
                hidConnected = hidConn,
            )
        }
        return ClassicHidRecovery.Snapshot(adapterOn = true, audioOrCallActive = audioActive, devices = readings)
    }

    private fun reloadBrEdr(decision: ClassicHidRecovery.Decision.ReloadBrEdr) {
        if (!reloading.compareAndSet(false, true)) return
        try {
            HelperLog.line("classic HID recovery (${decision.trigger}): reloading HidHostService for ${decision.address}")
            synchronized(stateLock) {
                bindGeneration += 1L
                hidHostService = null
                bindingHidHost = false
            }

            val dis = runCmd(arrayOf("cmd", "bluetooth_manager", "disable"), 5_000L)
            val downDeadline = SystemClock.elapsedRealtime() + 4_000L
            while (SystemClock.elapsedRealtime() < downDeadline) {
                val st = iBtMgr?.let { runCatching { managerState(it) }.getOrNull() }
                if (st == STATE_BLE_ON || st == STATE_OFF) break
                Thread.sleep(100L)
            }
            Thread.sleep(350L)

            HelperLog.line("classic HID recovery (${decision.trigger}): disable=$dis")
        } catch (t: Throwable) {
            HelperLog.line("classic HID recovery failed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            enableAgain()
            reloading.set(false)
        }
    }

    /** Bluetooth must not stay off, whatever went wrong above: enabled again until it says it is on. */
    private fun enableAgain() {
        for (attempt in 1..ENABLE_TRIES) {
            val on = runCatching {
                val en = runCmd(arrayOf("cmd", "bluetooth_manager", "enable"), 5_000L)
                runCmd(arrayOf("cmd", "bluetooth_manager", "wait-for-state:STATE_ON"), 6_000L)
                val state = ensureBtManager()?.let { managerState(it) }
                HelperLog.line("classic HID recovery: enable=$en, Bluetooth state $state (try $attempt)")
                state == STATE_ON
            }.getOrElse {
                HelperLog.line("classic HID recovery: enabling Bluetooth failed (try $attempt): ${it.javaClass.simpleName}: ${it.message}")
                iBtMgr = null
                false
            }
            if (on) return
            runCatching { Thread.sleep(500L * attempt) }
        }
    }

    private fun runCmd(cmd: Array<String>, timeoutMs: Long): Int {
        val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val drain = Thread {
            runCatching {
                val buf = ByteArray(1024)
                var total = 0L
                while (total < 1024L * 1024L) {
                    val n = proc.inputStream.read(buf)
                    if (n < 0) break
                    total += n
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        return try {
            val rc = if (proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) proc.exitValue() else {
                proc.destroyForcibly()
                -1
            }
            drain.join(500L)
            rc
        } finally {
            runCatching { proc.inputStream.close() }
            runCatching { proc.outputStream.close() }
        }
    }

    private fun ensureBtManager(): Any? {
        iBtMgr?.let { return it }
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java).invoke(null, "bluetooth_manager") as? IBinder ?: return null
        val stub = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
        return stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)?.also { iBtMgr = it }
    }

    private fun managerState(mgr: Any): Int =
        (mgr.javaClass.getMethod("getState").invoke(mgr) as? Int) ?: STATE_OFF

    private fun ensureAdapter(mgr: Any): BluetoothAdapter? {
        adapter?.let { return it }
        val iBtMgrCls = Class.forName("android.bluetooth.IBluetoothManager")
        val built: BluetoothAdapter? = if (Build.VERSION.SDK_INT >= 31) {
            val src = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
            attributionSource = src
            val ctor = BluetoothAdapter::class.java.getDeclaredConstructor(iBtMgrCls, AttributionSource::class.java)
            ctor.isAccessible = true
            ctor.newInstance(mgr, src)
        } else {
            val ctor = BluetoothAdapter::class.java.getDeclaredConstructor(iBtMgrCls)
            ctor.isAccessible = true
            ctor.newInstance(mgr)
        }
        if (built != null) {
            runCatching {
                val f = BluetoothAdapter::class.java.getDeclaredField("sAdapter")
                f.isAccessible = true
                f.set(null, built)
            }
            adapter = built
        }
        return built
    }

    private fun ensureHidHost(mgr: Any): Any? {
        hidHostService?.let { svc ->
            val binder = runCatching { svc.javaClass.getMethod("asBinder").invoke(svc) as? IBinder }.getOrNull()
            if (binder != null && binder.isBinderAlive) return svc
            synchronized(stateLock) {
                if (hidHostService === svc) hidHostService = null
            }
        }
        val myGen = synchronized(stateLock) {
            val now = SystemClock.elapsedRealtime()
            if (bindingHidHost && now - bindAttemptMs < 5_000L) return null
            bindingHidHost = true
            bindAttemptMs = now
            bindGeneration += 1L
            bindGeneration
        }

        val connBinder = createProfileConnectionBinder(myGen)
        val connStub = Class.forName("android.bluetooth.IBluetoothProfileServiceConnection\$Stub")
        val connIface = connStub.getMethod("asInterface", IBinder::class.java).invoke(null, connBinder)
        val connType = Class.forName("android.bluetooth.IBluetoothProfileServiceConnection")
        val bound = runCatching {
            mgr.javaClass.getMethod(
                "bindBluetoothProfileService",
                Int::class.javaPrimitiveType,
                String::class.java,
                connType,
            ).invoke(mgr, PROFILE_HID_HOST, SHELL_PACKAGE, connIface) as? Boolean ?: false
        }.getOrDefault(false)
        if (!bound) {
            synchronized(stateLock) {
                if (bindGeneration == myGen) bindingHidHost = false
            }
        }
        return hidHostService
    }

    private fun createProfileConnectionBinder(myGen: Long): Binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
            INTERFACE_TRANSACTION -> {
                reply?.writeString(PROFILE_CONN_DESCRIPTOR)
                true
            }
            TRANSACTION_ON_SERVICE_CONNECTED -> {
                data.enforceInterface(PROFILE_CONN_DESCRIPTOR)
                readComponentName(data)
                val serviceBinder = data.readStrongBinder()
                val stub = Class.forName("android.bluetooth.IBluetoothHidHost\$Stub")
                val iface = stub.getMethod("asInterface", IBinder::class.java).invoke(null, serviceBinder)
                synchronized(stateLock) {
                    if (bindGeneration == myGen) {
                        hidHostService = iface
                        bindingHidHost = false
                    }
                }
                true
            }
            TRANSACTION_ON_SERVICE_DISCONNECTED -> {
                data.enforceInterface(PROFILE_CONN_DESCRIPTOR)
                synchronized(stateLock) {
                    if (bindGeneration == myGen) {
                        hidHostService = null
                        bindingHidHost = false
                    }
                }
                true
            }
            else -> super.onTransact(code, data, reply, flags)
        }
    }

    private fun readComponentName(data: Parcel) {
        if (Build.VERSION.SDK_INT >= 33) {
            data.readTypedObject(ComponentName.CREATOR)
        } else if (data.readInt() != 0) {
            ComponentName.CREATOR.createFromParcel(data)
        }
    }

    private fun isAclConnected(dev: BluetoothDevice): Boolean =
        runCatching { BluetoothDevice::class.java.getMethod("isConnected").invoke(dev) as? Boolean ?: false }
            .getOrDefault(false)

    private fun queryHidState(hid: Any, dev: BluetoothDevice): Int {
        // Android 13+ (SDK 33+): getConnectionState(BluetoothDevice, AttributionSource, SynchronousResultReceiver)
        val methods = hid.javaClass.methods.filter { it.name == "getConnectionState" }
        val syncMethod = methods.firstOrNull { it.parameterTypes.size == 3 }
        if (syncMethod != null && Build.VERSION.SDK_INT >= 31) {
            val srrCls = Class.forName("com.android.modules.utils.SynchronousResultReceiver")
            val receiver = srrCls.getMethod("get").invoke(null)
            syncMethod.invoke(hid, dev, attributionSource, receiver)
            val result = srrCls.getMethod("awaitResultNoInterrupt", Duration::class.java)
                .invoke(receiver, Duration.ofSeconds(2))
            val valMethod = result.javaClass.getMethod("getValue", Any::class.java)
            return (valMethod.invoke(result, BluetoothProfile.STATE_DISCONNECTED) as? Int)
                ?: BluetoothProfile.STATE_DISCONNECTED
        }
        val twoArg = methods.firstOrNull { it.parameterTypes.size == 2 }
        if (twoArg != null) {
            return (twoArg.invoke(hid, dev, attributionSource) as? Int) ?: BluetoothProfile.STATE_DISCONNECTED
        }
        val oneArg = methods.firstOrNull { it.parameterTypes.size == 1 }
        if (oneArg != null) {
            return (oneArg.invoke(hid, dev) as? Int) ?: BluetoothProfile.STATE_DISCONNECTED
        }
        return BluetoothProfile.STATE_DISCONNECTED
    }
}
