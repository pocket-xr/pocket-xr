package com.hayeco.flipspaces.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.spatial.ModeChoice
import com.hayeco.flipspaces.core.spatial.SpatialMode
import com.hayeco.flipspaces.spatial.PanelHost
import com.hayeco.flipspaces.spatial.SpaceSnapshot
import kotlin.math.roundToInt

data class SpaceSettings(
    /** 0.5.26: the glasses' screen size in 2D and in their 3D mode (their Display size, 0.8 to 1.3), the projection's. */
    val screen2d: Float,
    val screen3d: Float,
    val handsSteer: Boolean,
    /** 0.5.9: side by side 3D when the glasses send 3840 x 1080, the eyes [ipdMm] apart. */
    val stereo: Boolean = true,
    val ipdMm: Float = 63f,
    /** 0.5.9, experimental: the glasses as a plain display with DeX off while the Space runs. */
    val plainDisplay: Boolean = false,
    /** 1.2.2: the focused window's glow, 0 (off) to 100 % (the look it always had). */
    val windowGlow: Int = com.hayeco.flipspaces.core.spatial.WindowGlow.DEFAULT_PERCENT,
    /** 1.2.2: the focused window's glow colour, opaque ARGB, the accent blue unless changed. */
    val windowGlowColor: Int = com.hayeco.flipspaces.core.spatial.WindowGlow.DEFAULT_COLOR,
    /** Readability: every window's text 4/3 the size ([com.hayeco.flipspaces.core.spatial.Readability]), off by default. */
    val readability: Boolean = false,
    /** AI 3D, experimental ([com.hayeco.flipspaces.core.spatial.Ai3d]), shown only in builds that carry its model. */
    val ai3d: Boolean = false,
    val ai3dStrength: Int = com.hayeco.flipspaces.core.spatial.Ai3d.DEFAULT_STRENGTH,
    val ai3dProcessor: Boolean = true,
    /** Protected video in a window, experimental ([com.hayeco.flipspaces.spatial.MirrorWindow]), shown only where the phone can. */
    val protectedWindows: Boolean = false,
    // 1.6.75: the wallpaper left these settings for a screen of its own (WallpaperActivity), so a change there is never
    // written back over by this screen's older copy.
)

@Composable
fun SpatialScreen(
    choice: ModeChoice,
    shizuku: ShizukuStatus,
    host: PanelHost.State,
    space: SpaceSnapshot,
    glassesName: String?,
    settings: SpaceSettings,
    message: String?,
    onMessageShown: () -> Unit,
    onOpenSpace: () -> Unit,
    onToggleLauncher: () -> Unit,
    onRemove: (Int) -> Unit,
    onRecentre: () -> Unit,
    onClear: () -> Unit,
    onSettings: (SpaceSettings) -> Unit,
    onReset: () -> Unit,
    onAllowShizuku: () -> Unit,
    onGetShizuku: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    SettingsPage(stringResource(R.string.home_spatial_windows), snackbar) {
        item { ModeCard(choice, glassesName, space, onOpenSpace, onToggleLauncher, onRecentre) }
        if (shizuku != ShizukuStatus.READY) item { ShizukuCard(shizuku, onAllowShizuku, onGetShizuku) }
        if (host is PanelHost.State.Failed) item { ProblemCard(stringResource(R.string.home_panel_service), host.error) }
        space.problem?.let { item { ProblemCard(stringResource(R.string.home_last_problem), it) } }
        if (space.panels.isNotEmpty()) item {
            Group(stringResource(R.string.home_panels_count, space.panels.size, com.hayeco.flipspaces.core.spatial.PanelLimits.maxPanels), space.perf?.let { "Perf: $it" }) {
                space.panels.forEach { p ->
                    row {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(p.label, style = MaterialTheme.typography.bodyLarge)
                                Small(p.status)
                            }
                            GlassButton(stringResource(R.string.home_close)) { onRemove(p.id) }
                        }
                    }
                }
                row { GlassButton(stringResource(R.string.home_close_all_panels), Modifier.fillMaxWidth().padding(12.dp), onClick = onClear) }
            }
        }
        settingsGroups(settings, onSettings)
        // 0.5.101 (Mike's settings audit): the app list is gone from here (the launcher on the glasses and Advanced on
        // the main screen open apps); the plain display test is under Developer; and a reset to the defaults.
        item { DeveloperCard(settings, onSettings) }
        item { ResetButton(stringResource(R.string.home_spatial_windows), stringResource(R.string.home_spatial_reset_what), onReset) }
    }
}

