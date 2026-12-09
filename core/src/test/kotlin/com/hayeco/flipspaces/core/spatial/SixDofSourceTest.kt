package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Unreleased (6DoF on the VITURE Luma Ultra): a glasses SDK's pose lined up with the Space, the motion sensor's axes read
 * off the pose, and the source's own recenter carried through without a jump. Scripted poses only: untested on glasses.
 */
class SixDofSourceTest {
    private val ms = 1_000_000L

    /** A head looking about: a turn left and right, a nod and a tilt, at different speeds, for [seconds]. */
    private fun headAt(s: Float, nod: Boolean = true): Quat {
        val yaw = 40f * sin(2f * PI.toFloat() * s / 3f)
        val pitch = if (nod) 20f * sin(2f * PI.toFloat() * s / 2.3f) else 0f
        val roll = if (nod) 10f * sin(2f * PI.toFloat() * s / 1.7f) else 0f
        return (Quat.fromYawPitch(yaw, pitch) * Quat.axisAngle(Vec3(0f, 0f, -1f), roll * PI.toFloat() / 180f)).normalized()
    }

    /** What a sensor mounted as [m] reads for a head vector [h]: the inverse of [ImuAxisFit.Mapping.apply]. */
    private fun sensorOf(m: ImuAxisFit.Mapping, h: Vec3, gyro: Boolean): Vec3 {
        val a = FloatArray(3)
        val hv = floatArrayOf(h.x, h.y, h.z)
        val k = if (gyro && m.degrees) (180f / PI.toFloat()) else 1f
        for (i in 0..2) a[m.axis[i]] = m.sign[i] * hv[i] * k
        return Vec3(a[0], a[1], a[2])
    }

    /** Feeds [seconds] of poses at 120 Hz and the sensor at 1000 Hz, as the bridge would. */
    private fun feed(fit: ImuAxisFit, m: ImuAxisFit.Mapping, seconds: Float, nod: Boolean = true) {
        val poseEveryMs = 8
        var prev: Quat? = null
        for (tMs in 0..(seconds * 1000).toInt()) {
            val s = tMs / 1000f
            val q = headAt(s, nod)
            prev?.let { p ->
                val omega = ImuAxisFit.bodyRate(p, q, 0.001f)
                val up = q.conjugate().rotate(Vec3.UP) * 9.81f
                fit.imu(sensorOf(m, omega, gyro = true), sensorOf(m, up, gyro = false))
            }
            prev = q
            if (tMs % poseEveryMs == 0) fit.pose(tMs * ms, q)
        }
    }

    @Test
    fun everyCandidateIsAProperRotationAndThereAre48() {
        assertEquals(48, ImuAxisFit.ALL.size)
        assertTrue(ImuAxisFit.ALL.all { it.proper })
        assertEquals(48, ImuAxisFit.ALL.map { it.key() }.toSet().size)
    }

    @Test
    fun theMountingIsReadOffThePoseForEveryWayRound() {
        for (m in ImuAxisFit.ALL) {
            val fit = ImuAxisFit()
            feed(fit, m, seconds = 8f)
            assertEquals("mounting ${m.key()}", m, fit.best)
        }
    }

    @Test
    fun onlyShakingTheHeadNoDecidesNothing() {
        // Turns about up alone cannot tell the other two axes apart: no guess, the pose keeps the turn.
        val fit = ImuAxisFit()
        feed(fit, ImuAxisFit.ALL[5], seconds = 8f, nod = false)
        assertNull(fit.best)
    }

    @Test
    fun aMappingKeyRoundTrips() {
        for (m in ImuAxisFit.ALL) assertEquals(m, ImuAxisFit.Mapping.parse(m.key()))
        assertNull(ImuAxisFit.Mapping.parse("+x+x+zr"))
        assertNull(ImuAxisFit.Mapping.parse("-x+y+zr")) // a mirror
        assertNull(ImuAxisFit.Mapping.parse(null))
    }

    @Test
    fun aTurnMadeFromTwoPosesHasTheirRate() {
        val a = Quat.IDENTITY
        val b = Quat.axisAngle(Vec3.UP, 0.1f)
        val (g, up) = ImuAxisFit.synthesise(a, b, 0.1f)
        assertEquals(1f, g.y, 1e-3f)
        assertEquals(0f, g.x, 1e-3f)
        assertEquals(ImuAxisFit.G, up.length, 1e-3f)
        assertEquals(ImuAxisFit.G, up.y, 1e-2f)
    }

    @Test
    fun leaningForwardIsForwardInTheSpaceWhateverTheSourceCallsAhead() {
        // The source started facing 90 degrees right of the Space's straight ahead.
        val align = SourceYawAlign()
        val sourceAhead = Quat.IDENTITY
        val space = Quat.fromYawPitch(90f, 0f)
        align.update(0L, sourceAhead, space)
        assertTrue(align.known)
        assertEquals(90f, align.yawDeg, 0.5f)
        // The head leans 30 cm along its own forward, which the source calls -z.
        val p = align.map(Vec3(0f, 0f, -0.3f))
        val expected = space.rotate(Vec3(0f, 0f, -0.3f))
        assertEquals(expected.x, p.x, 1e-3f)
        assertEquals(expected.z, p.z, 1e-3f)
    }

