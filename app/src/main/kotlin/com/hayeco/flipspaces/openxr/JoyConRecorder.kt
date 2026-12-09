package com.hayeco.flipspaces.openxr

import android.content.Context
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.Vec3
import java.io.File
import java.util.concurrent.LinkedBlockingQueue

/**
 * For building the Joy-Con and camera filter offline (3 December 2026): every Joy-Con sample and every hand sighting,
 * as text lines, to a file. It changes nothing the Joy-Cons do. On only while the file joycon-rec/ON exists in the app's
 * external files folder (made over adb), checked when a game or PC VR starts; each recording stops after
 * [MAX_NS] or when the session ends. Lines are queued and written on a thread of their own.
 *
 * Line kinds (times on System.nanoTime's clock, positions metres in the room's axes from the eyes, x right, y up, z back):
 * - `J,hand,sampleNs,arrivedNs,dt,gx,gy,gz,ax,ay,az,qx,qy,qz,qw,hx,hy,hz,hw,armX,armY,armZ,outX,outY,outZ,atRest,tracking,buttons`
 *   gyro rad/s and accelerometer g in the Joy-Con's own axes; q the Joy-Con, h the head; arm the arm model, out what
 *   was sent.
 * - `S,hand,capturedNs,arrivedNs,source,palmX,palmY,palmZ,wristX,wristY,wristZ,imgX,imgY,imgSize,score,hx,hy,hz,hw,atX,atY,atZ,used`
 *   palm and wrist in the head frame; img the wrist in the picture (0 to 1) and the hand's size there; at the palm in
 *   the room as given to the fix; used whether the fix took it.
 * - `F,capturedNs,arrivedNs,present` one per camera result, with how many hands were present.
 * - `P,capturedNs,uptimeMs,elapsedMs,file` a glasses camera picture saved beside the recording (5 December 2026), at
 *   most one a second, as the camera sent it (MJPEG); uptime and elapsed (since boot, with sleep) clocks at saving, so
 *   pictures of the glasses' screen named by /proc/uptime can be set against it.
 * - `H,...` first, the session: PC VR or a game, and its settings.
 */
object JoyConRecorder {
    private const val TAG = "PocketXrOpenXr"
    private const val DIR = "joycon-rec"
    private const val MAX_NS = 15L * 60 * 1_000_000_000L

