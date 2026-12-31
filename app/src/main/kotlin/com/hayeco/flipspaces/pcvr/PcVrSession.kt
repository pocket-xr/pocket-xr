package com.hayeco.flipspaces.pcvr

import android.graphics.PixelFormat
import android.net.wifi.WifiManager
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.hayeco.flipspaces.FlipSpacesApp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.openxr.OpenXrPads
import com.hayeco.flipspaces.spatial.JoyConReader
import com.hayeco.flipspaces.spatial.PanelHost
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.spatial.SpaceSession

/**
 * PC VR from the Space's launcher tile: the stream over the Space, in a sub-window of the Space's own window, the way an
 * OpenXR game takes the glasses ([com.hayeco.flipspaces.openxr.OpenXrGlassesLayer]). The Space pauses underneath with
 * its windows where they were, and comes back when PC VR closes: hold Home or Capture on a Joy-Con.
 *
 * Main thread only.
 */
object PcVrSession {
    private const val TAG = "PocketXrAlvr"
    /**
     * Holding a Joy-Con's Home or Capture this long goes back to the Space. A press still recentres at once, so the hold
     * is long and shown: after [HOLD_SHOWN_MS] the game dims into the loading room with a ring filling up.
     */
    private const val HOLD_TO_LEAVE_MS = 2_000L

    /** How long closing waits for PC VR's GL thread to let go of a recording (it draws every refresh). */
    private const val RELEASE_WAIT_MS = 300L

    private var renderer: PcVrRenderer? = null
    private const val HOLD_SHOWN_MS = 300L
    /** The phone's screen goes dark this long after PC VR opens or after the last touch on it. */
    private const val PHONE_DARK_AFTER_MS = 8_000L

    private val main = Handler(Looper.getMainLooper())
    private var layer: View? = null
    private var gl: GLSurfaceView? = null
    private var layerManager: WindowManager? = null
    private var pausedSpace: SpaceActivity? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var wake: PowerManager.WakeLock? = null
    private val heldSinceMs = LongArray(2)
    /** PC VR started hand tracking (it wasn't running), so it stops it when it closes. */
    private var handsStartedHere = false

    /**
     * 1.4.3 (Mike, 10 November 2026: SteamVR "with 2 screens side by side" in Steady mode): PC VR is side by side 3D, and
     * Steady mode's Ultrawide shows that as one flat canvas. Leaving Ultrawide re-plugs the glasses' display, which would
     * close PC VR's window, so Steady mode is left first, PC VR opens once the glasses are back in 3D, and Steady mode comes
     * back when PC VR closes.
     */
    private var steadyBack = false
    private var steadyWaitSinceMs = 0L
    private var threeDSinceMs = 0L
    private const val STEADY_WAIT_MS = 40_000L
    private const val THREE_D_SETTLE_MS = 2_000L

    val isOpen: Boolean get() = layer != null

    /** What the PC helper is doing for this PC VR session, for the loading card; null before it starts. */
    @Volatile var helperStage: PcVrHelper.Stage? = null
        private set
    @Volatile var helperPc: String? = null
        private set
    /** This session's PC helper, for the freeze guard. */
    @Volatile var helper: PcVrHelper? = null
        private set

    /** When the portal into PC VR began to open and to close (System.nanoTime), for the renderer; 0 when not. */
    @Volatile var portalOpenNs = 0L
        private set
    @Volatile var portalCloseNs = 0L
        private set
    const val PORTAL_OPEN_MS = 750L
    const val PORTAL_CLOSE_MS = 550L

    /** 0 to 1 while Home or Capture is held to leave, for the glasses to show; 0 otherwise. */
    @Volatile var leaveProgress = 0f
        private set

    /** Told on the main thread when PC VR opens or closes: the phone's trackpad shows its way back. */
    val changed = mutableListOf<(Boolean) -> Unit>()