    @Test
    fun theHeadingIsSmoothedAndResetTakesTheNextAsItIs() {
        val align = SourceYawAlign(timeConstantMs = 2_000f)
        align.update(0L, Quat.IDENTITY, Quat.IDENTITY)
        // A momentary 20 degree disagreement 10 ms later moves the heading only a little.
        align.update(10 * ms, Quat.IDENTITY, Quat.fromYawPitch(20f, 0f))
        assertTrue(kotlin.math.abs(align.yawDeg) < 1f)
        align.reset()
        assertFalse(align.known)
        align.update(20 * ms, Quat.IDENTITY, Quat.fromYawPitch(20f, 0f))
        assertEquals(20f, align.yawDeg, 0.5f)
    }

    @Test
    fun theHeadingIgnoresTiltAndLookingStraightUp() {
        val align = SourceYawAlign()
        // Both agree on the heading, the fusion only nods further down: still 0.
        align.update(0L, Quat.fromYawPitch(30f, 0f), Quat.fromYawPitch(30f, -10f))
        assertEquals(0f, align.yawDeg, 1f)
        val before = align.yawDeg
        align.update(10 * ms, Quat.IDENTITY, Quat.fromYawPitch(0f, 89f) * Quat.axisAngle(Vec3.UP, 1f))
        assertEquals(before, align.yawDeg, 2f)
    }

    @Test
    fun theSourcesOwnRecenterNeverMovesTheRoom() {
        val track = PositionTrack()
        track.push(PositionSample(0L, Vec3(1f, 0f, 2f)))
        track.push(PositionSample(10 * ms, Vec3(1.2f, 0f, 2f)))
        val before = track.positionAt(10 * ms)!!
        assertEquals(0.2f, before.x, 1e-4f)
        // The source moves its origin to the head: its numbers jump to about zero.
        track.rebase()
        track.push(PositionSample(20 * ms, Vec3(0f, 0f, 0f)))
        val after = track.positionAt(20 * ms)!!
        assertEquals(before.x, after.x, 1e-3f)
        assertEquals(before.z, after.z, 1e-3f)
        // And moves on from there.
        track.push(PositionSample(30 * ms, Vec3(0.1f, 0f, 0f)))
        assertEquals(before.x + 0.1f, track.positionAt(30 * ms)!!.x, 1e-3f)
    }

    @Test
    fun aRebaseWhileHeldCarriesOnFromTheHeldPlace() {
        val track = PositionTrack()
        track.push(PositionSample(0L, Vec3(0f, 0f, 0f)))
        track.push(PositionSample(10 * ms, Vec3(0.3f, 0f, 0f)))
        track.push(PositionSample(20 * ms, Vec3(9f, 9f, 9f), stable = false))
        val held = track.positionAt(20 * ms)!!
        track.rebase()
        track.push(PositionSample(30 * ms, Vec3(-5f, 0f, 0f)))
        val p = track.positionAt(30 * ms)
        assertNotNull(p)
        assertEquals(held.x, p!!.x, 1e-3f)
    }

    @Test
    fun spaceLockedIsKeptAndDrawnAsBodyAnchorUntilASourceIsLive() {
        val was = SixDof.live
        try {
            SixDof.live = false
            assertEquals(FollowMode.BODY_ANCHOR, FollowMode.SPACE_LOCKED.inUse)
            assertEquals(FollowMode.SMOOTH_FOLLOW, FollowMode.SMOOTH_FOLLOW.inUse)
            SixDof.live = true
            assertEquals(FollowMode.SPACE_LOCKED, FollowMode.SPACE_LOCKED.inUse)
        } finally {
            SixDof.live = was
        }
    }

    @Test
    fun theControlWatchLogsWhatIsNewOrChangedOnlyAndNeverHeartbeats() {
        val w = ControlWatch(maxLines = 3)
        val type = GlassesControl.RPC_TYPES.first()
        fun msg(id: Int, vararg rest: Int) = byteArrayOf((id ushr 24).toByte(), (id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte()) + rest.map { it.toByte() }.toByteArray()
        val a = msg(0x80000001.toInt(), 1, 2, 3)
        assertNotNull(w.see(type, a, 0, a.size, 0L))
        // The same body with the next id: unchanged.
        val b = msg(0x80000002.toInt(), 1, 2, 3)
        assertNull(w.see(type, b, 0, b.size, 10L))
        // The setting changed in the glasses' menu: logged, with the bytes.
        val c = msg(0x80000003.toInt(), 1, 2, 4)
        val line = w.see(type, c, 0, c.size, 20L)!!
        assertTrue(line, line.contains("changed") && line.contains("01 02 04") && line.contains("from the glasses"))
        val hb = ByteArray(GlassesControl.HEARTBEAT_BODY)
        assertNull(w.see(GlassesControl.HEARTBEAT, hb, 0, hb.size, 30L))
        val d = msg(1, 9)
        assertNotNull(w.see(type, d, 0, d.size, 40L))
        // Past the cap: counted, not logged.
        val e = msg(1, 8)
        assertNull(w.see(type, e, 0, e.size, 50L))
        assertEquals(1, w.skipped)
    }
}