    @Volatile var on = false
        private set
    private var startedNs = 0L
    @Volatile private var queue: LinkedBlockingQueue<String>? = null
    @Volatile private var dir: File? = null
    @Volatile private var lastSnapMs = 0L
    private val snaps = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "JoyConSnapshots") }

    fun start(context: Context, header: String) {
        stop()
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, DIR)
        if (!File(dir, "ON").exists()) return
        val file = File(dir, "rec-${System.currentTimeMillis()}.csv")
        this.dir = dir
        lastSnapMs = 0L
        val q = LinkedBlockingQueue<String>()
        queue = q
        startedNs = System.nanoTime()
        q.put("H,$header")
        on = true
        Thread({
            runCatching {
                file.bufferedWriter().use { w ->
                    while (true) {
                        val line = q.take()
                        if (line === END) break
                        w.write(line)
                        w.write('\n'.code)
                        if (q.isEmpty()) w.flush()
                    }
                }
            }.onFailure { Log.w(TAG, "Joy-Con recording stopped: ${it.message}") }
        }, "JoyConRecorder").start()
        Log.i(TAG, "Joy-Con recording to ${file.absolutePath}")
    }

    fun stop() {
        if (!on) return
        on = false
        queue?.put(END)
        queue = null
        Log.i(TAG, "Joy-Con recording ended")
    }

    private fun put(line: String) {
        if (System.nanoTime() - startedNs > MAX_NS) {
            stop()
            return
        }
        queue?.offer(line)
    }

    fun sample(
        hand: Int, sampleNs: Long, arrivedNs: Long, dt: Float,
        gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float,
        q: Quat, head: Quat, arm: Vec3, out: Vec3, atRest: Boolean, tracking: Boolean, buttons: Int,
    ) {
        if (!on) return
        val b = StringBuilder(256).append("J,").append(hand).append(',').append(sampleNs).append(',').append(arrivedNs)
            .append(',').append(dt)
        b.f(gx).f(gy).f(gz).f(ax).f(ay).f(az).q(q).q(head).v(arm).v(out)
        b.append(',').append(if (atRest) 1 else 0).append(',').append(if (tracking) 1 else 0).append(',').append(buttons)
        put(b.toString())
    }

    fun sighting(
        hand: Int, capturedNs: Long, arrivedNs: Long, skeleton: Boolean, palm: Vec3, wrist: Vec3?,
        imgX: Float, imgY: Float, imgSize: Float, score: Float, head: Quat, at: Vec3, used: Boolean,
    ) {
        if (!on) return
        val b = StringBuilder(256).append("S,").append(hand).append(',').append(capturedNs).append(',').append(arrivedNs)
            .append(',').append(if (skeleton) "skel" else "ray")
        b.v(palm).v(wrist ?: Vec3(Float.NaN, Float.NaN, Float.NaN)).f(imgX).f(imgY).f(imgSize).f(score).q(head).v(at)
        b.append(',').append(if (used) 1 else 0)
        put(b.toString())
    }

    /**
     * Every hand in a camera picture, whichever Joy-Con (if any) it is given to: its index in the picture, MediaPipe's
     * label (1 right, 0 left, -1 none), the wrist's place in the picture, size and score, the skeleton's palm and wrist
     * from the eyes (NaN when the skeleton could not be fitted) and the head's turn at the picture.
     * 4 December 2026: with the hand labelled left and the left Joy-Con off, the right Joy-Con's sightings were lost.
     */
    fun hand(
        capturedNs: Long, arrivedNs: Long, index: Int, label: Int, imgX: Float, imgY: Float, imgSize: Float, score: Float,
        palm: Vec3?, wrist: Vec3?, head: Quat?,
    ) {
        if (!on) return
        val nan = Vec3(Float.NaN, Float.NaN, Float.NaN)
        val b = StringBuilder(256).append("R,").append(capturedNs).append(',').append(arrivedNs).append(',').append(index)
            .append(',').append(label)
        b.f(imgX).f(imgY).f(imgSize).f(score).v(palm ?: nan).v(wrist ?: nan).q(head ?: Quat(Float.NaN, Float.NaN, Float.NaN, Float.NaN))
        put(b.toString())
    }

    /**
     * The camera's picture [data] (its first [size] bytes, MJPEG) seen at [capturedAtMs] (uptime): saved at most once a
     * second while recording, copied here because the camera thread reuses the array.
     */
    fun snapshot(capturedAtMs: Long, data: ByteArray, size: Int) {
        if (!on) return
        val d = dir ?: return
        if (capturedAtMs - lastSnapMs < SNAP_EVERY_MS) return
        lastSnapMs = capturedAtMs
        val copy = data.copyOf(size)
        val uptime = android.os.SystemClock.uptimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val name = "snap-$capturedAtMs.jpg"
        put("P,${capturedAtMs * 1_000_000L},$uptime,$elapsed,$name")
        snaps.execute { runCatching { File(d, name).writeBytes(copy) } }
    }

    private const val SNAP_EVERY_MS = 1_000L

    fun frame(capturedNs: Long, arrivedNs: Long, present: Int) {
        if (!on) return
        put("F,$capturedNs,$arrivedNs,$present")
    }

    private fun StringBuilder.f(x: Float) = append(',').append(x)
    private fun StringBuilder.v(p: Vec3) = f(p.x).f(p.y).f(p.z)
    private fun StringBuilder.q(r: Quat) = f(r.x).f(r.y).f(r.z).f(r.w)

    private val END = String(charArrayOf('\u0000'))
}
