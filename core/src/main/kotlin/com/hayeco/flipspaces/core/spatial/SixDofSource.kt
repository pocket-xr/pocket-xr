package com.hayeco.flipspaces.core.spatial

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unreleased (docs/6DOF-PLAN.md, step 2): a glasses SDK's 6DoF pose lined up with Pocket XR's own Space.
 *
 * The source (the VITURE Luma Ultra through the Glasses Bridge first) has its own world: gravity is up, as in the
 * Space, but its straight ahead is wherever it started or was last recentered, and its heading drifts apart from
 * Pocket XR's own fusion over time. The head's turn is drawn from Pocket XR's fusion, so the source's position is turned
 * by the heading between the two worlds before it is used: leaning forward is forward in the Space, whatever either
 * side thinks straight ahead is.
 *
 * The heading is read from each pair of orientations (the source's and the fusion's, at about the same moment) and
 * smoothed over [timeConstantMs], so a moment's lag between the two never shakes the room. [reset] takes the next one
 * as it is, after either side's recenter.
 *
 * Both orientations rotate head-frame vectors into their world (as [Quat] does), in the Space's axes: x right, y up,
 * z back (OpenGL's, which is also what VITURE's SDK gives).
 */
class SourceYawAlign(private val timeConstantMs: Float = 2_000f) {
    private var c = 1f
    private var s = 0f
    private var lastNs = Long.MIN_VALUE

    /** The heading turned by, degrees (right positive, as [Angles]), for the logs. */
    val yawDeg: Float get() = atan2(s, c) * RAD

    /** Whether a heading has been read since the start or the last [reset]. */
    val known: Boolean get() = lastNs != Long.MIN_VALUE

    /** One pair at [tNs]: the source's orientation and the Space's (the fusion's) for the same moment. */
    fun update(tNs: Long, source: Quat, space: Quat) {
        val f = (space * source.conjugate()).rotate(Vec3.FORWARD)
        val h = sqrt(f.x * f.x + f.z * f.z)
        // Looking straight up or down the heading is not defined; a near vertical pair is skipped.
        if (h < 0.2f || !h.isFinite()) return
        val yaw = atan2(f.x, -f.z)
        val nc = cos(yaw)
        val ns = sin(yaw)
        if (lastNs == Long.MIN_VALUE) {
            c = nc
            s = ns
        } else {
            val dtMs = ((tNs - lastNs).coerceAtLeast(0L)) / 1e6f
            val k = 1f - exp(-dtMs / timeConstantMs)
            c += (nc - c) * k
            s += (ns - s) * k
            val n = sqrt(c * c + s * s)
            if (n > 1e-6f) {
                c /= n
                s /= n
            }
        }
        lastNs = tNs
    }

    /**
     * [p], a position in the source's world, in the Space's: turned about up by the heading, the same way
     * [Quat.fromYawPitch] turns straight ahead (0, 0, -1) to (sin, 0, -cos) for a heading to the right.
     */
    fun map(p: Vec3): Vec3 = Vec3(c * p.x - s * p.z, p.y, s * p.x + c * p.z)

    /** Forget the heading: the next [update] is taken as it is. */
    fun reset() {
        c = 1f
        s = 0f
        lastNs = Long.MIN_VALUE
    }

    private companion object {
        const val RAD = (180.0 / Math.PI).toFloat()
    }
}

/**
 * Unreleased: the glasses' motion sensor axes and gyro unit, found by comparing it with their own 6DoF pose.
 *
 * VITURE's SDK sends the Luma Ultra's motion sensor in axes and a gyro unit its headers do not give (the bridge's
 * 0.2.0 sends it, untested on a Luma Ultra). Guessing wrong turns the picture the wrong way. The pose's orientation is in
 * known axes (x right, y up, z back), so the sensor's axes can be read off it:
 *
 * - The turn between two poses, divided by their time apart, is the head's turn rate in head axes; the gyro over the
 *   same time is the same turn in the sensor's axes.
 * - The pose says where up is in head axes; the accelerometer at rest points up in the sensor's.
 *
 * Every one of the 24 ways a sensor can sit square in the glasses ([Mapping]), and the gyro in rad/s or deg/s, is
 * scored against those pairs. The fit is [decided] once there are enough turns about more than one axis and the best
 * way is clearly better than the next. Until then [best] is null and the caller uses the pose itself.
 */
