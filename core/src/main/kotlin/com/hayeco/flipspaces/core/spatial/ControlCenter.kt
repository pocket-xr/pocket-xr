package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText
import kotlin.math.abs

/**
 * 0.5.37 (Mike: "the Control Panel design looks ugly, greatly improve it; Arrange is outdated since it doesn't give the
 * arrangement options; Circle should be in the arrange options; add useful quick settings such as cursor speed, Spatial
 * Mouse or hand tracking"): the Control Center, one card drawn as a single texture (the app's painter) instead of 0.5.17's
 * separate label tiles. This is its pure model: what it shows for a [ControlCenterState], where each control sits on the
 * card ([ControlCenterLayout], canvas pixels), and what a press does ([ControlCenter.press]).
 */
data class ControlCenterState(
    val follow: FollowMode = FollowMode.BODY_ANCHOR,
    val windows: Int = 0,
    val spatialMouse: Boolean = false,
    val spatialMouseAvailable: Boolean = true,
    val hands: Boolean = false,
    /** 0.5.91: the glasses have a camera to read hands from ([GlassesModel.camera]); without one the tile is dimmed. */
    val handsAvailable: Boolean = true,
    /** 0.5.99: the Space is recording itself ([ControlItem.Record] shows Stop). */
    val recording: Boolean = false,
    val cursorFollowsHead: Boolean = true,
    val snap: Boolean = true,
    /** The trackpad's cursor speed, 0 to 100. */
    val cursorSpeed: Int = 50,
    /** 0.5.45: the saved window presets' names, newest first ([WindowPresets]); the card shows [ControlCenterLayout.PRESETS_SHOWN]. */
    val presets: List<String> = emptyList(),
    /** 0.5.46: which page the card shows ([ControlSheets]), and what the other pages show. */
    val page: ControlPage = ControlPage.MAIN,
    val notes: List<NoteRow> = emptyList(),
    val noteAccess: Boolean = false,
    val wifi: WifiState = WifiState(),
    val bt: BtState = BtState(),
    /** 0.5.46: the minute now, so the notifications' "5 min" is painted again as time passes. */
    val minute: Long = 0,
    /** 1.1.15: a newer Pocket XR on GitHub Releases the user has not put off with Later; a line under the title. */
    val update: String? = null,
    /** Unreleased (panel redesign): the time, the date and the phone's battery in the card's header; blank leaves them out. */
    val clock: String = "",
    val date: String = "",
    val batteryPct: Int? = null,
    /** Unreleased: the spatial keyboard is open, so its button closes it. */
    val keyboard: Boolean = false,
)

sealed interface ControlItem {
    data class Follow(val mode: FollowMode) : ControlItem
    data class Arrange(val kind: ArrangeKind, val label: String) : ControlItem
    data object Recentre : ControlItem

    /** 0.5.99: record what the glasses show (the left eye) to a video, or stop. */
    data object Record : ControlItem

    /** Unreleased (John Davis): the spatial keyboard ([SpaceKeyboard]), opened or closed. */
    data object Keyboard : ControlItem
    data object Close : ControlItem
    data object SpatialMouse : ControlItem
    data object Hands : ControlItem
    data object CursorFollowsHead : ControlItem
    data object Snap : ControlItem
    data object SpeedDown : ControlItem
    data object SpeedUp : ControlItem

    /** Unreleased (panel redesign): the cursor speed's bar between them, pressed where the speed should be; [speed] is now's. */
    data class SpeedBar(val speed: Int) : ControlItem

    /** 0.5.45: open the saved preset at [index] (newest first). */
    data class Preset(val index: Int, val name: String) : ControlItem

    /** 0.5.45: save the windows open now as a new preset. */
    data object SavePreset : ControlItem

    /** 0.5.46: the main page's Wi-Fi and Bluetooth tiles, which open their pages ([ControlSheets]). */
    data object Wifi : ControlItem
    data object Bluetooth : ControlItem

