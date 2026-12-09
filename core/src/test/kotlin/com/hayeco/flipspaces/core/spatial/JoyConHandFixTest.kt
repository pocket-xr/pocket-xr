package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The camera as Mike's 4 December 2026 recording measured it on the Flip7 with the Aura: a picture every 50 ms, each
 * arriving 130 ms after its moment, steady to about 0.5 cm sideways and 2 cm in depth.
 */
class JoyConHandFixTest {
    private val ms = 1_000_000L
    private val lateMs = 130L
    private val everyMs = 50L

    /** A repeatable noise in -1..1. */
    private class Noise(var s: Long = 12345L) {
        fun next(): Float {
            s = (s * 6364136223846793005L + 1442695040888963407L)
            return ((s ushr 33) % 2001L - 1000L) / 1000f
        }
    }

    /**
     * Runs the Joy-Con at 200 Hz from [fromMs] to [toMs]: [arm] is the arm model's place, [hand] the real hand's (null
     * when out of view). The camera sees the hand every [everyMs], [lateMs] late, with [sideNoise] and [depthNoise].
     */
    private fun JoyConHandFix.run(
        fromMs: Long, toMs: Long, arm: (Long) -> Vec3, hand: (Long) -> Vec3? = { null },
        sideNoise: Float = 0f, depthNoise: Float = 0f, noise: Noise = Noise(),
        onEach: (Long, Vec3) -> Unit = { _, _ -> },
    ) {
        var t = fromMs
        while (t <= toMs) {
            val seenAt = t - lateMs
            if (seenAt >= 0 && seenAt % everyMs == 0L) {
                hand(seenAt)?.let { h ->
                    val d = h.normalized()
                    val side = (d cross Vec3.UP).normalized()
                    seen(seenAt * ms, h + d * (depthNoise * noise.next()) + side * (sideNoise * noise.next()))
                }
            }
            // The Joy-Con feels the hand move: turning about 1 rad/s while it moves, a little tremor while it is held still.
            val now = hand(t)
            val before = hand(t - 20)
            val moving = now != null && before != null && (now - before).length > 1e-4f
            onEach(t, apply(t * ms, arm(t), if (moving) 1f else 0.05f, if (moving) 2f else 0.2f))
            t += 5
        }
    }

    private val armPlace = Vec3(0.2f, -0.35f, -0.35f)

    @Test
    fun `with no hand seen the arm model passes through unchanged`() {
        val fix = JoyConHandFix()
        fix.run(0, 1000, { armPlace }) { _, out -> assertEquals(armPlace, out) }
        assertFalse(fix.tracking(1000 * ms))
    }

    @Test
    fun `a hand seen where the arm is not takes the Joy-Con there without a jump`() {
        val fix = JoyConHandFix()
        val hand = Vec3(0.3f, -0.25f, -0.45f)
        var last: Vec3? = null
        var biggestStep = 0f
        fix.run(0, 1500, { armPlace }, { hand }) { _, out ->
            last?.let { biggestStep = maxOf(biggestStep, (out - it).length) }
            last = out
        }
        assertTrue("ends at the hand: $last", (last!! - hand).length < 0.005f)
        assertTrue("no jump, biggest 5 ms step $biggestStep m", biggestStep < 0.03f)
        assertTrue(fix.tracking(1500 * ms))
    }

    @Test
    fun `moving the hand nearer and farther moves the Joy-Con, though the arm model never does`() {
        // Mike, 4 December 2026: "nearer and further is not working". The arm model only turns, so depth must come from
        // the camera. Out from 35 to 60 cm in 0.5 s, hold, and back, with the camera's depth noise.
        val fix = JoyConHandFix()
        val near = Vec3(0.15f, -0.3f, -0.35f)
        val far = Vec3(0.15f, -0.3f, -0.60f)
        val hand = { t: Long ->
            when {
                t < 1000 -> near
                t < 1500 -> near + (far - near) * ((t - 1000) / 500f)
                t < 2500 -> far
                t < 3000 -> far + (near - far) * ((t - 2500) / 500f)
                else -> near
            }
        }
        val farOut = mutableListOf<Float>()
        val nearOut = mutableListOf<Float>()
        fix.run(0, 4000, { armPlace }, hand, sideNoise = 0.005f, depthNoise = 0.02f) { t, out ->
            if (t in 1900..2500) farOut += out.z
            if (t in 3500..4000) nearOut += out.z
        }
        assertTrue("held out at 60 cm: ${farOut.average()}", abs(farOut.average() + 0.60) < 0.02)
        assertTrue("back at 35 cm: ${nearOut.average()}", abs(nearOut.average() + 0.35) < 0.02)
    }

