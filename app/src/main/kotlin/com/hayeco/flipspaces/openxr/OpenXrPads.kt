package com.hayeco.flipspaces.openxr

import android.content.Context
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.hands.CameraModel
import com.hayeco.flipspaces.core.hands.HandFrame
import com.hayeco.flipspaces.core.hands.HandSkeleton
import com.hayeco.flipspaces.core.hands.HandStatus
import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.spatial.JoyConArm
import com.hayeco.flipspaces.core.spatial.JoyConHandFix
import com.hayeco.flipspaces.core.spatial.JoyConHandMatch
import com.hayeco.flipspaces.core.spatial.JoyConClock
import com.hayeco.flipspaces.core.spatial.JoyConPose
import com.hayeco.flipspaces.core.spatial.JoyConStick
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.JoyConReader
import org.freedesktop.monado.ipc.PocketFeed

/**
 * Joy-Cons as a game's controllers. Each motion sample from the panel service gets its true time ([JoyConClock]), turns
 * the Joy-Con's orientation ([JoyConPose]), places the hand on an arm ([JoyConArm]) and goes to Monado with its turn
 * rate and speed, so Monado can predict it.
 *
 * Nothing needs setting up: each Joy-Con lines up with the head the first time it is held level and still, and keeps
 * itself lined up after. Capture on the left and Home on the right line it up at once. The gyro drift each Joy-Con
 * learns while it lies still is kept for next time.
 */
object OpenXrPads {
    private const val TAG = "PocketXrOpenXr"
    private const val PREFS = "joycons"
    private const val LOG_EVERY_NS = 30_000_000_000L

    private class Pad(val right: Boolean, upright: Boolean = true) {
        val clock = JoyConClock()
        val pose = JoyConPose(right, upright)
        val arm = JoyConArm(right)
        val handFix = JoyConHandFix()
        var handFixWasTracking = false
        var started = false
        var recentreHeld = false
        var restored = false
        var wasAtRest = false
        var lastSampleNs = 0L
        var lastRecentreNs = 0L
        var lastLogNs = 0L
        var lagSumNs = 0L
        var lagCount = 0
        val name get() = if (right) "right" else "left"
    }

    @Volatile private var pads = arrayOf(Pad(false), Pad(true))

    /**
     * One Joy-Con's state, ready for a runtime: [hand] 0 left, 1 right, at [sampleNs]; position (metres) and orientation
     * from the arm, angular velocity and velocity in the world; buttons and touches as [PocketFeed.nativeController]
     * takes them; trigger and squeeze 0 to 1; the stick shaped.
     */
    fun interface Sink {
        fun state(hand: Int, sampleNs: Long, p: Vec3, q: Quat, w: Vec3, v: Vec3, buttons: Int, trigger: Float, squeeze: Float, stickX: Float, stickY: Float)
    }

    /** Where the state goes instead of Monado: PC VR's own ALVR client ([com.hayeco.flipspaces.pcvr.AlvrBridge]). */
    @Volatile var sink: Sink? = null
    @Volatile private var app: Context? = null

    /**
     * PC VR's hands, not a game's: ALVR moves every controller 11 cm forward along its aim
     * (left_controller_position_offset), so the arm that lines the Joy-Cons up with the hands differs, and is kept apart.
     */
    @Volatile private var pcvr = false