    /** 0.5.46: the other pages' controls. */
    data object PageBack : ControlItem
    data object Power : ControlItem
    data class NoteOpen(val index: Int, val key: String) : ControlItem
    data class NoteDismiss(val index: Int, val key: String) : ControlItem
    data object NotesClearAll : ControlItem
    data object NotesGrant : ControlItem
    data object WifiCurrent : ControlItem
    data class WifiSaved(val id: Int, val ssid: String) : ControlItem
    data class WifiForget(val id: Int, val ssid: String) : ControlItem
    data object WifiAdd : ControlItem
    data class BtDeviceRow(val address: String, val name: String) : ControlItem
    data object BtPair : ControlItem
    data object BtGrant : ControlItem
}

/** A control's place on the card, canvas pixels from the top left. */
data class ControlZone(val item: ControlItem, val left: Float, val top: Float, val right: Float, val bottom: Float, val enabled: Boolean = true) {
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/** A section heading on the card; 0.5.46: [title] for a page's title, [message] for a line of explanation. */
data class ControlHeading(val text: String, val x: Float, val baseline: Float, val title: Boolean = false, val message: Boolean = false)

/** What a press asks the Space to do. */
sealed interface ControlCenterAction {
    data class SetFollow(val mode: FollowMode) : ControlCenterAction
    data class Arrange(val kind: ArrangeKind) : ControlCenterAction
    data object Recentre : ControlCenterAction
    data object Closed : ControlCenterAction
    data object ToggleSpatialMouse : ControlCenterAction
    data object ToggleHands : ControlCenterAction
    data object ToggleCursorFollowsHead : ControlCenterAction
    data object ToggleSnap : ControlCenterAction

    /** 0.5.99: start or stop recording the Space. */
    data object ToggleRecord : ControlCenterAction

    /** Unreleased: the spatial keyboard opened, or closed. */
    data object ToggleKeyboard : ControlCenterAction
    data class Speed(val delta: Int) : ControlCenterAction
    data class OpenPreset(val index: Int) : ControlCenterAction
    data object SavePreset : ControlCenterAction

    /** 0.5.46: the card turned to [page] (its data is read again). */
    data class Page(val page: ControlPage) : ControlCenterAction
    data class TogglePower(val page: ControlPage) : ControlCenterAction
    data class OpenNote(val key: String) : ControlCenterAction
    data class DismissNote(val key: String) : ControlCenterAction
    data object ClearNotes : ControlCenterAction
    data object GrantNotes : ControlCenterAction
    data class ForgetWifi(val id: Int, val ssid: String) : ControlCenterAction

    /** 0.5.46: the phone's Wi-Fi or Bluetooth settings as a window in the Space (adding networks, pairing). */
    data class OpenSettings(val page: ControlPage) : ControlCenterAction
    data object GrantBluetooth : ControlCenterAction
    data object Nothing : ControlCenterAction
}

/**
 * The card's layout in canvas pixels: [WIDTH_PX] wide, its height from what it shows.
 *
 * 0.5.45 (Mike, vc65: "the Control Center panel is still too big and should fit entirely in my view without me having to
 * look up and down"): 0.5.37's single column was 1100 px wide and about 1450 tall, 40 by 53 degrees in a 45 by 26 degree
 * view. So it is a wide card, 1600 px over [ControlCenter.WIDTH_DEG] 38 degrees, at most about 17 degrees tall
 * (ControlCenter0545Test).
 *
 * Unreleased (Mike, 23 Dec 2026: "give the pocket xr control panel ... a massive UI enhancement"): a header with the time,
 * the date and the battery beside Record, Recenter and Close; the quick settings as six tiles; beside them the tracking
 * mode over the cursor speed, now one wide bar pressed where the speed should be; the arrange layouts as a row of
 * pictures; across the bottom the window presets.
 */
object ControlCenterLayout {
    const val WIDTH_PX = 1600f
    const val PAD = 36f
    const val GAP = 14f

    /** The round header buttons (Close, Back), and the pills beside them. */
    const val TITLE_H = 68f

    /** Unreleased (panel redesign): the main page's header, tall enough for its clock. */
    const val HEADER_H = 84f
    const val HEADING_H = 46f
    const val TILE_H = 108f
    const val ROW_H = 70f
    const val SECTION_GAP = 18f