    /** The freeze guard: the PC helper, if there is one, asks the streamer for a fresh full frame. Any thread. */
    fun askFreshFrame() {
        val h = helper ?: return
        val pc = h.lastPc ?: return
        Thread({ h.freshFrame(pc) }, "pcvr-fresh-frame").start()
    }

    /** A touch on the dark phone: its screen on again for a while. */
    fun wakePhone() {
        if (wake == null) return
        main.removeCallbacks(panelOff)
        PanelHost.phonePanel(true)
        main.postDelayed(panelOff, PHONE_DARK_AFTER_MS)
    }

    /** The launcher's tile: an app entry for the manifest's PC VR alias, which only gives it a name and an icon. */
    fun tile(packageName: String, label: String = PcVrTileStatus.TILE) = com.hayeco.flipspaces.core.AppEntry(label, packageName, TILE_ACTIVITY)

    fun isTile(app: com.hayeco.flipspaces.core.AppEntry) = app.activityName == TILE_ACTIVITY

    private const val TILE_ACTIVITY = "com.hayeco.flipspaces.pcvr.PcVrTile"

    /** The launcher's PC VR tile. */
    fun open(why: String) {
        main.post {
            val control = com.hayeco.flipspaces.spatial.GlassesDisplayControl
            if (layer == null && AlvrBridge.available && (control.steadyActive || control.steadyChanging)) {
                val ctx = SpaceActivity.forGame()?.applicationContext
                if (ctx == null) {
                    Log.w(TAG, "PC VR: no Space on the glasses to open over")
                    return@post
                }
                Log.i(TAG, "PC VR: Steady mode is on; leaving it first, as PC VR needs the glasses in 3D")
                com.hayeco.flipspaces.spatial.GlassesNotice.post(FlipSpacesApp.text(R.string.sys_pcvr_leaving_steady), 8_000L)
                control.steady(ctx, false)
                // Steady mode that came on for Netflix has nothing to come back for: PC VR closed the app.
                steadyBack = !com.hayeco.flipspaces.spatial.SpaceSession.steadyForFilm
                steadyWaitSinceMs = SystemClock.elapsedRealtime()
                threeDSinceMs = 0L
                main.postDelayed({ openWhenThreeD(why) }, 500L)
                return@post
            }
            if (layer != null || !AlvrBridge.available) {
                if (!AlvrBridge.available) Log.w(TAG, "PC VR: the ALVR library is not in this build")
                return@post
            }
            val space = SpaceActivity.forGame()
            val host = space?.gameHostWindow()
            val token = host?.decorView?.windowToken
            if (space == null || host == null || token == null) {
                Log.w(TAG, "PC VR: no Space on the glasses to open over")
                return@post
            }
            // ALVR finds the PC streamer by mDNS, which needs multicast on Wi-Fi.
            // 1.3.1: guarded; 1.3.0's release build lacked the permission and this crashed the app.
            multicast = runCatching {
                space.applicationContext.getSystemService(WifiManager::class.java)
                    ?.createMulticastLock("pocketxr-pcvr")?.apply { setReferenceCounted(false); acquire() }
            }.onFailure { Log.w(TAG, "PC VR: no Wi-Fi multicast lock, finding the PC may be slower: ${it.message}") }.getOrNull()
            val (vw, vh) = AlvrBridge.viewSize(PcVrRenderer.MARGIN)
            // ALVR asks this activity for the microphone permission at start, if it isn't granted yet.
            // Always 60: a different rate makes ALVR restart SteamVR, and the game with it (8 November 2026, a heat mode
            // that asked for 30 when hot left SteamVR waiting for a restart only ALVR's dashboard can do).
            AlvrBridge.init(space, vw, vh, 60f)

            val pads = PcVrPads()
            heldSinceMs.fill(0L)
            OpenXrPads.start(space, pcVr = true)
            OpenXrPads.sink = OpenXrPads.Sink { hand, sampleNs, p, q, w, v, buttons, trigger, squeeze, sx, sy ->
                pads.store(hand, sampleNs, p, q, w, v)
                // A hand sent as a tracked hand has its pinch as the trigger; its Joy-Con (set down) stays out.
                if (pads.streaming && !(hand in 0..1 && PcVrHands.active[hand])) AlvrBridge.sendButtons(hand, buttons, trigger, squeeze, sx, sy)
                watchLeave(hand, buttons)
            }
            PanelHost.joyCons(true)

            val view = GLSurfaceView(host.context).apply {
                setEGLContextClientVersion(3)
                setZOrderOnTop(true)
                // See-through, for the portal: the Space shows around the opening circle while it grows.
                setEGLConfigChooser(8, 8, 8, 8, 0, 0)
                holder.setFormat(PixelFormat.TRANSLUCENT)
                setRenderer(PcVrRenderer(space, pads).also { renderer = it })
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
            val root = FrameLayout(host.context).apply {
                addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                this.token = token
                title = "Pocket XR PC VR"
            }
            val manager = host.context.getSystemService(WindowManager::class.java)
            val shown = runCatching { manager.addView(root, params) }
            if (shown.isFailure) {
                Log.w(TAG, "PC VR: no window over the Space: ${shown.exceptionOrNull()?.message}")
                teardown()
                return@post
            }
            layer = root
            gl = view
            layerManager = manager
            pausedSpace = space
            SpaceSession.gameOwnsGlasses = true
            // The portal opens over the live Space; the Space pauses once it has filled the view.
            portalOpenNs = System.nanoTime()
            portalCloseNs = 0L
            main.postDelayed({ if (pausedSpace === space && portalCloseNs == 0L) space.pauseForGame(true) }, PORTAL_OPEN_MS + 100L)
            keepAwake(space, true)
            // Hands for SteamVR: started with PC VR if they aren't running, and stopped with it again.
            handsStartedHere = com.hayeco.flipspaces.hands.HandInputManager.startForPcVr(space)
            leaveProgress = 0f
            // The PC helper, if one answers, starts SteamVR so nobody has to touch the PC.
            helperStage = null
            helperPc = null
            val helper = PcVrHelper(space).also { it.alvrName = AlvrBridge.hostname() }
            this.helper = helper
            Thread({
                helper.startSteamVr(
                    stage = { s, pc -> helperStage = s; helperPc = pc },
                    stop = { layer !== root || pads.streaming },
                )
            }, "pcvr-helper").start()
            changed.toList().forEach { it(true) }
            Log.i(TAG, "PC VR open over the Space ($why)")
        }
    }

    /** 1.4.3: PC VR waits until Steady mode is off and the glasses have held 3D for a moment, then opens. */
    private fun openWhenThreeD(why: String) {
        val control = com.hayeco.flipspaces.spatial.GlassesDisplayControl
        val now = SystemClock.elapsedRealtime()
        val ready = !control.steadyChanging && !control.steadyActive && SpaceActivity.forGame() != null && control.stereoState == 1
        if (ready) {
            if (threeDSinceMs == 0L) threeDSinceMs = now
            if (now - threeDSinceMs >= THREE_D_SETTLE_MS) {
                Log.i(TAG, "PC VR: Steady mode is off and the glasses are in 3D; opening")
                open(why)
                return
            }
        } else {
            threeDSinceMs = 0L
        }
        if (now - steadyWaitSinceMs > STEADY_WAIT_MS) {
            Log.w(TAG, "PC VR: the glasses did not get to 3D within ${STEADY_WAIT_MS / 1000} s of leaving Steady mode; not opened")
            com.hayeco.flipspaces.spatial.GlassesNotice.post(FlipSpacesApp.text(R.string.sys_pcvr_no_3d), 8_000L)
            steadyBack = false
            return
        }
        main.postDelayed({ openWhenThreeD(why) }, 500L)
    }

    /** Back to the Space, its windows where they were. */
    /** [now]: no portal, at once (the Space itself is closing). */
    fun close(why: String, now: Boolean = false) {
        main.post {
            if (layer == null) return@post
            if (now) {
                finishClose(why)
                return@post
            }
            if (portalCloseNs != 0L) return@post
            // The Space first, then the portal closes over it, then the stream goes.
            pausedSpace?.pauseForGame(false)
            portalCloseNs = System.nanoTime()
            Log.i(TAG, "PC VR closing: $why")
            main.postDelayed({ finishClose(why) }, PORTAL_CLOSE_MS + 80L)
        }
    }

    private fun finishClose(why: String) {
        run {
            if (layer == null) return
            // 1.3.1: PC VR lets go of a recording first, on its GL thread, so the Space carries on in the same video.
            val r = renderer
            gl?.let { v ->
                if (r != null) {
                    val done = java.util.concurrent.CountDownLatch(1)
                    v.queueEvent { r.releaseRecording(); done.countDown() }
                    done.await(RELEASE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
            renderer = null
            gl?.onPause()
            layer?.let { v -> runCatching { layerManager?.removeView(v) } }
            layer = null
            gl = null
            layerManager = null
            teardown()
            if (handsStartedHere) pausedSpace?.let { com.hayeco.flipspaces.hands.HandInputManager.stopHands(it) }
            handsStartedHere = false
            pausedSpace = null
            portalCloseNs = 0L
            SpaceSession.gameOwnsGlasses = false
            leaveProgress = 0f
            changed.toList().forEach { it(false) }
            Log.i(TAG, "PC VR closed, the Space is back: $why")
            // 1.4.3: Steady mode was left for PC VR; it comes back now.
            if (steadyBack) {
                steadyBack = false
                val ctx = SpaceActivity.forGame()?.applicationContext
                if (ctx != null) main.postDelayed({
                    Log.i(TAG, "PC VR closed: Steady mode back on, as it was before PC VR")
                    com.hayeco.flipspaces.spatial.GlassesDisplayControl.steady(ctx, true)
                }, 1_500L)
            }
        }
    }

    private fun teardown() {
        OpenXrPads.sink = null
        PanelHost.joyCons(false)
        OpenXrPads.stop()
        keepAwake(null, false)
        AlvrBridge.destroy()
        multicast?.let { if (it.isHeld) it.release() }
        multicast = null
    }

    /** Joy-Con thread: Home or Capture held for [HOLD_TO_LEAVE_MS] leaves PC VR. */
    private fun watchLeave(hand: Int, buttons: Int) {
        if (hand !in 0..1) return
        val now = SystemClock.uptimeMillis()
        if (buttons and JoyConReader.RECENTRE == 0) heldSinceMs[hand] = 0L
        else if (heldSinceMs[hand] == 0L) heldSinceMs[hand] = now
        // A hold that already left counts for nothing until the button is let go.
        val since = heldSinceMs.filter { it > 0L }.minOrNull()
        val held = if (since == null) 0L else now - since
        leaveProgress = ((held - HOLD_SHOWN_MS).toFloat() / (HOLD_TO_LEAVE_MS - HOLD_SHOWN_MS)).coerceIn(0f, 1f)
        if (held >= HOLD_TO_LEAVE_MS) {
            for (h in 0..1) if (heldSinceMs[h] > 0L) heldSinceMs[h] = -1L
            close("Home or Capture held on a Joy-Con")
        }
    }

    /** As for games: the phone stays awake with its panel off, so locking never takes the glasses' display away. */
    @Suppress("DEPRECATION")
    private fun keepAwake(space: SpaceActivity?, on: Boolean) {
        if (on && space != null) {
            val power = space.applicationContext.getSystemService(PowerManager::class.java)
            wake = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "PocketXR:pcvr").apply { acquire() }
            main.postDelayed(panelOff, PHONE_DARK_AFTER_MS)
        } else {
            main.removeCallbacks(panelOff)
            wake?.let { if (it.isHeld) it.release() }
            if (wake != null) PanelHost.phonePanel(true)
            wake = null
        }
    }

    private val panelOff = Runnable { PanelHost.phonePanel(false) }
}
