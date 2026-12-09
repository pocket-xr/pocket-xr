package com.hayeco.flipspaces.core.spatial

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Real position for a Joy-Con: where the glasses' camera sees the hand that holds it.
 *
 * A Joy-Con has only a motion sensor, so [JoyConArm] guesses its place from its turn and can never move nearer or
 * farther. The glasses' camera sees the hand (MediaPipe, with its distance from the hand's size), about 20 times a
 * second, each picture about 130 ms late, steady to half a centimetre sideways but with about 2 cm of noise in depth.
 *
 * 4 December 2026 (second rewrite, from Mike's recordings): the Joy-Con is placed by the camera itself, not by the arm
 * model plus a gap. A small Kalman filter keeps the hand's place and speed in the room:
 *
 * - each sighting corrects it at the picture's own moment, depth trusted less than sideways ([depthM] against [sideM]);
 * - between sightings, and over the camera's lateness, it carries on at the hand's speed (slowing over [velocityTauS]),
 *   so a moving hand is not drawn where it was 130 ms ago;
 * - how quickly the place may change follows the Joy-Con's own motion: held still (turning under [turnScale] and
 *   accelerating under [accelScale]) the filter changes slowly ([stillNoise]), so the camera's depth noise does not
 *   shake it; moving, it follows at once ([accelNoise]). On the recording this took the wobble of a still hand from 1.0
 *   to 0.7 cm and the error while moving from 2.1 to 1.9 cm;
 * - a correction never jumps: it glides in over [glideS] (build 4 snapped 2 to 4 cm 20 times a second, which shook);
 * - with no sighting for [lostAfterNs] (hand out of view) the Joy-Con stays where it was and follows the arm model's
 *   moves from there, easing back to the arm model over [releaseTauS] only if the hand stays away.
 *
 * Measured offline on Mike's 4 December recording (177 s, 1786 sightings), against the camera smoothed both ways in time:
 * sideways error median 1.3 cm (build 4: 2.6), 90% 4.6 (7.2); depth now follows the hand.
 *
 * A seen hand is ignored (it is the other hand, someone else's, or a wrong guess) when it is nearer the eyes than
 * [nearM] or farther than [farM], when it is more than [acquireM] from the arm model before tracking starts, or more
 * than [gateM] from where this fix expects the hand while tracking (depth counted at half, being the noisy part).
 *
 * Positions are metres from the eyes in the room's axes (x right, y up, z back), as [JoyConArm] gives them. Not thread
 * safe.
 */
class JoyConHandFix(
    val historyNs: Long = 1_000_000_000L,
    val sideM: Float = 0.006f,
    val depthM: Float = 0.06f,
    val accelNoise: Float = 8f,
    val stillNoise: Float = 1f,
    val turnScale: Float = 0.6f,
    val accelScale: Float = 3f,
    val motionFallS: Float = 0.15f,
    val velocityTauS: Float = 0.6f,
    val glideS: Float = 0.07f,
    val lostAfterNs: Long = 600_000_000L,
    val releaseTauS: Float = 2.0f,
    val nearM: Float = 0.12f,
    val farM: Float = 1.0f,
    val acquireM: Float = 0.45f,
    val gateM: Float = 0.30f,
    val maxSpeed: Float = 4f,
) {
    private val times = LongArray(HISTORY)
    private val places = arrayOfNulls<Vec3>(HISTORY)
    private val motions = FloatArray(HISTORY)
    private var motion = 0f
    private var count = 0
    private var head = 0

    // The filter: place and speed (x, y, z, vx, vy, vz) at [stateNs], and its 6x6 covariance.
    private val x = DoubleArray(6)
    private val p = DoubleArray(36)
    private var hasState = false
    private var stateNs = 0L

    /** Gap between what is drawn and the filter, left by a correction; it fades over [glideS]. */
    private var glide = Vec3.ZERO

    /** While the hand is lost: the drawn place minus the arm model, fading over [releaseTauS]. */
    private var lostGap = Vec3.ZERO
    private var wasTracking = false

    private var lastArrivedNs = Long.MIN_VALUE
    private var lastApplyNs = Long.MIN_VALUE
    private var lastArm = Vec3.ZERO
    private var lastBase = Vec3.ZERO

    /** How many seen hands were ignored, for the logs. */
    var rejected = 0
        private set

    /** How many seen hands were used, for the logs. */
    var accepted = 0
        private set

    /** Whether a sighting of this Joy-Con's hand arrived in the last [lostAfterNs] before [nowNs]. */
    fun tracking(nowNs: Long): Boolean = lastArrivedNs != Long.MIN_VALUE && nowNs - lastArrivedNs <= lostAfterNs

    /** Where the Joy-Con is drawn against the arm model's guess, metres, for the logs. */
    val offset: Vec3 get() = lastBase + glide - lastArm

    /**
     * The arm model put the Joy-Con at [arm] at [tNs], with the Joy-Con turning at [turnRadS] and accelerating at
     * [accelMs2] (without gravity): returns where it is drawn. Called at the Joy-Con's own rate, in time order.
     */
    fun apply(tNs: Long, arm: Vec3, turnRadS: Float = 0f, accelMs2: Float = 0f): Vec3 {
        val dt = if (lastApplyNs == Long.MIN_VALUE) 0f else ((tNs - lastApplyNs).coerceIn(0L, 200_000_000L) / 1e9f)
        // Motion 0 (still) to 1 (moving): rises at once, falls over motionFallS.
        val m = maxOf(turnRadS / turnScale, accelMs2 / accelScale).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
        motion = when {
            m >= motion -> m
            dt <= 0f -> motion
            else -> motion + (m - motion) * (1f - exp(-dt / motionFallS))
        }
        record(tNs, arm, motion)
        lastApplyNs = tNs
        lastArm = arm
        val base = base(tNs, arm, dt)
        lastBase = base
        if (dt > 0f) glide = glide * exp(-dt / glideS)
        if (glide.length < 1e-5f) glide = Vec3.ZERO
        return base + glide
    }

    /** The place before the glide: the filter while tracking, otherwise the arm model plus a fading gap. */
    private fun base(tNs: Long, arm: Vec3, dt: Float): Vec3 {
        val now = tracking(tNs)
        if (now && hasState) {
            wasTracking = true
            return predicted(tNs)
        }
        if (wasTracking) {
            // Just lost: carry on from the last drawn place, moving with the arm from there.
            wasTracking = false
            lostGap = lastBase - lastArm
            hasState = false
        }
        if (dt > 0f) lostGap = lostGap * exp(-dt / releaseTauS)
        if (lostGap.length < 1e-4f) lostGap = Vec3.ZERO
        return arm + lostGap
    }

    /**
     * Where this fix expects the hand at [capturedNs], for matching camera hands to Joy-Cons: the filter's place while
     * tracking, otherwise the arm model's (with the gap kept since the hand was lost). Null with no arm history then.
     */
    fun expected(capturedNs: Long): Vec3? {
        if (lastApplyNs != Long.MIN_VALUE && tracking(lastApplyNs) && hasState) return predicted(capturedNs)
        return armAt(capturedNs)?.let { it + lostGap }
    }

    /**
     * The camera saw this Joy-Con's hand at [hand] at [capturedNs] (the moment of the picture, on the same clock as
     * [apply]). Returns whether it was used.
     */
    fun seen(capturedNs: Long, hand: Vec3): Boolean {
        val distance = hand.length
        if (!(hand.x.isFinite() && hand.y.isFinite() && hand.z.isFinite()) || distance !in nearM..farM) return reject()
        val armThen = armAt(capturedNs) ?: return reject()
        val nowNs = if (lastApplyNs == Long.MIN_VALUE) capturedNs else lastApplyNs
        val before = if (lastApplyNs == Long.MIN_VALUE) null else lastBase
        val trackingNow = hasState && tracking(nowNs)
        if (trackingNow) {
            // A picture older than the filter's own moment came late: it has nothing new.
            if (capturedNs < stateNs) return reject()
            val expect = predicted(capturedNs)
            val gap = hand - expect
            val dir = hand * (1f / distance)
            val along = gap dot dir
            if ((gap - dir * (along * 0.5f)).length > gateM) return reject()
            predictTo(capturedNs)
            update(hand, dir)
        } else {
            if ((hand - (armThen + lostGap)).length > acquireM) return reject()
            start(hand, capturedNs)
            wasTracking = true
        }
        lastArrivedNs = maxOf(nowNs, capturedNs)
        accepted++
        // No jump: what was drawn stays drawn, and the new place glides in.
        if (before != null) {
            val after = predicted(nowNs)
            glide = glide + (before - after)
            lastBase = after
        }
        return true
    }

    /** Forget the camera: back to the arm model at once. */
    fun reset() {
        hasState = false
        wasTracking = false
        glide = Vec3.ZERO
        lostGap = Vec3.ZERO
        lastArrivedNs = Long.MIN_VALUE
    }

    private fun reject(): Boolean {
        rejected++
        return false
    }

    // ---- The filter ----

    private fun start(hand: Vec3, tNs: Long) {
        x[0] = hand.x.toDouble(); x[1] = hand.y.toDouble(); x[2] = hand.z.toDouble()
        x[3] = 0.0; x[4] = 0.0; x[5] = 0.0
        p.fill(0.0)
        val s = (sideM * 2.0) * (sideM * 2.0)
        for (i in 0 until 3) p[i * 6 + i] = s
        for (i in 3 until 6) p[i * 6 + i] = 0.3 * 0.3
        stateNs = tNs
        hasState = true
    }

    /** The place at [tNs] (later or earlier than the filter's moment), going on at the slowing speed. */
    private fun predicted(tNs: Long): Vec3 {
        if (!hasState) return lastArm
        val dt = ((tNs - stateNs).coerceIn(-300_000_000L, 300_000_000L)) / 1e9
        val tau = velocityTauS.toDouble()
        val k = if (dt >= 0) tau * (1 - exp(-dt / tau)) else dt
        var vx = x[3]; var vy = x[4]; var vz = x[5]
        val speed = sqrt(vx * vx + vy * vy + vz * vz)
        if (speed > maxSpeed) {
            val s = maxSpeed / speed
            vx *= s; vy *= s; vz *= s
        }
        return Vec3((x[0] + vx * k).toFloat(), (x[1] + vy * k).toFloat(), (x[2] + vz * k).toFloat())
    }

    /** Moves the filter on to [tNs]. */
    private fun predictTo(tNs: Long) {
        val dt = (tNs - stateNs).coerceIn(0L, 1_000_000_000L) / 1e9
        stateNs = tNs
        if (dt <= 0.0) return
        val tau = velocityTauS.toDouble()
        val a = exp(-dt / tau)
        val b = tau * (1 - a)
        for (i in 0 until 3) {
            x[i] += x[3 + i] * b
            x[3 + i] *= a
        }
        // P = F P F' + Q, with F = [[I, bI], [0, aI]] the same on each axis.
        val f = DoubleArray(36)
        for (i in 0 until 3) {
            f[i * 6 + i] = 1.0
            f[i * 6 + 3 + i] = b
            f[(3 + i) * 6 + 3 + i] = a
        }
        val fp = mul(f, p, 6, 6, 6)
        val fpf = mulT(fp, f, 6, 6, 6)
        val level = (stillNoise + (accelNoise - stillNoise) * motionBetween(tNs - (dt * 1e9).toLong(), tNs)).toDouble()
        val q = level * level
        for (i in 0 until 3) {
            fpf[i * 6 + i] += q * dt * dt * dt * dt / 4
            fpf[i * 6 + 3 + i] += q * dt * dt * dt / 2
            fpf[(3 + i) * 6 + i] += q * dt * dt * dt / 2
            fpf[(3 + i) * 6 + 3 + i] += q * dt * dt
        }
        fpf.copyInto(p)
    }

    /** Takes the sighting [hand], seen along [dir] from the eyes: sideways trusted to [sideM], depth to [depthM]. */
    private fun update(hand: Vec3, dir: Vec3) {
        val d = doubleArrayOf(dir.x.toDouble(), dir.y.toDouble(), dir.z.toDouble())
        val ss = sideM.toDouble() * sideM
        val dd = depthM.toDouble() * depthM
        // S = P[0:3,0:3] + R, R = ss (I - d d') + dd d d'.
        val s = DoubleArray(9)
        for (i in 0 until 3) for (j in 0 until 3) {
            val r = (if (i == j) ss else 0.0) + (dd - ss) * d[i] * d[j]
            s[i * 3 + j] = p[i * 6 + j] + r
        }
        val si = inverse3(s) ?: return
        // K = P[:,0:3] S^-1 (6x3).
        val pc = DoubleArray(18)
        for (i in 0 until 6) for (j in 0 until 3) pc[i * 3 + j] = p[i * 6 + j]
        val k = mul(pc, si, 6, 3, 3)
        val y = doubleArrayOf(hand.x - x[0], hand.y - x[1], hand.z - x[2])
        for (i in 0 until 6) x[i] += k[i * 3] * y[0] + k[i * 3 + 1] * y[1] + k[i * 3 + 2] * y[2]
        // P = P - K P[0:3,:].
        val np = p.copyOf()
        for (i in 0 until 6) for (j in 0 until 6) {
            var sum = 0.0
            for (m in 0 until 3) sum += k[i * 3 + m] * p[m * 6 + j]
            np[i * 6 + j] -= sum
        }
        np.copyInto(p)
    }

    // ---- The arm model's recent places ----

    private fun record(tNs: Long, p: Vec3, m: Float) {
        times[head] = tNs
        places[head] = p
        motions[head] = m
        head = (head + 1) % HISTORY
        if (count < HISTORY) count++
    }

    /** The most motion the Joy-Con had from [fromNs] to [toNs] (the latest known before then if none); 1 with no history. */
    private fun motionBetween(fromNs: Long, toNs: Long): Float {
        if (count == 0) return 1f
        var most = -1f
        for (k in 0 until count) {
            val i = (head - 1 - k + 2 * HISTORY) % HISTORY
            val t = times[i]
            if (t > toNs) continue
            most = maxOf(most, motions[i])
            if (t <= fromNs) break
        }
        return if (most < 0f) 1f else most
    }

    /** The arm model's place at [tNs], from the kept history; null when [tNs] is older than it (or there is none). */
    private fun armAt(tNs: Long): Vec3? {
        if (count == 0) return null
        val newestIdx = (head - 1 + HISTORY) % HISTORY
        val newestNs = times[newestIdx]
        if (newestNs - tNs > historyNs) return null
        if (tNs >= newestNs) return places[newestIdx]
        var later = newestIdx
        for (k in 1 until count) {
            val i = (newestIdx - k + HISTORY) % HISTORY
            if (times[i] <= tNs) {
                val a = places[i]!!
                val b = places[later]!!
                val span = (times[later] - times[i]).toFloat()
                val f = if (span <= 0f) 0f else (tNs - times[i]) / span
                return a + (b - a) * f
            }
            later = i
        }
        return null
    }

    companion object {
        /** Enough for [historyNs] at the Joy-Con's samples (up to 600 a second, kept 1 s). */
        private const val HISTORY = 1024

        /** a (r x n) times b (n x c). */
        private fun mul(a: DoubleArray, b: DoubleArray, r: Int, n: Int, c: Int): DoubleArray {
            val o = DoubleArray(r * c)
            for (i in 0 until r) for (j in 0 until c) {
                var s = 0.0
                for (m in 0 until n) s += a[i * n + m] * b[m * c + j]
                o[i * c + j] = s
            }
            return o
        }

        /** a (r x n) times b' where b is (c x n). */
        private fun mulT(a: DoubleArray, b: DoubleArray, r: Int, n: Int, c: Int): DoubleArray {
            val o = DoubleArray(r * c)
            for (i in 0 until r) for (j in 0 until c) {
                var s = 0.0
                for (m in 0 until n) s += a[i * n + m] * b[j * n + m]
                o[i * c + j] = s
            }
            return o
        }

        private fun inverse3(m: DoubleArray): DoubleArray? {
            val a = m[0]; val b = m[1]; val c = m[2]
            val d = m[3]; val e = m[4]; val f = m[5]
            val g = m[6]; val h = m[7]; val i = m[8]
            val co0 = e * i - f * h
            val co1 = -(d * i - f * g)
            val co2 = d * h - e * g
            val det = a * co0 + b * co1 + c * co2
            if (kotlin.math.abs(det) < 1e-30) return null
            val r = 1.0 / det
            return doubleArrayOf(
                co0 * r, -(b * i - c * h) * r, (b * f - c * e) * r,
                co1 * r, (a * i - c * g) * r, -(a * f - c * d) * r,
                co2 * r, -(a * h - b * g) * r, (a * e - b * d) * r,
            )
        }
    }
}