/** Whether the Space can run and how, in a picture and in words, with the one button that opens it. */
@Composable
private fun ModeCard(
    choice: ModeChoice,
    glassesName: String?,
    space: SpaceSnapshot,
    onOpenSpace: () -> Unit,
    onToggleLauncher: () -> Unit,
    onRecentre: () -> Unit,
) {
    val (mode, meaning) = LabelWords.split(choice.mode.label)
    val canOpen = glassesName != null && choice.mode != SpatialMode.FLAT
    GlassCard {
        GlassesArt(canOpen)
        Text(mode, style = MaterialTheme.typography.titleLarge)
        CardText(null, meaning)
        StatusLine(glassesName ?: stringResource(R.string.home_glasses_not_connected), glassesName != null)
        choice.reasons.forEach { Small(it) }
        LitButton(stringResource(if (space.running) R.string.home_show_space else R.string.home_open_space), Modifier.fillMaxWidth().padding(top = 4.dp), enabled = canOpen, onClick = onOpenSpace)
        ButtonPair {
            GlassButton(stringResource(R.string.home_recentre), Modifier.weight(1f).fillMaxHeight(), onClick = onRecentre)
            if (space.running) {
                GlassButton(stringResource(if (space.launcherOpen) R.string.home_close_launcher else R.string.home_open_launcher), Modifier.weight(1f).fillMaxHeight(), onClick = onToggleLauncher)
            }
        }
    }
    // Unreleased (built-in helper, stage 2): names the helper, not Shizuku, while it is the backend.
    Note(stringResource(if (com.hayeco.flipspaces.platform.ShellAccess.builtIn()) R.string.home_secure_note_helper else R.string.home_secure_note))
}

@Composable
private fun ShizukuCard(status: ShizukuStatus, onAllow: () -> Unit, onGet: () -> Unit) {
    // Unreleased (built-in helper, stage 2): with Pocket XR's own helper there is nothing to install, so a short helper
    // card with one button replaces the six Shizuku steps. [status] is the helper's, read as a ShizukuStatus.
    if (com.hayeco.flipspaces.platform.ShellAccess.builtIn()) {
        HelperCard(status)
        return
    }
    GlassCard(Surface.ASKS) {
        CardText(stringResource(R.string.home_shizuku_setup_title), stringResource(R.string.home_shizuku_why))
        StatusLine(status.label, false)
        listOf(
            R.string.home_shizuku_step1, R.string.home_shizuku_step2, R.string.home_shizuku_step3, R.string.home_shizuku_step4,
            R.string.home_shizuku_step5, R.string.home_shizuku_step6, R.string.home_shizuku_after_reboot,
        ).forEach { Small(stringResource(it)) }
        if (status == ShizukuStatus.NOT_INSTALLED) LitButton(stringResource(R.string.home_get_shizuku), Modifier.fillMaxWidth(), onClick = onGet)
        if (status == ShizukuStatus.NO_PERMISSION) LitButton(stringResource(R.string.home_allow_pocket_xr), Modifier.fillMaxWidth(), onClick = onAllow)
    }
}

/**
 * Unreleased (built-in helper, stage 2): the helper's state and one button. Not set up opens its setup screen; set up
 * but stopped (after a restart) starts it ([HelperFix.start], which opens the setup screen itself if that fails).
 */
@Composable
private fun HelperCard(status: ShizukuStatus) {
    val context = LocalContext.current
    GlassCard(Surface.ASKS) {
        CardText(stringResource(R.string.home_shizuku_setup_title_helper), stringResource(R.string.home_shizuku_why_helper))
        StatusLine(status.label, false)
        if (status == ShizukuStatus.NOT_RUNNING) {
            Small(stringResource(R.string.home_shizuku_after_reboot_helper))
            LitButton(stringResource(R.string.spatial_fix_open_shizuku_helper), Modifier.fillMaxWidth()) { com.hayeco.flipspaces.platform.helper.HelperFix.start(context) }
        } else {
            LitButton(stringResource(R.string.spatial_fix_get_shizuku_helper), Modifier.fillMaxWidth()) { com.hayeco.flipspaces.platform.helper.HelperFix.openSetup(context) }
        }
    }
}

/** 0.5.26: the degrees a 1920 x 1080 picture fills at the glasses' screen size [factor]. */
private fun degreesOf(factor: Float): Pair<Float, Float> =
    com.hayeco.flipspaces.core.spatial.GlassesScreen(factor, 1f, "").degrees()