    /** The quick settings' width, three tiles across; the tracking mode and the cursor speed have the rest. */
    const val TILES_W = 940f
    const val TILES_ACROSS = 3

    /** The arrange pictures: the strip they sit on, its edge, its heading and a picture's height. */
    const val STRIP_PAD = 18f
    const val STRIP_HEADING_H = 38f
    const val PICTURE_H = 132f

    /** 0.5.45: the Recenter pill's width, in the title row. */
    const val RECENTRE_W = 300f

    /** 0.5.99: the Record pill's width. */
    const val RECORD_W = 220f

    /** 0.5.45: how many saved presets the card offers (the newest), beside Save. */
    const val PRESETS_SHOWN = 3

    /** Speed steps for the [ControlItem.SpeedDown] and [ControlItem.SpeedUp] buttons. */
    const val SPEED_STEP = 10

    /** A press on the cursor speed's bar sets the speed there, to the nearest of these. */
    const val SPEED_SNAP = 5

    /** The corners, canvas pixels: the card's, a tile's, a picture's. */
    const val CARD_RADIUS = 60f
    const val TILE_RADIUS = 34f
    const val PICTURE_RADIUS = 28f

    /** [strip] is the panel behind the arrange pictures (left, top, right, bottom), null when there are none. */
    data class Layout(
        val zones: List<ControlZone>,
        val headings: List<ControlHeading>,
        val heightPx: Float,
        val speedBar: FloatArray,
        val strip: FloatArray? = null,
    )

    /** The corner radius a control is drawn with, so the light on a hovered one follows its own edge. */
    fun radius(z: ControlZone): Float {
        val half = minOf(z.right - z.left, z.bottom - z.top) / 2f
        return when (z.item) {
            is ControlItem.Follow, ControlItem.SpatialMouse, ControlItem.Hands, ControlItem.CursorFollowsHead, ControlItem.Snap,
            ControlItem.Wifi, ControlItem.Bluetooth -> TILE_RADIUS
            is ControlItem.Arrange, is ControlItem.NoteOpen, is ControlItem.NoteDismiss, ControlItem.WifiCurrent, is ControlItem.WifiSaved,
            is ControlItem.BtDeviceRow -> PICTURE_RADIUS
            else -> half
        }
    }

    /** The speed a press at [x] on [bar] (the layout's speed bar) asks for. */
    fun speedAt(x: Float, bar: FloatArray): Int {
        val share = ((x - bar[0]) / (bar[2] - bar[0])).coerceIn(0f, 1f)
        return Math.round(share * 100f / SPEED_SNAP) * SPEED_SNAP
    }

    /**
     * The arrange choices: the layouts for the windows open, Circle always among them from two windows. 0.5.88: and last,
     * Adjust all, which holds every window to push, pull, resize and turn together.
     */
    fun arrangeChoices(windows: Int): List<ArrangeLayouts.Choice> {
        val base = ArrangeLayouts.forCount(windows)
        if (windows < 1) return base
        val adjust = ArrangeLayouts.Choice(ArrangeKind.ADJUST_ALL, ArrangeKind.ADJUST_ALL.label)
        if (windows < 2 || base.any { it.kind == ArrangeKind.CIRCLE }) return base + adjust
        return base + ArrangeLayouts.Choice(ArrangeKind.CIRCLE, ArrangeKind.CIRCLE.label) + adjust
    }

