package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 16 December 2026 (6doftest4, a Luma Ultra tester): after Recenter turned the view about 90 degrees, a step sideways
 * moved the windows nearer or further. The head's position must be turned with the view, so a step is the same step
 * whatever Recenter turned.
 */
class HeadViewPositionTest {
    private fun near(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, 1e-4f)
        assertEquals(expected.y, actual.y, 1e-4f)
        assertEquals(expected.z, actual.z, 1e-4f)
    }

    /** The step as the head sees it: the drawn position taken back into the drawn head's own axes. */
    private fun stepInHeadAxes(tracked: Quat, step: Vec3, manualYawDeg: Float): Vec3 {
        val head = HeadView.pose(tracked, manualYawDeg)
        return head.conjugate().rotate(HeadView.position(step, manualYawDeg))
    }

    @Test fun aStepRightStaysRightAfterTheViewIsTurned() {
        for (yaw in listOf(0f, 90.5f, -77.8f, 180f)) {
            // Facing straight ahead in the tracking frame, one step right (x) and one forward (-z).
            near(Vec3(0.5f, 0f, 0f), stepInHeadAxes(Quat.IDENTITY, Vec3(0.5f, 0f, 0f), yaw))
            near(Vec3(0f, 0f, -0.5f), stepInHeadAxes(Quat.IDENTITY, Vec3(0f, 0f, -0.5f), yaw))
        }
    }

    @Test fun headTurnedToo() {
        // Turned 90 degrees right in the tracking frame, then a step to the head's right, with the view turned 90.5.
        val turned = Quat.fromYawPitch(90f, 0f)
        val headRight = turned.rotate(Vec3(1f, 0f, 0f))
        near(Vec3(1f, 0f, 0f), stepInHeadAxes(turned, headRight, 90.5f))
    }

    @Test fun heightIsNeverTurned() {
        near(Vec3(0f, 0.3f, 0f), HeadView.position(Vec3(0f, 0.3f, 0f), 90f))
    }

    @Test fun noTurnOrABadTurnLeavesThePosition() {
        val p = Vec3(0.1f, 0.2f, 0.3f)
        assertEquals(p, HeadView.position(p, 0f))
        assertEquals(p, HeadView.position(p, Float.NaN))
    }
}
