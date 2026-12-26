package com.hayeco.flipspaces.core.hands

/**
 * 0.5.8: which MediaPipe hand landmarker gets the next frame in two hand mode.
 *
 * MediaPipe runs its palm detector on every frame while fewer than numHands hands are tracked.
 * With "Track two hands" on and one hand in view (most of the time), that is the palm detector
 * plus the landmark model on every frame: Mike's 0.5.6 log had tracking at 15 fps, about 30
 * frames dropped a second. So two landmarkers run: [Use.ONE] follows one hand (palm detector off
 * while it tracks, like one hand mode), [Use.TWO] follows two. While fewer than two hands are
 * tracked, ONE gets the frames and TWO gets one frame in [searchEvery], which looks for the
 * second hand. Once TWO sees two hands it gets every frame (both followed, palm detector off),
 * until it sees fewer than two for [dropAfter] frames in a row.
 *
 * Unreleased (John Davis, Galaxy S20 FE, hands "a little jittery"): with [slowSearchMs] set, a followed hand is
 * interrupted by a search only that often. On the CPU one frame is worked on at a time, so every search frame costs the
 * cursor a sighting and holds up the next: in John's log the sightings came 33 ms apart on the cool phone's GPU, and
 * mostly 67 ms and up to 267 ms apart once the hot phone's hand model was on the CPU.
 */
class PalmSearch(val searchEvery: Int = 4, val dropAfter: Int = 2) {
    enum class Use { ONE, TWO }

    init {
        require(searchEvery >= 1 && dropAfter >= 1) { "Frame counts must be at least 1" }
    }

    /** TWO follows two hands. */
    var both = false
        private set

    private var sinceSearch = 0
    private var fewer = 0

    /** Unreleased: while ONE follows a hand, look for the second this often (ms) and not every [searchEvery] frames; 0 is off. */
    var slowSearchMs = 0L

    /** ONE's last result had a hand. */
    private var following = false
    private var searchedMs = 0L

    /** Palm detector frames handed to TWO while fewer than two hands were tracked, for the log. */
    var searches = 0L
        private set

    /** The landmarker for the next frame, sent at [nowMs] (any steady clock; only [slowSearchMs] reads it). */
    fun next(nowMs: Long = 0L): Use {
        if (both) return Use.TWO
        sinceSearch++
        val due = if (slowSearchMs > 0L && following) nowMs - searchedMs >= slowSearchMs else sinceSearch >= searchEvery
        if (due) {
            sinceSearch = 0
            searchedMs = nowMs
            searches++
            return Use.TWO
        }
        return Use.ONE
    }

    /**
     * handjitter11 (4 December 2026, Mike: "sometimes it doesnt register my pinch when I try to start a swipe scroll
     * even though the blue circle appears full"): whether a result of [used] with [hands] hands goes to the hand
     * recognizers. Ask before [result]. A search frame (TWO while [both] is false) that found fewer than two hands is
     * only a look for the second hand: its hand is found afresh by the palm detector, and in Mike's log it came back
     * 41 to 45 % bigger or smaller than the followed hand, every fourth frame (98 "hand size jumped" skips in two
     * minutes). Each one was a bad frame, and with no press within 250 ms of one, 12 of 22 pinches went unpressed.
     */
    fun feedsHands(used: Use, hands: Int): Boolean = used == Use.ONE || both || hands >= 2

    /** [used]'s result had [hands] hands. True when [both] changed. */
    fun result(used: Use, hands: Int): Boolean {
        val was = both
        if (used == Use.ONE) following = hands > 0
        if (used == Use.TWO) {
            if (hands >= 2) {
                both = true
                fewer = 0
            } else if (both && ++fewer >= dropAfter) {
                both = false
                fewer = 0
                sinceSearch = 0
            }
        }
        return both != was
    }

    fun reset() {
        both = false
        sinceSearch = 0
        fewer = 0
        following = false
        searchedMs = 0L
    }

    companion object {
        /** [slowSearchMs] with the hand model on the CPU: a second hand put up is still found within about a second. */
        const val CPU_SEARCH_MS = 1_000L
    }
}