    fun layout(s: ControlCenterState): Layout {
        if (s.page != ControlPage.MAIN) return ControlSheets.layout(s)
        val zones = mutableListOf<ControlZone>()
        val headings = mutableListOf<ControlHeading>()
        val inner = WIDTH_PX - 2 * PAD
        // The header: the clock and the title (the painter sets the title after the clock), then the keyboard, Record,
        // Recenter and Close.
        var y = PAD
        headings += ControlHeading(UiText.get("spatial_control_center", "Control Center"), PAD, y + 36f, title = true)
        val by = y + (HEADER_H - TITLE_H) / 2f
        var bx = WIDTH_PX - PAD
        zones += ControlZone(ControlItem.Close, bx - TITLE_H, by, bx, by + TITLE_H)
        bx -= TITLE_H + GAP
        zones += ControlZone(ControlItem.Recentre, bx - RECENTRE_W, by, bx, by + TITLE_H)
        bx -= RECENTRE_W + GAP
        zones += ControlZone(ControlItem.Record, bx - RECORD_W, by, bx, by + TITLE_H)
        bx -= RECORD_W + GAP
        zones += ControlZone(ControlItem.Keyboard, bx - TITLE_H, by, bx, by + TITLE_H)
        y += HEADER_H + SECTION_GAP
        // 1.1.15: a newer Pocket XR, one line under the title; it is installed from the phone.
        s.update?.let { v ->
            headings += ControlHeading(UiText.format("spatial_update_from_phone", "%1\$s. Update from Pocket XR on the phone.", com.hayeco.flipspaces.core.UpdateCheck.bannerLine(v)), PAD, y + HEADING_H * 0.5f, message = true)
            y += HEADING_H
        }

        // The quick settings, two rows of three.
        val tileW = (TILES_W - (TILES_ACROSS - 1) * GAP) / TILES_ACROSS
        listOf(
            ControlItem.Wifi to true,
            ControlItem.Bluetooth to true,
            ControlItem.Hands to s.handsAvailable,
            ControlItem.SpatialMouse to s.spatialMouseAvailable,
            ControlItem.CursorFollowsHead to !s.spatialMouse,
            ControlItem.Snap to true,
        ).forEachIndexed { i, (item, enabled) ->
            val l = PAD + (i % TILES_ACROSS) * (tileW + GAP)
            val t = y + (i / TILES_ACROSS) * (TILE_H + GAP)
            zones += ControlZone(item, l, t, l + tileW, t + TILE_H, enabled)
        }

        // Beside them the tracking mode, one segmented control, over the cursor speed: a bar with minus and plus at its ends.
        val sideL = PAD + TILES_W + SECTION_GAP
        val sideR = WIDTH_PX - PAD
        val modes = FollowMode.entries
        val segW = (sideR - sideL) / modes.size
        modes.forEachIndexed { i, m ->
            zones += ControlZone(ControlItem.Follow(m), sideL + i * segW, y, sideL + (i + 1) * segW, y + TILE_H, enabled = m.available)
        }
        val speedY = y + TILE_H + GAP
        val bar = floatArrayOf(sideL, speedY, sideR, speedY + TILE_H)
        zones += ControlZone(ControlItem.SpeedDown, sideL, speedY, sideL + TILE_H, speedY + TILE_H, enabled = s.cursorSpeed > 0)
        zones += ControlZone(ControlItem.SpeedBar(s.cursorSpeed), sideL + TILE_H, speedY, sideR - TILE_H, speedY + TILE_H)
        zones += ControlZone(ControlItem.SpeedUp, sideR - TILE_H, speedY, sideR, speedY + TILE_H, enabled = s.cursorSpeed < 100)
        y += 2 * TILE_H + GAP + SECTION_GAP

        // The arrange layouts, one row of pictures on their own strip.
        val choices = arrangeChoices(s.windows)
        var strip: FloatArray? = null
        if (choices.isNotEmpty()) {
            val top = y
            headings += ControlHeading(if (s.windows == 1) UiText.get("spatial_arrange_one_window", "Arrange 1 window") else UiText.format("spatial_arrange_n_windows", "Arrange %1\$d windows", s.windows), PAD + STRIP_PAD + 10f, y + STRIP_PAD + 20f)
            y += STRIP_PAD + STRIP_HEADING_H
            val pictureW = (inner - 2 * STRIP_PAD - (choices.size - 1) * GAP) / choices.size
            choices.forEachIndexed { i, c ->
                val l = PAD + STRIP_PAD + i * (pictureW + GAP)
                zones += ControlZone(ControlItem.Arrange(c.kind, c.label), l, y, l + pictureW, y + PICTURE_H)
            }
            y += PICTURE_H + STRIP_PAD
            strip = floatArrayOf(PAD, top, WIDTH_PX - PAD, y)
            y += SECTION_GAP
        }

        // Across the bottom: the newest presets and Save, sharing the row.
        val shown = s.presets.take(PRESETS_SHOWN)
        val chipW = (inner - shown.size * GAP) / (shown.size + 1)
        shown.forEachIndexed { i, name ->
            val l = PAD + i * (chipW + GAP)
            zones += ControlZone(ControlItem.Preset(i, name), l, y, l + chipW, y + ROW_H)
        }
        zones += ControlZone(ControlItem.SavePreset, WIDTH_PX - PAD - chipW, y, WIDTH_PX - PAD, y + ROW_H, enabled = s.windows > 0)
        y += ROW_H + PAD
        return Layout(zones, headings, y, bar, strip)
    }
}

/**
 * 0.5.37: the Control Center's place and state in the Space: opened in front of the gaze at [DISTANCE_M], [WIDTH_DEG]
 * wide; its height follows the layout. Hit tests map a ray to card pixels.
 */
class ControlCenter {
    var isOpen = false
        private set
    var yaw = 0f
        private set
    var pitch = 0f
        private set

