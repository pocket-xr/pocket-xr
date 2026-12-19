package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** neckband3 (issue #273): an app's tasks on every display, and which one goes back into its window. */
class TaskSearchTest {
    private val yt = "com.google.android.youtube"
    private val lines = arrayOf(
        TaskSearch.line(2, LaunchDisplay.line(413, "com.hayeco.flipspaces", null, emptyList(), true)),
        TaskSearch.line(14, LaunchDisplay.line(420, yt, yt, emptyList(), true)),
        TaskSearch.line(15, LaunchDisplay.line(421, "-", "com.viture.spacewalker,$yt", listOf(422), false)),
        "no tab here",
        "x\t1 a",
    )

    @Test
    fun findsTheAppOnDisplaysPocketXrCannotListAndInsideContainers() {
        val found = TaskSearch.of(yt, lines)
        assertEquals(listOf(14, 15), found.map { it.displayId })
        val text = TaskSearch.describe(found, mapOf(2 to "HDMI Screen"))
        assertTrue(text, "display 14 (not listed to Pocket XR): task 420, top $yt" in text)
        assertTrue(text, "display 15 (not listed to Pocket XR): task 421, a container, child tasks 422" in text)
    }

    @Test
    fun movesBackOnlyTheAppsOwnRootTaskFromAnotherDisplay() {
        val found = TaskSearch.of(yt, lines)
        assertEquals(420, TaskSearch.moveBack(yt, found, windowDisplay = 9, ownDisplays = setOf(9, 10))?.task?.taskId)
        // Already on its window's display, or on another Pocket XR window: left alone.
        assertNull(TaskSearch.moveBack(yt, found.filter { it.displayId == 14 }, windowDisplay = 14, ownDisplays = emptySet()))
        assertNull(TaskSearch.moveBack(yt, found.filter { it.displayId == 14 }, windowDisplay = 9, ownDisplays = setOf(14)))
        // Only inside another app's container: never moved whole.
        assertNull(TaskSearch.moveBack(yt, found.filter { it.displayId == 15 }, windowDisplay = 9, ownDisplays = emptySet()))
    }
}
