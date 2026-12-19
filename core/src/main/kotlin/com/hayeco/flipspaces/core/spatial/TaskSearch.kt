package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (neckband3, issue #273: "Any app disappears and they go to spacewalker"): an app's tasks searched for on
 * every display Android has, private ones included, not only the displays Pocket XR's own DisplayManager lists. VITURE's
 * SpaceWalker shows apps on displays other apps can't see, so the 1.6.85 search said "on none of the displays".
 *
 * The panel service gives one line per root task: its display id, a tab, then [LaunchDisplay.line]'s task line.
 */
object TaskSearch {
    data class Found(val displayId: Int, val task: LaunchDisplay.PhoneTask)

    /** One root task's line: [displayId], then the task's own line from [LaunchDisplay.line]. */
    fun line(displayId: Int, taskLine: String): String = "$displayId\t$taskLine"

    /** The service's lines back into tasks; a line without a display id or a task is left out. */
    fun parse(lines: Array<String>?): List<Found> = lines.orEmpty().mapNotNull { l ->
        val tab = l.indexOf('\t')
        if (tab <= 0) return@mapNotNull null
        val display = l.substring(0, tab).trim().toIntOrNull() ?: return@mapNotNull null
        val task = LaunchDisplay.parse(arrayOf(l.substring(tab + 1))).firstOrNull() ?: return@mapNotNull null
        Found(display, task)
    }

    /** [pkg]'s root tasks: by their activity, or by who started them or their child tasks. */
    fun of(pkg: String, lines: Array<String>?): List<Found> = parse(lines).filter { it.task.isOf(pkg) }

    /**
     * The task to move back into the window on [windowDisplay], or null: [pkg]'s own root task (its top or base
     * activity is [pkg], so another app's container with [pkg] inside is never moved whole) on a display that is not
     * the window's and not one of Pocket XR's other windows ([ownDisplays]).
     */
    fun moveBack(pkg: String, found: List<Found>, windowDisplay: Int, ownDisplays: Set<Int>): Found? =
        found.firstOrNull { it.task.packageName == pkg && it.displayId >= 0 && it.displayId != windowDisplay && it.displayId !in ownDisplays }

    /** For the log: each task as "display D (name): task T", with the names Pocket XR knows ([names]). */
    fun describe(found: List<Found>, names: Map<Int, String>): String = found.joinToString("; ") { f ->
        val name = names[f.displayId] ?: "not listed to Pocket XR"
        val how = if (f.task.packageName.isNotEmpty() && f.task.packageName != "-") "top ${f.task.packageName}" else "a container"
        val kids = f.task.children.filter { it != f.task.taskId }
        "display ${f.displayId} ($name): task ${f.task.taskId}, $how" +
            (if (kids.isNotEmpty()) ", child tasks ${kids.joinToString(",")}" else "") +
            (f.task.owner?.let { ", started by $it" } ?: "") +
            when (f.task.visible) { true -> ", shown"; false -> ", not shown"; null -> "" }
    }

}