    /** When it last opened, for its opening motion. */
    var openedAtMs = 0L
        private set

    /** 0.5.46: the page shown ([ControlSheets]). */
    var page = ControlPage.MAIN
        private set

    /** Unreleased (panel redesign): a page turned but not yet drawn, so the renderer can start the turn's motion. */
    var turned = false

    fun open(gazeYaw: Float, gazePitch: Float, nowMs: Long, page: ControlPage = ControlPage.MAIN) {
        isOpen = true
        this.page = page
        yaw = wrapDegrees(gazeYaw)
        pitch = gazePitch.coerceIn(-SpaceLauncher.MAX_ANCHOR_PITCH, SpaceLauncher.MAX_ANCHOR_PITCH)
        openedAtMs = nowMs
        turned = false
    }

    /**
     * 6doftest3 (MrPopkorn: "when press to center it doesnt come in front of me"): an open card moves in front of the gaze
     * on Recentre, on the page it shows, without its opening motion again. Nothing when it is closed.
     */
    fun moveTo(gazeYaw: Float, gazePitch: Float) {
        if (!isOpen) return
        yaw = wrapDegrees(gazeYaw)
        pitch = gazePitch.coerceIn(-SpaceLauncher.MAX_ANCHOR_PITCH, SpaceLauncher.MAX_ANCHOR_PITCH)
    }

    fun close() {
        isOpen = false
    }

    fun heightDeg(layout: ControlCenterLayout.Layout): Float = layout.heightPx / ControlCenterLayout.WIDTH_PX * WIDTH_DEG

    /** The card as a panel (for drawing and the cursor's depth). */
    fun panel(layout: ControlCenterLayout.Layout): SpacePanel =
        SpacePanel(-3, "", "", "", yaw, pitch, DISTANCE_M, WIDTH_DEG, heightDeg(layout))

    /** Where [ray] meets the card, in canvas pixels, or null off it. */
    fun at(ray: Ray, layout: ControlCenterLayout.Layout): Pair<Float, Float>? {
        if (!isOpen) return null
        val a = Angles.of(ray.dir)
        val h = heightDeg(layout)
        val dx = wrapDegrees(a.yawDeg - yaw)
        val dy = a.pitchDeg - pitch
        if (abs(dx) > WIDTH_DEG / 2f || abs(dy) > h / 2f) return null
        val x = (dx / WIDTH_DEG + 0.5f) * ControlCenterLayout.WIDTH_PX
        val y = (0.5f - dy / h) * layout.heightPx
        return x to y
    }

    fun covers(ray: Ray, layout: ControlCenterLayout.Layout): Boolean = at(ray, layout) != null

    /** The control under [ray], if any. */
    fun zoneAt(ray: Ray, layout: ControlCenterLayout.Layout): ControlZone? =
        at(ray, layout)?.let { (x, y) -> layout.zones.firstOrNull { it.contains(x, y) } }

    private fun turn(to: ControlPage): ControlCenterAction {
        page = to
        turned = true
        return ControlCenterAction.Page(to)
    }

