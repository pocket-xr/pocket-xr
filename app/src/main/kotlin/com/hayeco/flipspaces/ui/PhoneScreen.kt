package com.hayeco.flipspaces.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.ContentMode
import com.hayeco.flipspaces.core.GlassesState
import com.hayeco.flipspaces.core.HostingAssessment
import com.hayeco.flipspaces.core.HostingAssessor
import com.hayeco.flipspaces.core.SettingsTarget
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.spatial.FlatBanner
import com.hayeco.flipspaces.core.spatial.FlatFix
import kotlin.math.roundToInt

/*
 * 0.5.87 (Pocket XR; Mike: "do those now", the phone's settings screens of the redesign): the app's home on the phone.
 * Unreleased (Mike, 23 Dec 2026: the list of settings was "terrible organizing"): one card of up to fifteen rows in the
 * order they were added is now short named groups by what you want to change: Your Space, Glasses, Steady mode, Controls,
 * Help and App. At the top, the glasses and the two things done here; what stops the Space from working comes right under
 * it. Everything for debugging stays under Advanced, closed until opened. Built from [SettingsPage] and its rows.
 */
@Composable
fun PhoneScreen(
    glasses: GlassesState,
    hosting: HostingAssessment?,
    settingsTarget: SettingsTarget?,
    apps: List<AppEntry>,
    query: String,
    message: String?,
    banner: FlatBanner?,
    onFix: (FlatFix) -> Unit,
    iconLoader: IconLoader,
    onQueryChange: (String) -> Unit,
    onMessageShown: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenSettings: (SettingsTarget) -> Unit,
    onRetry: () -> Unit,
    onLaunch: (AppEntry) -> Unit,
    onOpenHands: () -> Unit,
    onOpenTrackpad: () -> Unit,
    onOpenTrackpadSettings: () -> Unit,
    onOpenSpatial: () -> Unit,
    onOpenHeadTracking: () -> Unit,
    onGlassesReport: () -> Unit,
    onSendLogs: () -> Unit = {},
    onSaveLogs: () -> Unit = {},
    onGlassesCheck: () -> Unit = {},
    onOpenTour: () -> Unit = {},
    onOpenWhatsNew: () -> Unit = {},
    onOpenPcScreens: () -> Unit = {},
    onOpenWallpaper: () -> Unit = {},
    /** The Space is drawn on these mirrored glasses from the phone ([com.hayeco.flipspaces.core.spatial.PresentedSpace]). */
    presents: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // 1.6.41: the keyboard closed with Back lets go of the app search too, so its cursor does not stay.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val keyboardShown = WindowInsets.isImeVisible
    var keyboardWasShown by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardShown) {
        if (keyboardWasShown && !keyboardShown) focusManager.clearFocus()
        keyboardWasShown = keyboardShown
    }
    // 0.5.97: the in-app update check ([com.hayeco.flipspaces.UpdateChecker]).
    val context = androidx.compose.ui.platform.LocalContext.current
    // 1.1.15: the banner, unless put off with Later until the next version.
    val update by com.hayeco.flipspaces.UpdateChecker.banner.collectAsState()
    var checkUpdates by remember { mutableStateOf(com.hayeco.flipspaces.UpdateChecker.enabled(context)) }
    val updateStatus by com.hayeco.flipspaces.UpdateChecker.status.collectAsState()
    // 1.1.14 (a tester asked for a way to turn head tracking on and off): saved, applied at once.
    var headTracking by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).headTracking) }
    var recentreFollowsTilt by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).recentreFollowsTilt) }
    // 1.4.0: Steady mode in 6DoF, shown for the glasses that can hold it: the Aura, and 1.4.1 the One series with the
    // XREAL Eye on, where the user turns 6DoF on in the glasses' menu.
    var steadySixDof by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).steadySixDof) }
    val glassesModel = remember { com.hayeco.flipspaces.spatial.SpaceStore(context).model }
    // 6doftest6: shown on every One series, as the Eye is on USB only once hand tracking powers it. Until an Eye is known the
    // switch reads off and says what it needs; turning it on is the user saying they have one.
    var eyeKnown by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).eyeKnown(com.hayeco.flipspaces.spatial.GlassesUsbList.read(context))) }
    val oneSeries = com.hayeco.flipspaces.core.spatial.XrealEye.oneFamily(glassesModel)
    val sixDofGlasses = oneSeries || com.hayeco.flipspaces.core.spatial.SteadyMode.sixDofOn(glassesModel)
    val sixDofShownOn = steadySixDof && (eyeKnown || !oneSeries)
    // 1.6.70: whether to show [DesktopModeOffCard] this visit (it stays once shown, to say what came of turning off).
    val desktopModeCard = remember {
        !com.hayeco.flipspaces.platform.WindowingProbe.dexInstalled(context) && com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)
    }
    // Steady mode's Screen gap (a user on Windows asked for it), for the glasses that get Steady mode.
    val steadyGlasses = com.hayeco.flipspaces.core.spatial.SteadyMode.offeredOn(glassesModel)
    var steadyGap by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).steadyScreenGap) }
    // 1.6.20: how many windows the Space holds.
    var maxWindows by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).maxWindows) }
    // Unreleased (built-in helper, stage 2): the helper is the default backend, so its setup is a row here with its state,
    // read again each time this screen comes back (from the setup screen, or after a restart stopped the helper).
    val helperStatus by com.hayeco.flipspaces.platform.helper.BuiltInShell.statusFlow.collectAsState()
    var usingHelper by remember { mutableStateOf(com.hayeco.flipspaces.platform.ShellAccess.builtIn(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        com.hayeco.flipspaces.platform.helper.BuiltInShell.refresh(context)
        usingHelper = com.hayeco.flipspaces.platform.ShellAccess.builtIn(context)
        onPauseOrDispose { }
    }
    // The wallpaper chosen, beside its row; read again on return from its screen.
    var wallpaper by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).wallpaper.scene) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        wallpaper = com.hayeco.flipspaces.spatial.SpaceStore(context).wallpaper.scene
        onPauseOrDispose { }
    }
    val helperMissing = usingHelper && (helperStatus == HelperStatus.STOPPED || helperStatus == HelperStatus.NOT_PAIRED)
    fun openHelper() = context.startActivity(android.content.Intent(context, com.hayeco.flipspaces.platform.helper.ShellHelperActivity::class.java))
    SettingsPage(title = null, snackbar = snackbar) {
        item { Header() }
        // 1.1.15: a newer version first on the screen, with Update and Later.
        update?.let { u ->
            item {
                GlassCard(Surface.ASKS) {
                    CardText(
                        com.hayeco.flipspaces.core.UpdateCheck.bannerLine(u.version),
                        u.notes.lineSequence().map { it.trim().trimStart('#', '*', '-').trim() }.firstOrNull { it.isNotEmpty() },
                    )
                    ButtonPair {
                        LitButton(stringResource(R.string.home_update), Modifier.weight(1f).fillMaxHeight()) { com.hayeco.flipspaces.UpdateChecker.open(context, u) }
                        GlassButton(stringResource(R.string.home_later), Modifier.weight(1f).fillMaxHeight()) { com.hayeco.flipspaces.UpdateChecker.later(context) }
                    }
                }
            }
        }
        item { GlassesCard(glasses, hosting, presents, onOpenTrackpad, onOpenHome) }
        // What stops the Space from working, right under the glasses.
        banner?.let { b -> item { FlatBannerCard(b, onFix) } }
        // Unreleased (a vivo V2562, 23 Dec 2026: Turn on pressed three times for settings the phone refuses): not where
        // the Space is presented on the mirrored glasses, which needs none of them.
        if (hosting?.mode == ContentMode.MIRROR && !presents) {
            item { MirrorCard(hosting, settingsTarget, onOpenSettings, onRetry) }
        }
        if (helperMissing && banner == null) item {
            GlassCard(Surface.ASKS) {
                CardText(stringResource(R.string.home_shell_helper), stringResource(R.string.set_helper_needed))
                StatusLine(stringResource(helperState(helperStatus)), false)
                LitButton(
                    stringResource(if (helperStatus == HelperStatus.STOPPED) R.string.spatial_fix_open_shizuku_helper else R.string.spatial_fix_get_shizuku_helper),
                    Modifier.fillMaxWidth(),
                ) { if (helperStatus == HelperStatus.STOPPED) com.hayeco.flipspaces.platform.helper.HelperFix.start(context) else openHelper() }
            }
        }
        // 1.6.70 (an XREAL 1S on a Beam Pro lost the Beam Pro's own casting after Turn on with Shizuku): while desktop
        // mode on external displays is on, a phone without DeX says so here, with a way to turn it off.
        if (desktopModeCard) item { DesktopModeOffCard(context) }

        item {
            Group(stringResource(R.string.set_space)) {
                // 1.6.75 (Mike: wallpapers far easier to find): the first setting there is.
                row { NavRow(R.drawable.ic_wallpaper, stringResource(R.string.wallpaper_title), stringResource(R.string.find_wallpaper_intro), stringResource(sceneName(wallpaper)), onOpenWallpaper) }
                row { NavRow(R.drawable.ic_set_windows, stringResource(R.string.home_spatial_windows), stringResource(R.string.set_spatial_detail), onClick = onOpenSpatial) }
                // Unreleased (Woodboah): PC screens without glasses, and on an Android XR device its home.
                row { NavRow(R.drawable.ic_set_monitor, stringResource(R.string.home_pc_screens), stringResource(R.string.home_pc_screens_detail), onClick = onOpenPcScreens) }
                // 1.6.20 (a Reddit user with an S26 Ultra asked for more than three PC screens): 6 to 12 windows.
                row {
                    SliderRow(
                        R.drawable.ic_set_count,
                        stringResource(R.string.home_max_windows, maxWindows),
                        stringResource(R.string.home_max_windows_detail),
                        maxWindows.toFloat(),
                        com.hayeco.flipspaces.core.spatial.PanelLimits.MAX_PANELS.toFloat()..com.hayeco.flipspaces.core.spatial.PanelLimits.MOST_PANELS.toFloat(),
                        com.hayeco.flipspaces.core.spatial.PanelLimits.MOST_PANELS - com.hayeco.flipspaces.core.spatial.PanelLimits.MAX_PANELS - 1,
                    ) {
                        val n = kotlin.math.round(it).toInt()
                        if (n != maxWindows) {
                            maxWindows = n
                            com.hayeco.flipspaces.spatial.SpaceStore(context).maxWindows = n
                            com.hayeco.flipspaces.core.spatial.PanelLimits.maxPanels = n
                            com.hayeco.flipspaces.spatial.SpaceSession.send(com.hayeco.flipspaces.spatial.SpaceCommand.SettingsChanged)
                        }
                    }
                }
            }
        }
        item {
            Group(stringResource(R.string.pad_glasses)) {
                // 1.1.16 (issue 12): the settings these glasses need and the head turn check, at any time.
                row { NavRow(R.drawable.ic_set_glasses, stringResource(R.string.home_glasses_setup_check), stringResource(R.string.home_glasses_setup_check_detail), onClick = onGlassesCheck) }
                row {
                    ToggleRow(
                        R.drawable.ic_set_head,
                        stringResource(R.string.home_head_tracking),
                        LabelWords.withoutState(stringResource(if (headTracking) R.string.home_head_tracking_on else R.string.home_head_tracking_off)),
                        headTracking,
                    ) {
                        headTracking = it
                        com.hayeco.flipspaces.spatial.HeadTracker.setEnabled(context, it)
                    }
                }
                // 1.2.13 (Discussion #81): a recenter lying back or looking down puts the windows where you look.
                row {
                    ToggleRow(
                        R.drawable.ic_set_tilt,
                        stringResource(R.string.home_recenter_tilt),
                        LabelWords.withoutState(stringResource(if (recentreFollowsTilt) R.string.home_recenter_tilt_on else R.string.home_recenter_tilt_off)),
                        recentreFollowsTilt,
                    ) {
                        recentreFollowsTilt = it
                        com.hayeco.flipspaces.spatial.HeadTracker.setRecentreFollowsTilt(context, it)
                    }
                }
            }
        }
        if (sixDofGlasses || steadyGlasses) item {
            Group(stringResource(R.string.pad_steady_mode)) {
                // 1.4.0 (docs/6DOF-PLAN.md): the Aura's Spatial Anchor holds the Steady mode screen in 6DoF.
                if (sixDofGlasses) row {
                    ToggleRow(
                        R.drawable.ic_set_anchor,
                        stringResource(R.string.home_steady_6dof),
                        LabelWords.withoutState(
                            when {
                                !sixDofShownOn && oneSeries -> stringResource(R.string.home_steady_6dof_needs_eye)
                                !sixDofShownOn -> stringResource(R.string.home_steady_6dof_off)
                                else -> stringResource(R.string.home_steady_6dof_on)
                            },
                        ),
                        sixDofShownOn,
                    ) {
                        steadySixDof = it
                        if (it && oneSeries) {
                            com.hayeco.flipspaces.spatial.SpaceStore(context).eyeSaidByUser()
                            eyeKnown = true
                        }
                        com.hayeco.flipspaces.spatial.SpaceStore(context).steadySixDof = it
                    }
                }
                // The gap between the windows Steady mode lines up; a running Space arranges them again at once.
                if (steadyGlasses) row {
                    SliderRow(
                        R.drawable.ic_set_gap,
                        stringResource(R.string.home_steady_screen_gap),
                        stringResource(R.string.home_steady_screen_gap_detail),
                        steadyGap,
                        com.hayeco.flipspaces.core.spatial.SteadyArrange.MIN_GAP..com.hayeco.flipspaces.core.spatial.SteadyArrange.MAX_GAP,
                        STEADY_GAP_STEPS,
                    ) {
                        val gap = steadyGapStep(it)
                        if (gap != steadyGap) {
                            steadyGap = gap
                            com.hayeco.flipspaces.spatial.SpaceStore(context).steadyScreenGap = gap
                            com.hayeco.flipspaces.spatial.SpaceSession.send(com.hayeco.flipspaces.spatial.SpaceCommand.SettingsChanged)
                        }
                    }
                }
            }
        }
        item {
            Group(stringResource(R.string.set_controls)) {
                // 0.5.101: Trackpad opens the trackpad's own Menu, where its settings are.
                row { NavRow(R.drawable.ic_touchpad_portrait, stringResource(R.string.home_trackpad), stringResource(R.string.home_trackpad_detail), onClick = onOpenTrackpadSettings) }
                row { NavRow(R.drawable.ic_gesture_on, stringResource(R.string.home_hands), stringResource(R.string.home_hands_detail), onClick = onOpenHands) }
            }
        }
        item {
            Group(stringResource(R.string.set_help)) {
                row { NavRow(R.drawable.ic_set_tour, stringResource(R.string.tour_row), stringResource(R.string.tour_row_detail), onClick = onOpenTour) }
                row { NavRow(R.drawable.ic_whats_new, stringResource(R.string.whats_new_row), stringResource(R.string.whats_new_row_detail), onClick = onOpenWhatsNew) }
                // 1.1.14: the logs to Mike by email, the one line saying what goes.
                row { NavRow(R.drawable.ic_set_send, com.hayeco.flipspaces.core.LogBundle.BUTTON, com.hayeco.flipspaces.core.LogBundle.WHAT_IS_SENT, onClick = onSendLogs) }
                row { NavRow(R.drawable.ic_set_report, stringResource(R.string.set_save_logs), onClick = onSaveLogs) }
            }
        }
        item {
            val offered = com.hayeco.flipspaces.UpdateChecker.offered(context)
            // 1.6.50 (Crr66: "in the app I can't see a version number"): a copy whose updates come from its store says its
            // version too, under the card; 1.1.11: without the update switch.
            Group(
                stringResource(R.string.set_app),
                if (offered) null else stringResource(R.string.home_version_line, com.hayeco.flipspaces.UpdateChecker.installed, "").trim(),
            ) {
                row {
                    NavRow(
                        R.drawable.ic_set_helper,
                        stringResource(R.string.home_shell_helper),
                        stringResource(if (!usingHelper) R.string.home_shell_helper_shizuku else helperState(helperStatus)),
                    ) { openHelper() }
                }
                if (offered) row {
                    Column {
                        ToggleRow(
                            R.drawable.ic_set_update,
                            stringResource(R.string.home_check_for_updates),
                            stringResource(R.string.home_version_line, com.hayeco.flipspaces.UpdateChecker.installed, updateLine(context, checkUpdates, updateStatus)),
                            checkUpdates,
                        ) {
                            checkUpdates = it
                            com.hayeco.flipspaces.UpdateChecker.setEnabled(context, it)
                        }
                        if (checkUpdates && updateStatus?.result != com.hayeco.flipspaces.UpdateChecker.Result.CHECKING) {
                            GlassButton(stringResource(R.string.home_check_now), Modifier.padding(start = 68.dp, end = 16.dp, bottom = 14.dp)) {
                                com.hayeco.flipspaces.UpdateChecker.checkIfDue(context, force = true)
                            }
                        }
                    }
                }
            }
        }
        item {
            OpenerCard(R.drawable.ic_settings_sliders, stringResource(R.string.home_advanced), advanced, {
                if (advanced) focusManager.clearFocus()
                advanced = !advanced
            }) {
                NavRow(R.drawable.ic_set_pulse, stringResource(R.string.home_head_tracking_diagnostics), stringResource(R.string.home_head_tracking_diagnostics_detail), onClick = onOpenHeadTracking)
                // 0.5.102 (Mike): from the trackpad's Menu to here.
                NavRow(R.drawable.ic_set_report, stringResource(R.string.home_glasses_report), stringResource(R.string.home_glasses_report_detail), onClick = onGlassesReport)
            }
        }
        if (advanced) {
            // 1.6.41 (Crr66: the field read as "Open an app on the glasses", worked as a filter, and kept its cursor
            // blinking until Pocket XR was closed): the section's title above, the field named as a search, and Done,
            // the clear button or hiding Advanced let go of it.
            item {
                Column {
                    GroupTitle(stringResource(R.string.home_open_app_on_glasses))
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        label = { Text(stringResource(R.string.space_launcher_search_apps)) },
                        trailingIcon = if (query.isEmpty()) null else {
                            {
                                IconButton(onClick = { onQueryChange(""); focusManager.clearFocus() }) {
                                    Text("✕", style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                }
            }
            items(apps, key = { it.key }) { app ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onLaunch(app) }.padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app, 40.dp, iconLoader)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        Small(app.packageName)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_launcher), contentDescription = null, modifier = Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Text("Pocket XR", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
    }
}

/** Two buttons side by side, as tall as the taller when a long word wraps. */
@Composable
internal fun ButtonPair(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

private fun helperState(status: HelperStatus): Int = when (status) {
    HelperStatus.RUNNING -> R.string.home_shell_helper_running
    HelperStatus.STARTING -> R.string.home_shell_helper_starting
    HelperStatus.STOPPED -> R.string.home_shell_helper_stopped
    HelperStatus.NOT_PAIRED -> R.string.home_shell_helper_not_set_up
}

/** Screen gap's slider stops between 0 and 0.10, every 0.01. */
internal const val STEADY_GAP_STEPS = 9

/** The slider's position [value] as a Screen gap on its 0.01 stops. */
internal fun steadyGapStep(value: Float): Float =
    com.hayeco.flipspaces.core.spatial.SteadyArrange.clampGap((value * 100f).roundToInt() / 100f)

/** Why the glasses show the flat DeX home instead of the Space, with the one-tap fix. Shared with the glasses home. */
@Composable
fun FlatBannerCard(banner: FlatBanner, onFix: (FlatFix) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(modifier) {
        GlassCard(Surface.ASKS) {
            CardText(banner.title, banner.reason)
            banner.fix?.let { fix -> LitButton(fix.buttonLabel, Modifier.fillMaxWidth().padding(top = 4.dp)) { onFix(fix) } }
        }
    }
}

/** The glasses, in a picture and in words, and the two things done here: the trackpad, and Pocket XR on the glasses. */
@Composable
private fun GlassesCard(glasses: GlassesState, hosting: HostingAssessment?, presents: Boolean, onOpenTrackpad: () -> Unit, onOpenHome: () -> Unit) {
    val connected = glasses is GlassesState.Connected
    val xbxMode by com.hayeco.flipspaces.spatial.XbxStereo.known.collectAsStateWithLifecycle()
    GlassCard {
        GlassesArt(connected)
        when (glasses) {
            is GlassesState.Connected -> {
                Text(glasses.display.name, style = MaterialTheme.typography.titleLarge)
                StatusLine(stringResource(R.string.home_glasses_connected), true)
                // A phone that only mirrors never says more than "not known yet", and the Space is drawn there without it.
                val mode = xbxMode?.let { com.hayeco.flipspaces.core.spatial.AirDisplayMode.label(it) }
                    ?: hosting?.mode?.takeUnless { presents && it == ContentMode.UNKNOWN }?.label
                mode?.let { Small(stringResource(R.string.home_mode_line, it)) }
                Small(glasses.display.summary)
                if (hosting?.dexOwnsDisplay == true) Small(stringResource(R.string.home_dex_owns_display))
            }
            is GlassesState.NotConnected -> {
                Text(stringResource(R.string.home_plug_in_to_begin), style = MaterialTheme.typography.titleLarge)
                CardText(null, stringResource(R.string.home_no_glasses_help))
            }
        }
        // 1.6.80 (a vivo X300 Ultra in Russian: text past the frames' edges): as tall as their words need.
        ButtonPair {
            LitButton(stringResource(R.string.home_open_trackpad), Modifier.weight(1f).fillMaxHeight(), onClick = onOpenTrackpad)
            if (connected) GlassButton(stringResource(R.string.home_show_on_glasses), Modifier.weight(1f).fillMaxHeight(), onClick = onOpenHome)
        }
    }
}

@Composable
private fun MirrorCard(
    hosting: HostingAssessment,
    settingsTarget: SettingsTarget?,
    onOpenSettings: (SettingsTarget) -> Unit,
    onRetry: () -> Unit,
) {
    GlassCard(Surface.ASKS) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val dex = remember { com.hayeco.flipspaces.platform.WindowingProbe.dexInstalled(context) }
        CardText(stringResource(R.string.home_mirroring_title), HostingAssessor.mirrorMessage(dex))
        hosting.lastError?.let {
            Small(stringResource(R.string.home_android_said_label))
            Mono(it)
        }
        settingsTarget?.let { target ->
            Small(target.hint)
            LitButton(target.buttonLabel, Modifier.fillMaxWidth()) { onOpenSettings(target) }
        }
        // 1.5.4: phones without DeX may hide those switches (a vivo V2562 does). Pocket XR can write the same settings
        // itself through Shizuku, as adb would.
        if (!dex) ShizukuDesktopRow(context)
        GlassButton(stringResource(R.string.home_try_again), Modifier.fillMaxWidth(), onClick = onRetry)
    }
}

/** 1.5.4: "Turn on with Shizuku" for the external display settings, and what came of it. */
@Composable
private fun ShizukuDesktopRow(context: android.content.Context) {
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // Unreleased (built-in helper, stage 2): DesktopModeSetter goes through whichever backend is in use, so the words
    // name the Pocket XR helper while it is the one.
    val helper = remember { com.hayeco.flipspaces.platform.ShellAccess.builtIn(context) }
    Small(stringResource(if (helper) R.string.home_desktop_shizuku_note_helper else R.string.home_desktop_shizuku_note))
    // 1.6.70: said before the button, since the settings stay on through restarts.
    Small(stringResource(R.string.home_desktop_shizuku_casting))
    GlassButton(
        stringResource(if (helper) R.string.home_desktop_shizuku_button_helper else R.string.home_desktop_shizuku_button),
        Modifier.fillMaxWidth(),
        enabled = !busy,
        onClick = {
            busy = true
            said = context.getString(R.string.home_desktop_shizuku_working)
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val result = com.hayeco.flipspaces.platform.DesktopModeSetter.turnOn(context.applicationContext)
                val text = when (result) {
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NoShizuku -> context.getString(if (helper) R.string.home_desktop_shizuku_not_running_helper else R.string.home_desktop_shizuku_not_running)
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NeedsPermission -> context.getString(if (helper) R.string.home_desktop_shizuku_permission_helper else R.string.home_desktop_shizuku_permission)
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.AlreadyOn -> context.getString(R.string.home_desktop_shizuku_already)
                    is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.TurnedOn -> context.getString(R.string.home_desktop_shizuku_done)
                    is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.Failed -> context.getString(R.string.home_desktop_shizuku_failed, result.why)
                }
                main.post {
                    said = text
                    busy = false
                }
            }.start()
        },
    )
    said?.let { Small(it) }
}

/**
 * 1.6.70: shown on a phone without DeX while desktop mode on external displays is on (Turn on with Shizuku, Developer
 * options or adb). That mode stays on through restarts and stops the phone's own casting to the glasses, as on a Beam
 * Pro; Turn off puts it and the other two settings back through Shizuku ([com.hayeco.flipspaces.platform.DesktopModeSetter.turnOff]).
 * Stays after turning off, to say what came of it.
 */
@Composable
private fun DesktopModeOffCard(context: android.content.Context) {
    var on by remember { mutableStateOf(com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // Unreleased (built-in helper, stage 2): turning it off goes through the helper while it is in use; say so.
    val helper = remember { com.hayeco.flipspaces.platform.ShellAccess.builtIn(context) }
    GlassCard {
        if (on) {
            CardText(stringResource(R.string.home_desktop_mode_title), stringResource(if (helper) R.string.home_desktop_mode_on_helper else R.string.home_desktop_mode_on))
            GlassButton(
                stringResource(if (helper) R.string.home_desktop_mode_off_button_helper else R.string.home_desktop_mode_off_button),
                Modifier.fillMaxWidth(),
                enabled = !busy,
                onClick = {
                    busy = true
                    said = context.getString(R.string.home_desktop_mode_working)
                    val main = android.os.Handler(android.os.Looper.getMainLooper())
                    Thread {
                        val result = com.hayeco.flipspaces.platform.DesktopModeSetter.turnOff(context.applicationContext)
                        val text = when (result) {
                            com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NoShizuku -> context.getString(if (helper) R.string.home_desktop_shizuku_not_running_helper else R.string.home_desktop_shizuku_not_running)
                            com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NeedsPermission -> context.getString(if (helper) R.string.home_desktop_shizuku_permission_helper else R.string.home_desktop_shizuku_permission)
                            com.hayeco.flipspaces.platform.DesktopModeSetter.Result.AlreadyOn,
                            is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.TurnedOn -> context.getString(R.string.home_desktop_mode_off_done)
                            is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.Failed -> context.getString(R.string.home_desktop_shizuku_failed, result.why)
                        }
                        main.post {
                            said = text
                            busy = false
                            on = com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)
                        }
                    }.start()
                },
            )
        }
        said?.let { Small(it) }
    }
}

/** 0.5.101: the update check's line:what the last check found and when, or that it is off. */
private fun updateLine(context: android.content.Context, on: Boolean, status: com.hayeco.flipspaces.UpdateChecker.Status?): String {
    if (!on) return context.getString(R.string.home_update_off)
    val s = status ?: return context.getString(R.string.home_update_every_12h)
    val now = System.currentTimeMillis()
    val ago = if (now - s.atMs < 60_000L) context.getString(R.string.home_just_now) else android.text.format.DateUtils.getRelativeTimeSpanString(s.atMs, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
    return when (s.result) {
        com.hayeco.flipspaces.UpdateChecker.Result.CHECKING -> context.getString(R.string.home_update_checking)
        com.hayeco.flipspaces.UpdateChecker.Result.UP_TO_DATE -> context.getString(R.string.home_update_up_to_date, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.AVAILABLE -> context.getString(R.string.home_update_available, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.NO_RELEASES -> context.getString(R.string.home_update_no_releases, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.FAILED -> context.getString(R.string.home_update_failed, ago)
    }
}