    @Test
    fun `a fast hand is drawn where it is now, not where the late picture saw it`() {
        // A 1 m/s sweep: a camera 130 ms late, held as is, trails by 13 cm. Carrying on at the hand's speed must do better.
        val fix = JoyConHandFix()
        val start = Vec3(-0.3f, -0.3f, -0.4f)
        val hand = { t: Long -> start + Vec3(1f, 0f, 0f) * ((t - 1000).coerceIn(0, 600) / 1000f) }
        var worst = 0f
        fix.run(0, 2000, { armPlace }, hand, sideNoise = 0.005f, depthNoise = 0.02f) { t, out ->
            if (t in 1300..1600) worst = maxOf(worst, abs(out.x - hand(t).x))
        }
        assertTrue("mid-sweep within 6 cm of the real hand (late camera alone: 13 cm): $worst", worst < 0.06f)
    }

    @Test
    fun `a hand held still does not shake`() {
        // Mike, 3 December 2026: "very jittery". Build 4 snapped to each picture, 2 to 4 cm 20 times a second.
        val fix = JoyConHandFix()
        val hand = Vec3(0.2f, -0.3f, -0.4f)
        val outs = mutableListOf<Vec3>()
        var biggestStep = 0f
        var last: Vec3? = null
        fix.run(0, 5000, { armPlace }, { hand }, sideNoise = 0.005f, depthNoise = 0.02f) { t, out ->
            if (t >= 2000) {
                outs += out
                last?.let { biggestStep = maxOf(biggestStep, (out - it).length) }
                last = out
            }
        }
        val mean = outs.fold(Vec3.ZERO) { a, b -> a + b } * (1f / outs.size)
        val rms = sqrt(outs.map { (it - mean).length.let { d -> d * d } }.average())
        assertTrue("wobble ${rms * 100} cm rms", rms < 0.008)
        assertTrue("no 5 ms step over 3 mm: $biggestStep", biggestStep < 0.003f)
        assertTrue("on the hand: $mean", (mean - hand).length < 0.01f)
    }

    @Test
    fun `when the hand leaves the camera's view the Joy-Con stays, then eases back to the arm model`() {
        val fix = JoyConHandFix()
        val hand = Vec3(0.3f, -0.25f, -0.5f)
        var held: Vec3? = null
        fix.run(0, 1500, { armPlace }, { hand }) { _, out -> held = out }
        var biggestStep = 0f
        var last = held!!
        var at2s = Vec3.ZERO
        fix.run(1505, 12000, { armPlace }) { t, out ->
            biggestStep = maxOf(biggestStep, (out - last).length)
            last = out
            if (t == 2400L) at2s = out
        }
        assertTrue("still near the hand just after losing it: $at2s", (at2s - hand).length < 0.04f)
        assertTrue("back on the arm in the end: $last", (last - armPlace).length < 0.01f)
        assertTrue("no jump: $biggestStep", biggestStep < 0.01f)
        assertFalse(fix.tracking(12000 * ms))
    }

    @Test
    fun `a lost hand's Joy-Con still follows the arm model's turns`() {
        val fix = JoyConHandFix()
        val hand = Vec3(0.3f, -0.25f, -0.5f)
        fix.run(0, 1500, { armPlace }, { hand })
        val turned = armPlace + Vec3(0.1f, 0f, 0f)
        var out = Vec3.ZERO
        fix.run(1505, 2400, { t -> if (t < 2200) armPlace else turned }) { _, o -> out = o }
        assertTrue("moved 10 cm with the arm: $out", abs(out.x - (hand.x + 0.1f)) < 0.03f)
    }