    /** A press along [ray]: the control's action; off the card it closes (Closed); on the card between controls, nothing. */
    fun press(ray: Ray, layout: ControlCenterLayout.Layout): ControlCenterAction {
        if (!isOpen) return ControlCenterAction.Nothing
        if (at(ray, layout) == null) {
            close()
            return ControlCenterAction.Closed
        }
        val (x, _) = at(ray, layout) ?: return ControlCenterAction.Nothing
        val z = zoneAt(ray, layout) ?: return ControlCenterAction.Nothing
        if (!z.enabled) return ControlCenterAction.Nothing
        return when (val item = z.item) {
            is ControlItem.Follow -> ControlCenterAction.SetFollow(item.mode)
            is ControlItem.Arrange -> {
                close()
                ControlCenterAction.Arrange(item.kind)
            }
            ControlItem.Recentre -> {
                close()
                ControlCenterAction.Recentre
            }
            // 0.5.99: the card closes, so it is not in the recording.
            ControlItem.Record -> {
                close()
                ControlCenterAction.ToggleRecord
            }
            ControlItem.Keyboard -> {
                close()
                ControlCenterAction.ToggleKeyboard
            }
            ControlItem.Close -> {
                close()
                ControlCenterAction.Closed
            }
            ControlItem.SpatialMouse -> ControlCenterAction.ToggleSpatialMouse
            ControlItem.Hands -> ControlCenterAction.ToggleHands
            ControlItem.CursorFollowsHead -> ControlCenterAction.ToggleCursorFollowsHead
            ControlItem.Snap -> ControlCenterAction.ToggleSnap
            ControlItem.SpeedDown -> ControlCenterAction.Speed(-ControlCenterLayout.SPEED_STEP)
            ControlItem.SpeedUp -> ControlCenterAction.Speed(ControlCenterLayout.SPEED_STEP)
            is ControlItem.SpeedBar -> {
                val delta = ControlCenterLayout.speedAt(x, layout.speedBar) - item.speed
                if (delta == 0) ControlCenterAction.Nothing else ControlCenterAction.Speed(delta)
            }
            is ControlItem.Preset -> {
                close()
                ControlCenterAction.OpenPreset(item.index)
            }
            ControlItem.SavePreset -> ControlCenterAction.SavePreset
            ControlItem.Wifi -> turn(ControlPage.WIFI)
            ControlItem.Bluetooth -> turn(ControlPage.BLUETOOTH)
            ControlItem.PageBack -> turn(ControlPage.MAIN)
            ControlItem.Power -> ControlCenterAction.TogglePower(page)
            is ControlItem.NoteOpen -> {
                close()
                ControlCenterAction.OpenNote(item.key)
            }
            is ControlItem.NoteDismiss -> ControlCenterAction.DismissNote(item.key)
            ControlItem.NotesClearAll -> ControlCenterAction.ClearNotes
            ControlItem.NotesGrant -> ControlCenterAction.GrantNotes
            ControlItem.WifiCurrent, is ControlItem.WifiSaved -> ControlCenterAction.Nothing
            is ControlItem.WifiForget -> ControlCenterAction.ForgetWifi(item.id, item.ssid)
            ControlItem.WifiAdd -> {
                close()
                ControlCenterAction.OpenSettings(ControlPage.WIFI)
            }
            is ControlItem.BtDeviceRow, ControlItem.BtPair -> {
                close()
                ControlCenterAction.OpenSettings(ControlPage.BLUETOOTH)
            }
            ControlItem.BtGrant -> ControlCenterAction.GrantBluetooth
        }
    }

    companion object {
        // 0.5.38 (Mike: "looks great but it's too close to me"): 1.8 m, the same 40 deg wide.
        const val DISTANCE_M = 1.8f

        /** 0.5.45: 38 degrees (was 40) of the glasses' 45, on the wider two column card ([ControlCenterLayout]). */
        const val WIDTH_DEG = 38f

        /** The opening motion: a fade and a rise from [OPEN_SCALE] over this long, ease out. */
        const val OPEN_MS = 320L
        const val OPEN_SCALE = 0.92f

        /** Unreleased (panel redesign): it opens from this share of its distance further away, and comes forward. */
        const val OPEN_DEPTH = 0.10f

        /** A page's turn: the new page settles from slightly smaller over this long. */
        const val TURN_MS = 220L
    }
}
