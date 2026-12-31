package com.hayeco.flipspaces.core.spatial

/**
 * Windows kept through a change of the glasses' view. Turning Steady mode or 3D on or off takes the glasses' display away
 * for a moment, and the Space with it. The windows' displays went too, so each app's screen was ended and started again,
 * twice when Steady mode comes on for a film alone ([FilmSteady]): a video lost its place (Mike's Flip 7 logs, December
 * 2026). Their displays now wait, still on, for the Space that comes back.
 */
class PanelPark {
    /** The display [displayId] of the window [panelId], left at [sinceMs] on the panel service's connection [generation]. */
    data class Parked(val panelId: Int, val activityName: String, val displayId: Int, val generation: Int, val sinceMs: Long)

    private val parked = LinkedHashMap<Int, Parked>()

    @get:Synchronized val displays: Set<Int> get() = parked.values.mapTo(LinkedHashSet()) { it.displayId }

    /** Leaves [p] waiting; the display it takes the place of, to be released, or null. */
    @Synchronized
    fun park(p: Parked): Int? = parked.put(p.panelId, p)?.displayId?.takeIf { it != p.displayId }

    /** The display waiting for this window, taken; null when there is none, or it went with an older service. */
    @Synchronized
    fun take(panelId: Int, activityName: String, generation: Int, nowMs: Long): Parked? {
        val p = parked[panelId] ?: return null
        if (p.activityName != activityName || p.generation != generation || nowMs - p.sinceMs > KEEP_MS) return null
        return parked.remove(panelId)
    }

    /** What nobody came back for, taken out to be released. */
    @Synchronized
    fun left(nowMs: Long, all: Boolean = false): List<Int> {
        val gone = parked.values.filter { all || nowMs - it.sinceMs >= KEEP_MS }
        gone.forEach { parked.remove(it.panelId) }
        return gone.map { it.displayId }
    }

    companion object {
        /** The slowest change that worked took about 6 s; a window out of view opens a little after the rest. */
        const val KEEP_MS = 20_000L

        /** A display that goes this soon after Pocket XR asked the glasses for another view went for that. */
        const val CHANGE_MS = 10_000L
    }
}