class ImuAxisFit(
    private val minTurnPairs: Int = 60,
    private val minUpPairs: Int = 40,
    private val maxPairs: Int = 600,
) {
    /** A sensor sitting square in the glasses: head axis i is sign[i] times sensor axis axis[i]; [degrees] for a deg/s gyro. */
    data class Mapping(val axis: IntArray, val sign: IntArray, val degrees: Boolean) {
        fun apply(v: Vec3, gyro: Boolean = false): Vec3 {
            val a = floatArrayOf(v.x, v.y, v.z)
            val k = if (gyro && degrees) DEG else 1f
            return Vec3(sign[0] * a[axis[0]] * k, sign[1] * a[axis[1]] * k, sign[2] * a[axis[2]] * k)
        }

        /** Stored as one short line, for the logs and to start with next time. */
        fun key(): String = (0..2).joinToString("") { (if (sign[it] < 0) "-" else "+") + "xyz"[axis[it]] } + if (degrees) "d" else "r"

        override fun equals(other: Any?): Boolean = other is Mapping && other.key() == key()
        override fun hashCode(): Int = key().hashCode()

        companion object {
            fun parse(key: String?): Mapping? {
                if (key == null || key.length != 7) return null
                val axis = IntArray(3)
                val sign = IntArray(3)
                for (i in 0..2) {
                    sign[i] = when (key[i * 2]) { '+' -> 1; '-' -> -1; else -> return null }
                    axis[i] = "xyz".indexOf(key[i * 2 + 1]).takeIf { it >= 0 } ?: return null
                }
                if (axis.toSet().size != 3) return null
                val degrees = when (key[6]) { 'd' -> true; 'r' -> false; else -> return null }
                return Mapping(axis, sign, degrees).takeIf { it.proper }
            }
        }

        /** A rotation, not a mirror: the determinant of the signed permutation is +1. */
        val proper: Boolean get() {
            val m = Array(3) { r -> FloatArray(3) { c -> if (axis[r] == c) sign[r].toFloat() else 0f } }
            val det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
                m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
                m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])
            return det > 0f
        }
    }

    private class Pair3(val sensor: Vec3, val head: Vec3)

    private val turns = ArrayDeque<Pair3>()
    private val ups = ArrayDeque<Pair3>()

    private var prevPose: Quat? = null
    private var prevPoseNs = 0L
    private var gyroSum = Vec3.ZERO
    private var accelSum = Vec3.ZERO
    private var imuN = 0

    /** The best mapping once decided, else null. */
    var best: Mapping? = null
        private set

    /** The last scores, best first, for the logs: the best's error and the next's. */
    var scores: kotlin.Pair<Float, Float>? = null
        private set

    val decided: Boolean get() = best != null

    /** One motion sensor sample, raw from the source, between poses. */
    fun imu(gyro: Vec3, accel: Vec3) {
        if (decided) return
        gyroSum += gyro
        accelSum += accel
        imuN++
    }

    /** One pose at [tNs]. Pairs it with the sensor samples since the last pose. */
    fun pose(tNs: Long, q: Quat) {
        if (decided) return
        val before = prevPose
        val dtNs = tNs - prevPoseNs
        if (before != null && imuN > 0 && dtNs in MIN_DT_NS..MAX_DT_NS) {
            val omega = bodyRate(before, q, dtNs / 1e9f)
            val gyro = gyroSum * (1f / imuN)
            val accel = accelSum * (1f / imuN)
            if (omega.length >= MIN_TURN_RAD_S) push(turns, Pair3(gyro, omega))
            // Near rest the accelerometer reads up: a head turning under 1 rad/s adds about 0.1 m/s2 at the glasses, 1 % of g.
            if (omega.length < STILL_RAD_S && accel.length > 1e-3f) push(ups, Pair3(accel.normalized(), q.conjugate().rotate(Vec3.UP)))
        }
        prevPose = q
        prevPoseNs = tNs
        gyroSum = Vec3.ZERO
        accelSum = Vec3.ZERO
        imuN = 0
        if (turns.size >= minTurnPairs && ups.size >= minUpPairs && turnsSpanTwoAxes()) decide()
    }

    private fun push(d: ArrayDeque<Pair3>, p: Pair3) {
        d.addLast(p)
        while (d.size > maxPairs) d.removeFirst()
    }

    /** Turns about one axis alone (only shaking the head no) cannot tell the other two apart. */
    private fun turnsSpanTwoAxes(): Boolean {
        var xx = 0f; var yy = 0f; var zz = 0f
        for (t in turns) {
            val u = t.head.normalized()
            xx += u.x * u.x; yy += u.y * u.y; zz += u.z * u.z
        }
        val n = turns.size.toFloat()
        val sorted = floatArrayOf(xx / n, yy / n, zz / n).sorted()
        return sorted[1] >= SECOND_AXIS_SHARE
    }

    private fun decide() {
        val ranked = ALL.map { it to error(it) }.sortedBy { it.second }
        val (m, e) = ranked[0]
        val next = ranked[1].second
        scores = e to next
        if (e <= MAX_ERROR && next >= e * MIN_MARGIN) best = m
    }

    /** The mean squared misfit, the turn rates relative to their size and the up directions as they are. */
    fun error(m: Mapping): Float {
        var turn = 0f
        var turnNorm = 0f
        for (t in turns) {
            val d = m.apply(t.sensor, gyro = true) - t.head
            turn += d dot d
            turnNorm += t.head dot t.head
        }
        var up = 0f
        for (u in ups) {
            val d = m.apply(u.sensor) - u.head
            up += d dot d
        }
        val turnErr = if (turnNorm > 0f) turn / turnNorm else 1f
        val upErr = if (ups.isEmpty()) 1f else up / ups.size
        return turnErr + upErr
    }

    companion object {
        private const val DEG = (Math.PI / 180.0).toFloat()
        const val MIN_DT_NS = 2_000_000L
        const val MAX_DT_NS = 60_000_000L
        const val MIN_TURN_RAD_S = 0.4f
        const val STILL_RAD_S = 1.0f
        const val SECOND_AXIS_SHARE = 0.08f
        const val MAX_ERROR = 0.35f
        const val MIN_MARGIN = 3f

        /** Every proper square mounting, with the gyro in rad/s and in deg/s: 48 candidates. */
        val ALL: List<Mapping> = buildList {
            val perms = listOf(intArrayOf(0, 1, 2), intArrayOf(0, 2, 1), intArrayOf(1, 0, 2), intArrayOf(1, 2, 0), intArrayOf(2, 0, 1), intArrayOf(2, 1, 0))
            for (p in perms) for (sx in intArrayOf(1, -1)) for (sy in intArrayOf(1, -1)) for (sz in intArrayOf(1, -1)) {
                for (deg in listOf(false, true)) {
                    val m = Mapping(p, intArrayOf(sx, sy, sz), deg)
                    if (m.proper) add(m)
                }
            }
        }

        /** The head's turn rate in head axes between two orientations [dtS] apart. */
        fun bodyRate(from: Quat, to: Quat, dtS: Float): Vec3 {
            var d = from.conjugate() * to
            if (d.w < 0f) d = Quat(-d.w, -d.x, -d.y, -d.z)
            val angle = 2f * acos(d.w.coerceIn(-1f, 1f))
            val s = sqrt((1f - d.w * d.w).coerceAtLeast(0f))
            if (s < 1e-6f || dtS <= 0f) return Vec3.ZERO
            val k = angle / (s * dtS)
            return Vec3(d.x * k, d.y * k, d.z * k)
        }

        /** A sample made from two poses, for a source whose own motion sensor is not used (yet): turn rate and up. */
        fun synthesise(from: Quat, to: Quat, dtS: Float): kotlin.Pair<Vec3, Vec3> =
            bodyRate(from, to, dtS) to to.conjugate().rotate(Vec3.UP) * G

        const val G = 9.80665f

    }
}