    /** A game ([pcVr] false) or PC VR is starting: fresh Joy-Cons, with the drift each learned last time. */
    fun start(context: Context, pcVr: Boolean = false) {
        app = context.applicationContext
        pcvr = pcVr
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 4 December 2026: held upright like a VR controller unless set otherwise (JoyConPose.upright).
        val upright = prefs.getBoolean(UPRIGHT_KEY, true)
        pads = arrayOf(Pad(false, upright), Pad(true, upright))
        Log.i(TAG, "Joy-Cons read as held ${if (upright) "upright like a VR controller (rail forward)" else "flat like a remote"}")
        handFixOn = prefs.getBoolean(HAND_FIX_KEY, true)
        Log.i(TAG, "Joy-Con position from the glasses' camera: ${if (handFixOn) "on (where the camera sees the hand; the arm model when it can't)" else "off (arm model only)"}")
        JoyConRecorder.start(context, "pcvr=$pcVr,handFix=$handFixOn,upright=$upright,cameraEarlierMs=$CAMERA_SEES_BEFORE_STAMP_MS,forwardM=${com.hayeco.flipspaces.pcvr.PcVrTuning.controllerForwardM},version=${com.hayeco.flipspaces.BuildConfig.VERSION_CODE}")
    }

    /**
     * 6DoF Joy-Cons (docs/AURA-6DOF.md): the hand the glasses' camera sees holding a Joy-Con gives that Joy-Con its real
     * place ([JoyConHandFix]); the arm model fills in between camera frames and out of view. Kept in the "joycons"
     * preferences, on unless turned off.
     */
    @Volatile var handFixOn = true
        private set

    const val HAND_FIX_KEY = "hand_fix"

    /** Joy-Cons held upright like a VR controller (true, the default) or flat like a remote; read when a game starts. */
    const val UPRIGHT_KEY = "upright"

    fun setHandFix(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HAND_FIX_KEY, on).apply()
        handFixOn = on
        for (pad in pads) synchronized(pad) { pad.handFix.reset() }
        Log.i(TAG, "Joy-Con position from the glasses' camera: ${if (on) "on" else "off"}")
    }

    private val handCamera = CameraModel()
    private val handScratch = FloatArray(HandSkeleton.JOINTS * HandSkeleton.STRIDE)

    /**
     * The glasses' camera saw [frames] at [capturedAtMs] (uptime clock): each held Joy-Con is told where the palm of the
     * hand nearest it is, in the room's axes from the eyes (the head's turn at the moment of the picture). [statuses]
     * (the hand sides the pointer uses) are only counted for the recorder: their sides were wrong too often.
     * A Joy-Con lying still keeps a hand it was tracking (held still, not [resting]) but takes no new one.
     * 3 December 2026: a Joy-Con held still in view counted as set down, its hand jumped in as a tracked hand, and on the
     * next move the controller was back on the arm model.
     * Returns, for each frame, whether a Joy-Con took that hand: PC VR must then not send it as a free hand as well
     * (4 December 2026: the right hand, labelled left, showed as a second controller with the left Joy-Con off).
     */
    fun handsSeen(frames: List<HandFrame>, capturedAtMs: Long, statuses: Map<HandSide, HandStatus>): BooleanArray {
        val claimed = BooleanArray(frames.size)
        if (!handFixOn) return claimed
        val arrivedNs = System.nanoTime()
        if (JoyConRecorder.on) {
            val capturedNs = capturedAtMs * 1_000_000L
            JoyConRecorder.frame(capturedNs, arrivedNs, statuses.values.count { it.present })
            val head = HeadTracker.gamePose(capturedNs)
            frames.forEachIndexed { i, f ->
                var palm: Vec3? = null
                var wrist: Vec3? = null
                synchronized(handScratch) {
                    if (HandSkeleton.fill(f, handCamera, handScratch)) {
                        palm = Vec3(handScratch[4], handScratch[5], handScratch[6])
                        wrist = Vec3(handScratch[HandSkeleton.STRIDE + 4], handScratch[HandSkeleton.STRIDE + 5], handScratch[HandSkeleton.STRIDE + 6])
                    }
                }
                val w = f[com.hayeco.flipspaces.core.hands.HandFrame.WRIST]
                val label = when (f.rightHand) { true -> 1; false -> 0; null -> -1 }
                JoyConRecorder.hand(capturedNs, arrivedNs, i, label, w.x, w.y, f.handSize, f.score, palm, wrist, head)
            }
        }
        if (frames.isEmpty()) return claimed
        // The camera saw the hand before its frame finished arriving over USB (the stamp): on 4 December 2026 the camera's
        // hand left a pause 50 ms (and 67 ms) after the Joy-Con did. The fix takes the picture as of then, so its
        // prediction to now covers that part of the delay too.
        val capturedNs = (capturedAtMs - CAMERA_SEES_BEFORE_STAMP_MS) * 1_000_000L
        val head = HeadTracker.gamePose(capturedNs) ?: return claimed
        // Every hand in the picture, placed from its skeleton (palm and wrist from the eyes, in the camera's axes).
        val palms = arrayOfNulls<Vec3>(frames.size)
        val wrists = arrayOfNulls<Vec3>(frames.size)
        synchronized(handScratch) {
            frames.forEachIndexed { i, f ->
                if (HandSkeleton.fill(f, handCamera, handScratch)) {
                    palms[i] = Vec3(handScratch[4], handScratch[5], handScratch[6])
                    wrists[i] = Vec3(handScratch[HandSkeleton.STRIDE + 4], handScratch[HandSkeleton.STRIDE + 5], handScratch[HandSkeleton.STRIDE + 6])
                }
            }
        }
        if (palms.all { it == null }) return claimed
        // 4 December 2026: hands go to Joy-Cons by place, not by side label (JoyConHandMatch). A Joy-Con lying still takes
        // no new hand (a free hand must not jump onto it), but keeps the one it is tracking (held still, not set down).
        val now = System.nanoTime()
        val forward = Vec3(0f, 0f, -com.hayeco.flipspaces.pcvr.PcVrTuning.controllerForwardM)
        val at = Array(2) { arrayOfNulls<Vec3>(frames.size) }
        val dist = Array(2) { FloatArray(frames.size) { Float.NaN } }
        for (side in 0..1) {
            val pad = pads.getOrNull(side) ?: continue
            synchronized(pad) {
                val takes = pad.started && now - pad.lastSampleNs < HELD_FRESH_NS && (!pad.pose.atRest || pad.handFix.tracking(now))
                if (!takes) return@synchronized
                val expect = pad.handFix.expected(capturedNs) ?: return@synchronized
                for (i in frames.indices) {
                    val palm = palms[i] ?: continue
                    var p = head.rotate(palm)
                    // PC VR: ALVR draws each controller 11 cm ahead along its aim, so the grip is sent that much behind the palm.
                    if (pcvr) p = p - sent(side, pad.pose.orientation).rotate(forward)
                    at[side][i] = p
                    dist[side][i] = (p - expect).length
                }
            }
        }
        val pick = JoyConHandMatch.assign(dist)
        for (side in 0..1) {
            val i = pick[side]
            if (i < 0) continue
            claimed[i] = true
            val pad = pads[side]
            val p = at[side][i] ?: continue
            synchronized(pad) {
                val used = pad.handFix.seen(capturedNs, p)
                if (JoyConRecorder.on) {
                    val frame = frames[i]
                    val w = frame[com.hayeco.flipspaces.core.hands.HandFrame.WRIST]
                    JoyConRecorder.sighting(side, capturedNs, arrivedNs, true, palms[i]!!, wrists[i], w.x, w.y, frame.handSize, frame.score, head, p, used)
                }
            }
        }
        return claimed
    }

    private fun key(name: String) = if (pcvr) "pcvr_$name" else name

    /**
     * The orientation sent for Joy-Con [hand]: in PC VR turned back by SteamVR's laser turn on the emulated Quest
     * controller ([com.hayeco.flipspaces.pcvr.PcVrTuning.aimPitchDeg]), as the tracked hands are, so the laser runs
     * along the Joy-Con's rail. 4 December 2026: held upright and level, it pointed down by about that much.
     */
    private fun sent(hand: Int, q: Quat): Quat {
        if (!pcvr) return q
        val yawSign = if (hand == 0) -1f else 1f
        val turn = Quat.fromYawPitch(yawSign * com.hayeco.flipspaces.pcvr.PcVrTuning.aimYawDeg, com.hayeco.flipspaces.pcvr.PcVrTuning.aimPitchDeg)
        return (q * turn.conjugate()).normalized()
    }

    /** Both Joy-Cons reporting and neither lying still: both are in the player's hands. */
    fun bothHeld(): Boolean = (0..1).all { h ->
        val pad = pads.getOrNull(h) ?: return@all false
        synchronized(pad) { System.nanoTime() - pad.lastSampleNs < HELD_FRESH_NS && !pad.pose.atRest }
    }

    /**
     * A held Joy-Con takes its place from the glasses' camera ([JoyConHandFix]), so the hand model must keep running for
     * it while a game has the glasses. Seen on 3 December 2026: with both Joy-Cons held in PC VR the model was paused (to
     * save power) and no hand ever reached the fix.
     */
    fun wantsHands(): Boolean = handFixOn && (0..1).any { h ->
        val pad = pads.getOrNull(h) ?: return@any false
        synchronized(pad) {
            val now = System.nanoTime()
            pad.started && now - pad.lastSampleNs < HELD_FRESH_NS && (!pad.pose.atRest || pad.handFix.tracking(now))
        }
    }

    /**
     * PC VR's arm, tuned live with Mike in SteamVR, 8 November 2026 ("Feels right"): hands 7 cm lower and 5 cm further
     * out than Daydream's, at its full shoulder width.
     */
    val PCVR_ARM_OFFSET = Vec3(0f, -0.07f, -0.05f)
    const val PCVR_ARM_SPREAD = 1.0f

    /** How long before a camera frame's stamp (its arrival over USB) the camera saw the scene, measured on the Aura. */
    const val CAMERA_SEES_BEFORE_STAMP_MS = 50L

    /** A Joy-Con silent longer than this (off, or out of range) doesn't count as held. */
    private const val HELD_FRESH_NS = 500_000_000L

    /**
     * True while Joy-Con [hand] lies still (set down): a tracked hand can take its place. Not while the camera sees a
     * hand still holding it ([JoyConHandFix.tracking]): it is held still, not set down.
     */
    fun resting(hand: Int): Boolean {
        val pad = pads.getOrNull(hand) ?: return false
        return synchronized(pad) { pad.started && pad.pose.atRest && !(handFixOn && pad.handFix.tracking(System.nanoTime())) }
    }

    /** One Joy-Con for a status screen: 0 not reporting, 1 reporting, 2 rested this session (its drift measured). */
    fun padState(hand: Int): Int {
        val pad = pads.getOrNull(hand) ?: return 0
        return synchronized(pad) { if (!pad.started) 0 else if (pad.pose.biasLearned) 2 else 1 }
    }

    private fun keep(pad: Pad) {
        val context = app ?: return
        val b = pad.pose.biasRemoteRadS
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("bias_${pad.name}", "${b.x},${b.y},${b.z}").apply()
        Log.i(TAG, "Joy-Con ${pad.name}: rested, drift %.2f degrees a second measured and kept".format(java.util.Locale.ROOT, Math.toDegrees(b.length.toDouble())))
    }

    /** The game ended: keep what each Joy-Con learned about its drift. */
    fun stop() {
        JoyConRecorder.stop()
        val context = app ?: return
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        for (pad in pads) synchronized(pad) {
            if (!pad.pose.biasLearned) return@synchronized
            val b = pad.pose.biasRemoteRadS
            edit.putString("bias_${pad.name}", "${b.x},${b.y},${b.z}")
            Log.i(TAG, "Joy-Con ${pad.name}: drift %.2f degrees a second kept for next time".format(java.util.Locale.ROOT, Math.toDegrees(b.length.toDouble())))
        }
        edit.apply()
    }

    /** Where both hands sit against the arm model, metres (x right, y up, z back), kept in the "joycons" preferences. */
    fun armOffset(context: Context): Vec3 {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key("arm_offset"), null)
        val parts = saved?.split(',')?.mapNotNull { it.toFloatOrNull() }
        return if (parts != null && parts.size == 3) Vec3(parts[0], parts[1], parts[2]) else if (pcvr) PCVR_ARM_OFFSET else JoyConArm.DEFAULT_OFFSET
    }