/** Unreleased (settings redesign): the Space's settings by what they change, rather than one long card. */
private fun LazyListScope.settingsGroups(settings: SpaceSettings, onChange: (SpaceSettings) -> Unit) {
    // 0.5.26: the projection is the glasses' own screen; its size is theirs to set.
    item {
        Group(stringResource(R.string.pc_screen_size), stringResource(R.string.home_screen_size_help)) {
            row { ScreenSizeRow(R.drawable.ic_set_size, R.string.home_screen_size_2d, settings.screen2d) { onChange(settings.copy(screen2d = it)) } }
            row { ScreenSizeRow(R.drawable.ic_set_depth, R.string.home_screen_size_3d, settings.screen3d) { onChange(settings.copy(screen3d = it)) } }
        }
    }
    item {
        val ai3d = com.hayeco.flipspaces.spatial.Ai3dModel.present(LocalContext.current)
        Group(stringResource(R.string.set_text_depth)) {
            // Readability: larger text in every window, for 1080p glasses.
            row { ToggleRow(R.drawable.ic_set_text, stringResource(R.string.home_readability), stringResource(R.string.home_readability_help), settings.readability) { onChange(settings.copy(readability = it)) } }
            // Above the 3D switch, which its help calls "below". Only in builds that carry the model.
            if (ai3d) ai3dRows(settings, onChange)
            if (com.hayeco.flipspaces.spatial.MirrorWindow.SUPPORTED) {
                row { ToggleRow(R.drawable.ic_set_look, stringResource(R.string.home_protected_windows), stringResource(R.string.home_protected_windows_help), settings.protectedWindows) { onChange(settings.copy(protectedWindows = it)) } }
            }
            row { ToggleRow(R.drawable.ic_set_depth, stringResource(R.string.home_stereo), stringResource(R.string.set_stereo_help), settings.stereo) { onChange(settings.copy(stereo = it)) } }
            row {
                SliderRow(
                    R.drawable.ic_set_eyes, stringResource(R.string.set_eye_mm, settings.ipdMm.roundToInt()), null, settings.ipdMm,
                    com.hayeco.flipspaces.core.spatial.StereoLayout.MIN_IPD_MM..com.hayeco.flipspaces.core.spatial.StereoLayout.MAX_IPD_MM,
                ) { onChange(settings.copy(ipdMm = it)) }
            }
        }
    }
    item {
        Group(stringResource(R.string.set_window_glow)) {
            // 1.2.2 (a user: "reduce opacity or intensity of the blue drop shadow around the windows").
            row {
                Column {
                    GlowPreview(settings.windowGlowColor, settings.windowGlow)
                    SliderRow(
                        null, windowGlowLabel(settings.windowGlow, LocalContext.current), stringResource(R.string.home_window_glow_help), settings.windowGlow.toFloat(),
                        com.hayeco.flipspaces.core.spatial.WindowGlow.MIN_PERCENT.toFloat()..com.hayeco.flipspaces.core.spatial.WindowGlow.MAX_PERCENT.toFloat(),
                        WINDOW_GLOW_STEPS,
                    ) { onChange(settings.copy(windowGlow = windowGlowStep(it))) }
                }
            }
            row { GlowColorChoice(settings.windowGlowColor) { onChange(settings.copy(windowGlowColor = it)) } }
        }
    }
    item {
        Group(stringResource(R.string.home_hand_pointer), stringResource(R.string.home_look_and_pinch_help)) {
            row { PointerChoice(R.drawable.ic_set_ray, R.string.home_hand_ray, settings.handsSteer) { onChange(settings.copy(handsSteer = true)) } }
            row { PointerChoice(R.drawable.ic_set_look, R.string.home_look_and_pinch, !settings.handsSteer) { onChange(settings.copy(handsSteer = false)) } }
        }
    }
}

@Composable
private fun ScreenSizeRow(icon: Int, label: Int, size: Float, onSize: (Float) -> Unit) {
    val steps = com.hayeco.flipspaces.core.spatial.GlassesScreen.STEPS
    SliderRow(
        icon, stringResource(label, size * 100, degreesOf(size).first, degreesOf(size).second), null,
        steps.indexOf(com.hayeco.flipspaces.core.spatial.GlassesScreen.nearestStep(size)).toFloat(),
        0f..(steps.size - 1).toFloat(),
        steps.size - 2,
    ) { onSize(steps[it.roundToInt().coerceIn(0, steps.size - 1)]) }
}

@Composable
private fun PointerChoice(icon: Int, label: Int, selected: Boolean, onSelect: () -> Unit) {
    val (name, does) = LabelWords.split(stringResource(label))
    ChoiceRow(icon, name, does, selected, onSelect)
}

/** AI 3D: the switch, and while it is on its strength and which chip runs the model. */
private fun Rows.ai3dRows(settings: SpaceSettings, onChange: (SpaceSettings) -> Unit) {
    val ai = com.hayeco.flipspaces.core.spatial.Ai3d
    row { ToggleRow(R.drawable.ic_set_depth, stringResource(R.string.home_ai_3d), stringResource(R.string.home_ai_3d_help), settings.ai3d) { onChange(settings.copy(ai3d = it)) } }
    if (!settings.ai3d) return
    row {
        SliderRow(
            null, stringResource(R.string.home_ai_3d_strength, settings.ai3dStrength + 1, ai.strengthSteps), null, settings.ai3dStrength.toFloat(),
            0f..(ai.strengthSteps - 1).toFloat(), ai.strengthSteps - 2,
        ) { onChange(settings.copy(ai3dStrength = ai.clampStrength(it.roundToInt()))) }
    }
    row { ChoiceRow(null, stringResource(R.string.home_ai_3d_processor), null, settings.ai3dProcessor) { onChange(settings.copy(ai3dProcessor = true)) } }
    row { ChoiceRow(null, stringResource(R.string.home_ai_3d_graphics), null, !settings.ai3dProcessor) { onChange(settings.copy(ai3dProcessor = false)) } }
}

