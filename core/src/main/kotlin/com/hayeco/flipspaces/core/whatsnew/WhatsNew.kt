package com.hayeco.flipspaces.core.whatsnew

/**
 * Unreleased (Mike, 19 Dec 2026: "a What's New pop-up that appears after a user updates, so when they open Pocket XR
 * after it updates they know what was added"): what each release brings, and when the What's New screen opens by itself.
 * The screen (WhatsNewActivity) only draws what this returns. See docs/WHATS-NEW.md.
 *
 * Each [Note] is a [Topic]; the app turns the topic into its words (a title, a line and how it was tried) from
 * whats_new_strings.xml, in every language Pocket XR speaks.
 */
object WhatsNew {
    /** What kind of change a note is: its label on the card. */
    enum class Kind { NEW, BETTER, FIXED }

    /** One change people would notice. The app keys its words and its icon on the name. */
    enum class Topic {
        // 1.9.14
        MAC_MICROPHONE,
        LUMA_ULTRA_TURN,
        WALLPAPER_STILL,
        RESIZE_LOCK_OPEN,
        SHIZUKU_GONE,

        // 1.9.13
        PICTURE_RETURNS,
        SNAPDRAGON_CLOSE,

        // 1.9.12
        NETFLIX_AURA,
        WALLPAPER_SAVED,
        LAUNCHER_JUMP,
        PLUG_IN_STICK,
        STEADY_SOUND,

        // 1.9.11
        REPLUG_SHAKE,
        SIDE_CAMERAS,
        HAND_SCROLL,

        // 1.9.10
        WALLPAPER_KEPT,
        PC_SCREEN_STAYS,

        // 1.9.9
        WALLPAPER_FIRST_LOOK,
        PAIRING_CODE_CLOSED,
        PROTECTED_VIDEO_DEX,

        // 1.9.8
        ONE_USB_NETWORK,

        // 1.9.7
        NEW_PHONE_HELPER,

        // 1.9.6
        XBX_3D,
        MENU_TEXT,
        SAVE_LOGS,

        // 1.9.5
        BACK_CHOICES,
        WIDE_VIEW_TEXT,

        // 1.9.4
        FEWER_CRASHES,
        RESIZE_LOCK,

        // 1.9.3
        HELPER_RESTART,
        UNLOCK_FROM_TRACKPAD,
        HOT_PHONE_HANDS,

        // 1.9.2
        HOLD_RIGHT_CLICK,
        ANDROID_11_HANDS,
        CONTROLLER_WAKE,
        AURA_HELPER_CODE,

        // 1.9.1
        KEYBOARD_UNDER_WINDOW,
        SEND_LOGS_EMAIL,

        // 1.9.0
        SPATIAL_KEYBOARD,
        AI_3D,
        IMMERSIVE_FLAT,
        SETTINGS_LOOK,
        WALLPAPER_LOAD,
        MIRROR_FULL_SCREEN,
        FOLDED_FLIP,

        // 1.8.0
        LIVING_WALLPAPERS,
        NEW_LOOK,

        // 1.7.8
        RECALIBRATE_GLASSES,
        DEX_MOUSE_CAPTURE,

        // 1.7.7
        PEACE_TILT_SCROLL,

        // 1.7.6
        HAND_SCROLL_WINDOWS,

        // 1.7.5
        MIRROR_PHONES,
        LUMA_ULTRA_6DOF,
        IMMERSIVE_RECENTER,

        // 1.7.4
        STEADY_VIDEO,

        // 1.7.2
        SPATIAL_MOUSE_FULL_SCREEN,

        // 1.7.1
        AURA_ANCHOR_BUTTON,
        ONE_ANCHOR_BUTTON,

        // 1.7.0
        XBX_HEAD_TRACKING,
        SMOOTHER_SCROLLING,
        RECENTER_DOT,
        AIR_USB_PROMPT,
        OPENS_ON_MORE_PHONES,
    }

    /** How sure we are that it works: run on real glasses, or not yet. Drawn as a small mark beside the tried line. */
    enum class Tried { ON_GLASSES, NOT_YET }

    data class Note(val topic: Topic, val kind: Kind, val tried: Tried)

    /** A release's notes, the most important first. [headline] is drawn large at the top when this release is shown. */
    data class Release(val version: String, val notes: List<Note>, val headline: Topic? = null)

