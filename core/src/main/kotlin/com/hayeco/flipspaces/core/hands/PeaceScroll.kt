package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.pointer.PointerSignal
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

/**
 * Peace-sign tilt scroll (Mike & John Davis): hold up a peace sign (index and middle fingers extended, ring and pinky
 * curled) and tilt the two fingers left or right to continuously scroll through the floating windows.
 *
 * - Waits [engageMs] before engaging so brief finger transitions never trigger a scroll.
 * - Upright within [DEAD_ZONE_DEG] holds still; tilting right past the dead zone turns the view right (positive
 *   [PointerSignal.TurnView.deltaYawDeg], windows slide right) and tilting left turns it left, ramping linearly up to
 *   [MAX_DEG_PER_SEC] at [FULL_TILT_DEG].
 * - Works anywhere in view (even over a window); while engaged, [HandsRecognizer] suppresses presses and palm gestures
 *   so the hand never clicks while scrolling.
 */
class PeaceScroll(
    val engageMs: Long = ENGAGE_MS,
    val lostMs: Long = LOST_MS,
) {
    /** True while a peace sign is actively held for scrolling. */
    var engaged = false
        private set

    private var seenSinceMs: Long? = null
    private var lastPeaceMs = 0L
    private var lastStepMs = 0L

    fun update(hands: List<HandFrame>, nowMs: Long, mirror: Boolean = false): List<PointerSignal> {
        val peace = hands.firstOrNull { isPeace(it, mirror) }
        if (!engaged) {
            if (peace == null) {
                seenSinceMs = null
                return emptyList()
            }
            val since = seenSinceMs ?: nowMs.also { seenSinceMs = it }
            if (nowMs - since < engageMs) return emptyList()
            engaged = true
            lastPeaceMs = nowMs
            lastStepMs = nowMs
            return listOf(PointerSignal.Cancel)
        }
        if (peace == null) {
            if (nowMs - lastPeaceMs > lostMs) return end()
            return emptyList()
        }
        lastPeaceMs = nowMs
        val dtSec = ((nowMs - lastStepMs).coerceIn(1L, MAX_DT_MS)) / 1000f
        lastStepMs = nowMs
        val tilt = tiltDeg(peace, mirror)
        val over = (abs(tilt) - DEAD_ZONE_DEG).coerceAtLeast(0f)
        if (over <= 0f) return emptyList()
        val frac = (over / (FULL_TILT_DEG - DEAD_ZONE_DEG)).coerceIn(0f, 1f)
        val delta = sign(tilt) * MAX_DEG_PER_SEC * frac * dtSec
        return if (delta != 0f) listOf(PointerSignal.TurnView(delta)) else emptyList()
    }

    fun end(): List<PointerSignal> {
        engaged = false
        seenSinceMs = null
        return emptyList()
    }

    fun reset() {
        engaged = false
        seenSinceMs = null
        lastPeaceMs = 0L
        lastStepMs = 0L
    }

    companion object {
        const val ENGAGE_MS = 180L
        const val LOST_MS = 200L
        const val DEAD_ZONE_DEG = 12f
        const val FULL_TILT_DEG = 45f
        const val MAX_TILT_DEG = 75f
        const val MAX_DEG_PER_SEC = 75f
        const val MIN_PINCH_RATIO = 0.45f
        private const val MAX_DT_MS = 120L

        /**
         * True when [hand] shows a clear peace sign (index + middle extended, ring + pinky curled, not pinching)
         * pointing roughly upward within [MAX_TILT_DEG] of vertical.
         */
        fun isPeace(hand: HandFrame, mirror: Boolean = false): Boolean {
            if (!hand.palmInFrame()) return false
            if (hand.pinchRatio < MIN_PINCH_RATIO) return false
            val f = HandPoseClassifier.extendedFingers(hand)
            if (!(f[0] && f[1] && !f[2] && !f[3])) return false
            return abs(tiltDeg(hand, mirror)) <= MAX_TILT_DEG
        }

        /**
         * Angle of the two extended fingers from straight up in degrees: 0 upright, positive tilted right, negative
         * tilted left. Flips x when [mirror] is set so right always matches the user's right.
         */
        fun tiltDeg(hand: HandFrame, mirror: Boolean = false): Float {
            val base = hand[HandFrame.INDEX_MCP].midpoint(hand[HandFrame.MIDDLE_MCP])
            val tip = hand[HandFrame.INDEX_TIP].midpoint(hand[HandFrame.MIDDLE_TIP])
            val rawDx = tip.x - base.x
            val dx = if (mirror) -rawDx else rawDx
            val dy = base.y - tip.y // y runs 0 (top) to 1 (bottom)
            return Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
        }
    }
}
