package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A hand sample stands for its capture time plus the recognizer's lead, and that lead falls from about 45 ms to under 10 ms
 * as a hand slows or its fingers open. Two pictures 40 ms apart then stand for moments 3 ms apart, with the second a
 * little behind the first. Read as a speed that was hundreds of degrees a second, and carrying on at it threw a scroll
 * back the way it came (a Luma Ultra owner's jumping pages, 30 December 2026).
 */
class AimLeadChangeTest {
    /** Up at 20 deg/s, 40 ms a picture, then one picture whose lead is [lastLeadMs]; how far past the samples the cursor went. */
    private fun overshoot(lastLeadMs: Long, back: Float): Float {
        val aim = AimInterpolator()
        val base = 10_000L
        val pictures = 20
        var newest = 0f
        var furthest = 0f
        var next = 0
        var now = base
        while (now < base + pictures * 40 + 160) {
            while (next < pictures && base + next * 40 + 35 <= now) {
                val last = next == pictures - 1
                val pitch = if (last) newest - back else next * 0.8f
                aim.sample(Vec3.direction(0f, pitch), base + next * 40 + if (last) lastLeadMs else 45L, now)
                newest = pitch
                next++
            }
            val shown = aim.at(now)?.let { Angles.of(it).pitchDeg }
            if (next == pictures && shown != null) furthest = maxOf(furthest, newest - shown)
            now += 16
        }
        return furthest
    }

    @Test
    fun `two samples a few ms apart are not read as a leap`() {
        val past = overshoot(lastLeadMs = 8, back = 0.5f)
        assertTrue("the cursor went $past degrees back past the hand", past < 1f)
    }

    @Test
    fun `an even lead carries on as before`() {
        val past = overshoot(lastLeadMs = 45, back = 0.5f)
        assertTrue("the cursor went $past degrees back past the hand", past < 1f)
    }
}