    /**
     * Every release with notes, newest first. A release with nothing worth a card (a build fix, a store change) has no
     * entry; someone updating to it sees nothing.
     */
    val RELEASES: List<Release> = listOf(
        Release(
            "1.9.14",
            listOf(
                Note(Topic.MAC_MICROPHONE, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.LUMA_ULTRA_TURN, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.WALLPAPER_STILL, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.RESIZE_LOCK_OPEN, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.SHIZUKU_GONE, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
        Release(
            "1.9.13",
            listOf(
                Note(Topic.PICTURE_RETURNS, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.SNAPDRAGON_CLOSE, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
        Release(
            "1.9.12",
            listOf(
                Note(Topic.NETFLIX_AURA, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.WALLPAPER_SAVED, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.LAUNCHER_JUMP, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.PLUG_IN_STICK, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.STEADY_SOUND, Kind.BETTER, Tried.ON_GLASSES),
            ),
            headline = Topic.NETFLIX_AURA,
        ),
        Release(
            "1.9.11",
            listOf(
                Note(Topic.REPLUG_SHAKE, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.SIDE_CAMERAS, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.HAND_SCROLL, Kind.BETTER, Tried.ON_GLASSES),
            ),
            headline = Topic.REPLUG_SHAKE,
        ),
        Release(
            "1.9.10",
            listOf(
                Note(Topic.WALLPAPER_KEPT, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.PC_SCREEN_STAYS, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.WALLPAPER_KEPT,
        ),
        Release(
            "1.9.9",
            listOf(
                Note(Topic.WALLPAPER_FIRST_LOOK, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.PAIRING_CODE_CLOSED, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.PROTECTED_VIDEO_DEX, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.WALLPAPER_FIRST_LOOK,
        ),
        Release(
            "1.9.8",
            listOf(
                Note(Topic.ONE_USB_NETWORK, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
        Release(
            "1.9.7",
            listOf(
                Note(Topic.NEW_PHONE_HELPER, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
        Release(
            "1.9.6",
            listOf(
                Note(Topic.XBX_3D, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.MENU_TEXT, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.SAVE_LOGS, Kind.BETTER, Tried.NOT_YET),
            ),
            headline = Topic.XBX_3D,
        ),
        Release(
            "1.9.5",
            listOf(
                Note(Topic.BACK_CHOICES, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.WIDE_VIEW_TEXT, Kind.BETTER, Tried.NOT_YET),
            ),
            headline = Topic.BACK_CHOICES,
        ),
        Release(
            "1.9.4",
            listOf(
                Note(Topic.FEWER_CRASHES, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.RESIZE_LOCK, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.FEWER_CRASHES,
        ),
        Release(
            "1.9.3",
            listOf(
                Note(Topic.HELPER_RESTART, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.UNLOCK_FROM_TRACKPAD, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.HOT_PHONE_HANDS, Kind.BETTER, Tried.NOT_YET),
            ),
            headline = Topic.HELPER_RESTART,
        ),
        Release(
            "1.9.2",
            listOf(
                Note(Topic.HOLD_RIGHT_CLICK, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.ANDROID_11_HANDS, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.CONTROLLER_WAKE, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.AURA_HELPER_CODE, Kind.BETTER, Tried.NOT_YET),
            ),
            headline = Topic.HOLD_RIGHT_CLICK,
        ),
        Release(
            "1.9.1",
            listOf(
                Note(Topic.KEYBOARD_UNDER_WINDOW, Kind.BETTER, Tried.NOT_YET),
                Note(Topic.SEND_LOGS_EMAIL, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.KEYBOARD_UNDER_WINDOW,
        ),
        Release(
            "1.9.0",
            listOf(
                Note(Topic.SPATIAL_KEYBOARD, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.AI_3D, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.IMMERSIVE_FLAT, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.SETTINGS_LOOK, Kind.BETTER, Tried.ON_GLASSES),
                Note(Topic.WALLPAPER_LOAD, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.MIRROR_FULL_SCREEN, Kind.FIXED, Tried.NOT_YET),
                Note(Topic.FOLDED_FLIP, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.SPATIAL_KEYBOARD,
        ),
        Release(
            "1.8.0",
            listOf(
                Note(Topic.LIVING_WALLPAPERS, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.NEW_LOOK, Kind.BETTER, Tried.ON_GLASSES),
            ),
            headline = Topic.LIVING_WALLPAPERS,
        ),
        Release(
            "1.7.8",
            listOf(
                Note(Topic.RECALIBRATE_GLASSES, Kind.NEW, Tried.NOT_YET),
                Note(Topic.DEX_MOUSE_CAPTURE, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
        Release(
            "1.7.7",
            listOf(Note(Topic.PEACE_TILT_SCROLL, Kind.NEW, Tried.NOT_YET)),
        ),
        Release(
            "1.7.6",
            listOf(Note(Topic.HAND_SCROLL_WINDOWS, Kind.NEW, Tried.NOT_YET)),
        ),
        Release(
            "1.7.5",
            listOf(
                Note(Topic.MIRROR_PHONES, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.LUMA_ULTRA_6DOF, Kind.NEW, Tried.NOT_YET),
                Note(Topic.IMMERSIVE_RECENTER, Kind.FIXED, Tried.NOT_YET),
            ),
            headline = Topic.MIRROR_PHONES,
        ),
        Release(
            "1.7.4",
            listOf(Note(Topic.STEADY_VIDEO, Kind.FIXED, Tried.NOT_YET)),
        ),
        Release(
            "1.7.2",
            listOf(Note(Topic.SPATIAL_MOUSE_FULL_SCREEN, Kind.BETTER, Tried.ON_GLASSES)),
        ),
        Release(
            "1.7.1",
            listOf(
                Note(Topic.AURA_ANCHOR_BUTTON, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.ONE_ANCHOR_BUTTON, Kind.NEW, Tried.NOT_YET),
            ),
            headline = Topic.AURA_ANCHOR_BUTTON,
        ),
        Release(
            "1.7.0",
            listOf(
                Note(Topic.XBX_HEAD_TRACKING, Kind.NEW, Tried.ON_GLASSES),
                Note(Topic.SMOOTHER_SCROLLING, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.RECENTER_DOT, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.AIR_USB_PROMPT, Kind.FIXED, Tried.ON_GLASSES),
                Note(Topic.OPENS_ON_MORE_PHONES, Kind.FIXED, Tried.NOT_YET),
            ),
        ),
    )

    /** At most this many releases on one screen, so a long gap between updates still reads as one page. */
    const val MAX_RELEASES = 3

    /** "1.7.2" as numbers; anything after a dash or a plus (a test build's name) is left out. Null when it isn't a version. */
    fun parse(version: String?): List<Int>? {
        val core = version?.trim()?.substringBefore('-')?.substringBefore('+')?.substringBefore(' ') ?: return null
        if (core.isEmpty()) return null
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        return parts
    }

    /** Below zero when [a] is older than [b], zero when the same, above zero when newer. Missing parts count as 0. */
    fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    /**
     * The releases to show for someone on [current] who last saw the notes of [since] (null: everything up to [current]),
     * newest first, at most [MAX_RELEASES].
     */
    fun between(since: String?, current: String, releases: List<Release> = RELEASES): List<Release> {
        val now = parse(current) ?: return emptyList()
        val from = since?.let { parse(it) }
        return releases
            .filter { r -> parse(r.version)?.let { v -> compare(v, now) <= 0 && (from == null || compare(v, from) > 0) } == true }
            .filter { it.notes.isNotEmpty() }
            .sortedWith { a, b -> compare(parse(b.version)!!, parse(a.version)!!) }
            .take(MAX_RELEASES)
    }

    /** What Settings' and the Menu's "What's new" shows: the newest releases up to [current]. */
    fun latest(current: String, releases: List<Release> = RELEASES): List<Release> = between(null, current, releases)

    /** What happens as the trackpad opens. */
    sealed interface Decision {
        /** Nothing to show; [remember] is saved as the last version seen (null: leave it as it is). */
        data class Quiet(val remember: String?) : Decision

        /** Show [releases]; once it is on screen, [current] is saved as the last version seen. */
        data class Show(val releases: List<Release>, val current: String) : Decision
    }

    /**
     * Whether the What's New screen opens by itself. [lastSeen] is the version whose notes were last shown or skipped
     * (null on a copy that has never decided). [usedBefore]: this copy was in use before this version, an update rather
     * than a new install (Android's update time is later than its install time, or the trackpad had already run).
     * [canShow]: the trackpad opened in the ordinary way on the phone's main screen with nothing else (the tour) to show.
     *
     * A new install never sees it: its first version is remembered quietly, and the tour does the welcoming. An update
     * sees the notes of every release since the last one seen, once. Going back to an older version shows nothing.
     * When the screen can't show now, nothing is remembered, so it waits for the next ordinary open.
     */
    fun decide(lastSeen: String?, current: String, usedBefore: Boolean, canShow: Boolean, releases: List<Release> = RELEASES): Decision {
        if (parse(current) == null) return Decision.Quiet(null)
        if (lastSeen == current) return Decision.Quiet(null)
        if (lastSeen == null && !usedBefore) return Decision.Quiet(current)
        val seen = parse(lastSeen)
        if (seen != null && compare(seen, parse(current)!!) >= 0) return Decision.Quiet(current)
        val shown = between(lastSeen.takeIf { seen != null }, current, releases)
        if (shown.isEmpty()) return Decision.Quiet(current)
        if (!canShow) return Decision.Quiet(null)
        return Decision.Show(shown, current)
    }

    /** The note drawn large at the top, with its version: the newest release's headline that has one, or else the newest note. */
    fun headline(releases: List<Release>): Pair<String, Note>? {
        for (r in releases) {
            val h = r.headline ?: continue
            r.notes.firstOrNull { it.topic == h }?.let { return r.version to it }
        }
        val first = releases.firstOrNull() ?: return null
        return first.notes.firstOrNull()?.let { first.version to it }
    }

    /** Every other note, newest release first, each with its version, in the order shown under the headline. */
    fun rest(releases: List<Release>): List<Pair<String, Note>> {
        val top = headline(releases)?.second
        return releases.flatMap { r -> r.notes.filter { it != top }.map { r.version to it } }
    }
}