    /** How far apart the hands sit (1 is Daydream's shoulder width), kept in the "joycons" preferences. */
    fun armSpread(context: Context): Float =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(key("arm_spread"), if (pcvr) PCVR_ARM_SPREAD else JoyConArm.DEFAULT_SPREAD)

    fun setArmSpread(context: Context, spread: Float) {
        val s = spread.coerceIn(0f, 2f)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(key("arm_spread"), s).apply()
        for (pad in pads) synchronized(pad) { pad.arm.spread = s }
        Log.i(TAG, "Joy-Con hands spread: %.2f of shoulder width".format(java.util.Locale.ROOT, s))
    }

    /** Moves both hands, now and for later games. */
    fun setArmOffset(context: Context, offset: Vec3) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key("arm_offset"), "${offset.x},${offset.y},${offset.z}").apply()
        for (pad in pads) synchronized(pad) { pad.arm.offset = offset }
        Log.i(TAG, "Joy-Con hands moved: %.2f right, %.2f up, %.2f back (metres)".format(java.util.Locale.ROOT, offset.x, offset.y, offset.z))
    }

    private fun restore(pad: Pad) {
        pad.restored = true
        app?.let {
            pad.arm.offset = armOffset(it)
            pad.arm.spread = armSpread(it)
        }
        val saved = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString("bias_${pad.name}", null) ?: return
        val parts = saved.split(',').mapNotNull { it.toFloatOrNull() }
        if (parts.size == 3) pad.pose.restoreRemoteBias(Vec3(parts[0], parts[1], parts[2]))
    }

    fun onSample(hand: Int, readNs: Long, buttons: Int, stickX: Float, stickY: Float, gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float) {
        val pad = pads.getOrNull(hand) ?: return
        val arrivedNs = System.nanoTime()
        synchronized(pad) {
            if (!pad.restored) restore(pad)
            if (!pad.started) {
                pad.started = true
                Log.i(TAG, "Joy-Con ${pad.name} is reporting")
            }
            pad.lastSampleNs = arrivedNs
            val stamp = pad.clock.sample(readNs)
            val dt = stamp.dt
            pad.pose.update(gx, gy, gz, ax, ay, az, dt)

            val head = HeadTracker.gamePose(stamp.sampleNs) ?: Quat.IDENTITY
            val recentre = buttons and JoyConReader.RECENTRE != 0
            if (recentre && !pad.recentreHeld) {
                val out = Math.toDegrees(pad.pose.recentre(head).toDouble())
                val since = if (pad.lastRecentreNs == 0L) 0.0 else (arrivedNs - pad.lastRecentreNs) / 1e9
                pad.lastRecentreNs = arrivedNs
                Log.i(TAG, "Joy-Con ${pad.name} recentred: was %.1f degrees out, %.0f s after the last recentre, drift %s learned".format(
                    java.util.Locale.ROOT, out, since, if (pad.pose.biasLearned) "" else "not yet"))
            } else {
                pad.pose.align(head, dt)
            }
            // A rest just ended with the drift measured: keep it now, so the next session starts true too.
            val atRest = pad.pose.atRest
            if (pad.wasAtRest && !atRest && pad.pose.biasLearned) keep(pad)
            pad.wasAtRest = atRest
            pad.recentreHeld = recentre

            val q = pad.pose.orientation
            val w = pad.pose.angularVelocity
            // 1.4.0: with 6DoF glasses the arm goes where the head goes (docs/6DOF-PLAN.md).
            // 6DoF Joy-Cons: the camera's hand moves the arm's guess to where the hand really is.
            val armAt = pad.arm.update(q, w.length, head, dt)
            // The Joy-Con's own motion tells the camera fix when the hand is still (hold steady) or moving (follow at once):
            // its turn rate, and its acceleration without gravity (body axes as JoyConPose takes them, in g).
            val placed = if (handFixOn) {
                val linear = ((q.rotate(pad.pose.body(ax, ay, az)) - Vec3.UP) * 9.81f).length
                pad.handFix.apply(stamp.sampleNs, armAt, w.length, linear)
            } else armAt
            val tracking = handFixOn && pad.handFix.tracking(stamp.sampleNs)
            if (tracking != pad.handFixWasTracking) {
                pad.handFixWasTracking = tracking
                val o = pad.handFix.offset
                Log.i(TAG, "Joy-Con ${pad.name}: ${if (tracking) "the camera sees its hand, placed there" else "hand out of the camera's view, back to the arm model"} (%.0f, %.0f, %.0f cm from the arm's guess, %d seen, %d ignored)".format(
                    java.util.Locale.ROOT, o.x * 100, o.y * 100, o.z * 100, pad.handFix.accepted, pad.handFix.rejected))
            }
            if (JoyConRecorder.on) {
                JoyConRecorder.sample(hand, stamp.sampleNs, arrivedNs, dt, gx, gy, gz, ax, ay, az, q, head, armAt, placed, atRest, tracking, buttons)
            }
            val p = com.hayeco.flipspaces.spatial.HeadPositionFeed.positionAt(stamp.sampleNs)?.let { placed + it } ?: placed
            val v = pad.arm.velocity

            val (sx, sy) = JoyConStick.shape(stickX, stickY)
            val trigger = buttons and JoyConReader.TRIGGER != 0
            val stickTouched = JoyConStick.touched(stickX, stickY) || buttons and JoyConReader.STICK != 0
            val primary = buttons and JoyConReader.PRIMARY != 0
            val secondary = buttons and JoyConReader.SECONDARY != 0
            // A Joy-Con has no touch sensors: a pressed button counts as touched, and with the thumb on nothing else it
            // rests, so games draw a hand holding a controller rather than a pointing one.
            var touches = 0
            if (primary) touches = touches or 0x10
            if (secondary) touches = touches or 0x20
            if (trigger) touches = touches or 0x40
            if (stickTouched) touches = touches or 0x80
            if (!primary && !secondary && !stickTouched) touches = touches or 0x100

            val out = sink
            if (out != null) {
                out.state(hand, stamp.sampleNs, p, sent(hand, q), w, v, (buttons and 0x0F) or touches, if (trigger) 1f else 0f,
                    if (buttons and JoyConReader.SQUEEZE != 0) 1f else 0f, sx, sy)
            } else {
                PocketFeed.nativeController(
                    hand, stamp.sampleNs,
                    p.x, p.y, p.z,
                    q.x, q.y, q.z, q.w,
                    w.x, w.y, w.z,
                    v.x, v.y, v.z,
                    (buttons and 0x0F) or touches,
                    if (trigger) 1f else 0f,
                    if (buttons and JoyConReader.SQUEEZE != 0) 1f else 0f,
                    sx, sy,
                )
            }

            pad.lagSumNs += arrivedNs - readNs
            pad.lagCount++
            if (arrivedNs - pad.lastLogNs > LOG_EVERY_NS) {
                pad.lastLogNs = arrivedNs
                val c = pad.clock
                Log.i(
                    TAG,
                    "Joy-Con %s: report every %.2f ms, %d reports, %d gaps, service to app %.2f ms, %s, drift %.2f degrees a second%s%s".format(
                        java.util.Locale.ROOT, pad.name, c.periodNs / 1e6, c.reports, c.gaps, pad.lagSumNs / 1e6 / pad.lagCount.coerceAtLeast(1),
                        if (pad.pose.isAligned) "lined up" else "not lined up yet",
                        Math.toDegrees(pad.pose.biasRadS.length.toDouble()), if (pad.pose.atRest) ", resting" else "",
                        if (handFixOn) "; camera hand: %d seen, %d ignored, %s, %.0f cm off the arm".format(
                            java.util.Locale.ROOT, pad.handFix.accepted, pad.handFix.rejected,
                            if (pad.handFix.tracking(arrivedNs)) "placed by it" else "not placing", pad.handFix.offset.length * 100f,
                        ) else "",
                    ),
                )
                pad.lagSumNs = 0
                pad.lagCount = 0
            }
        }
    }
}