/** 1.2.2: Window glow's slider stops between off and full, every 10 %. */
internal const val WINDOW_GLOW_STEPS = 9

/** 1.2.2: the slider's position [value] as a Window glow percent, on its 10 % stops. */
internal fun windowGlowStep(value: Float): Int =
    com.hayeco.flipspaces.core.spatial.WindowGlow.clamp((value / 10f).roundToInt() * 10)

/** 1.2.2: Window glow's title at [percent], in the phone's language given a [context] (the English without, for the tests). */
internal fun windowGlowLabel(percent: Int, context: android.content.Context? = null): String =
    if (com.hayeco.flipspaces.core.spatial.WindowGlow.shown(percent)) {
        context?.getString(R.string.home_window_glow_percent, percent) ?: "Window glow: $percent %"
    } else {
        context?.getString(R.string.home_window_glow_off) ?: "Window glow: Off"
    }

/** 1.2.2: Window glow colour's title for [argb], in the phone's language given a [context] (the English without). */
internal fun windowGlowColorLabel(argb: Int, context: android.content.Context? = null): String =
    com.hayeco.flipspaces.core.spatial.WindowGlow.name(argb).let { name ->
        context?.getString(R.string.home_glow_colour, name) ?: "Glow colour: $name"
    }

/**
 * 1.2.2 (Mike: users should be able to change the glow's colour): the preset swatches, the default blue first, and a
 * Custom swatch that opens hue and colour sliders. Each change reaches a running Space at once, like the intensity.
 */
@Composable
private fun GlowColorChoice(argb: Int, onChange: (Int) -> Unit) {
    val glow = com.hayeco.flipspaces.core.spatial.WindowGlow
    var customOpen by rememberSaveable { mutableStateOf(glow.preset(argb) == null) }
    // The hue is kept here too, so taking the colour down to white and back up does not lose it.
    var hue by rememberSaveable { mutableStateOf(glow.hueSaturation(argb).first) }
    var saturation by rememberSaveable { mutableStateOf(glow.hueSaturation(argb).second) }
    val words = LabelWords.of(windowGlowColorLabel(argb, LocalContext.current))
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Row(Modifier.padding(horizontal = 16.dp)) {
            Text(words.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            words.value?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = Color(com.hayeco.flipspaces.core.Look.ACCENT_INK)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            glow.PRESETS.forEach { s ->
                GlowSwatch(s.name, SolidColor(Color(s.argb)), glow.preset(argb) == s) {
                    customOpen = false
                    onChange(s.argb)
                }
            }
            GlowSwatch(stringResource(R.string.home_custom), Brush.sweepGradient(RAINBOW), glow.preset(argb) == null) {
                customOpen = true
                val (h, sat) = glow.hueSaturation(argb)
                if (sat > 0f) hue = h
                saturation = sat
            }
        }
        if (customOpen || glow.preset(argb) == null) {
            SliderRow(null, stringResource(R.string.home_hue), null, hue, 0f..360f) { hue = it; onChange(glow.custom(hue, saturation)) }
            SliderRow(null, stringResource(R.string.home_colour_saturation), null, saturation, 0f..1f) { saturation = it; onChange(glow.custom(hue, saturation)) }
        }
    }
}

private val RAINBOW = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

/** A colour, an equal share of the row; the chosen one is ringed. */
@Composable
private fun RowScope.GlowSwatch(name: String, fill: Brush, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .height(48.dp)
            .wrapContentSize()
            .size(42.dp)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, CircleShape)
            .padding(5.dp)
            .clip(CircleShape)
            .background(fill),
    )
}

/** 0.5.101: tests for developers, closed until opened. */
@Composable
private fun DeveloperCard(settings: SpaceSettings, onChange: (SpaceSettings) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OpenerCard(R.drawable.ic_settings_sliders, stringResource(R.string.home_developer), open, { open = !open }) {
        ToggleRow(
            null,
            stringResource(R.string.home_plain_display),
            // Unreleased (built-in helper, stage 2): names the helper, not Shizuku, while it is the backend.
            stringResource(if (com.hayeco.flipspaces.platform.ShellAccess.builtIn()) R.string.home_plain_display_help_helper else R.string.home_plain_display_help),
            settings.plainDisplay,
        ) { onChange(settings.copy(plainDisplay = it)) }
    }
}
