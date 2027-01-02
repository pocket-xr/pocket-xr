package com.hayeco.flipspaces.spatial

import android.hardware.display.VirtualDisplayConfig
import androidx.annotation.RequiresApi
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import com.hayeco.flipspaces.core.DesktopFullscreen
import com.hayeco.flipspaces.core.HoldStep
import com.hayeco.flipspaces.core.ShellLaunch
import com.hayeco.flipspaces.core.SpaceHold
import com.hayeco.flipspaces.core.SpaceTasks
import com.hayeco.flipspaces.core.TaskApi
import com.hayeco.flipspaces.core.TaskHoldApi
import com.hayeco.flipspaces.core.spatial.PanelDisplayEvent
import com.hayeco.flipspaces.core.spatial.PanelDisplays
import com.hayeco.flipspaces.core.spatial.SecureWindows
import com.hayeco.flipspaces.core.spatial.DexChrome
import com.hayeco.flipspaces.core.spatial.SurfaceFlingerLayers
import com.hayeco.flipspaces.core.spatial.OnScreen
import com.hayeco.flipspaces.core.spatial.SpaceVisibility
import com.hayeco.flipspaces.core.spatial.WindowDump
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The Shizuku user service behind app panels. Shizuku starts it in its own process with the
 * shell user's identity (uid 2000), which holds ADD_TRUSTED_DISPLAY, INJECT_EVENTS and
 * INTERNAL_SYSTEM_WINDOW (docs/SPATIAL.md 2.1 and 2.2). That is what lets it put any app on a
 * virtual display whose pixels Pocket XR draws as a panel.
 *
 * The framework's display, input and window services are reached through their binder
 * interfaces by reflection, the way scrcpy's server does; nothing here is copied from another
 * project. Every failure is kept word for word in [lastError].
 *
 * 0.4.1: any motion event (several pointers, mouse hover and wheel) and key events, top focus
 * for a display so typing reaches its app, Android's pause, resume and stop callbacks for each
 * display passed back through [IPanelEvents], and the FLAG_SECURE windows on a display.
 *
 * 0.4.2: the tasks on a display ([displayTasks]), so a panel whose app closed says so and Back
 * at an app's last activity can ask first.
 *
 * 0.4.7: the Space held in a root task of its own on the glasses ([holdSpace]), which Android
 * removes with the display, so the Space is destroyed with it instead of moved to the phone.
 * (0.4.6 set the display's remove content mode, which Android 15 does not read on removal.)
 *
 * 0.5.0: on DeX the Space's task sits in DeX's freeform "Desk" root task, which 0.4.7 took for
 * a hold; now the Space's own task is moved out into the full screen root task with its
 * freeform mode and bounds cleared, which takes away the caption bar and the DeX taskbar.
 *
 * 0.5.1: Android 17 has no createRootTask; the holding task is made with createTask and a
 * TaskCreationParams (full screen, not moved to the phone on removal, children kept from
 * overriding its windowing mode) and removed with deleteTask ([TaskHoldApi]).
 *
 * 0.5.7: the new task's leash is shown, SurfaceFlinger is asked whether the Space is really
 * composed on the glasses ([spaceOnScreen]), and the Space can go back into the DeX Desk it came
 * from ([windowSpace]) when the full screen task is not seen there.
 */
class PanelHostService : IPanelHost.Stub() {
    private val tag = "FlipSpaces/PanelHost"
    @Volatile private var error: String? = null

    /** The callback token DisplayManager keys each virtual display by. */
    private val tokens = ConcurrentHashMap<Int, Any>()

    private val displayManager: Any by lazy { service("display", "android.hardware.display.IDisplayManager") }
    private val inputManager: Any by lazy { service("input", "android.hardware.input.IInputManager") }
    private val windowManager: Any by lazy { service("window", "android.view.IWindowManager") }
    private val taskManager: Any by lazy { service("activity_task", "android.app.IActivityTaskManager") }
    private val windowOrganizer: Any by lazy {
        method(taskManager, "getWindowOrganizerController") { it.parameterTypes.isEmpty() }.invoke(taskManager)
            ?: error("No window organizer controller")
    }
    private val taskOrganizer: Any by lazy {
        method(windowOrganizer, "getTaskOrganizerController") { it.parameterTypes.isEmpty() }.invoke(windowOrganizer)
            ?: error("No task organizer controller")
    }

    /** The root task holding the Space on each display, by its WindowContainerToken (0.4.7). */
    private val holders = ConcurrentHashMap<Int, Any>()
    @Volatile private var events: IPanelEvents? = null
    private val callbackClass: Class<*> by lazy { Class.forName("android.hardware.display.IVirtualDisplayCallback") }

    /**
     * Unreleased (built-in shell helper): in Pocket XR's own helper this service shares the process with the helper,
     * so [destroy] releases everything but leaves the process running. Shizuku's user service exits as before.
     */
    @Volatile var exitOnDestroy = true

    /** Unreleased (built-in shell helper): the one uid let in besides this process, or -1 for any (Shizuku checks callers itself). */
    @Volatile var onlyCallerUid = -1

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        val only = onlyCallerUid
        if (only >= 0 && code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION) {
            val caller = Binder.getCallingUid()
            if (!com.hayeco.flipspaces.core.shell.HelperCallers.allowed(caller, only, android.os.Process.myUid())) {
                throw SecurityException("Pocket XR's panel host only answers Pocket XR (call $code from uid $caller)")
            }
        }
        return super.onTransact(code, data, reply, flags)
    }

    override fun destroy() {
        gamepadClose()
        tokens.keys.toList().forEach { releaseDisplay(it) }
        if (exitOnDestroy) System.exit(0)
        // The helper makes a new panel host on the next ask; this one only stops its Joy-Cons.
        runCatching { joyCons.stop() }
    }

    /** Pocket XR's process ended without letting go: its displays, gamepad and Joy-Cons go with it. */
    private fun appGone(of: IPanelEvents) {
        // A newer Pocket XR is connected already: what is here may be its own.
        if (events?.asBinder() != of.asBinder()) return
        events = null
        val left = tokens.keys.toList()
        logI("Pocket XR's process ended: releasing displays $left")
        left.forEach { releaseDisplay(it) }
        // The full screen task the Space was held in, or it stays on the glasses' display with nothing in it.
        for (id in holders.keys.toList()) logI("full screen task on display $id: ${holdSpace(id, false, heldClass)}")
        gamepadClose()
        runCatching { joyCons.stop() }
    }

    /** The Space's class, from the last [holdSpace] that held it. */
    @Volatile private var heldClass = ""

    override fun lastError(): String? = error

    private val joyCons = JoyConReader { hand, readNs, buttons, stickX, stickY, gx, gy, gz, ax, ay, az ->
        runCatching { events?.onJoyCon(hand, readNs, buttons, stickX, stickY, gx, gy, gz, ax, ay, az) }
    }

    override fun startJoyCons(): String = joyCons.start().also { logI("Joy-Cons: $it") }

    override fun stopJoyCons() = joyCons.stop()

    // ---- 1.2.3 (issue 59): the virtual gamepad, a /dev/uhid device the shell may make ----

    @Volatile private var uhid: java.io.RandomAccessFile? = null

    override fun gamepadOpen(): String? = guardText {
        synchronized(this) {
            if (uhid != null) return@guardText null
            val f = java.io.RandomAccessFile("/dev/uhid", "rw")
            f.write(com.hayeco.flipspaces.core.pointer.UhidGamepad.create())
            uhid = f
            // A first, centred report, so Android sees the sticks at rest.
            f.write(com.hayeco.flipspaces.core.pointer.UhidGamepad.input(com.hayeco.flipspaces.core.pointer.UhidGamepad.report(com.hayeco.flipspaces.core.pointer.ControllerState())))
            Log.i(tag, "virtual gamepad up: ${com.hayeco.flipspaces.core.pointer.UhidGamepad.NAME} on /dev/uhid")
            null
        }
    }

    override fun gamepadInput(report: ByteArray): String? = guardText {
        val f = uhid ?: return@guardText "The virtual gamepad is not up"
        synchronized(this) { f.write(com.hayeco.flipspaces.core.pointer.UhidGamepad.input(report)) }
        null
    }

    override fun gamepadClose() {
        synchronized(this) {
            val f = uhid ?: return
            uhid = null
            runCatching { f.close() }
            Log.i(tag, "virtual gamepad closed")
        }
    }

    override fun injectTouches(displayId: Int, action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, downTime: Long): String? = guardText {
        val n = minOf(ids.size, xs.size, ys.size)
        if (n == 0) return@guardText "No pointers"
        val now = SystemClock.uptimeMillis()
        val props = Array(n) { i -> MotionEvent.PointerProperties().apply { id = ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(n) { i -> MotionEvent.PointerCoords().apply { x = xs[i]; y = ys[i]; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(if (downTime > 0) downTime else now, now, action, n, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            inject(event, displayId, "touches ${MotionEvent.actionToString(action)}")
        } finally {
            event.recycle()
        }
    }

    override fun setEvents(events: IPanelEvents?) {
        this.events = events
        if (events == null) return
        startRelay()
        // The built-in helper lives on when Pocket XR is force stopped or crashes, and its next start doesn't know the old
        // displays, so the windows stayed open on displays nobody showed (29 December 2026).
        runCatching { events.asBinder().linkToDeath({ appGone(events) }, 0) }
            .onFailure { if (it is android.os.DeadObjectException) appGone(events) else logW("no notice when Pocket XR ends: ${describe(it)}") }
    }

    /**
     * The phone's panels by SurfaceControl's power mode, the same way screen mirroring tools turn a phone's screen off.
     * Only the phone's own panels: the glasses are a physical display too, so every external display is left out.
     * Android 14 moved the display tokens into services.jar's DisplayControl, so that is tried when the old way is gone.
     */
    override fun setPhonePanel(on: Boolean): String? = guardText {
        val mode = if (on) 2 else 0
        val surfaceControl = Class.forName("android.view.SurfaceControl")
        val setMode = surfaceControl.getMethod("setDisplayPowerMode", android.os.IBinder::class.java, Int::class.javaPrimitiveType)
        val tokens = runCatching {
            listOf(surfaceControl.getMethod("getInternalDisplayToken").invoke(null) as android.os.IBinder)
        }.getOrElse { phoneDisplayTokens() }
        if (tokens.isEmpty()) error("no phone panels found")
        tokens.forEach { setMode.invoke(null, it, mode) }
        logI("phone panel ${if (on) "on" else "off"} (${tokens.size} displays)")
        null
    }

    /** DisplayControl, loaded once: a second class loader cannot load android_servers again. */
    private var displayControl: Class<*>? = null

    // This runs as the shell user, like the rest of this service. If Android refuses, the phone's panel just stays on.
    @android.annotation.SuppressLint("BlockedPrivateApi")
    private fun loadDisplayControl(): Class<*> {
        displayControl?.let { return it }
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader", String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
        )
        val loader = create.invoke(null, "/system/framework/services.jar", null, null, ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val control = loader.loadClass("com.android.server.display.DisplayControl")
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), control, "android_servers")
        displayControl = control
        return control
    }

    private fun phoneDisplayTokens(): List<android.os.IBinder> {
        val control = loadDisplayControl()
        val external = externalDisplayIds()
        val ids = control.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
        val token = control.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
        return ids.filter { it !in external }.map { token.invoke(null, it) as android.os.IBinder }
    }

    /** The physical ids of external displays, from `cmd display get-displays`. Fails rather than guess. */
    private fun externalDisplayIds(): Set<Long> {
        val process = ProcessBuilder("cmd", "display", "get-displays").redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().readLines()
        process.waitFor()
        val shown = lines.filter { it.contains("DisplayInfo{") }
        if (shown.isEmpty()) error("no display list")
        return shown.filter { it.contains("type EXTERNAL") }.map {
            Regex("uniqueId \"local:(\\d+)\"").find(it)?.groupValues?.get(1)?.toLong() ?: error("an external display has no id")
        }.toSet()
    }

    /**
     * 0.5.25 (this process's lines, the layer checks among them, were only in logcat; the
     * app's recorder keeps the app's uid only): each line goes to logcat as before and into [relay], whose batches
     * go to the app over [IPanelEvents.onLogLines] once a second, a few lines at most, for its own log.
     */
    private val relay = com.hayeco.flipspaces.core.spatial.PanelLogRelay()
    @Volatile private var relaying = false

    private fun logI(msg: String) {
        Log.println(Log.INFO, tag, msg)
        relay.add(msg)
    }

    private fun logW(msg: String) {
        Log.println(Log.WARN, tag, msg)
        relay.add("warning: $msg")
    }

    /** 0.5.25: the relay's thread, started with the first callback binder; a batch only when there are lines. */
    @Synchronized
    private fun startRelay() {
        if (relaying) return
        relaying = true
        Thread({
            while (true) {
                Thread.sleep(com.hayeco.flipspaces.core.spatial.PanelLogRelay.EVERY_MS)
                val e = events ?: continue
                if (relay.pending == 0) continue
                val batch = relay.take()
                // A dead app binder: the lines stay lost, the next app's binder gets the next ones.
                runCatching { e.onLogLines(batch.toTypedArray()) }.onFailure { Log.w(tag, "log lines not passed to the app: ${describe(it)}") }
            }
        }, "panel-log-relay").apply { isDaemon = true; start() }
    }

    override fun createDisplay(name: String, width: Int, height: Int, dpi: Int, flags: Int, surface: Surface, refreshRate: Float): Int =
        create(name, width, height, dpi, flags, surface, refreshRate, asked = false)

    override fun createDisplayOnDevice(name: String, width: Int, height: Int, dpi: Int, flags: Int, surface: Surface, refreshRate: Float): Int =
        create(name, width, height, dpi, flags, surface, refreshRate, asked = true)

    /**
     * 0.5.52 (Mike: "work on getting the window displays their own display group so the phone can sleep without closing my
     * apps"): the shell's virtual device, made once a service run. Samsung's Android 16 puts every virtual display with no
     * group name in the phone's group 0 (LogicalDisplayMapper, DisplayGroupAllocator's content mode), ahead of
     * VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP; a display of a virtual device gets the device's own group instead. The device
     * needs a companion device association of the shell's with the app streaming profile, made here when there is none
     * (`cmd companiondevice associate`; the shell holds CREATE_VIRTUAL_DEVICE and ASSOCIATE_COMPANION_DEVICES).
     */
    @Volatile private var virtualDevice: Any? = null

    @Synchronized
    private fun virtualDevice(): Any {
        virtualDevice?.let { return it }
        val association = shellAssociation() ?: run {
            val made = run(listOf("cmd", "companiondevice", "associate", "0", SHELL_PACKAGE, DEVICE_MAC, STREAMING_PROFILE))
            logI("companion association for the shell: $made".take(300))
            shellAssociation() ?: error("no companion association for the shell after `cmd companiondevice associate`: ${made.take(200)}")
        }
        val vdm = service("virtualdevice", "android.companion.virtual.IVirtualDeviceManager")
        val builder = Class.forName("android.companion.virtual.VirtualDeviceParams\$Builder").getConstructor().newInstance()
        runCatching { builder.javaClass.getMethod("setName", String::class.java).invoke(builder, "Pocket XR windows") }
        val params = builder.javaClass.getMethod("build").invoke(builder)
        val attribution = android.content.AttributionSource.Builder(android.os.Process.myUid()).setPackageName(SHELL_PACKAGE).build()
        val create = method(vdm, "createVirtualDevice") { m -> m.parameterTypes.any { it == params.javaClass } }
        val args = create.parameterTypes.map { type ->
            when {
                type == IBinder::class.java -> Binder()
                type == android.content.AttributionSource::class.java -> attribution
                type == Int::class.javaPrimitiveType -> association
                type == params.javaClass -> params
                // The activity and sound listeners: binders that take every call and answer nothing.
                type.isInterface -> {
                    val b = Binder()
                    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, m, _ -> if (m.name == "asBinder") b else null }
                }
                else -> null
            }
        }
        val device = create.invoke(vdm, *args.toTypedArray()) ?: error("createVirtualDevice returned null")
        logI("virtual device made for the window displays (association $association, ${device.javaClass.name})")
        virtualDevice = device
        return device
    }

    /** 0.5.52: the shell's app streaming association's id from `cmd companiondevice list 0`, or null. */
    private fun shellAssociation(): Int? = run(listOf("cmd", "companiondevice", "list", "0")).lines()
        .firstOrNull { it.contains("mPackageName='$SHELL_PACKAGE'") && it.contains(STREAMING_PROFILE) && !it.contains("mRevoked=true") }
        ?.let { Regex("mId=(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * 1.6.78 (a tester on a VITURE neckband, issue #273: every window refused with "packageName must match the calling
     * uid" on Android 13): the package createVirtualDisplay is given, one this process's own uid owns
     * ([com.hayeco.flipspaces.core.spatial.PanelCaller.packageFor]); the shell's when the uid owns none (root).
     */
    private val callerPackage: String by lazy {
        val uid = android.os.Process.myUid()
        val owned = runCatching {
            val pm = service("package", "android.content.pm.IPackageManager")
            @Suppress("UNCHECKED_CAST")
            (method(pm, "getPackagesForUid") { it.parameterTypes.size == 1 }.invoke(pm, uid) as? Array<String>)?.toList()
        }.getOrNull()
        com.hayeco.flipspaces.core.spatial.PanelCaller.packageFor(owned, SHELL_PACKAGE).also {
            logI("panel service runs as uid $uid (packages ${owned ?: "none"}); window displays are made in the name of $it")
        }
    }

    private fun create(name: String, width: Int, height: Int, dpi: Int, flags: Int, surface: Surface, refreshRate: Float, asked: Boolean): Int = guard(-1) {
        // 1.1.1 (an S20 FE on Android 11, a Retroid Nova on 13): panels below Android 14 too. The display goes on the
        // shell's virtual device only on 14 and up; below, it is a plain virtual display, as with the switch off.
        val onDevice = asked && Build.VERSION.SDK_INT >= 34
        if (asked && !onDevice) logI("$name: no virtual device on Android ${Build.VERSION.SDK_INT}; a plain virtual display instead")
        val (made, sizeResult) = if (Build.VERSION.SDK_INT >= 34) config(name, width, height, dpi, flags, surface, refreshRate)
        else legacyConfig(name, width, height, dpi, flags, surface, refreshRate)
        val config: Any = made
        val binder = Binder()
        // The display's id is only known once it exists; a callback before that has no panel yet.
        val displayId = java.util.concurrent.atomic.AtomicInteger(-1)
        val token = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { proxy, method, args ->
            when (method.name) {
                "asBinder" -> binder
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "FlipSpacesPanel($name)"
                "onPaused" -> displayEvent(displayId.get(), PanelDisplayEvent.PAUSED)
                "onResumed" -> displayEvent(displayId.get(), PanelDisplayEvent.RESUMED)
                "onStopped" -> displayEvent(displayId.get(), PanelDisplayEvent.STOPPED)
                else -> null
            }
        }
        val id = if (onDevice) {
            // 0.5.52: on the shell's virtual device ([virtualDevice]): IVirtualDevice.createVirtualDisplay(config, callback).
            val device = virtualDevice()
            method(device, "createVirtualDisplay") { it.parameterTypes.size == 2 && it.parameterTypes[0] == config.javaClass }.invoke(device, config, token) as Int
        } else {
            val method = method(displayManager, "createVirtualDisplay") { it.parameterTypes.firstOrNull() == config.javaClass }
            val args = method.parameterTypes.map { type ->
                when {
                    type == config.javaClass -> config
                    type == callbackClass -> token
                    type == String::class.java -> callerPackage
                    type == Int::class.javaPrimitiveType -> 0
                    type == Boolean::class.javaPrimitiveType -> false
                    else -> null // IMediaProjection and anything newer
                }
            }
            try {
                method.invoke(displayManager, *args.toTypedArray()) as Int
            } catch (e: InvocationTargetException) {
                // 1.6.78 (issue #273): root owns no package, so Android refuses every window; say so once, plainly.
                val uid = android.os.Process.myUid()
                if (!com.hayeco.flipspaces.core.spatial.PanelCaller.rootRefused(uid, e.targetException?.message)) throw e
                error = com.hayeco.flipspaces.core.spatial.PanelCaller.ROOT_REFUSED
                logW("$name: ${describe(e)}: ${com.hayeco.flipspaces.core.spatial.PanelCaller.ROOT_REFUSED}; start Shizuku with wireless debugging")
                return@guard -1
            }
        }
        if (id < 0) {
            error = "DisplayManager returned display id $id"
            return@guard -1
        }
        tokens[id] = token
        displayId.set(id)
        // Keep the keyboard on the phone: the Flip is the keyboard for every panel.
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                method(windowManager, "setDisplayImePolicy") { it.parameterTypes.size == 2 }
                    .invoke(windowManager, id, PanelDisplays.IME_POLICY_FALLBACK_DISPLAY)
            } else if (com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.trusted(flags)) {
                // 1.1.1: Android 11's form: no keyboard on this display, so it shows on the phone.
                method(windowManager, "setShouldShowIme") { it.parameterTypes.size == 2 }.invoke(windowManager, id, false)
            } else {
                // Android 11 refuses it for an untrusted display, and shows such a display's keyboard on the phone anyway.
                logI("display $id: the keyboard shows on the phone (Android ${Build.VERSION.SDK_INT}, an untrusted display)")
            }
        }.onFailure { logW("IME policy for display $id: ${describe(it)}") }
        // 0.5.22: Android's large screen rule on for the display, both ways.
        sizeResults[id] = sizeResult
        val orientation = ignoreOrientation(id)
        logI("created display $id ${width}x$height at $refreshRate Hz flags=0x${flags.toString(16)}${if (onDevice) " on the virtual device" else ""}; ignores activity size restrictions: $sizeResult; ignores orientation requests: $orientation")
        id
    }

    /** Android's callback for a panel display, passed on to Pocket XR. Binder thread. */
    private fun displayEvent(id: Int, event: PanelDisplayEvent): Any? {
        logI("display $id ${event.name.lowercase()}")
        if (id < 0) return null
        runCatching { events?.onDisplayEvent(id, event.ordinal) }.onFailure { logW("display $id ${event.name}: ${describe(it)}") }
        return null
    }

    /**
     * 0.5.22 (Wide view letterboxed on all 4 presses): each panel display is made
     * to ignore activity size restrictions where Android has it (SDK 36, trusted displays only), so Android's
     * large screen rule reaches every app on it ([com.hayeco.flipspaces.core.spatial.PanelDisplayCompat]). The
     * builder call is found by name, so a framework without it makes the display as before and says so.
     */
    @RequiresApi(34)
    private fun config(name: String, width: Int, height: Int, dpi: Int, flags: Int, surface: Surface, refreshRate: Float): Pair<VirtualDisplayConfig, String> {
        val builder = VirtualDisplayConfig.Builder(name, width, height, dpi)
            .setFlags(flags)
            .setSurface(surface)
            .setRequestedRefreshRate(if (refreshRate > 0f) refreshRate else 60f)
        val ask = com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.request(Build.VERSION.SDK_INT, flags)
        var result = if (!ask.ignoreActivitySizeRestrictions) {
            "not asked (Android ${Build.VERSION.SDK_INT}, ${if (com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.trusted(flags)) "trusted" else "not trusted"})"
        } else {
            runCatching {
                builder.javaClass.getMethod("setIgnoreActivitySizeRestrictions", Boolean::class.javaPrimitiveType).invoke(builder, true)
                SIZE_SET
            }.getOrElse { "refused: ${describe(it)}" }
        }
        val config = builder.build()
        // Read back what the config carries (VirtualDisplayConfig.isIgnoreActivitySizeRestrictions).
        if (result == SIZE_SET) {
            runCatching { config.javaClass.getMethod("isIgnoreActivitySizeRestrictions").invoke(config) as? Boolean }.getOrNull()?.let { on ->
                if (!on) result = "asked, but the config reads false"
            }
        }
        return config to result
    }

    /**
     * 1.1.1: [config] for Android 11 to 13. VirtualDisplayConfig and IDisplayManager.createVirtualDisplay(config, ...)
     * are there since Android 11 (public only from 13), so the builder is reached by name. Its requested refresh rate is
     * Android 14's, so these displays run at the rate Android gives them, and say so.
     */
    private fun legacyConfig(name: String, width: Int, height: Int, dpi: Int, flags: Int, surface: Surface, refreshRate: Float): Pair<Any, String> {
        val builderClass = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
        val builder = builderClass.getConstructor(String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(name, width, height, dpi)
        builderClass.getMethod("setFlags", Int::class.javaPrimitiveType).invoke(builder, flags)
        builderClass.getMethod("setSurface", Surface::class.java).invoke(builder, surface)
        val config = builderClass.getMethod("build").invoke(builder) ?: error("VirtualDisplayConfig.Builder.build returned null")
        logI("$name: VirtualDisplayConfig made by name on Android ${Build.VERSION.SDK_INT}; the requested ${if (refreshRate > 0f) refreshRate else 60f} Hz is Android 14's, so it runs at Android's own rate")
        return config to "not asked (Android ${Build.VERSION.SDK_INT})"
    }

    /** 0.5.22: what [config] did with ignore activity size restrictions, per display. */
    private val sizeResults = ConcurrentHashMap<Int, String>()

    /** 0.5.22: each package's target SDK, read once a service run (`dumpsys package` is long). */
    private val targets = ConcurrentHashMap<String, Int>()

    /**
     * 0.5.22: the display ignores orientation requests (`IWindowManager.setIgnoreOrientationRequest`, what
     * `cmd window set-ignore-orientation-request -d <id> true` calls), then it is read back. Returns the
     * readback for the log.
     */
    private fun ignoreOrientation(displayId: Int): String {
        if (Build.VERSION.SDK_INT < com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.ORIENTATION_REQUEST_SDK) return "not on Android ${Build.VERSION.SDK_INT}"
        val set = runCatching {
            method(windowManager, "setIgnoreOrientationRequest") { it.parameterTypes.size == 2 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                .invoke(windowManager, displayId, true)
            null
        }.getOrElse { describe(it) }
        return when (val now = orientationSetting(displayId)) {
            com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.ON -> "on"
            else -> "${now.word}${set?.let { " (set: $it)" } ?: " after the call"}"
        }
    }

    /** 0.5.22: whether the display ignores orientation requests now (`IWindowManager.getIgnoreOrientationRequest`, else the shell's `cmd window`). */
    private fun orientationSetting(displayId: Int): com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting {
        val direct = runCatching {
            method(windowManager, "getIgnoreOrientationRequest") { it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                .invoke(windowManager, displayId) as? Boolean
        }.getOrNull()
        if (direct != null) return if (direct) com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.ON else com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.OFF
        val reply = runCatching { run(listOf("cmd", "window", "get-ignore-orientation-request", "-d", displayId.toString())) }.getOrNull()
        return com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.parseOrientationReply(reply)
    }

    /** 0.5.22: the display's state for the `appShape` header ([com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.State]). */
    private fun displayCompat(displayId: Int): com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.State {
        val size = when (sizeResults[displayId]) {
            SIZE_SET -> com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.ON
            null -> com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.UNKNOWN
            else -> com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.Setting.OFF
        }
        return com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.State(displayId, size, orientationSetting(displayId))
    }

    /** Runs [argv] as the shell and returns its output (10 s at most). */
    private fun run(argv: List<String>): String {
        val process = ProcessBuilder(argv).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroy()
            return "$output (did not finish in 10 s)"
        }
        return output
    }

    /**
     * 0.5.22: Wide view's per app fallback ([com.hayeco.flipspaces.core.spatial.WideViewOverride]). "read"
     * returns `dumpsys platform_compat`'s line for the change; the other actions run the one `am compat`
     * command they stand for, for [packageName] only. Anything else is refused.
     */
    override fun appCompat(packageName: String, action: String): String = try {
        if (action == "read") {
            val dump = dumpsys("platform_compat")
            dump.lineSequence().firstOrNull { it.contains("ChangeId(${com.hayeco.flipspaces.core.spatial.WideViewOverride.CHANGE_ID};") }
                ?: "unknown: ${com.hayeco.flipspaces.core.spatial.WideViewOverride.CHANGE_NAME} is not in dumpsys platform_compat"
        } else {
            val cmd = com.hayeco.flipspaces.core.spatial.WideViewOverride.command(action, packageName)
                ?: return "refused: not an override action or package ($action, $packageName)"
            val out = run(cmd.argv()).trim()
            logI("${cmd.argv().joinToString(" ")}: ${out.ifEmpty { "done" }}")
            "done: ${cmd.argv().joinToString(" ")}${if (out.isEmpty()) "" else ": $out"}"
        }
    } catch (e: Throwable) {
        "failed: ${describe(e)}"
    }

    override fun resizeDisplay(displayId: Int, width: Int, height: Int, dpi: Int): String? = guardText {
        val token = tokens[displayId] ?: return@guardText "Display $displayId is not one of Pocket XR's panels"
        method(displayManager, "resizeVirtualDisplay") { it.parameterTypes.size == 4 }
            .invoke(displayManager, token, width, height, dpi)
        null
    }

    /**
     * 0.5.13: a new requested refresh rate for a panel display. VirtualDisplayConfig
     * sets it only at creation; this tries IDisplayManager's hidden calls that take the display's
     * callback token and a rate, by name, and says so when the platform has none.
     */
    override fun setDisplayRefreshRate(displayId: Int, refreshRate: Float): String? = guardText {
        val token = tokens[displayId] ?: return@guardText "Display $displayId is not one of Pocket XR's panels"
        val m = displayManager.javaClass.methods.firstOrNull { m ->
            m.name.contains("RefreshRate", ignoreCase = true) && m.name.contains("Virtual", ignoreCase = true) &&
                m.parameterTypes.size == 2 && m.parameterTypes[0] == callbackClass && m.parameterTypes[1] == Float::class.javaPrimitiveType
        } ?: return@guardText "Android ${Build.VERSION.SDK_INT} has no IDisplayManager call to change a virtual display's requested rate; it keeps the rate it was made with"
        m.invoke(displayManager, token, refreshRate)
        logI("display $displayId asks for $refreshRate Hz (${m.name})")
        null
    }

    /**
     * 0.5.14: the Space started as the shell with launch bounds of the
     * whole display. `am start` cannot pass bounds, so DeX's freeform desk applied the half-width
     * bounds it remembers for the package (a 960 x 1080 portrait window); ActivityOptions with
     * bounds came up 1920 x 1080 at once. IActivityTaskManager.startActivityAsUser is matched by
     * name and its arguments by type, as createDisplay does, since its signature moves between
     * Android versions.
     */
    override fun startSpace(displayId: Int, component: String, left: Int, top: Int, right: Int, bottom: Int): String? = guardText {
        val cn = android.content.ComponentName.unflattenFromString(component) ?: return@guardText "Not a component: $component"
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .setComponent(cn)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        if (right > left && bottom > top) options.setLaunchBounds(android.graphics.Rect(left, top, right, bottom))
        val bundle = options.toBundle()
        val m = taskManager.javaClass.methods.filter { it.name == "startActivityAsUser" && android.content.Intent::class.java in it.parameterTypes }
            .maxByOrNull { it.parameterTypes.size } ?: return@guardText "IActivityTaskManager has no startActivityAsUser on Android ${Build.VERSION.SDK_INT}"
        val types = m.parameterTypes
        val lastInt = types.indexOfLast { it == Int::class.javaPrimitiveType }
        // The user is the caller's: Pocket XR's own (uid / 100000, Android's per-user range).
        val user = Binder.getCallingUid() / 100_000
        var strings = 0
        val args = types.mapIndexed { i, type ->
            when {
                type == android.content.Intent::class.java -> intent
                type == android.os.Bundle::class.java -> bundle
                type == String::class.java -> if (strings++ == 0) SHELL_PACKAGE else null
                type == Int::class.javaPrimitiveType -> if (i == lastInt) user else 0
                type == Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        }
        val result = m.invoke(taskManager, *args.toTypedArray()) as? Int ?: 0
        logI("startSpace on display $displayId with launch bounds ${right - left}x${bottom - top}: ${m.name}(${types.size} args) returned $result")
        // START_SUCCESS 0, START_TASK_TO_FRONT 2, START_DELIVERED_TO_TOP 3; errors are negative.
        if (result < 0) "startActivityAsUser returned $result" else null
    }

    override fun setDisplaySurface(displayId: Int, surface: Surface?): String? = guardText {
        val token = tokens[displayId] ?: return@guardText "Display $displayId is not one of Pocket XR's panels"
        method(displayManager, "setVirtualDisplaySurface") { it.parameterTypes.size == 2 }
            .invoke(displayManager, token, surface)
        null
    }

    override fun phoneKeyboard(displayId: Int, on: Boolean): String? = guardText {
        // Android 11 has no such policy: the phone's keyboard still comes up there.
        if (Build.VERSION.SDK_INT < 31) return@guardText null
        runCatching {
            method(windowManager, "setDisplayImePolicy") { it.parameterTypes.size == 2 }
                .invoke(windowManager, displayId, if (on) PanelDisplays.IME_POLICY_FALLBACK_DISPLAY else PanelDisplays.IME_POLICY_HIDE)
        }.fold(onSuccess = { null }, onFailure = { "keyboard policy for display $displayId: ${describe(it)}" })
    }

    override fun textField(displayId: Int, sinceMs: Long): String = try {
        com.hayeco.flipspaces.core.spatial.TextFieldProbe.read(
            dumpsys("input_method"), displayId, sinceMs, sinceMs + android.os.SystemClock.elapsedRealtime() - android.os.SystemClock.uptimeMillis(),
        ).name
    } catch (e: Throwable) {
        describe(e)
    }

    override fun releaseDisplay(displayId: Int) {
        sizeResults.remove(displayId)
        val token = tokens.remove(displayId) ?: return
        runCatching {
            method(displayManager, "releaseVirtualDisplay") { it.parameterTypes.size == 1 }.invoke(displayManager, token)
        }.onFailure { error = describe(it) }
    }

    override fun launch(displayId: Int, packageName: String, activityName: String): String? = launchNew(displayId, packageName, activityName, false)

    override fun launchNew(displayId: Int, packageName: String, activityName: String, newInstance: Boolean): String? = guardText {
        val process = ProcessBuilder(PanelDisplays.launchCommand(displayId, packageName, activityName, newInstance))
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroy()
            return@guardText "am start did not finish in 10 seconds. Output: $output"
        }
        // 1.6.84 (issue #273, a VITURE neckband): windows started fine and were empty seconds later; what `am start` said
        // on success (a "Warning: ... brought to the front" or a plain Starting line) was never kept.
        logI("am start $packageName on display $displayId (exit ${process.exitValue()}): ${output.trim().lines().joinToString(" | ").take(300)}")
        ShellLaunch.failureIn(process.exitValue(), output)?.message
    }

    override fun refresh(displayId: Int, packageName: String, activityName: String): String? = guardText {
        val process = ProcessBuilder(PanelDisplays.refreshCommand(displayId, packageName, activityName))
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroy()
            return@guardText "am start did not finish in 10 seconds. Output: $output"
        }
        ShellLaunch.failureIn(process.exitValue(), output)?.message
    }

    /** Bridge test 11: [PanelDisplays.fullScreenCommand], the app full screen on [displayId] from its first frame. */
    override fun launchFullScreen(displayId: Int, packageName: String, activityName: String): String? = guardText {
        val process = ProcessBuilder(PanelDisplays.fullScreenCommand(displayId, packageName, activityName))
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroy()
            return@guardText "am start did not finish in 10 seconds. Output: $output"
        }
        logI("full screen start of $packageName on display $displayId (am start --windowingMode 1): ${output.trim().lines().lastOrNull().orEmpty()}")
        ShellLaunch.failureIn(process.exitValue(), output)?.message
    }

    /**
     * Head scroll slides a film's window with the windows beside it (Mike, 30 December 2026: "its not moving with head
     * scroll"). Moving the task itself takes Android most of a second, so the task goes into a root task of this service's
     * own, whose layer it may move: only what is drawn slides, and the app never knows.
     */
    // Its layer is put over the Space's here too ([FILM_LAYER]), not left to Android. Android gives a new root task its place
    // among the layers only as a transition runs, and none does once the app is up: Netflix was in front in the task list
    // and drawn behind the Space, gone a second after it opened (Mike, 31 December 2026). Android's own order, when it
    // comes, has it in front as well ([keepInFront]).
    private class FilmSlide(val token: Any, val id: Int?, val leash: SurfaceControl, @Volatile var dx: Float)
    private val filmSlide = ConcurrentHashMap<Int, FilmSlide>()

    /** Sign-in questions already tried: one the user takes back to the glasses stays there. */
    private val promptsTried = mutableSetOf<Int>()

    override fun promptToPhone(displayId: Int): String = try {
        val prompt = rootTasks(displayId)
            .flatMap { root -> (field(root, "token")?.let { childTasks(it) }.orEmpty()).ifEmpty { listOf(root) } }
            .firstOrNull { t ->
                fun name(f: String) = (taskField(t, f) as? android.content.ComponentName)?.className
                com.hayeco.flipspaces.core.spatial.AccountPrompt.isOne(name("baseActivity"), name("topActivity")) && taskField(t, "taskId") !in promptsTried
            }
        val id = prompt?.let { taskField(it, "taskId") as? Int }
        if (id == null) "" else {
            promptsTried += id
            // A task inside DeX's Desk isn't a root task, so moveTaskToDisplay can't take it; Android's Recents way can.
            val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0)
            val result = method(taskManager, "startActivityFromRecents") { it.parameterTypes.size == 2 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                .invoke(taskManager, id, options.toBundle())
            Thread.sleep(PROMPT_SETTLE_MS)
            val there = rootTasks(0).any { r -> taskField(r, "taskId") == id || field(r, "token")?.let { childTasks(it) }.orEmpty().any { taskField(it, "taskId") == id } }
            ("${if (there) "moved" else "failed"}: Google's sign-in question, task $id, from display $displayId to the phone's screen " +
                "(startActivityFromRecents returned $result); display $displayId's z order now ${zOrder(displayId)}").also { logI(it) }
        }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    override fun filmSlides(displayId: Int, packageName: String, on: Boolean): String = try {
        if (on) slideDrawn(displayId, packageName, 0f) else dropSlide(displayId)
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    /**
     * [token]'s windows over the Space whichever has the focus. A click on one of the Space's windows brought the Space's
     * whole task in front, and the film's window was gone behind it (Mike, 30 December 2026: "netflix closed").
     */
    private fun keepInFront(wct: Any, token: Any) {
        runCatching {
            method(wct, "setAlwaysOnTop") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }.invoke(wct, token, true)
        }.onFailure { logW("film window: this Android can't keep it in front: ${describe(it)}") }
    }

    /**
     * [token]'s task no longer kept in front, before it moves to another root task. Android moves the task but leaves its
     * layer behind while it is (Task.reparentSurfaceControl returns early when isAlwaysOnTop): Netflix was in our root task
     * and drawn in DeX's Desk, so Head scroll moved the windows and not the film (Mike, 31 December 2026).
     */
    private fun letItMove(token: Any) {
        runCatching {
            val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
            method(wct, "setAlwaysOnTop") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }.invoke(wct, token, false)
            method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        }.onFailure { logW("film window: its layer may stay behind as it moves: ${describe(it)}") }
    }

    /** Where the film's layer is when it is not in the root task that slides, from SurfaceFlinger; null when it is, or can't be told. */
    private fun layerElsewhere(displayId: Int, pkg: String): String? {
        val slide = filmSlide[displayId]?.id ?: return null
        val id = leafTask(displayId, pkg)?.let { taskField(it, "taskId") as? Int } ?: return null
        val above = runCatching { SurfaceFlingerLayers.taskAbove(dumpsys("SurfaceFlinger"), id) }.getOrNull() ?: return null
        return if (above == slide) null else "its layer is in ${if (above == SurfaceFlingerLayers.NO_TASK) "no task" else "task $above"}, not $slide"
    }

    /**
     * [makeSlide], and the picture looked at. Android said Netflix's task was in it and in front while the task's layer had
     * stayed where it was, behind the Space, so nothing was seen (Mike, 30 December 2026: "it immediately disappeared"). The
     * task had just opened, and a transition still running may put its layer back. Then it is taken out and tried again.
     */
    private fun slideDrawn(displayId: Int, pkg: String, dx: Float): String {
        Thread.sleep(SLIDE_SETTLE_MS)
        val tries = ArrayList<String>()
        repeat(SLIDE_TRIES) {
            val made = makeSlide(displayId, pkg, dx)
            var elsewhere: String? = null
            if (!made.startsWith("failed")) {
                Thread.sleep(SLIDE_SETTLE_MS)
                elsewhere = layerElsewhere(displayId, pkg)
                if (elsewhere == null && !notDrawn(displayId, pkg)) return made + othersBehind(displayId) + if (tries.isEmpty()) "" else "; tries: ${tries.joinToString()}"
            }
            tries += if (made.startsWith("failed")) made else "in it, but ${elsewhere ?: "not drawn"}; ${dropSlide(displayId)}"
            logW("film window slides, try ${tries.size}: ${tries.last()}")
            Thread.sleep(SLIDE_SETTLE_MS * tries.size)
        }
        // On its own again, it is kept over the Space itself.
        leafTask(displayId, pkg)?.let { field(it, "token") }?.let { token ->
            runCatching {
                val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                keepInFront(wct, token)
                method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
            }
        }
        return "failed: ${tries.joinToString()}; the film is ${if (notDrawn(displayId, pkg)) "not drawn" else "drawn"} on its own"
    }

    /**
     * What stands between the Space and the film goes behind the Space. DeX opens the film in its Desk and brings the whole
     * Desk forward for it, with any window left there: a Google sign-in question from an hour before came up over Steady
     * mode's windows and stayed (Mike, 31 December 2026). Its task stays open, and its notification on the phone.
     */
    private fun othersBehind(displayId: Int): String = runCatching {
        val space = holders[displayId] ?: return ""
        val film = filmSlide[displayId]?.token ?: return ""
        val spaceId = rootTaskInfo(space)?.let { taskField(it, "taskId") } ?: return ""
        val front = rootTaskInfos(displayId).orEmpty().filterNotNull()
        if (front.none { taskField(it, "taskId") == spaceId }) return ""
        val over = front.takeWhile { taskField(it, "taskId") != spaceId }
            .filter { taskField(it, "taskId") != filmSlide[displayId]?.id && taskField(it, "isVisible") as? Boolean != false }
        if (over.isEmpty()) return ""
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        val reorder = method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
        reorder.invoke(wct, space, true)
        reorder.invoke(wct, film, true)
        keepInFront(wct, film)
        method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        filmSlide[displayId]?.leash?.takeIf { it.isValid }?.let { SurfaceControl.Transaction().setLayer(it, FILM_LAYER).apply() }
        "; root task ${over.joinToString { "${taskField(it, "taskId")}" }} was over the Space and went behind it, z order now ${zOrder(displayId)}".also { logI("film window$it") }
    }.getOrElse { "; windows over the Space not put behind it: ${describe(it)}".also { why -> logW("film window$why") } }

    /** True only when the film's window is within the display and SurfaceFlinger composes nothing of it, seen twice. */
    private fun notDrawn(displayId: Int, pkg: String): Boolean {
        val leaf = leafTask(displayId, pkg) ?: return false
        val at = BOUNDS_NUMBERS.findAll(boundsOf(leaf).orEmpty()).map { it.value.toInt() }.toList()
        val width = displaySize(displayId)?.first ?: return false
        val dx = filmSlide[displayId]?.dx ?: 0f
        if (at.size == 4 && (at[0] + dx > width - 32 || at[2] + dx < 32)) return false
        repeat(2) {
            if (runCatching { SurfaceFlingerLayers.composes(dumpsys("SurfaceFlinger"), pkg) }.getOrNull() != false) return false
            Thread.sleep(250)
        }
        return true
    }

    /** The film, in its place for Android, is drawn too; else what came of putting that right. Empty when all is well. */
    private fun mendSlide(displayId: Int, pkg: String): String {
        val slide = filmSlide[displayId] ?: return ""
        val elsewhere = layerElsewhere(displayId, pkg)
        if (elsewhere == null && !notDrawn(displayId, pkg)) return othersBehind(displayId)
        val dropped = dropSlide(displayId)
        val again = slideDrawn(displayId, pkg, slide.dx)
        return "; ${elsewhere ?: "it was not drawn"} ($dropped), " + (if (again.startsWith("failed")) "${com.hayeco.flipspaces.core.spatial.FilmBeside.SLIDE_LOST}: " else "slides again: ") + again
    }

    private val BOUNDS_NUMBERS = Regex("-?\\d+")

    private fun makeSlide(displayId: Int, pkg: String, dx: Float): String {
        if (taskApi != TaskApi.CREATE_TASK) return "failed: this Android gives no layer to slide"
        val leaf = leafTask(displayId, pkg) ?: return "failed: no task of $pkg on display $displayId"
        val id = taskField(leaf, "taskId") as Int
        val root = taskById(displayId, id)?.second
        filmSlide[displayId]?.let { if (root != null && field(root, "token") == it.token) return "ready already" else dropSlide(displayId) }
        // DeX can take a fresh app back into its Desk after it was placed: it is moved from there just the same.
        val from = root?.let { " (from root task ${taskField(it, "taskId")})" }.orEmpty()
        val token = field(leaf, "token") ?: return "failed: its task has no token"
        val was = boundsOf(leaf)
        val size = displaySize(displayId) ?: return "failed: display $displayId has no size"
        val info = method(taskOrganizer, "createTask") { it.parameterTypes.size == 1 }.invoke(taskOrganizer, taskCreationParams(displayId, WINDOWING_MODE_MULTI_WINDOW))
            ?: return "failed: createTask returned nothing"
        val task = info.javaClass.getMethod("getTaskInfo").invoke(info) ?: return "failed: the new task has no info"
        val holder = field(task, "token") ?: return "failed: the new task has no token"
        val leash = runCatching { info.javaClass.getMethod("getLeash").invoke(info) as? SurfaceControl }.getOrNull()
        if (leash == null) {
            deleteRootTask(holder)
            return "failed: the new task has no layer"
        }
        val slide = FilmSlide(holder, taskField(task, "taskId") as? Int, leash, dx)
        slide.id?.let { created += it }
        filmSlide[displayId] = slide
        letItMove(token)
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        // One line short of the display: a root task as large as it would count as covering the Space, which would then stop.
        method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }
            .invoke(wct, holder, android.graphics.Rect(0, 0, size.first, size.second - 1))
        method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }.invoke(wct, token, holder, true)
        val at = BOUNDS_NUMBERS.findAll(was.orEmpty()).map { it.value.toInt() }.toList()
        if (root != null && at.size == 4) {
            method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }.invoke(wct, token, WINDOWING_MODE_MULTI_WINDOW)
            method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }
                .invoke(wct, token, android.graphics.Rect(at[0], at[1], at[2], at[3]))
        }
        method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }.invoke(wct, holder, true)
        keepInFront(wct, holder)
        SurfaceControl.Transaction().setPosition(leash, dx, 0f).setLayer(leash, FILM_LAYER).setVisibility(leash, true).setAlpha(leash, 1f).apply()
        method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        val until = SystemClock.uptimeMillis() + HOLD_WAIT_MS
        while (childTasks(holder).none { taskField(it, "taskId") == id } && SystemClock.uptimeMillis() < until) Thread.sleep(40)
        SurfaceControl.Transaction().setLayer(leash, FILM_LAYER).apply()
        Thread.sleep(200)
        val now = childTasks(holder).firstOrNull { taskField(it, "taskId") == id }
        val space = holders[displayId]?.let { rootTaskInfo(it) }
        val why = when {
            now == null -> "task $id did not move into it"
            boundsOf(now) != was -> "task $id is now ${placeOf(now)}, it was at $was"
            taskField(now, "isVisible") as? Boolean == false -> "task $id is hidden in it"
            space != null && taskField(space, "isVisible") as? Boolean == false -> "it hides the Space"
            else -> null
        }
        if (why != null) return "failed: $why" + dropSlide(displayId).let { "; $it" }
        val drawn = runCatching { SurfaceFlingerLayers.rows(dumpsys("SurfaceFlinger"), pkg) }.getOrDefault(emptyList()).joinToString(" / ")
        return "$pkg's task $id$from at $was slides in root task ${slide.id}; z order ${zOrder(displayId)}; drawn: $drawn".also { logI(it) }
    }

    /** The film's task out of [makeSlide]'s root task, over the Space on its own again, and that root task gone. */
    private fun dropSlide(displayId: Int): String {
        val slide = filmSlide.remove(displayId) ?: return "nothing slides"
        val left = runCatching {
            val inside = childTasks(slide.token).mapNotNull { field(it, "token") }
            if (inside.isNotEmpty()) {
                val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                inside.forEach { t -> method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }.invoke(wct, t, null, true) }
                method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
                val until = SystemClock.uptimeMillis() + HOLD_WAIT_MS
                while (childTasks(slide.token).isNotEmpty() && SystemClock.uptimeMillis() < until) Thread.sleep(40)
            }
            childTasks(slide.token).size
        }.getOrDefault(0)
        // Never deleted with the app still in it: that would end the app.
        if (left > 0) return "failed: the app is still in root task ${slide.id}, which stays".also { filmSlide[displayId] = slide; logW(it) }
        val gone = runCatching { deleteRootTask(slide.token) }.getOrDefault(false)
        if (gone) slide.id?.let { created -= it }
        runCatching {
            if (slide.leash.isValid) SurfaceControl.Transaction().reparent(slide.leash, null).apply()
            slide.leash.release()
        }
        return "root task ${slide.id} ${if (gone) "deleted" else "not deleted by Android"}".also { logI("film window no longer slides: $it") }
    }

    override fun slideFilm(displayId: Int, dx: Float) {
        guard(Unit) {
            val slide = filmSlide[displayId] ?: return@guard
            if (dx.isFinite()) slide.dx = dx
            val leash = slide.leash
            if (leash.isValid && dx.isFinite()) SurfaceControl.Transaction().setPosition(leash, dx, 0f).setLayer(leash, FILM_LAYER).apply()
        }
    }

    /** Tasks [filmWindow] gave bounds of their own; [fullScreenApp] takes them off again. */
    private val filmTasks: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** [pkg]'s own task on [displayId]: a child of another root task (DeX's Desk) before a root task itself. */
    private fun leafTask(displayId: Int, pkg: String): Any? {
        val roots = rootTasks(displayId)
        for (r in roots) {
            val children = field(r, "token")?.let { t -> runCatching { childTasks(t) }.getOrDefault(emptyList()) }.orEmpty()
            children.firstOrNull { taskField(it, "taskId") != taskField(r, "taskId") && startedBy(it, pkg) }?.let { return it }
            if (children.isEmpty() && startedBy(r, pkg)) return r
        }
        return null
    }

    /** Task [id] on [displayId] as it is now, and the root task it is in when it is not one itself. */
    private fun taskById(displayId: Int, id: Int): Pair<Any, Any?>? {
        for (r in rootTasks(displayId)) {
            if (taskField(r, "taskId") == id) return r to null
            val children = field(r, "token")?.let { t -> runCatching { childTasks(t) }.getOrDefault(emptyList()) }.orEmpty()
            children.firstOrNull { taskField(it, "taskId") == id }?.let { return it to r }
        }
        return null
    }

    private fun boundsOf(info: Any): String? =
        com.hayeco.flipspaces.core.spatial.FilmBeside.boundsIn((field(info, "configuration") as? android.content.res.Configuration)?.toString())

    private fun placeOf(info: Any): String = "${modeName(windowingMode(info))} at ${boundsOf(info) ?: "unknown"}"

    private fun placed(info: Any, want: android.graphics.Rect): Boolean = boundsOf(info) == "${want.left}, ${want.top} - ${want.right}, ${want.bottom}"

    override fun filmWindow(displayId: Int, packageName: String, activityName: String, bounds: IntArray, start: Boolean): String = try {
        if (start) {
            val process = ProcessBuilder(PanelDisplays.fullScreenCommand(displayId, packageName, activityName, WINDOWING_MODE_MULTI_WINDOW)).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroy()
                error("am start did not finish in 10 seconds")
            }
            ShellLaunch.failureIn(process.exitValue(), output)?.message?.let { error(it) }
        }
        // The app's own task, not the root it is in: DeX starts apps inside its Desk, whose task names the app as its top
        // one, and Mike's Netflix was cut off because only the Desk was moved (30 December 2026).
        var found: Any? = null
        val until = SystemClock.uptimeMillis() + if (start) 4_000L else 0L
        while (true) {
            found = leafTask(displayId, packageName)
            if (found != null || SystemClock.uptimeMillis() >= until) break
            Thread.sleep(40)
        }
        val leaf = found ?: error("no task of $packageName on display $displayId (z order ${zOrder(displayId)})")
        val id = taskField(leaf, "taskId") as Int
        val want = android.graphics.Rect(bounds[0], bounds[1], bounds[2], bounds[3])
        // Only looked at again, and already in its place and shown: left alone.
        if (!start && placed(leaf, want) && taskField(leaf, "isVisible") as? Boolean != false) return "$packageName's task $id is in its place (${placeOf(leaf)})" + mendSlide(displayId, packageName)
        val before = "${zOrder(displayId)}; the app's task $id ${placeOf(leaf)}"
        val tries = ArrayList<String>()
        /** Moves the task there; [inDesk]: left in DeX's Desk as one of its windows, else out of it, over the Space. */
        fun place(inDesk: Boolean): Boolean {
            val now = taskById(displayId, id) ?: error("task $id is gone")
            val (task, root) = now
            val token = field(task, "token") ?: error("its task has no token")
            val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
            val slide = filmSlide[displayId]?.token?.takeIf { root != null && it == field(root, "token") }
            if (root != null && !inDesk && slide == null) letItMove(token)
            if (root != null && !inDesk && slide == null) {
                method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }.invoke(wct, token, null, true)
            }
            method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }
                .invoke(wct, token, if (inDesk) DesktopFullscreen.WINDOWING_MODE_FREEFORM else WINDOWING_MODE_MULTI_WINDOW)
            val reorder = method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
            holders[displayId]?.let { reorder.invoke(wct, it, true) }
            if (root != null && inDesk) reorder.invoke(wct, field(root, "token") ?: error("the Desk has no token"), true)
            slide?.let { reorder.invoke(wct, it, true) }
            if (!inDesk) keepInFront(wct, slide ?: token)
            reorder.invoke(wct, token, true)
            method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
            // Android's own call for a window's size, which tells the desktop shell too: the shell places what is drawn, and
            // bounds set in the transaction alone could leave the picture where it was.
            val sized = runCatching {
                method(taskManager, "resizeTask") { it.parameterTypes.size == 3 && it.parameterTypes[1] == android.graphics.Rect::class.java }.invoke(taskManager, id, want, 0)
            }.exceptionOrNull()
            Thread.sleep(150)
            val at = taskById(displayId, id)?.first
            if (at == null || !placed(at, want)) {
                tries += "resizeTask gave ${at?.let(::placeOf) ?: "no task"}" + (sized?.let { " (${describe(it)})" }.orEmpty())
                val again = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                method(again, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }.invoke(again, token, want)
                method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, again)
            }
            // Looked at more than once: DeX puts a window where it remembers it a moment after it opens.
            for (wait in FILM_SETTLE_MS) {
                Thread.sleep(wait)
                val seen = taskById(displayId, id) ?: error("task $id went as it was placed")
                if (!placed(seen.first, want)) {
                    tries += "${if (inDesk) "in the Desk" else "on its own"}: ${placeOf(seen.first)} after $wait ms"
                    return false
                }
            }
            return true
        }
        val ok = place(inDesk = false) || run { dropSlide(displayId); place(inDesk = false) } || place(inDesk = true) || place(inDesk = true)
        val end = taskById(displayId, id)
        val root = end?.second?.let { " in root task ${taskField(it, "taskId")} ${placeOf(it)}" }.orEmpty()
        if (ok) filmTasks += id
        logI("film window, what is drawn: " + runCatching { SurfaceFlingerLayers.rows(dumpsys("SurfaceFlinger"), packageName) }.getOrDefault(emptyList()).joinToString(" / ").ifEmpty { "no layer of $packageName listed" })
        ((if (ok) "" else "failed: ") + "$packageName's task $id on display $displayId is ${end?.first?.let(::placeOf) ?: "gone"}$root, wanted ${want.toShortString()}" +
            (if (tries.isEmpty()) "" else "; tries: ${tries.joinToString()}") + "; it was $before, now ${zOrder(displayId)}" + (if (ok) mendSlide(displayId, packageName) else "")).also { logI(it) }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    override fun injectTouch(displayId: Int, action: Int, x: Float, y: Float, downTime: Long): String? =
        injectMotion(displayId, action, floatArrayOf(x), floatArrayOf(y), InputDevice.SOURCE_TOUCHSCREEN, 0f, 0f, downTime)

    override fun injectMotion(
        displayId: Int,
        action: Int,
        xs: FloatArray,
        ys: FloatArray,
        source: Int,
        vScroll: Float,
        hScroll: Float,
        downTime: Long,
    ): String? = guardText {
        val n = minOf(xs.size, ys.size)
        if (n == 0) return@guardText "No pointers"
        val now = SystemClock.uptimeMillis()
        val mouse = source == InputDevice.SOURCE_MOUSE
        val props = Array(n) { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = if (mouse) MotionEvent.TOOL_TYPE_MOUSE else MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(n) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = if (mouse) 0f else 1f
                size = 1f
                if (mouse) {
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
                    setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
                }
            }
        }
        val event = MotionEvent.obtain(if (downTime > 0) downTime else now, now, action, n, props, coords, 0, 0, 1f, 1f, 0, 0, source, 0)
        try {
            inject(event, displayId, "motion ${MotionEvent.actionToString(action)}")
        } finally {
            event.recycle()
        }
    }

    override fun injectKey(displayId: Int, action: Int, keyCode: Int, metaState: Int, repeat: Int, downTime: Long): String? = guardText {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(
            if (downTime > 0) downTime else now, now, action, keyCode, repeat, metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
        )
        inject(event, displayId, "key ${KeyEvent.keyCodeToString(keyCode)}")
    }

    /** Sets the event's display (hidden, by reflection) and injects it as the shell. */
    private fun inject(event: InputEvent, displayId: Int, what: String): String? {
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, displayId)
        val inject = method(inputManager, "injectInputEvent") { it.parameterTypes.size == 2 && it.parameterTypes[0] == InputEvent::class.java }
        val ok = inject.invoke(inputManager, event, INJECT_ASYNC) as Boolean
        return if (ok) null else "InputManager refused the $what on display $displayId"
    }

    /**
     * Top focus for the display: IActivityTaskManager.focusTopTask moves its top task, and with
     * it the display (a display with its own focus may take top focus), to the front, so key
     * events and the IME follow. Shell holds MANAGE_ACTIVITY_TASKS for it.
     */
    override fun focusDisplay(displayId: Int): String? = guardText {
        runCatching {
            val top = taskManager.javaClass.methods.firstOrNull { it.name == "focusTopTask" && it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
            if (top != null) {
                top.invoke(taskManager, displayId)
            } else {
                // 1.1.1: Android 11 has no focusTopTask: setFocusedTask on the top task of the display's top stack.
                val stack = rootTaskInfos(displayId)?.firstOrNull() ?: error("no task on display $displayId")
                val taskId = (field(stack, "taskIds") as? IntArray)?.lastOrNull() ?: taskField(stack, "taskId") as? Int ?: error("no task id on display $displayId")
                method(taskManager, "setFocusedTask") { it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                    .invoke(taskManager, taskId)
            }
        }.fold(onSuccess = { null }, onFailure = { "focus display $displayId: ${describe(it)}" })
    }

    /**
     * 0.4.7: on removal Android moves a display's standard tasks to the phone, but removes a
     * root task created by a task organizer with all its tasks
     * (`TaskDisplayArea.remove`). As the shell (MANAGE_ACTIVITY_TASKS) this creates such a
     * root task on the display (`ITaskOrganizerController.createRootTask`, fullscreen, kept
     * when its organizer goes) and moves the Space's task into it with a
     * WindowContainerTransaction; without [hold] it deletes that root task again.
     */
    /**
     * 1.6.21 (a Galaxy Z Fold 6 on Android 17: Netflix opened full screen but never showed, the Space was never
     * stopped): an app started on the glasses goes into the display's own task area, under the root task the Space is
     * held in. That root task goes to the bottom, so the app shows; [holdSpace] brings it back to the front.
     */
    override fun lowerSpace(displayId: Int): String = try {
        val token = holders[displayId]
        if (token == null) {
            "no held Space on display $displayId: nothing to send down (z order ${zOrder(displayId)})"
        } else {
            val before = zOrder(displayId)
            val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
            method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
                .invoke(wct, token, false)
            method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
            Thread.sleep(50)
            "the Space's root task sent to the bottom of display $displayId: z order was $before, now ${zOrder(displayId)}".also { logI(it) }
        }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    /**
     * 1.6.27 (Crr66's Galaxy S20, Android 13: Netflix full screen kept DeX's white title bar on its home page, which could
     * not be moved, resized or closed): an app started on the glasses as large as the display is still a freeform DeX
     * window, and DeX draws a title bar on any window that is not immersive (Netflix is only while a video plays). Its
     * root task made full screen with a WindowContainerTransaction, as the Space's own is ([clearFreeform]), has none.
     */
    override fun fullScreenApp(displayId: Int, packageName: String): String = try {
        val task = rootTasks(displayId).firstOrNull { r -> startedBy(r, packageName) }
        if (task == null) {
            "no task of $packageName on display $displayId (z order ${zOrder(displayId)})"
        } else {
            val token = field(task, "token") ?: throw IllegalStateException("its task has no token")
            val before = modeName(windowingMode(task))
            val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
            method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }
                .invoke(wct, token, WINDOWING_MODE_FULLSCREEN)
            method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }
                .invoke(wct, token, android.graphics.Rect())
            // Out of a film's window: the app's own task keeps that window's bounds when only the Desk round it is changed.
            leafTask(displayId, packageName)?.takeIf { taskField(it, "taskId") in filmTasks && field(it, "token") != token }?.let { leaf ->
                field(leaf, "token")?.let { t ->
                    method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }.invoke(wct, t, WINDOWING_MODE_FULLSCREEN)
                    method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }.invoke(wct, t, android.graphics.Rect())
                }
            }
            method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
            Thread.sleep(150)
            val after = rootTasks(displayId).firstOrNull { field(it, "taskId") == field(task, "taskId") }?.let { modeName(windowingMode(it)) } ?: "gone"
            "$packageName's task ${field(task, "taskId")} on display $displayId made full screen: it was $before, now $after".also { logI(it) }
        }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    /**
     * 1.6.41 (Crr66, Netflix on a Galaxy S20: "still no way to close the netflix window from within the glasses"):
     * [packageName]'s root tasks on [displayId] removed with IActivityTaskManager.removeTask, as a swipe away in Recent
     * apps does (the shell holds REMOVE_TASKS, as for [removeLeftovers]). Only that package's tasks on that display.
     */
    override fun closeApp(displayId: Int, packageName: String): String = try {
        // 1.6.43: the app's own root tasks, and its tasks inside another root task (DeX's Desk), never that other root.
        // Nor the root task a film's window slides in, which names the app as its top one: the app's own inside it.
        val slide = filmSlide[displayId]
        val ids = rootTasks(displayId).flatMap { r ->
            if (slide != null && field(r, "token") == slide.token) childTasks(slide.token).mapNotNull { taskField(it, "taskId") as? Int } else appTaskIds(r, packageName)
        }.distinct()
        if (ids.isEmpty()) {
            "no task of $packageName on display $displayId to close (z order ${zOrder(displayId)})"
        } else {
            val results = ids.map { id ->
                val ok = runCatching {
                    method(taskManager, "removeTask") { it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                        .invoke(taskManager, id) as? Boolean
                }.getOrElse { return@map "task $id: removeTask failed: ${describe(it)}" }
                "task $id: " + when (ok) {
                    true -> "removed"
                    false -> "Android did not remove it (removeTask returned false)"
                    null -> "removeTask returned nothing"
                }
            }
            Thread.sleep(150)
            val left = rootTasks(displayId).sumOf { r -> appTaskIds(r, packageName).size }
            "$packageName on display $displayId closed: ${results.joinToString()}; $left of its tasks left, z order now ${zOrder(displayId)}".also { logI(it) }
        }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    override fun removeTasks(displayId: Int, taskIds: IntArray): String = try {
        val results = taskIds.distinct().map { id ->
            val ok = runCatching {
                method(taskManager, "removeTask") { it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                    .invoke(taskManager, id) as? Boolean
            }.getOrElse { return@map "task $id: removeTask failed: ${describe(it)}" }
            "task $id: " + when (ok) {
                true -> "removed"
                false -> "Android did not remove it (removeTask returned false)"
                null -> "removeTask returned nothing"
            }
        }
        Thread.sleep(150)
        "tasks ${taskIds.joinToString()} on display $displayId: ${results.joinToString()}; z order now ${zOrder(displayId)}".also { logI(it) }
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    override fun holdSpace(displayId: Int, hold: Boolean, spaceClass: String): String = try {
        if (hold) { heldClass = spaceClass; hold(displayId, spaceClass) } else release(displayId, spaceClass)
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    private fun hold(displayId: Int, spaceClass: String): String {
        val roots = rootTasks(displayId)
        val top = roots.firstOrNull { showsSpace(it, spaceClass) } ?: return "failed: no Space task on display $displayId"
        val topToken = field(top, "token") ?: return "failed: the Space's task has no token"
        val children = childTasks(topToken)
        val mode = windowingMode(top)
        // 0.5.0: a root task with children is a hold only when it is full screen; on DeX it is
        // the freeform Desk, which 0.4.7 took for its own hold (Mike's 0.4.8 log).
        val step = SpaceHold.decide(children.isNotEmpty(), mode, holders[displayId] == topToken)
        if (step == HoldStep.ALREADY_HELD) {
            holders[displayId] = topToken
            (field(top, "taskId") as? Int)?.let { created += it }
            // 0.5.2: asked again to bring the Space forward (instead of a second start): its task
            // to the top. 0.5.6: only when it is not on top already, and its own task loses a
            // freeform mode it kept inside the full screen holder, in the same transaction.
            val leaf = children.firstOrNull { showsSpace(it, spaceClass) }?.takeIf { windowingMode(it) == DesktopFullscreen.WINDOWING_MODE_FREEFORM }
            val reorder = SpaceTasks.needsReorder(topRootTaskId(displayId), field(top, "taskId") as? Int)
            val front = if (!reorder && leaf == null) {
                ", already in front"
            } else {
                runCatching {
                    val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                    leaf?.let { field(it, "token") }?.let { clearFreeform(wct, it) }
                    if (reorder) {
                        method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
                            .invoke(wct, topToken, true)
                    }
                    method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
                }.fold(
                    onSuccess = { (if (reorder) ", brought to the front" else ", already in front") + (if (leaf != null) ", its freeform mode cleared" else "") },
                    onFailure = { ", not brought to the front (${describe(it)})" },
                )
            }
            return "already held in root task ${field(top, "taskId")} (${modeName(mode)})$front${liftAgain(displayId, topToken, spaceClass)}${sweep(displayId, topToken)}"
        }
        // 0.5.2: a holder the Space was taken out of (back into the DeX Desk) is left empty: it goes.
        val stale = holders.remove(displayId)?.takeIf { it != topToken }
        val moving = if (step == HoldStep.MOVE_LEAF) {
            children.firstOrNull { showsSpace(it, spaceClass) } ?: children.firstOrNull()
                ?: return "failed: no Space task inside root task ${field(top, "taskId")}"
        } else {
            top
        }
        val movingToken = field(moving, "token") ?: return "failed: the Space's task has no token"
        // 0.5.7: the DeX Desk the Space came out of, for the way back ([windowSpace]).
        if (step == HoldStep.MOVE_LEAF) desks[displayId] = topToken
        val holderToken: Any
        val holderId: Any?
        var leash: SurfaceControl? = null
        when (taskApi) {
            TaskApi.CREATE_TASK -> {
                // 0.5.1, Android 17: createTask(TaskCreationParams) returns the new task itself.
                val info = try {
                    method(taskOrganizer, "createTask") { it.parameterTypes.size == 1 }.invoke(taskOrganizer, taskCreationParams(displayId))
                } catch (e: Throwable) {
                    return "failed: Android refused createTask for a full screen task on display $displayId: ${describe(e)}"
                } ?: return "failed: createTask returned nothing on display $displayId"
                val task = runCatching { info.javaClass.getMethod("getTaskInfo").invoke(info) }.getOrNull()
                    ?: return "failed: createTask's TaskAppearedInfo has no task info"
                holderToken = field(task, "token") ?: return "failed: the new task has no token"
                holderId = field(task, "taskId")
                leash = runCatching { info.javaClass.getMethod("getLeash").invoke(info) as? SurfaceControl }.getOrNull()
                logI("created full screen task $holderId on display $displayId (${modeName(windowingMode(task))}) with createTask")
            }
            TaskApi.CREATE_ROOT_TASK -> {
                val before = roots.map { field(it, "taskId") }.toSet()
                val create = method(taskOrganizer, "createRootTask") { it.parameterTypes.size >= 3 }
                val args = mutableListOf<Any?>(displayId, WINDOWING_MODE_FULLSCREEN, Binder())
                if (create.parameterTypes.size == 4) args += false // removeWithTaskOrganizer: kept when the organizer goes
                create.invoke(taskOrganizer, *args.toTypedArray())
                val holder = rootTasks(displayId).firstOrNull { field(it, "taskId") !in before }
                    ?: return "failed: the new root task did not show on display $displayId"
                holderToken = field(holder, "token") ?: return "failed: the new root task has no token"
                holderId = field(holder, "taskId")
            }
            TaskApi.NONE -> return "failed: ${TaskHoldApi.line(TaskApi.NONE, organizerMethods(), Build.VERSION.SDK_INT)}"
        }
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }
            .invoke(wct, movingToken, holderToken, true)
        // Out of DeX's freeform Desk (0.5.0), and 0.5.6 also for a Space task that was a freeform
        // root task of its own: no freeform mode or bounds of its own, so it fills the full screen
        // root task and draws in its window as in 0.5.4, not in the Presentation fallback.
        clearFreeform(wct, movingToken)
        // A new root task goes in under the display's home; the Space must stay in front.
        method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
            .invoke(wct, holderToken, true)
        method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        // The move is applied with Android's next transition; an empty root task is not left behind.
        val deadline = SystemClock.uptimeMillis() + HOLD_WAIT_MS
        while (childTasks(holderToken).isEmpty()) {
            if (SystemClock.uptimeMillis() > deadline) {
                deleteRootTask(holderToken)
                return "failed: task ${field(moving, "taskId")} did not move into root task $holderId; that root task was deleted"
            }
            Thread.sleep(50)
        }
        holders[displayId] = holderToken
        (holderId as? Int)?.let { created += it }
        val shown = showLeash(displayId, leash) + toTop(displayId, holderToken, holderId as? Int)
        // 0.5.23: the leash handle createTask gave this process is kept, so the release can let go of it.
        if (leash != null) leashes.put(displayId, leash)?.let { old -> if (old !== leash) runCatching { old.release() } }
        (holderId as? Int)?.let { heldIds[displayId] = it }
        val dropped = stale?.let { old ->
            if (runCatching { childTasks(old).isEmpty() && deleteRootTask(old) }.getOrDefault(false)) "; the empty task it held before was deleted" else ""
        } ?: ""
        val from = if (step == HoldStep.MOVE_LEAF) " out of root task ${field(top, "taskId")} (${modeName(mode)})" else ""
        // 0.5.1: say what the Space's task really is now; the desktop shell may still turn it freeform.
        val now = childTasks(holderToken).firstOrNull()?.let { modeName(windowingMode(it)) } ?: "mode unknown"
        return "task ${field(moving, "taskId")} moved$from into full screen root task $holderId (${taskApi.create}); the Space's task is now $now$shown$dropped${sweep(displayId, holderToken)}" +
            "; ${taskState(holderToken, "full screen task")}"
    }

    /** The displays where [spaceOnScreen] last saw the Space's layer outside its full screen task. */
    private val layerLost = ConcurrentHashMap.newKeySet<Int>()

    /** Where the Space's layer is in [dump] when it is not in the full screen task Android has it in; empty when all is well. */
    private fun spaceElsewhere(displayId: Int, spaceClass: String, dump: String?): String = runCatching {
        val holder = holders[displayId] ?: return ""
        val holderId = rootTasks(displayId).firstOrNull { field(it, "token") == holder }?.let { field(it, "taskId") as? Int }
        val leaf = childTasks(holder).firstOrNull { showsSpace(it, spaceClass) }?.let { field(it, "taskId") as? Int }
        SurfaceFlingerLayers.heldElsewhere(dump, leaf, holderId)
    }.getOrDefault("")

    /**
     * The Space's task out of its full screen task and into it again, when its layer was seen elsewhere. Android's task list
     * has it in the right place, so asking for the same place moves nothing: DeX's opening animation, still running at the
     * hold, had put only the layer back in its hidden Desk as it ended (Mike's Flip 7, 31 December 2026: no picture after
     * Steady mode).
     */
    private fun liftAgain(displayId: Int, holderToken: Any, spaceClass: String): String {
        if (!layerLost.remove(displayId)) return ""
        return runCatching {
            val leaf = childTasks(holderToken).firstOrNull { showsSpace(it, spaceClass) } ?: return "; not lifted again: no Space task in it"
            val id = field(leaf, "taskId")
            val token = field(leaf, "token") ?: return "; not lifted again: its task has no token"
            fun move(parent: Any?) {
                val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
                method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }.invoke(wct, token, parent, true)
                if (parent != null) {
                    clearFreeform(wct, token)
                    method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }.invoke(wct, parent, true)
                }
                method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
                val until = SystemClock.uptimeMillis() + HOLD_WAIT_MS
                while (childTasks(holderToken).any { field(it, "taskId") == id } != (parent != null)) {
                    if (SystemClock.uptimeMillis() > until) error("task $id did not move ${if (parent != null) "in" else "out"}")
                    Thread.sleep(30)
                }
            }
            // Whatever happens on the way out, it goes back in.
            val out = runCatching { move(null) }.exceptionOrNull()
            move(holderToken)
            showLeash(displayId, leashes[displayId])
            if (out != null) "; not lifted again (${describe(out)})" else "; its layer was elsewhere: task $id lifted out and in again"
        }.getOrElse { "; not lifted again (${describe(it)})" }.also { logI("full screen task on display $displayId$it") }
    }

    /** 0.5.7: the DeX Desk root task each display's Space was taken out of. */
    private val desks = ConcurrentHashMap<Int, Any>()

    /**
     * 0.5.23 (`Task=9344(FlipSpaces Space)#16797`, `9351` and `9371` were still in SurfaceFlinger
     * after their tasks were deleted): createTask hands this process a SurfaceControl for the task's leash. While
     * the handle lives, SurfaceFlinger keeps the layer, task or no task, and this service never let go of it.
     */
    private val leashes = ConcurrentHashMap<Int, SurfaceControl>()

    /** 0.5.23: the full screen task id made on each display, for the layer check after its release. */
    private val heldIds = ConcurrentHashMap<Int, Int>()

    /** 0.5.23: lets go of [displayId]'s leash handle (taking its layer off the screen first); what was done, for the reply. */
    private fun dropLeash(displayId: Int): String {
        val leash = leashes.remove(displayId) ?: return ""
        return runCatching {
            if (leash.isValid) SurfaceControl.Transaction().reparent(leash, null).apply()
            leash.release()
        }.fold(onSuccess = { "; its leash let go of" }, onFailure = { "; its leash could not be let go of (${describe(it)})" })
    }

    /**
     * 0.5.23: 5 s after a release, SurfaceFlinger's layer list is read for a `FlipSpaces Space` layer of a task this
     * service made and deleted; any left is logged, so the next test can tell whether letting go of the leash was enough.
     */
    private fun checkLayersLater(displayId: Int, taskIds: Set<Int>) {
        if (taskIds.isEmpty()) return
        // 0.5.24: read at 5 s and, if any is left, again at 15 s; the app holds the service until then.
        Thread({
            var slept = 0L
            for ((i, at) in SpaceTasks.LAYER_CHECKS_MS.withIndex()) {
                Thread.sleep(at - slept)
                slept = at
                val list = runCatching { dumpsys("SurfaceFlinger", "--list") }.getOrNull() ?: return@Thread
                val left = SpaceTasks.leftoverLayers(list, taskIds)
                val last = i == SpaceTasks.LAYER_CHECKS_MS.lastIndex
                logI(SpaceTasks.layerCheckLine(displayId, at, left, taskIds, last))
                if (left.isEmpty()) return@Thread
                if (last) removeLeftovers(displayId, list, left, taskIds)
            }
        }, "panel-layer-check").apply { isDaemon = true; start() }
    }

    /**
     * 0.5.25 (Task 9475 from display 114 and 9482 from 116 were still in SurfaceFlinger 15 s
     * after their release, and at a later dump): the last check's Space layers still left. A task of this
     * service's own that the window manager still has (named `FlipSpaces Space` in `dumpsys activity activities`, and
     * not a holder in use now) is removed, with IActivityTaskManager.removeTask as the shell (REMOVE_TASKS), and the
     * layer list read again [SpaceTasks.AFTER_REMOVAL_MS] later. A task already gone leaves a layer the service holds
     * no handle to: in vc45 both were offscreen (no parent, so composed on no display), as DeX's own Desk layers
     * were; that is said, with the count of those. No other task is ever touched ([SpaceTasks.leftoverPlan]).
     *
     * The other way out, moving the Space's task off the glasses before their display goes, has no
     * hook: Android removes a physical display before any callback, and both vc45 releases came after the removal
     * (`the Space closed after the glasses went`).
     */
    private fun removeLeftovers(displayId: Int, list: String, left: List<String>, taskIds: Set<Int>) {
        val named = runCatching { SpaceTasks.namedIn(dumpsys("activity", "activities")) }.getOrElse {
            logW("display $displayId released: the window manager's tasks could not be read (${describe(it)}), so no leftover Space task is removed")
            return
        }
        val plan = SpaceTasks.leftoverPlan(left, taskIds, named, inUse = heldIds.values.toSet())
        val removed = LinkedHashMap<Int, String>()
        for (id in plan.remove) {
            removed[id] = runCatching {
                val ok = method(taskManager, "removeTask") { it.parameterTypes.size == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                    .invoke(taskManager, id) as? Boolean
                created -= id
                when (ok) {
                    true -> "removed (removeTask returned true)"
                    false -> "Android did not remove it (removeTask returned false)"
                    null -> "removeTask returned nothing"
                }
            }.getOrElse { "removeTask failed: ${describe(it)}" }
        }
        logI(SpaceTasks.leftoverLine(displayId, plan, removed, left, SpaceTasks.otherOffscreenTaskLayers(list)))
        if (plan.remove.isEmpty()) return
        Thread.sleep(SpaceTasks.AFTER_REMOVAL_MS)
        val again = runCatching { dumpsys("SurfaceFlinger", "--list") }.getOrNull() ?: return
        logI(SpaceTasks.afterRemovalLine(displayId, plan.remove, SpaceTasks.leftoverLayers(again, plan.remove.toSet()), SpaceTasks.AFTER_REMOVAL_MS))
    }

    /**
     * 0.5.19 (the held task was never seen; DeX's SecondaryLauncher composed
     * instead): the root tasks' z order right after the hold, top first, and when the Space's full
     * screen task is not on top, the top of the display: reordered to the top again and the DeX Desk
     * and DeX's own launcher tasks sent to the bottom, in one transaction, then the order again.
     */
    private fun toTop(displayId: Int, holderToken: Any, holderId: Int?): String = runCatching {
        val before = zOrder(displayId)
        val top = topRootTaskId(displayId)
        if (holderId == null || top == holderId) return@runCatching "; z order top first: $before"
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        val reorder = method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
        // Everything above the Space down, then the Space up.
        for (r in rootTasks(displayId)) {
            val token = field(r, "token") ?: continue
            if (token == holderToken) continue
            if (field(r, "isVisible") as? Boolean == false) continue
            reorder.invoke(wct, token, false)
        }
        reorder.invoke(wct, holderToken, true)
        method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        Thread.sleep(50)
        val after = zOrder(displayId)
        logI("Space task $holderId was under task $top on display $displayId ($before): the others sent down, the Space to the top ($after)")
        "; z order was $before, the Space was not on top: sent to the top, now $after"
    }.getOrElse { "; z order check failed (${describe(it)})" }

    /** 0.5.19: the display's root tasks top first: id, mode, top activity, hidden ones marked. */
    private fun zOrder(displayId: Int): String = runCatching {
        val infos = rootTaskInfos(displayId) ?: return@runCatching "unknown"
        infos.filterNotNull().take(5).joinToString(" > ") { r ->
            val name = listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (field(r, it) as? android.content.ComponentName)?.shortClassName } ?: "empty"
            "${taskField(r, "taskId")} ${modeName(windowingMode(r))} $name" + if (taskField(r, "isVisible") as? Boolean == false) " hidden" else ""
        }.ifEmpty { "none" }
    }.getOrElse { "unknown (${describe(it)})" }

    /**
     * 0.5.7: shows the new task's own surface (its leash, from createTask's TaskAppearedInfo) at
     * full alpha. The desktop shell organizes every task on a DeX display and sets its leash's
     * visibility in its transitions; a task the shell did not create may be left hidden, which
     * the window manager still counts as visible. Returns what was done for the reply.
     */
    private fun showLeash(displayId: Int, leash: SurfaceControl?): String {
        if (leash == null) return "; no leash to show (${taskApi.create} gave none)"
        return runCatching {
            SurfaceControl.Transaction().setVisibility(leash, true).setAlpha(leash, 1f).apply()
        }.fold(
            onSuccess = { "; its leash shown at alpha 1" },
            onFailure = { "; its leash could not be shown (${describe(it)})" },
        ).also { logI("full screen task on display $displayId$it") }
    }

    /** 0.5.7: what the window manager says of a task, for the log: id, mode, visible, display area. */
    private fun taskState(token: Any, what: String): String = runCatching {
        val info = rootTaskInfo(token) ?: return@runCatching "$what: no task info"
        val parts = listOfNotNull(
            "task ${field(info, "taskId")}",
            modeName(windowingMode(info)),
            (field(info, "isVisible") as? Boolean)?.let { "visible $it" },
            (field(info, "isVisibleRequested") as? Boolean)?.let { "visible requested $it" },
            (field(info, "displayAreaFeatureId") as? Int)?.let { "display area feature $it" },
        )
        "$what ${parts.joinToString(", ")}"
    }.getOrElse { "$what: ${describe(it)}" }

    private fun rootTaskInfo(token: Any): Any? {
        val displayId = holders.entries.firstOrNull { it.value == token }?.key
        val displays = listOfNotNull(displayId) + holders.keys
        for (d in displays.distinct()) rootTasks(d).firstOrNull { field(it, "token") == token }?.let { return it }
        return null
    }

    /**
     * 0.5.7: SurfaceFlinger's own answer to "is the Space on the glasses": its HWC layer table for
     * the display's physical id ([SurfaceFlingerLayers.check]), then the root tasks and the task
     * layers it lists for them, so the log shows what hid it if it is not composed.
     */
    override fun spaceOnScreen(displayId: Int, spaceClass: String): String = try {
        val dump = runCatching { dumpsys("SurfaceFlinger") }.getOrNull()
        val physical = SurfaceFlingerLayers.physicalIdIn(describeDisplay(displayId))
        val pkg = spaceClass.substringBeforeLast(".spatial.").ifEmpty { spaceClass.substringBeforeLast('.') }
        val activity = spaceClass.substringAfterLast('.')
        val sf = SurfaceFlingerLayers.check(dump, pkg, activity, physical)
        // 0.5.10: One UI 8's dump can have no layer table; the window manager answers then, and
        // only positive evidence ever says "not seen" (SpaceVisibility).
        val windows = if (sf is OnScreen.Unknown) WindowDump.parse(runCatching { dumpsys("window", "windows") }.getOrNull()) else emptyList()
        val answer = SpaceVisibility.judge(sf, windows, displayId, pkg, activity)
        val roots = runCatching { rootTasks(displayId) }.getOrDefault(emptyList())
        val ids = roots.mapNotNull { field(it, "taskId") as? Int }
        val tasks = roots.take(4).joinToString { r ->
            val name = listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (field(r, it) as? android.content.ComponentName)?.shortClassName } ?: "empty"
            "${field(r, "taskId")} ${modeName(windowingMode(r))} $name" + ((field(r, "isVisible") as? Boolean)?.let { if (it) " visible" else " hidden" } ?: "")
        }
        val layers = SurfaceFlingerLayers.taskLines(dump, ids.take(3), perTask = 1)
        // 0.5.9: whether DeX's taskbar, title bar or border is composed there too (DeX full screen check).
        // 0.5.10: "unknown" when nothing could tell; 0.5.9 said "none" for a dump with no table.
        val tables = dump?.let { SurfaceFlingerLayers.composedLayers(it) }.orEmpty()
        val composed = if (tables.isEmpty()) null else physical?.let { tables[it] } ?: tables.values.flatten()
        val chrome = composed?.let { DexChrome.of(it).line() }
            ?: SpaceVisibility.chrome(windows, displayId, pkg, activity)?.let { "${it.line()} (window manager)" }
            ?: DexChrome.UNKNOWN
        val elsewhere = spaceElsewhere(displayId, spaceClass, dump)
        if (OnScreen.layerLost(answer.line + elsewhere)) layerLost += displayId else layerLost -= displayId
        answer.line + elsewhere + DexChrome.REPLY_PREFIX + chrome + "; physical display ${physical ?: "unknown"}; root tasks top first: ${tasks.ifEmpty { "none" }}" +
            if (layers.isEmpty()) "" else "; task layers: ${layers.joinToString(" / ")}"
    } catch (e: Throwable) {
        "unknown: ${describe(e)}".also { error = it }
    }

    /**
     * 0.5.19: the Space's SurfaceView layer by its full name from
     * `dumpsys SurfaceFlinger --list`, then its `--latency` table, as SurfaceFlinger keeps it (the
     * last 128 frames). Runs off the render thread, in the shell's process.
     */
    override fun presentTimes(spaceClass: String): String = try {
        val pkg = spaceClass.substringBeforeLast(".spatial.").ifEmpty { spaceClass.substringBeforeLast('.') }
        val activity = spaceClass.substringAfterLast('.')
        val list = dumpsys("SurfaceFlinger", "--list")
        val line = list.lines().map { it.trim() }.lastOrNull { it.contains("SurfaceView[") && it.contains("(BLAST)") && SurfaceFlingerLayers.isSpace(it, pkg, activity) }
            ?: return "unknown: no SurfaceView layer of the Space in dumpsys SurfaceFlinger --list"
        // 0.5.20: this Android prints `RequestedLayerState{<name> parentId=N}`;
        // `--latency` wants the bare name (the whole line gave only the period line, 0 of 43 tables).
        val layer = SurfaceFlingerLayers.latencyName(line)
        "layer $layer\n" + dumpsys("SurfaceFlinger", "--latency", layer)
    } catch (e: Throwable) {
        "unknown: ${describe(e)}"
    }

    /** Test build neckband4 (#273): see IPanelHost.neckbandProbe and NeckbandProbe. Runs in the shell's process. */
    override fun neckbandProbe(): String = try {
        val probe = com.hayeco.flipspaces.core.spatial.NeckbandProbe
        val sf = runCatching { dumpsys("SurfaceFlinger") }.getOrNull()
        probe.report(
            listOf(
                "dumpsys display" to probe.displayLines(runCatching { dumpsys("display") }.getOrNull()),
                "SurfaceFlinger display ids" to runCatching { dumpsys("SurfaceFlinger", "--display-id") }.getOrNull()
                    .orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(com.hayeco.flipspaces.core.spatial.NeckbandProbe.MAX_LINES),
                "composed on each physical display" to probe.composedLines(sf?.let { SurfaceFlingerLayers.composedLayers(it) }.orEmpty()),
                "dumpsys usb (VITURE)" to probe.usbLines(runCatching { dumpsys("usb") }.getOrNull()),
                "running VITURE processes" to probe.vitureLines(runCatching { command("ps", "-A", "-o", "PID,USER,NAME") }.getOrNull()),
                "VITURE packages" to probe.vitureLines(runCatching { command("pm", "list", "packages") }.getOrNull()),
            ),
        )
    } catch (e: Throwable) {
        "unknown: ${describe(e)}"
    }

    /** Test build neckband5 (#273): see IPanelHost.processOf. Runs in the shell's process. */
    override fun processOf(pid: Int): String = try {
        com.hayeco.flipspaces.core.spatial.NeckbandProbe.processLine(command("ps", "-A", "-o", "PID,PPID,USER,NAME"), pid)
            ?: "unknown: no process $pid now"
    } catch (e: Throwable) {
        "unknown: ${describe(e)}"
    }

    private fun command(vararg args: String): String {
        val process = ProcessBuilder(args.toList()).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor(5, TimeUnit.SECONDS)
        return text
    }

    /** 0.5.19: the first exit record of [packageName] (`dumpsys activity exit-info`), trimmed. */
    override fun appShape(displayId: Int): String = try {
        val text = dumpsys("activity", "activities")
        val start = text.indexOf("Display #$displayId ")
        if (start < 0) {
            "unknown: display $displayId is not in dumpsys activity activities"
        } else {
            val next = text.indexOf("\nDisplay #", start + 1)
            val section = text.substring(start, if (next < 0) text.length else next)
            // 0.5.22: the display's ignore settings and the top app's target SDK, as header lines.
            val pkg = com.hayeco.flipspaces.core.spatial.AppShape.parse(section, displayId)?.packageName
            val target = pkg?.let { p ->
                targets[p] ?: runCatching { com.hayeco.flipspaces.core.spatial.AppTarget.parsePackageDump(dumpsys("package", p)) }.getOrNull()?.also { targets[p] = it }
            }
            buildString {
                append(com.hayeco.flipspaces.core.spatial.PanelDisplayCompat.header(displayCompat(displayId))).append('\n')
                if (pkg != null) append(com.hayeco.flipspaces.core.spatial.AppTarget.header(pkg, target)).append('\n')
                append(section)
            }
        }
    } catch (e: Throwable) {
        "unknown: ${describe(e)}"
    }

    override fun exitReason(packageName: String): String = try {
        val text = dumpsys("activity", "exit-info", packageName)
        com.hayeco.flipspaces.core.spatial.AppExit.parse(text)?.line() ?: "unknown: no exit record for $packageName"
    } catch (e: Throwable) {
        "unknown: ${describe(e)}"
    }

    /**
     * 0.5.7: the way back from a full screen task the glasses do not show: the Space's task goes
     * back into the DeX Desk it was taken out of (else to the display, as a root task), freeform
     * at the display's size, on top; then the empty full screen task is deleted. That is where DeX
     * itself puts the Space when Pocket XR is opened again, the state Mike sees.
     */
    override fun windowSpace(displayId: Int, spaceClass: String): String = try {
        toWindow(displayId, spaceClass)
    } catch (e: Throwable) {
        "failed: ${describe(e)}".also { error = it; logW(it) }
    }

    private fun toWindow(displayId: Int, spaceClass: String): String {
        val roots = rootTasks(displayId)
        val holder = holders[displayId]
            ?: roots.firstOrNull { showsSpace(it, spaceClass) && windowingMode(it) == WINDOWING_MODE_FULLSCREEN }?.let { field(it, "token") }
            ?: return "failed: the Space is not in a full screen task on display $displayId"
        val holderId = roots.firstOrNull { field(it, "token") == holder }?.let { field(it, "taskId") }
        val space = childTasks(holder).let { c -> c.firstOrNull { showsSpace(it, spaceClass) } ?: c.firstOrNull() }
            ?: return "failed: full screen task $holderId holds no task"
        val spaceToken = field(space, "token") ?: return "failed: the Space's task has no token"
        val desk = desks[displayId]?.takeIf { d -> roots.any { field(it, "token") == d } }
        val deskId = desk?.let { d -> roots.firstOrNull { field(it, "token") == d }?.let { field(it, "taskId") } }
        val size = displaySize(displayId)
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        // A null parent puts a task straight on the display as a root task of its own.
        method(wct, "reparent") { it.parameterTypes.size == 3 && it.parameterTypes[2] == Boolean::class.javaPrimitiveType }
            .invoke(wct, spaceToken, desk, true)
        method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }
            .invoke(wct, spaceToken, DesktopFullscreen.WINDOWING_MODE_FREEFORM)
        size?.let { (w, h) ->
            runCatching {
                method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }
                    .invoke(wct, spaceToken, android.graphics.Rect(0, 0, w, h))
            }
        }
        if (desk != null) {
            method(wct, "reorder") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Boolean::class.javaPrimitiveType }
                .invoke(wct, desk, true)
        }
        method(windowOrganizer, "applyTransaction") { it.parameterTypes.size == 1 }.invoke(windowOrganizer, wct)
        val deadline = SystemClock.uptimeMillis() + HOLD_WAIT_MS
        while (childTasks(holder).isNotEmpty()) {
            if (SystemClock.uptimeMillis() > deadline) return "failed: task ${field(space, "taskId")} did not leave full screen task $holderId"
            Thread.sleep(50)
        }
        holders.remove(displayId)
        heldIds.remove(displayId)
        val deleted = runCatching { deleteRootTask(holder) }.getOrDefault(false)
        if (deleted) (holderId as? Int)?.let { created -= it }
        val where = if (deskId != null) "back into the DeX Desk (root task $deskId)" else "onto the display as a root task of its own"
        val bounds = size?.let { " at ${it.first}x${it.second}" } ?: ""
        return "task ${field(space, "taskId")} moved out of full screen task $holderId $where, freeform$bounds; " +
            (if (deleted) "the full screen task was deleted" else "Android did not delete the full screen task") + dropLeash(displayId)
    }

    /** The display's logical size from DisplayManager's DisplayInfo, or null. */
    private fun displaySize(displayId: Int): Pair<Int, Int>? = runCatching {
        val info = method(displayManager, "getDisplayInfo") { it.parameterTypes.size == 1 }.invoke(displayManager, displayId) ?: return@runCatching null
        val w = info.javaClass.getField("logicalWidth").getInt(info)
        val h = info.javaClass.getField("logicalHeight").getInt(info)
        if (w > 0 && h > 0) w to h else null
    }.getOrNull()

    /** 0.5.6: holding tasks this service created, so a leftover is known even without its name in the dump. */
    private val created = ConcurrentHashMap.newKeySet<Int>()

    /** Clears [token]'s own windowing mode and bounds in [wct], so it takes its parent's (full screen). */
    private fun clearFreeform(wct: Any, token: Any) {
        runCatching {
            method(wct, "setWindowingMode") { it.parameterTypes.size == 2 && it.parameterTypes[1] == Int::class.javaPrimitiveType }
                .invoke(wct, token, WINDOWING_MODE_UNDEFINED)
        }.onFailure { logW("setWindowingMode for the Space: ${describe(it)}") }
        runCatching {
            method(wct, "setBounds") { it.parameterTypes.size == 2 && it.parameterTypes[1] == android.graphics.Rect::class.java }
                .invoke(wct, token, android.graphics.Rect())
        }.onFailure { logW("setBounds for the Space: ${describe(it)}") }
    }

    /** The top root task's id on [displayId] (getAllRootTaskInfosOnDisplay lists the top first), or null. */
    private fun topRootTaskId(displayId: Int): Int? = runCatching {
        val infos = rootTaskInfos(displayId)
        infos?.firstOrNull()?.let { taskField(it, "taskId") as? Int }
    }.getOrNull()

    /**
     * 0.5.6: deletes empty "FlipSpaces Space" tasks on [displayId] other than [keepToken]'s, so
     * one Space task is left ([SpaceTasks.leftovers]). Returns what it did for the reply.
     */
    private fun sweep(displayId: Int, keepToken: Any?): String = runCatching {
        val named = SpaceTasks.namedIn(dumpsys("activity", "activities"))
        val roots = rootTasks(displayId)
        val keepId = roots.firstOrNull { field(it, "token") == keepToken }?.let { field(it, "taskId") as? Int }
        val facts = roots.mapNotNull { r ->
            val id = field(r, "taskId") as? Int ?: return@mapNotNull null
            val token = field(r, "token") ?: return@mapNotNull null
            val top = listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (field(r, it) as? android.content.ComponentName)?.flattenToShortString() }
            SpaceTasks.RootTask(id, childTasks(token).size, field(r, "numActivities") as? Int, top, id in named || id in created) to token
        }
        val gone = SpaceTasks.leftovers(facts.map { it.first }, keepId).mapNotNull { id ->
            val token = facts.first { it.first.taskId == id }.second
            val ok = runCatching { deleteRootTask(token) }.getOrDefault(false)
            logI("leftover empty Space task $id on display $displayId: ${if (ok) "deleted" else "Android did not delete it"}")
            if (ok) {
                created -= id
                id
            } else {
                null
            }
        }
        if (gone.isEmpty()) "" else "; leftover empty Space task ${gone.joinToString()} deleted"
    }.getOrElse { "; leftover check failed (${describe(it)})" }

    private fun dumpsys(vararg args: String): String {
        val process = ProcessBuilder(listOf("dumpsys") + args).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor(5, TimeUnit.SECONDS)
        return text
    }

    /** The task organizer's methods as (name, parameter count), for [TaskHoldApi]. */
    private fun organizerMethods(): List<Pair<String, Int>> = taskOrganizer.javaClass.methods.map { it.name to it.parameterTypes.size }

    /** 0.5.1: which create and delete calls this Android has, picked once and logged. */
    private val taskApi: TaskApi by lazy {
        val methods = organizerMethods()
        TaskHoldApi.pick(methods, Build.VERSION.SDK_INT).also { logI("Space hold: ${TaskHoldApi.line(it, methods, Build.VERSION.SDK_INT)}") }
    }

    /**
     * Android 17's TaskCreationParams for the Space's own task on [displayId], built by reflection
     * (hidden): full screen and on top, with a TaskPropertiesRequest that removes the task with the
     * display instead of moving it to the phone (0.4.7's unplug hold) and keeps the desktop shell
     * from making its children freeform again.
     */
    private fun taskCreationParams(displayId: Int, mode: Int = WINDOWING_MODE_FULLSCREEN): Any {
        val props = Class.forName("android.window.TaskPropertiesRequest").getConstructor().newInstance()
        call(props, "setReparentOnDisplayRemoval", false)
        call(props, "setDisallowOverrideWindowingModeForChildren", true)
        val builder = Class.forName("android.window.TaskCreationParams\$Builder").getConstructor().newInstance()
        call(builder, "setDisplayId", displayId)
        call(builder, "setWindowingMode", mode)
        call(builder, "setOnTop", true)
        runCatching { call(builder, "setName", "FlipSpaces Space") }
        call(builder, "setTaskPropertiesRequest", props)
        return builder.javaClass.getMethod("build").invoke(builder) ?: error("TaskCreationParams.Builder.build returned null")
    }

    /** Calls the one-argument method [name] on [target] with [value], matching primitives. */
    private fun call(target: Any, name: String, value: Any) {
        method(target, name) { m ->
            val p = m.parameterTypes
            p.size == 1 && when (value) {
                is Boolean -> p[0] == Boolean::class.javaPrimitiveType
                is Int -> p[0] == Int::class.javaPrimitiveType
                else -> p[0].isInstance(value)
            }
        }.invoke(target, value)
    }

    /** A TaskInfo's windowing mode (hidden getWindowingMode, else its configuration's text), or null. */
    private fun windowingMode(info: Any): Int? =
        runCatching { info.javaClass.getMethod("getWindowingMode").invoke(info) as Int }.getOrNull()
            ?: (field(info, "configuration") as? android.content.res.Configuration)?.let { DesktopFullscreen.windowingModeIn(it.toString()) }

    private fun modeName(mode: Int?): String = when (mode) {
        WINDOWING_MODE_FULLSCREEN -> "full screen"
        DesktopFullscreen.WINDOWING_MODE_FREEFORM -> "freeform"
        null -> "mode unknown"
        else -> "mode $mode"
    }

    private fun release(displayId: Int, spaceClass: String): String {
        desks.remove(displayId)
        // 0.5.21 (after an unplug the empty holding task #9280 sat on display 0):
        // when the glasses go, Android moves the held root task to the phone's display, so it is swept there too.
        val phone = if (displayId != PHONE_DISPLAY) sweep(PHONE_DISPLAY, null).let { if (it.isEmpty()) "" else it.replaceFirst("; ", "; on the phone's display: ") } else ""
        // 0.5.23 (`leftover check failed (IllegalArgumentException: Display 88 doesn't exist)`):
        // a display already gone is not swept, and the leash this process held is let go of either way.
        val gone = displaySize(displayId) == null
        val sweepHere = { if (gone) "; display $displayId is gone, so nothing is left on it to sweep" else sweep(displayId, null) }
        val ids = setOfNotNull(heldIds.remove(displayId))
        // 0.5.7: only a full screen task: a Space back in the DeX Desk must never take the Desk with it.
        val token = holders.remove(displayId)
            ?: (if (gone) null else runCatching { rootTasks(displayId) }.getOrDefault(emptyList()).firstOrNull { showsSpace(it, spaceClass) && windowingMode(it) == WINDOWING_MODE_FULLSCREEN }
                ?.let { field(it, "token") }?.takeIf { childTasks(it).isNotEmpty() })
        if (token == null) {
            val leash = dropLeash(displayId)
            checkLayersLater(displayId, ids)
            return "no full screen task to release$leash${if (gone) sweepHere() else ""}$phone"
        }
        val here = (if (runCatching { deleteRootTask(token) }.getOrDefault(false)) "root task deleted" else "failed: Android did not delete the root task") + dropLeash(displayId) + sweepHere()
        checkLayersLater(displayId, ids)
        return here + phone
    }

    private fun rootTasks(displayId: Int): List<Any> =
        (method(taskOrganizer, "getRootTasks") { it.parameterTypes.size == 2 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
            .invoke(taskOrganizer, displayId, null) as? List<*>)?.filterNotNull() ?: emptyList()

    private fun childTasks(token: Any): List<Any> =
        (method(taskOrganizer, "getChildTasks") { it.parameterTypes.size == 2 }.invoke(taskOrganizer, token, null) as? List<*>)
            ?.filterNotNull() ?: emptyList()

    /** Deletes the Space's holding task: deleteRootTask, or deleteTask on Android 17 (0.5.1). */
    private fun deleteRootTask(token: Any): Boolean {
        val name = taskApi.delete.ifEmpty { "deleteRootTask" }
        return method(taskOrganizer, name) { it.parameterTypes.size == 1 }.invoke(taskOrganizer, token) as? Boolean ?: false
    }

    /** A RunningTaskInfo whose top or base activity is the Space. */
    private fun showsSpace(info: Any, spaceClass: String): Boolean =
        listOf("topActivity", "baseActivity").any { (field(info, it) as? android.content.ComponentName)?.className == spaceClass }

    private fun field(o: Any, name: String): Any? = runCatching { o.javaClass.getField(name).get(o) }.getOrNull()

    /**
     * 1.1.1: the display's root tasks, top first: IActivityTaskManager.getAllRootTaskInfosOnDisplay (RootTaskInfo, Android
     * 12 and up), else Android 11's getAllStackInfosOnDisplay (ActivityManager.StackInfo). Null when neither is there.
     */
    private fun rootTaskInfos(displayId: Int): List<*>? {
        val name = taskManager.javaClass.methods.firstOrNull { m ->
            (m.name == "getAllRootTaskInfosOnDisplay" || m.name == "getAllStackInfosOnDisplay") &&
                m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType
        } ?: throw NoSuchMethodException("IActivityTaskManager has no root task or stack list for a display (Android ${Build.VERSION.SDK_INT})")
        return name.invoke(taskManager, displayId) as? List<*>
    }

    /** 1.1.1: [field] of a RootTaskInfo, or the same thing in Android 11's StackInfo (stackId, visible). */
    /** 1.6.43: the packages that started root task [r] and its child tasks (base intent, real activity, child names). */
    private fun owners(r: Any): Set<String> = buildSet {
        (taskField(r, "baseIntent") as? android.content.Intent)?.component?.packageName?.let(::add)
        (taskField(r, "realActivity") as? android.content.ComponentName)?.packageName?.let(::add)
        (field(r, "childTaskNames") as? Array<*>)?.forEach { n -> (n as? String)?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }?.let(::add) }
        // 1.6.62 (John Davis's S20 FE, Android 11: a Teams meeting on the phone): Android 11's StackInfo has none of the
        // above, only its tasks' names (each task's first activity), so its owners came out empty there.
        (field(r, "taskNames") as? Array<*>)?.forEach { n -> (n as? String)?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }?.let(::add) }
    }

    /**
     * 1.6.43: root task [r] is [pkg]'s own: by its top or base activity, or by who started it (not by another child task).
     * 1.6.44 (Mike's Aura: Home over Netflix's sign-in picker found "no task of com.netflix.mediaclient"): a plain task
     * lists itself among its child tasks, and that entry's name is who started it, so it counts too.
     */
    private fun startedBy(r: Any, pkg: String): Boolean =
        listOf("topActivity", "baseActivity").any { (field(r, it) as? android.content.ComponentName)?.packageName == pkg } ||
            (taskField(r, "baseIntent") as? android.content.Intent)?.component?.packageName == pkg ||
            (taskField(r, "realActivity") as? android.content.ComponentName)?.packageName == pkg ||
            ownChildName(r) == pkg

    /** 1.6.44: the package [r]'s own entry among its child tasks names (a plain task lists itself), or null. */
    private fun ownChildName(r: Any): String? {
        val id = taskField(r, "taskId") as? Int ?: return null
        val childIds = (field(r, "childTaskIds") as? IntArray) ?: return null
        val i = childIds.indexOf(id).takeIf { it >= 0 } ?: return null
        return ((field(r, "childTaskNames") as? Array<*>)?.getOrNull(i) as? String)?.let { android.content.ComponentName.unflattenFromString(it)?.packageName }
    }

    /**
     * 1.6.43: the ids of [pkg]'s tasks in root task [r]: its child tasks named for [pkg] when [r] holds others too (DeX's
     * Desk), else [r] itself when it is [pkg]'s own.
     */
    private fun appTaskIds(r: Any, pkg: String): List<Int> {
        val id = taskField(r, "taskId") as? Int ?: return emptyList()
        val childIds = (field(r, "childTaskIds") as? IntArray)?.toList().orEmpty()
        val childNames = (field(r, "childTaskNames") as? Array<*>)?.map { it as? String }.orEmpty()
        val children = childIds.indices.filter { i ->
            childNames.getOrNull(i)?.let { android.content.ComponentName.unflattenFromString(it)?.packageName } == pkg
        }.map { childIds[it] }.filter { it != id }
        return when {
            children.isNotEmpty() -> children
            startedBy(r, pkg) -> listOf(id)
            else -> emptyList()
        }
    }

    private fun taskField(o: Any, name: String): Any? = field(o, name) ?: when (name) {
        "taskId" -> field(o, "stackId")
        "isVisible" -> field(o, "visible")
        else -> null
    }

    override fun secureWindows(displayId: Int): Array<String> = guard(emptyArray()) {
        val process = ProcessBuilder("dumpsys", "window", "windows").redirectErrorStream(true).start()
        val dump = process.inputStream.bufferedReader().readText()
        process.waitFor(5, TimeUnit.SECONDS)
        SecureWindows.securePackages(dump, displayId).toTypedArray()
    }

    /**
     * IActivityTaskManager.getAllRootTaskInfosOnDisplay as the shell (MANAGE_ACTIVITY_TASKS),
     * top task first. Each RootTaskInfo is a TaskInfo: its public isVisible and numActivities
     * fields are read by reflection, so a field this Android lacks is left out, not guessed.
     */
    override fun displayTasks(displayId: Int): IntArray? = guard(null) {
        val infos = rootTaskInfos(displayId) ?: return@guard null
        val visible = infos.count { info -> info != null && (taskField(info, "isVisible") as? Boolean ?: true) }
        // 1.1.1: Android 11's StackInfo has no activity count: 2, "more than one", so Back is never taken for the last.
        val top = infos.firstOrNull()?.let { taskField(it, "numActivities") as? Int } ?: if (infos.isEmpty()) 0 else 2
        intArrayOf(infos.size, visible, top)
    }

    /** 1.1.15: the display's root tasks as "taskId package" lines, top first ([com.hayeco.flipspaces.core.spatial.LaunchDisplay]). */
    override fun rootTaskLines(displayId: Int): Array<String>? = guard(null) {
        val infos = rootTaskInfos(displayId) ?: return@guard null
        infos.filterNotNull().mapNotNull { r -> rootTaskLine(r) }.toTypedArray()
    }

    /**
     * Unreleased (neckband3, issue #273: apps left their windows for VITURE's SpaceWalker, and a search of the displays
     * Pocket XR can list found them nowhere): every root task on every display, private ones included,
     * IActivityTaskManager.getAllRootTaskInfos (Android 12 and up), else Android 11's getAllStackInfos.
     */
    override fun allRootTaskLines(): Array<String>? = guard(null) {
        val m = taskManager.javaClass.methods.firstOrNull { m ->
            (m.name == "getAllRootTaskInfos" || m.name == "getAllStackInfos") && m.parameterTypes.isEmpty()
        } ?: throw NoSuchMethodException("IActivityTaskManager has no list of every root task (Android ${Build.VERSION.SDK_INT})")
        val infos = m.invoke(taskManager) as? List<*> ?: return@guard null
        infos.filterNotNull().mapNotNull { r ->
            val display = taskField(r, "displayId") as? Int ?: -1
            rootTaskLine(r)?.let { com.hayeco.flipspaces.core.spatial.TaskSearch.line(display, it) }
        }.toTypedArray()
    }

    /** One root task as [com.hayeco.flipspaces.core.spatial.LaunchDisplay.line], or null without a task id. */
    private fun rootTaskLine(r: Any): String? {
        val id = taskField(r, "taskId") as? Int ?: return null
        // 1.6.46 (Mike's Aura: DeX's Desk read "empty" while Netflix's task was in it, so the Desk was left out, Netflix
        // was taken for closed, and the glasses went back to 3D with Netflix still up): a root with no activity of its
        // own is listed too, as "-", for its child tasks.
        val pkg = listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (field(r, it) as? android.content.ComponentName)?.packageName } ?: "-"
        // 1.6.43: who started the task, and its child tasks', which stay the app while another app's screen (Android's
        // sign-in picker) fills it.
        // 1.6.45: and its child tasks' ids, so a task the app was seen in is known again under another name.
        val children = (field(r, "childTaskIds") as? IntArray)?.toList().orEmpty()
        // Unreleased: and whether Android shows it, so an app whose Back sent its task to the back is seen as behind
        // the Space ([com.hayeco.flipspaces.core.spatial.ProtectedTasks.behind]).
        val visible = taskField(r, "isVisible") as? Boolean
        return com.hayeco.flipspaces.core.spatial.LaunchDisplay.line(id, pkg, owners(r).joinToString(",").ifEmpty { null }, children, visible)
    }

    /**
     * 1.1.15: root task [taskId] onto [displayId]: IActivityTaskManager.moveRootTaskToDisplay (Android 12 and up), else
     * Android 11's moveStackToDisplay, as the shell (MANAGE_ACTIVITY_TASKS), what `am display move-stack` runs.
     */
    override fun moveTaskToDisplay(taskId: Int, displayId: Int): String? = guardText {
        val m = taskManager.javaClass.methods.firstOrNull { m ->
            (m.name == "moveRootTaskToDisplay" || m.name == "moveStackToDisplay") &&
                m.parameterTypes.size == 2 && m.parameterTypes.all { it == Int::class.javaPrimitiveType }
        } ?: return@guardText "IActivityTaskManager has no moveRootTaskToDisplay on Android ${Build.VERSION.SDK_INT}"
        m.invoke(taskManager, taskId, displayId)
        logI("task $taskId moved to display $displayId (${m.name})")
        null
    }

    override fun describeDisplay(displayId: Int): String? = runCatching {
        method(displayManager, "getDisplayInfo") { it.parameterTypes.size == 1 }.invoke(displayManager, displayId)?.toString()
    }.getOrNull()

    private fun service(name: String, iface: String): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder
        return Class.forName("$iface\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: error("No $name service")
    }

    private fun method(target: Any, name: String, filter: (Method) -> Boolean): Method =
        target.javaClass.methods.firstOrNull { it.name == name && filter(it) }
            ?: throw NoSuchMethodException("${target.javaClass.name}.$name with the expected parameters (Android ${Build.VERSION.SDK_INT})")

    private inline fun <T> guard(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: Throwable) {
        error = describe(e)
        logW(error!!)
        fallback
    }

    private inline fun guardText(block: () -> String?): String? = try {
        block()
    } catch (e: Throwable) {
        describe(e).also { error = it; logW(it) }
    }

    private fun describe(e: Throwable): String {
        val cause = (e as? InvocationTargetException)?.targetException ?: e
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    private companion object {
        const val SHELL_PACKAGE = "com.android.shell"

        /** 0.5.52: the companion association made for the shell's virtual device: a locally administered address, app streaming. */
        const val DEVICE_MAC = "02:46:4c:53:50:01"
        const val STREAMING_PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING"

        /** 0.5.22: [config]'s word for ignore activity size restrictions taken. */
        const val SIZE_SET = "set"
        const val INJECT_ASYNC = 0
        const val WINDOWING_MODE_UNDEFINED = 0
        const val WINDOWING_MODE_FULLSCREEN = 1

        /** A task with bounds of its own that DeX gives no title bar. */
        const val WINDOWING_MODE_MULTI_WINDOW = 6

        /** When a film window just placed is looked at, each after the one before. */
        private val FILM_SETTLE_MS = longArrayOf(200L, 500L)
        const val HOLD_WAIT_MS = 2_000L
        /** Between a film window's changes and a look at what is drawn, and how often its slide is tried. */
        private const val PROMPT_SETTLE_MS = 300L
        private const val FILM_LAYER = 10_000
        private const val SLIDE_SETTLE_MS = 400L
        private const val SLIDE_TRIES = 3
        const val PHONE_DISPLAY = 0
    }
}
