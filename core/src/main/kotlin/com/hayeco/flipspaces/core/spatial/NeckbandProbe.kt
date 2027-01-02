package com.hayeco.flipspaces.core.spatial

/**
 * Test build neckband4 (#273, a VITURE Neckband Pro with Luma Ultra glasses on 1.9.11: the Space was drawn on display 3
 * "HDMI Screen" but SurfaceFlinger's tables showed only the trackpad and status bar on the two physical displays, and
 * the Glasses Bridge got VITURE's USB_UNAVAILABLE (-2) every try). Picks, from text the panel service reads as the shell
 * user, only the lines that say which logical display each physical screen shows (layer stacks), which app owns each
 * display, which layers each physical screen composes, and which VITURE apps run and hold USB access. Nothing is set.
 */
object NeckbandProbe {
    /** At most this many lines from any one source, each cut to [MAX_LINE] characters. */
    const val MAX_LINES = 60
    const val MAX_LINE = 300

    private val DISPLAY_KEYS = listOf(
        "DisplayDeviceInfo{", "mCurrentLayerStack", "mLayerStack", "layerStack=", "mDisplayId=", "ownerPackageName",
        "mOwnerPackageName", "mPrimaryDisplayDevice", "mDisplayGroupId", "Display Id=", "mBaseDisplayInfo", "mOverrideDisplayInfo",
        "mCurrentDisplayRect", "mCurrentOrientation", "Logical Display", "Display Device", "uniqueId=",
    )

    private val VITURE = Regex("viture|spacewalker|35ca|13770", RegexOption.IGNORE_CASE)

    /** `dumpsys display`: the lines naming display devices, logical displays, their layer stacks and owners. */
    fun displayLines(dump: String?): List<String> = pick(dump) { line -> DISPLAY_KEYS.any { line.contains(it) } }

    /** `dumpsys usb`: lines about VITURE devices or packages (vendor 0x35CA is 13770). */
    fun usbLines(dump: String?): List<String> = pick(dump) { VITURE.containsMatchIn(it) }.map { it.replace(SERIAL, "$1<serial>") }

    /** A device's serial number is never logged. */
    private val SERIAL = Regex("((?:mSerialNumber|serial(?:_number|Number)?)[=:]\\s*)[^,\\s}]+", RegexOption.IGNORE_CASE)

    /** `ps -A` or `pm list packages`: the VITURE lines only. */
    fun vitureLines(text: String?): List<String> = pick(text) { VITURE.containsMatchIn(it) }

    /** Every layer each physical display composes, by its SurfaceFlinger id (all names, not cut). */
    fun composedLines(tables: Map<String, List<String>>): List<String> =
        if (tables.isEmpty()) listOf("no HWC or output layer table in dumpsys SurfaceFlinger")
        else tables.map { (id, layers) -> "physical display $id composes ${layers.size} layers: ${layers.joinToString(", ").take(MAX_LINE * 3)}" }

    /** One report, one line per finding, with a heading per source. */
    fun report(sections: List<Pair<String, List<String>>>): String = sections.joinToString("\n") { (name, lines) ->
        "[$name] " + if (lines.isEmpty()) "nothing" else lines.joinToString("\n  ", prefix = "\n  ")
    }

    private fun pick(text: String?, keep: (String) -> Boolean): List<String> =
        text.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && keep(it) }
            .map { it.take(MAX_LINE) }.distinct().take(MAX_LINES).toList()

    private val FROM_PID = Regex("""from pid (\d+)""")

    /** Test build neckband5 (#273): the callers named in Android's exit records ("stopped by the user ... from pid N"). */
    fun callerPids(descriptions: List<String?>): List<Int> =
        descriptions.flatMap { d -> d?.let { FROM_PID.findAll(it).map { m -> m.groupValues[1].toInt() }.toList() }.orEmpty() }.distinct()

    /** Test build neckband5 (#273): the line of `ps -A -o PID,PPID,USER,NAME` for [pid], or null when it is not running. */
    fun processLine(ps: String?, pid: Int): String? = ps.orEmpty().lineSequence()
        .map { it.trim() }
        .firstOrNull { it.split(Regex("\\s+")).firstOrNull() == pid.toString() }
        ?.take(MAX_LINE)
}
