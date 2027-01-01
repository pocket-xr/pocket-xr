package com.hayeco.flipspaces.spatial

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.hands.HandCamera
import com.hayeco.flipspaces.core.hands.SideCamera
import com.hayeco.flipspaces.core.spatial.BridgeTrust
import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuAxisFit
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.PositionSample
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.SourceYawAlign
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.core.spatial.VitureAxes
import com.hayeco.flipspaces.hands.HandsPrefs
import com.hayeco.pocketxr.bridge.IGlassesBridge
import com.hayeco.pocketxr.bridge.IGlassesBridgeCallback
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 1.6.42: VITURE glasses through the Pocket XR Glasses Bridge (github.com/pocket-xr/glasses-bridge), a separate app
 * that reads them with VITURE's own SDK. VITURE's SDK may not be linked into Pocket XR (GPL), so the bridge holds it and
 * sends the motion sensor's samples over binder ([IGlassesBridge], Apache-2.0, copied unchanged from the bridge). The
 * samples go into the same fusion as every other reader's. Only Pocket XR may bind the bridge (its LINK permission).
 *
 * The bridge stamps each sample with System.nanoTime when VITURE's SDK hands it over; both apps read the same clock, so
 * the stamps are this process's own and the link's delay does not move them ([delayLine]).
 *
 * Unreleased (6DoF, docs/6DOF-PLAN.md step 2): the Luma Ultra goes through the bridge too, started in 6DoF. Its pose's
 * position feeds [HeadPositionFeed] (Space locked and OpenXR games), turned into the Space's heading by
 * [SourceYawAlign]. The head's turn stays Pocket XR's own fusion: from the glasses' motion sensor once [ImuAxisFit] has
 * read its axes and gyro unit off the pose (bridge 0.2.0 sends it; before 0.2.0 it did not), and until then from the
 * pose's own turn. A recenter recenters the bridge as well ([recentreSource]). Untested on a Luma Ultra.
 */