    @Test
    fun `a hand far from where the Joy-Con can be is someone else's, or the other hand, and is ignored`() {
        val fix = JoyConHandFix()
        fix.run(0, 100, { armPlace })
        assertFalse(fix.seen(90 * ms, Vec3(-0.6f, -0.35f, -0.35f)))
        assertEquals(1, fix.rejected)
        fix.run(105, 400, { armPlace }) { _, out -> assertEquals(armPlace, out) }
    }

    @Test
    fun `while tracking, a sighting far from the hand is ignored`() {
        val fix = JoyConHandFix()
        val hand = Vec3(0.2f, -0.3f, -0.4f)
        fix.run(0, 1000, { armPlace }, { hand })
        val before = fix.rejected
        assertFalse(fix.seen(990 * ms, hand + Vec3(-0.4f, 0f, 0f)))
        assertEquals(before + 1, fix.rejected)
    }

    @Test
    fun `hands closer than the camera can judge or out of reach are ignored`() {
        val fix = JoyConHandFix()
        fix.run(0, 100, { Vec3(0f, -0.05f, -0.08f) })
        assertFalse("too near the eyes", fix.seen(90 * ms, Vec3(0f, 0f, -0.05f)))
        val fix2 = JoyConHandFix()
        fix2.run(0, 100, { Vec3(0f, -0.4f, -0.9f) })
        assertFalse("beyond an arm's reach", fix2.seen(90 * ms, Vec3(0f, -0.4f, -1.3f)))
    }

    @Test
    fun `a picture older than the arm's history is ignored`() {
        val fix = JoyConHandFix()
        fix.run(0, 2000, { armPlace })
        assertFalse(fix.seen(100 * ms, Vec3(0.25f, -0.35f, -0.4f)))
    }

    @Test
    fun `expected follows the tracked hand, and the arm model when nothing is tracked`() {
        val fix = JoyConHandFix()
        fix.run(0, 100, { armPlace })
        assertEquals(armPlace, fix.expected(100 * ms))
        val hand = Vec3(0.1f, -0.2f, -0.5f)
        fix.run(105, 1500, { armPlace }, { hand })
        assertTrue((fix.expected(1500 * ms)!! - hand).length < 0.01f)
    }

    @Test
    fun `reset goes back to the arm model`() {
        val fix = JoyConHandFix()
        fix.run(0, 1000, { armPlace }, { Vec3(0.3f, -0.25f, -0.5f) })
        fix.reset()
        var out = Vec3.ZERO
        fix.run(1005, 1100, { armPlace }) { _, o -> out = o }
        assertEquals(armPlace, out)
    }

    // ---- Which hand holds which Joy-Con ----

    private val nan = Float.NaN

    @Test
    fun `one Joy-Con takes the nearest hand, whatever its label`() {
        assertArrayEquals(intArrayOf(1), JoyConHandMatch.assign(arrayOf(floatArrayOf(0.4f, 0.05f))))
    }

    @Test
    fun `two Joy-Cons take the pairing with the smaller total distance`() {
        // Each Joy-Con alone would take hand 0, but 0 and 1 for left and right is the better pairing.
        val d = arrayOf(floatArrayOf(0.10f, 0.40f), floatArrayOf(0.12f, 0.15f))
        assertArrayEquals(intArrayOf(0, 1), JoyConHandMatch.assign(d))
        val crossed = arrayOf(floatArrayOf(0.40f, 0.10f), floatArrayOf(0.12f, 0.45f))
        assertArrayEquals(intArrayOf(1, 0), JoyConHandMatch.assign(crossed))
    }

    @Test
    fun `one hand never goes to both Joy-Cons`() {
        // 3 December 2026: 42 pictures gave the same hand to both.
        assertArrayEquals(intArrayOf(-1, 0), JoyConHandMatch.assign(arrayOf(floatArrayOf(0.30f), floatArrayOf(0.05f))))
    }

    @Test
    fun `a Joy-Con that takes no hand, or hands too far away, are left out`() {
        assertArrayEquals(intArrayOf(-1, 0), JoyConHandMatch.assign(arrayOf(floatArrayOf(nan), floatArrayOf(0.2f))))
        assertArrayEquals(intArrayOf(-1, -1), JoyConHandMatch.assign(arrayOf(floatArrayOf(0.9f), floatArrayOf(nan))))
        assertArrayEquals(intArrayOf(-1), JoyConHandMatch.assign(arrayOf(floatArrayOf())))
    }
}
