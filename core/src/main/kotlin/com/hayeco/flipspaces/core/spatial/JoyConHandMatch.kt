package com.hayeco.flipspaces.core.spatial

/**
 * Which hand in a camera picture holds which Joy-Con, by place, never by MediaPipe's left/right label.
 *
 * 4 December 2026, from Mike's recordings: the label and the app's own hand sides were often wrong (the right hand
 * called "left" for whole minutes), and each Joy-Con only took the hand of its own name, so with the left Joy-Con off
 * every sighting was thrown away and the right controller never moved nearer or farther. Now each Joy-Con takes the
 * hand nearest where it expects its hand ([JoyConHandFix.expected]), no hand goes to two Joy-Cons, and with two
 * Joy-Cons the pairing with the smaller total distance wins.
 */
object JoyConHandMatch {
    /**
     * [dist] is, for each Joy-Con, each hand's distance in metres from where that Joy-Con expects its hand (NaN where
     * the Joy-Con takes no hand or the hand could not be placed). Hands farther than [maxM] are not offered. Returns, for
     * each Joy-Con, the index of its hand, or -1.
     */
    fun assign(dist: Array<FloatArray>, maxM: Float = 0.6f): IntArray {
        val pads = dist.size
        val out = IntArray(pads) { -1 }
        if (pads == 0) return out
        fun ok(p: Int, h: Int) = h in dist[p].indices && dist[p][h].isFinite() && dist[p][h] <= maxM
        if (pads == 1) {
            var best = -1
            for (h in dist[0].indices) if (ok(0, h) && (best < 0 || dist[0][h] < dist[0][best])) best = h
            out[0] = best
            return out
        }
        // Two Joy-Cons (more are not made): try every pairing, most Joy-Cons served first, then the smaller total.
        val hands = dist.maxOf { it.size }
        var bestA = -1
        var bestB = -1
        var bestServed = 0
        var bestSum = Float.MAX_VALUE
        for (a in -1 until hands) for (b in -1 until hands) {
            if (a >= 0 && a == b) continue
            if (a >= 0 && !ok(0, a)) continue
            if (b >= 0 && !ok(1, b)) continue
            val served = (if (a >= 0) 1 else 0) + (if (b >= 0) 1 else 0)
            val sum = (if (a >= 0) dist[0][a] else 0f) + (if (b >= 0) dist[1][b] else 0f)
            if (served > bestServed || (served == bestServed && served > 0 && sum < bestSum)) {
                bestServed = served
                bestSum = sum
                bestA = a
                bestB = b
            }
        }
        out[0] = bestA
        out[1] = bestB
        return out
    }
}