class GlassesBridgeLink private constructor(
    private val context: Context,
    private val connection: Connection,
    private val bridge: IGlassesBridge,
    axes: VitureAxes,
    private val timeoutMs: Int,
    /** Unreleased: the glasses are a Luma Ultra (VITURE's Carina), started in 6DoF. */
    private val carina: Boolean = false,
    /** Unreleased: the Luma Ultra's motion sensor mounting found on an earlier run, if any ([ImuAxisFit.Mapping.key]). */
    storedMapping: ImuAxisFit.Mapping? = null,
    private val onMappingFound: (ImuAxisFit.Mapping) -> Unit = {},
    /** The bridge's link version. */
    private val version: Int = 1,
) : VitureLink {
    /** Capped, so a stalled reader never lets batches pile up without bound; a full queue drops the new batch. */
    private val queue = LinkedBlockingQueue<List<ImuReport>>(QUEUE_BATCHES)
    private val closed = AtomicBoolean(false)
    @Volatile private var ended: String? = null
    @Volatile private var nReports = 0L
    @Volatile private var nBatches = 0L

    /** The link's delay, sample stamp to arrival here, in microseconds: the sum and the largest, for [delayLine]. */
    @Volatile private var delaySumUs = 0L
    @Volatile private var delayMaxUs = 0L

    @Volatile override var axes: VitureAxes = axes

    override val label: String = (if (carina) "VITURE Luma Ultra in 6DoF" else "VITURE glasses") +
        " through the Pocket XR Glasses Bridge (VITURE SDK ${connection.sdk.ifEmpty { "not included" }})"

    override var startLine: String = ""
        private set

    override val clockLine: String get() = "stamped by the bridge on System.nanoTime; ${delayLine()}" + if (carina) "; ${carinaLine()}" else ""

    override val counts: FramerCounts get() = FramerCounts(reports = nReports, imu = nReports, bytes = nReports * 32)

    override val noReportsHint: String = "The Pocket XR Glasses Bridge sent no motion. Open the bridge: it shows the glasses, USB access and a test."

    private val callback = object : IGlassesBridgeCallback.Stub() {
        override fun imu(hostNs: LongArray, deviceTime: LongArray, values: FloatArray, n: Int) {
            // The arrays come from another process: their sizes are checked before they are read.
            if (closed.get() || n <= 0 || n > MAX_BATCH || hostNs.size < n || values.size < n * 6) return
            if (carina) {
                carinaImu(hostNs, values, n)
                return
            }
            val a = axes
            val batch = ArrayList<ImuReport>(n)
            for (i in 0 until n) {
                val o = i * 6
                batch += ImuReport(
                    deviceId = 0L,
                    timestampNs = hostNs[i],
                    type = ImuReportType.IMU,
                    gyro = a.apply(sdkToHead(values[o], values[o + 1], values[o + 2])),
                    accel = a.apply(sdkToHead(values[o + 3], values[o + 4], values[o + 5]).let(::toMs2)),
                    mag = Vec3.ZERO,
                    temperatureC = 0f,
                )
            }
            val delayUs = (System.nanoTime() - hostNs[n - 1]) / 1000
            delaySumUs += delayUs
            if (delayUs > delayMaxUs) delayMaxUs = delayUs
            nBatches++
            nReports += n
            queue.offer(batch)
        }

        override fun pose(hostNs: LongArray, values: FloatArray, status: IntArray, n: Int) {
            if (closed.get() || !carina || n <= 0 || n > MAX_BATCH || hostNs.size < n || values.size < n * 7 || status.size < n) return
            carinaPose(hostNs, values, status, n)
        }

        override fun state(line: String, streaming: Boolean) {
            Log.i(TAG, "bridge: $line")
            if (!streaming && !closed.get()) {
                ended = line
                queue.offer(emptyList())
            }
        }
    }

    // ---- Unreleased: the Luma Ultra's 6DoF ----

    private val carinaLock = Any()
    private val fit = ImuAxisFit()
    @Volatile private var mapping: ImuAxisFit.Mapping? = storedMapping
    private val yaw = SourceYawAlign()
    private var prevPose: Quat? = null
    private var prevPoseNs = 0L
    private var lastEmittedNs = Long.MIN_VALUE
    @Volatile private var nPoses = 0L
    @Volatile private var nCarinaImu = 0L
    @Volatile private var nSynth = 0L

    /** Between these times (System.nanoTime) the bridge's recenter is under way: poses are held, then rebased. */
    @Volatile private var recentreFromNs = Long.MAX_VALUE
    @Volatile private var recentreUntilNs = Long.MIN_VALUE
    @Volatile private var rebasePending = false

    private val recentreThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "BridgeRecentre").apply { isDaemon = true } }

    /** The Luma Ultra's motion sensor, raw from the SDK: into the axis fit, then to the fusion once its axes are known. */
    private fun carinaImu(hostNs: LongArray, values: FloatArray, n: Int) {
        val a = axes
        val batch = ArrayList<ImuReport>(n)
        synchronized(carinaLock) {
            for (i in 0 until n) {
                val o = i * 6
                val g = Vec3(values[o], values[o + 1], values[o + 2])
                val acc = Vec3(values[o + 3], values[o + 4], values[o + 5])
                nCarinaImu++
                // The fit runs on until it decides, even with a mounting from an earlier run, so a wrong one is put right.
                fit.imu(g, acc)
                val m = mapping ?: continue
                if (hostNs[i] <= lastEmittedNs) continue
                lastEmittedNs = hostNs[i]
                batch += report(hostNs[i], a.apply(m.apply(g, gyro = true)), a.apply(toMs2(m.apply(acc))))
            }
        }
        if (batch.isNotEmpty()) {
            nReports += batch.size
            queue.offer(batch)
        }
    }

    /** The Luma Ultra's pose: the axis fit, the turn while its sensor's axes are unknown, and the position. */
    private fun carinaPose(hostNs: LongArray, values: FloatArray, status: IntArray, n: Int) {
        val a = axes
        val batch = ArrayList<ImuReport>(n)
        for (i in 0 until n) {
            val o = i * 7
            val t = hostNs[i]
            val q = Quat(values[o + 3], values[o + 4], values[o + 5], values[o + 6]).normalized()
            val p = Vec3(values[o], values[o + 1], values[o + 2])
            if (!q.w.isFinite() || !q.x.isFinite() || !q.y.isFinite() || !q.z.isFinite()) continue
            nPoses++
            synchronized(carinaLock) {
                if (!fit.decided) {
                    fit.pose(t, q)
                    fit.best?.let { m ->
                        val was = mapping
                        mapping = m
                        val sc = fit.scores
                        Log.i(TAG, "Luma Ultra motion sensor: axes and gyro unit read off the pose: ${m.key()} " +
                            "(misfit %.3f, next %.3f)".format(java.util.Locale.ROOT, sc?.first ?: 0f, sc?.second ?: 0f) +
                            when {
                                was == null -> "; the turn now comes from the motion sensor"
                                was != m -> "; the one from an earlier run (${was.key()}) was wrong and is replaced"
                                else -> "; the same as an earlier run"
                            })
                        if (was != m) onMappingFound(m)
                    }
                }
                // Until the sensor's axes are known, the turn is made from the pose's own (at the pose's rate).
                val before = prevPose
                val dtNs = t - prevPoseNs
                if (mapping == null && before != null && dtNs in ImuAxisFit.MIN_DT_NS..ImuAxisFit.MAX_DT_NS && t > lastEmittedNs) {
                    val (g, up) = ImuAxisFit.synthesise(before, q, dtNs / 1e9f)
                    lastEmittedNs = t
                    nSynth++
                    batch += report(t, a.apply(g), a.apply(up))
                }
                prevPose = q
                prevPoseNs = t
            }
            HeadPositionFeed.push(positionSample(t, q, p, status[i] == 0), SOURCE)
        }
        if (batch.isNotEmpty()) {
            nReports += batch.size
            queue.offer(batch)
        }
    }

    private fun positionSample(t: Long, q: Quat, p: Vec3, stable: Boolean): PositionSample {
        if (t in recentreFromNs..recentreUntilNs) return PositionSample(t, Vec3.ZERO, stable = false)
        if (rebasePending && t > recentreUntilNs) {
            rebasePending = false
            yaw.reset()
            HeadPositionFeed.rebase(SOURCE)
        }
        HeadTracker.gamePose(t)?.let { yaw.update(t, q, it) }
        return PositionSample(t, yaw.map(p), stable && yaw.known)
    }

    private fun report(t: Long, gyro: Vec3, accel: Vec3) = ImuReport(
        deviceId = 0L, timestampNs = t, type = ImuReportType.IMU, gyro = gyro, accel = accel, mag = Vec3.ZERO, temperatureC = 0f,
    )

    /**
     * Unreleased: with the head tracker's recenter, the bridge's too (VITURE's reset_origin: position and heading).
     * The poses during the call are held, and the first after it carries on from the position shown, so the room
     * never jumps. Off the caller's thread (a binder call).
     */
    fun recentreSource() {
        if (!carina || closed.get()) return
        recentreThread.execute {
            val from = System.nanoTime()
            recentreFromNs = from
            recentreUntilNs = Long.MAX_VALUE
            val ok = runCatching { bridge.recentre() }.getOrElse { Log.w(TAG, "bridge recentre failed: ${it.message}"); false }
            // A little after the call too, so the head tracker's own recenter has turned its fusion by then.
            recentreUntilNs = System.nanoTime() + RECENTRE_SETTLE_NS
            rebasePending = true
            Log.i(TAG, "bridge recentre: ${if (ok) "done" else "refused"} in %.1f ms".format(java.util.Locale.ROOT, (System.nanoTime() - from) / 1e6))
        }
    }

    /** One line for the logs: the Luma Ultra's 6DoF stream. */
    private fun carinaLine(): String = "Luma Ultra: $nPoses poses, $nCarinaImu motion samples from the SDK, " +
        (mapping?.let { "turn from the motion sensor (${it.key()})" } ?: "turn from the pose ($nSynth samples made from it)") +
        // 6doftest4 crash (Vladyslav, Luma Ultra, 15 Dec 2026): format() ran over the summary too, whose "(0.3 %)"
        // read as a format conversion and threw on close. Only the number is formatted now.
        "; heading to the Space ${"%.1f".format(java.util.Locale.ROOT, yaw.yawDeg)} deg; ${HeadPositionFeed.summary()}"

    override fun read(out: ArrayList<ImuReport>): Int {
        out.clear()
        // Bridge test 4 (Crr66's log, 1 Dec 2026: after "no user for 15 s; stopping the stream" the head thread went on and
        // later fought a new one for the glasses): poll's InterruptedException clears the thread's interrupt, so the head
        // loop read a lost stream, not a stop, and carried on. The interrupt is put back and the stream ends.
        val first = try {
            queue.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return -1
        }
        if (first != null) out.addAll(first)
        while (true) out.addAll(queue.poll() ?: break)
        if (out.isEmpty() && (ended != null || connection.lost)) return -1
        return out.size
    }

    private fun delayLine(): String {
        val b = nBatches
        return if (b == 0L) "no samples yet" else "link delay %.2f ms on average, %.2f ms at most, over %d batches".format(
            java.util.Locale.ROOT, delaySumUs / 1000.0 / b, delayMaxUs / 1000.0, b,
        )
    }

    // ---- Unreleased: a side camera for hands (link version 3) ----

    /** Starts side camera [eye] beside this head tracking; the answer is IGlassesBridge.openSideCamera's. */
    fun openSideCamera(callback: com.hayeco.pocketxr.bridge.IGlassesBridgeCamera, eye: Int): android.os.Bundle {
        val no = { why: String -> android.os.Bundle().apply { putString("state", why) } }
        if (closed.get()) throw IOException("head tracking through the Pocket XR Glasses Bridge has stopped")
        // An older bridge does not know the call, and an unknown binder call looks like an empty answer.
        if (version < SideCamera.LINK_VERSION) return no("This Pocket XR Glasses Bridge (link version $version) has no side cameras: update it")
        return try {
            bridge.openSideCamera(callback, eye) ?: no("The Pocket XR Glasses Bridge gave no answer")
        } catch (e: android.os.RemoteException) {
            throw IOException("the Pocket XR Glasses Bridge failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun closeSideCamera() {
        if (!closed.get()) runCatching { bridge.closeSideCamera() }
    }

    /** Stops the bridge's stream and unbinds. Once; any thread. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (live === this) live = null
        Log.i(TAG, "bridge closed: $nReports samples; ${delayLine()}" + (ended?.let { "; it said: $it" } ?: ""))
        if (carina) {
            // A log line must never stop the stream from closing.
            runCatching { Log.i(TAG, carinaLine()) }.onFailure { Log.w(TAG, "bridge closed: Luma Ultra line failed: $it") }
            HeadPositionFeed.stop(SOURCE)
            recentreThread.shutdownNow()
        }
        runCatching { bridge.stop() }
        runCatching { context.unbindService(connection) }
    }

    class Connection : ServiceConnection {
        private val ready = CountDownLatch(1)
        @Volatile var bridge: IGlassesBridge? = null
        @Volatile var lost = false
        var sdk: String = ""

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bridge = IGlassesBridge.Stub.asInterface(service)
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            lost = true
            Log.w(TAG, "the Pocket XR Glasses Bridge went away")
        }

        override fun onNullBinding(name: ComponentName?) {
            lost = true
            ready.countDown()
        }

        /** Null when the bind took longer than [ms], or the thread was interrupted (its interrupt is kept, so it stops). */
        fun await(ms: Long): IGlassesBridge? = try {
            if (ready.await(ms, TimeUnit.MILLISECONDS)) bridge else null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    companion object {
        private const val TAG = "HeadTracker"

        /**
         * 1.6.49.1-bridgetest2 (Crr66's VITURE Luma XR through bridgetest1, 30 Nov 2026: the launcher "rotated by 45
         * degree", turning the head rolled it and looking up or down moved it left and right): VITURE's SDK sends its raw
         * samples as x front, y left, z up, not as Pocket XR's own reader's x right, y up, z back. Worn, the accelerometer
         * read about (-0.26, 0.00, 0.97) g: gravity on z, the head's nod on x (negative looking down, so x is front), y still.
         * Read unturned, a turn about the sensor's z (up) was taken as a roll and a nod about its y as a turn, as he saw.
         * Gyro and accelerometer alike: right = -y, up = z, back = -x (a proper rotation). Tried on the Luma XR (gen1) only.
         */
        internal fun sdkToHead(x: Float, y: Float, z: Float): Vec3 = Vec3(-y, z, -x)

        /**
         * The same log: the SDK's accelerometer is in g (a mean of 1.00 where the fusion wants 9.81 m/s2), so the gravity
         * start gate never passed and nothing levelled the picture. A reading near 1 is taken as g, near 9.8 as m/s2 already.
         */
        internal fun toMs2(v: Vec3): Vec3 {
            val n = kotlin.math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (n in 0.3f..3f) Vec3(v.x * G, v.y * G, v.z * G) else v
        }

        private const val G = 9.80665f
        const val PACKAGE = "com.hayeco.pocketxr.bridge"
        private const val SERVICE = "com.hayeco.pocketxr.bridge.BridgeService"
        private const val LINK_PERMISSION = "com.hayeco.pocketxr.bridge.permission.LINK"

        /** The most samples one call may carry, and the most batches waiting to be read. */
        private const val MAX_BATCH = 64
        private const val QUEUE_BATCHES = 256

        /**
         * The Pocket XR release key's SHA-256 (the GitHub releases'). The bridge is bound only when signed with it or
         * with this Pocket XR's own key, so an app that only took the bridge's package name is never bound.
         */
        private const val RELEASE_CERT_SHA256 = "33ead4cdfac9571696abcb2aea4465891c30ed1d82571278a4a54b870ba293ad"

        /** The rate asked of the glasses; the bridge takes the fastest they support up to this. */
        private const val IMU_HZ = 1000

        /** How long a bind may take before it counts as failed. */
        private const val BIND_MS = 3000L

        /** The Luma Ultra's product ids (VITURE's SDK page): started in 6DoF. */
        private val LUMA_ULTRA = com.hayeco.flipspaces.core.spatial.FollowDefault.LUMA_ULTRA

        /** Unreleased: the 6DoF source's name in [HeadPositionFeed], the logs and the Glasses report. */
        const val SOURCE = "VITURE Luma Ultra (Glasses Bridge)"

        /** After the bridge's recenter returns, poses are held this much longer while the fusion's own recenter lands. */
        private const val RECENTRE_SETTLE_NS = 50_000_000L

        private const val PREFS = "glasses_bridge"
        private const val KEY_CARINA_MAPPING = "carina_imu_mapping"

        /** The installed bridge cannot read glasses (no SDK in its build): not tried again until Pocket XR restarts. */
        @Volatile var unusable = false
            private set

        /** The bridge is installed, signed by Pocket XR's own key or the release key (see [RELEASE_CERT_SHA256]), and Android lets the two link. */
        fun installed(context: Context): Boolean = verdict(context) == BridgeTrust.Verdict.USABLE

        /** What [BridgeTrust] makes of the bridge installed; null when there is none. */
        fun verdict(context: Context): BridgeTrust.Verdict? = runCatching {
            val pm = context.packageManager
            pm.getPackageInfo(PACKAGE, 0)
            val release = RELEASE_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val sameKey = pm.checkSignatures(context.packageName, PACKAGE) == android.content.pm.PackageManager.SIGNATURE_MATCH
            val verdict = BridgeTrust.verdict(
                sameKey = sameKey,
                releaseKey = !sameKey && pm.hasSigningCertificate(PACKAGE, release, android.content.pm.PackageManager.CERT_INPUT_SHA256),
                linkGranted = pm.checkPermission(LINK_PERMISSION, context.packageName) == android.content.pm.PackageManager.PERMISSION_GRANTED,
            )
            // Once for each answer: the bridge may be replaced while Pocket XR runs.
            if (verdict != loggedVerdict) {
                loggedVerdict = verdict
                when (verdict) {
                    BridgeTrust.Verdict.UNKNOWN_SIGNER -> Log.w(TAG, "an app named $PACKAGE is installed but not signed by Pocket XR's key: it is not used")
                    BridgeTrust.Verdict.NO_LINK -> Log.w(TAG, "the Glasses Bridge is installed but signed by another key than this Pocket XR, so Android keeps the two apart: it is not used")
                    BridgeTrust.Verdict.USABLE -> Unit
                }
            }
            verdict
        }.getOrNull()

        @Volatile private var loggedVerdict: BridgeTrust.Verdict? = null

        /** Unreleased: the link streaming now, for the side cameras, which come with head tracking. */
        @Volatile var live: GlassesBridgeLink? = null
            private set

        /** Unreleased: a Luma Ultra is on USB and the bridge installed can pass on its side cameras. */
        fun offersSideCameras(context: Context): Boolean = !unusable && lumaUltraOnUsb(context) && installed(context) &&
            runCatching { context.packageManager.getPackageInfo(PACKAGE, 0).longVersionCode >= SideCamera.BRIDGE_VERSION_CODE }.getOrDefault(false)

        private fun lumaUltraOnUsb(context: Context): Boolean = runCatching {
            context.getSystemService(android.hardware.usb.UsbManager::class.java).deviceList.values
                .any { it.vendorId == com.hayeco.flipspaces.core.spatial.VitureImuProtocol.VENDOR && it.productId in LUMA_ULTRA }
        }.getOrDefault(false)

        /** True when the bridge should read [productId]: it is installed with the SDK. Unreleased: the Luma Ultra too, in 6DoF. */
        fun takes(context: Context, productId: Int): Boolean = !unusable && installed(context)

        /**
         * Binds the bridge and starts its stream. Blocks up to [BIND_MS] for the bind; throws with the bridge's own words
         * when it cannot start (no USB access yet, no SDK in its build). Not on the main thread.
         */
        fun open(context: Context, axes: VitureAxes, readTimeoutMs: Int): GlassesBridgeLink {
            val app = context.applicationContext
            val connection = Connection()
            val intent = Intent().setClassName(PACKAGE, SERVICE)
            val bound = try {
                app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                throw IOException("Android refused the bind to the Pocket XR Glasses Bridge (${e.message}): it may be signed by another key than this Pocket XR")
            }
            if (!bound) {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge could not be bound")
            }
            val bridge = connection.await(BIND_MS) ?: run {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge did not answer within ${BIND_MS / 1000} s")
            }
            try {
                val version = bridge.version()
                val g = bridge.glasses()
                connection.sdk = g.getString("sdk") ?: ""
                Log.i(TAG, "bridge: link version $version, SDK ${connection.sdk.ifEmpty { "not included" }}, glasses \"${g.getString("name")}\" " +
                    "%04X:%04X, USB access ${g.getBoolean("usbAccess")}, gyro unit ${if (g.getBoolean("gyroUnitChecked")) "checked" else "not yet checked"}"
                        .format(java.util.Locale.ROOT, g.getInt("vendorId"), g.getInt("productId")))
                // A bridge built without VITURE's SDK cannot read the glasses: Pocket XR's own reader keeps them.
                if (connection.sdk.isEmpty()) {
                    unusable = true
                    runCatching { app.unbindService(connection) }
                    throw IOException("the Pocket XR Glasses Bridge installed has no VITURE SDK in its build; Pocket XR's own reader is used")
                }
                val carina = g.getInt("productId") in LUMA_ULTRA
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val stored = if (carina) ImuAxisFit.Mapping.parse(prefs.getString(KEY_CARINA_MAPPING, null)) else null
                if (carina) Log.i(TAG, "bridge: a Luma Ultra, started in 6DoF; its motion sensor's axes " + (stored?.let { "from an earlier run: ${it.key()}" } ?: "not known yet: the turn comes from the pose until they are read off it"))
                val link = GlassesBridgeLink(app, connection, bridge, axes, readTimeoutMs, carina, stored, { m ->
                    prefs.edit().putString(KEY_CARINA_MAPPING, m.key()).apply()
                }, version)
                // Unreleased: the SDK takes the side cameras only at its start, so they are asked for here, and only when
                // chosen for hands: anyone else's head tracking opens exactly as before.
                if (version >= SideCamera.LINK_VERSION) {
                    val wanted = carina && HandsPrefs(app).camera != HandCamera.NORMAL
                    bridge.wantSideCameras(wanted)
                    if (wanted) Log.i(TAG, "bridge: asked for the side cameras too, for hands")
                }
                val refused = bridge.start(link.callback, IMU_HZ, carina)
                if (refused != null) {
                    link.closed.set(true)
                    runCatching { app.unbindService(connection) }
                    throw IOException(refused)
                }
                link.startLine = "started by the bridge"
                live = link
                return link
            } catch (e: android.os.RemoteException) {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
