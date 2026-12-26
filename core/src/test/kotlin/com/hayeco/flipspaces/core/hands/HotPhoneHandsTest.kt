package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Unreleased (John Davis, Galaxy S20 FE 5G, XREAL One with the Eye, 1.9.2: hands "a little jittery"). In that log the
 * hot phone's hand model ran on the CPU: about 43 ms a frame, one at a time, with the camera steady at 30 fps, and the
 * followed hand's sightings 67 ms apart in the middle, up to 267. This plays that timing (modelled, not a recording)
 * through the Space's cursor (One Euro, then [SightingGlide]) for a hand that sweeps from side to side.
 */
class HotPhoneHandsTest {
    private class Cursor(val waver: Double, val stalledPercent: Double, val lagMs: Double, val spread: Double, val meanGapMs: Double)

    /** The hand's angle at [t]: [speed] degrees a second one way for 2 s, then back; still for 0. */
    private fun hand(t: Double, speed: Double) = speed * abs((t / 1000.0) % 4.0 - 2.0)

    private fun run(speed: Double, fixed: Boolean, seed: Long): Cursor {
        val r = Random(seed)
        val search = PalmSearch().apply { slowSearchMs = if (fixed) PalmSearch.CPU_SEARCH_MS else 0L }
        val sightings = ArrayList<Pair<Long, Long>>() // arrival, capture
        var free = 0.0
        for (k in 0 until 600) {
            val capture = k * 33.33
            val ready = capture + 15
            if (free > ready + 18) continue // the CPU is still busy: the camera's next frame takes this one's place
            val start = maxOf(ready, free)
            val use = search.next(start.toLong())
            var work = (43 + 8 * r.nextGaussian()).coerceAtLeast(20.0)
            if (r.nextDouble() < 0.04) work += 60 + 100 * r.nextDouble()
            if (use == PalmSearch.Use.TWO) work *= 1.4
            free = start + work
            if (search.feedsHands(use, 1)) sightings += (free + 25).toLong() to capture.toLong()
            search.result(use, 1)
        }
        val filter = OneEuroFilter(0.5f, 0.05f, 1f, 2f)
        val glide = SightingGlide(1, evenArrivals = fixed)
        val value = FloatArray(1)
        val shown = ArrayList<Pair<Double, Double>>()
        var i = 0
        var now = 0.0
        while (now < 19_800) {
            while (i < sightings.size && sightings[i].first <= now) {
                val capture = sightings[i++].second
                value[0] = filter.filter((hand(capture.toDouble(), speed) + 0.15 * r.nextGaussian()).toFloat(), capture)
                glide.sample(value, capture, now.toLong())
            }
            if (i > 0) shown += now to glide.frame(now.toLong(), value)[0].toDouble()
            now += 1000.0 / 72
        }
        // The steady part of each sweep, after the turn.
        val steps = shown.zipWithNext().filter { (a, _) -> a.first > 2_000 && (a.first / 1000) % 2 > 0.7 }
        val speeds = steps.map { (a, b) -> abs(b.second - a.second) / (b.first - a.first) * 1000 }
        val kept = steps.map { it.first }
        return Cursor(
            deviation(speeds),
            speeds.count { it < speed * 0.25 } * 100.0 / speeds.size,
            if (speed == 0.0) 0.0 else kept.map { abs(hand(it.first, speed) - it.second) }.average() / speed * 1000,
            deviation(kept.map { it.second }),
            sightings.zipWithNext { a, b -> (b.second - a.second).toDouble() }.average(),
        )
    }

    private fun deviation(v: List<Double>): Double = v.average().let { m -> sqrt(v.sumOf { (it - m) * (it - m) } / v.size) }

    private fun runs(speed: Double, fixed: Boolean) = (1L..8L).map { run(speed, fixed, it) }

    @Test
    fun aSweepOnAHotPhoneMovesMoreEvenly() {
        for (speed in listOf(8.0, 20.0, 40.0)) {
            val old = runs(speed, false)
            val new = runs(speed, true)
            fun List<Cursor>.of(f: (Cursor) -> Double) = map(f).average()
            println("hot phone, %.0f deg/s: speed wavers %.1f, was %.1f deg/s; stalls %.1f, was %.1f %%; lag %.0f, was %.0f ms; sightings %.0f, was %.0f ms apart".format(
                Locale.ROOT, speed, new.of { it.waver }, old.of { it.waver }, new.of { it.stalledPercent }, old.of { it.stalledPercent },
                new.of { it.lagMs }, old.of { it.lagMs }, new.of { it.meanGapMs }, old.of { it.meanGapMs }))
            assertTrue(new.of { it.waver } < 0.7 * old.of { it.waver })
            assertTrue(new.of { it.stalledPercent } < 0.7 * old.of { it.stalledPercent })
            assertTrue(new.of { it.lagMs } < old.of { it.lagMs })
        }
    }

    @Test
    fun aStillHandIsNoLessSteady() {
        val old = runs(0.0, false).map { it.spread }.average()
        val new = runs(0.0, true).map { it.spread }.average()
        println("hot phone, still hand: spread %.3f, was %.3f deg".format(Locale.ROOT, new, old))
        assertTrue(new < old * 1.1)
    }

    @Test
    fun aLateSightingLandsWhereTheCursorAlreadyIs() {
        // An exact sweep of 0.01 a ms; every fifth sighting comes 60 ms later than the others.
        fun worstStep(even: Boolean): Float {
            val g = SightingGlide(1, evenArrivals = even)
            val v = FloatArray(1)
            val arrivals = (0..60).map { k -> k * 66L to k * 66L + 100 + if (k % 5 == 4) 60 else 0 }
            var i = 0
            var before = 0f
            var worst = 0f
            for (now in 100L..3_900L step 10) {
                while (i < arrivals.size && arrivals[i].second <= now) {
                    v[0] = arrivals[i].first * 0.01f
                    g.sample(v, arrivals[i++].first, now)
                }
                val at = g.frame(now, v)[0]
                if (now > 1_500) worst = maxOf(worst, abs(at - before - 0.1f))
                before = at
            }
            return worst
        }
        assertTrue("${worstStep(true)} against ${worstStep(false)}", worstStep(true) < 0.5f * worstStep(false))
    }

    @Test
    fun onTheCpuAFollowedHandIsInterruptedOnceASecond() {
        val s = PalmSearch().apply { slowSearchMs = PalmSearch.CPU_SEARCH_MS }
        s.result(PalmSearch.Use.ONE, 1)
        val searches = (1..100).count { k -> s.next(5_000L + k * 50) == PalmSearch.Use.TWO }
        assertEquals(5, searches)
    }

    @Test
    fun withNoHandUpTheSearchKeepsItsPace() {
        val s = PalmSearch().apply { slowSearchMs = PalmSearch.CPU_SEARCH_MS }
        s.result(PalmSearch.Use.ONE, 0)
        assertEquals(25, (1..100).count { k -> s.next(k * 50L) == PalmSearch.Use.TWO })
    }

    @Test
    fun aSecondHandIsStillFollowedOnceFound() {
        val s = PalmSearch().apply { slowSearchMs = PalmSearch.CPU_SEARCH_MS }
        s.result(PalmSearch.Use.ONE, 1)
        assertEquals(PalmSearch.Use.TWO, s.next(9_000))
        s.result(PalmSearch.Use.TWO, 2)
        repeat(20) { k -> assertEquals(PalmSearch.Use.TWO, s.next(9_050L + k * 50)) }
    }
}
