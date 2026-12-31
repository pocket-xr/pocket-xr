package com.hayeco.flipspaces.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.hands.HandCamera
import com.hayeco.flipspaces.core.hands.HandProviderKind
import com.hayeco.flipspaces.core.hands.ProviderStatus
import com.hayeco.flipspaces.hands.GlassesCameraProvider

/** Everything the setup screen shows, gathered by HandsActivity. */
data class HandsSetup(
    val statuses: Map<HandProviderKind, ProviderStatus>,
    val active: HandProviderKind,
    /** 1.1.0: the Pocket XR add-on, which holds the pointer service, is installed. */
    val addonInstalled: Boolean = true,
    val serviceEnabled: Boolean,
    val serviceConnected: Boolean,
    val glassesDisplayId: Int?,
    val problem: String?,
    val usbDevice: String?,
    val usbAllowed: Boolean,
    val cameraAllowed: Boolean,
    val modelReady: Boolean,
    val downloading: Boolean,
    val report: String?,
    val stats: String?,
    val preview: GlassesCameraProvider.Preview?,
    val mirror: Boolean,
    val message: String?,
    /** 0.5.0: hands start by themselves with the glasses. */
    val autoStart: Boolean = false,
    /** 0.5.1: aim with 0.5.0's shoulder ray, an option; off is the camera ray through the stable pinch point (0.5.2). */
    val shoulderRay: Boolean = false,
    /** 12 December 2026: point and push to touch ([com.hayeco.flipspaces.hands.HandsPrefs.fingerTouch]). */
    val fingerTouch: Boolean = false,
    /** Unreleased: the Luma Ultra's side cameras can be chosen (the Glasses Bridge offers them), and the camera chosen. */
    val sideCameras: Boolean = false,
    val camera: HandCamera = HandCamera.NORMAL,
    /** Unreleased: hands are read from [camera], a side camera, so the normal camera and its USB access do not matter. */
    val sideInUse: Boolean = false,
    /** 0.5.4: track two hands (slower) instead of one. */
    val twoHands: Boolean = false,
    /** 0.5.0: show the one time "Always open Pocket XR" hint. */
    val usbHint: Boolean = false,
    /** 0.5.1: RECORD_AUDIO is granted, so Android offers "Always" on the plug-in prompt. */
    val micAllowed: Boolean = false,
    /** 0.5.1: what the plug-in prompt hint says now (core UsbAsk.hint). */
    val usbHintText: String = "",
)

@Composable
fun HandsScreen(
    setup: HandsSetup,
    onMessageShown: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    /** 1.1.0: opens where to get the Pocket XR add-on. */
    onGetAddon: () -> Unit = {},
    onAskCamera: () -> Unit,
    onAskUsb: () -> Unit,
    onDownloadModel: () -> Unit,
    onReadFormats: () -> Unit,
    onStartHands: () -> Unit,
    onStopHands: () -> Unit,
    onRefresh: () -> Unit,
    onAutoStartChange: (Boolean) -> Unit = {},
    onShoulderRayChange: (Boolean) -> Unit = {},
    onFingerTouchChange: (Boolean) -> Unit = {},
    onCameraChange: (HandCamera) -> Unit = {},
    onAllowMic: () -> Unit = {},
    onUsbHintDone: () -> Unit = {},
    onResetAll: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(setup.message) {
        setup.message?.let {
            snackbar.showSnackbar(it)
            onMessageShown()
        }
    }
    SettingsPage(stringResource(R.string.hands_title), snackbar) {
        // 0.5.1: first, so its reason is on screen when Android asks for the microphone.
        if (!setup.micAllowed) item { UsbHintCard(setup, onAllowMic, onUsbHintDone) }
        item { PointerServiceCard(setup, onOpenAccessibility, onOpenAppInfo, onGetAddon) }
        // 0.5.101 (Mike's settings audit): the providers list, camera formats and the shoulder ray are under Developer;
        // the mirror and Track two hands switches are gone (the glasses' camera faces out, and two hands have been
        // always on since 0.5.37); the trackpad card went to the trackpad's own Menu; the gestures are the Space's.
        item { GlassesCameraCard(setup, onAskCamera, onAskUsb, onDownloadModel, onStartHands, onStopHands) }
        if (setup.usbHint && setup.micAllowed) item { UsbHintCard(setup, onAllowMic, onUsbHintDone) }
        item {
            Group(stringResource(R.string.hands_with_glasses), stringResource(R.string.hands_cursor_note)) {
                // 0.5.0: hands that start by themselves.
                row { ToggleRow(R.drawable.ic_set_glasses, stringResource(R.string.hands_start_with_glasses), stringResource(R.string.hands_auto_note), setup.autoStart, onChange = onAutoStartChange) }
                // 12 December 2026: touch the windows with a pointing finger (Mike, after Android XR on the Aura's puck).
                row { ToggleRow(R.drawable.ic_gesture_on, stringResource(R.string.hands_finger_touch), stringResource(R.string.hands_finger_touch_note), setup.fingerTouch, onChange = onFingerTouchChange) }
            }
        }
        // Unreleased: only for a Luma Ultra with a Glasses Bridge that has them; nobody else sees the choice.
        if (setup.sideCameras) item {
            Group(stringResource(R.string.hands_which_camera), stringResource(R.string.hands_which_camera_note)) {
                for ((camera, title) in CAMERAS) row { ChoiceRow(null, stringResource(title), null, setup.camera == camera) { onCameraChange(camera) } }
            }
        }
        item { GesturesCard() }
        item { HandsDeveloperCard(setup, onRefresh, onReadFormats, onShoulderRayChange) }
        item { ResetButton(stringResource(R.string.hands_title), stringResource(R.string.hands_reset_text), onResetAll) }
    }
}

/**
 * The plug-in prompt, the only USB grant Android keeps across unplugs. 0.5.1: Android shows its
 * "Always" box only once Pocket XR has the microphone permission (the glasses have a
 * microphone), so the card asks for that first, then says to tick Always on the single prompt.
 */
@Composable
private fun UsbHintCard(setup: HandsSetup, onAllowMic: () -> Unit, onDone: () -> Unit) {
    GlassCard(Surface.ASKS) {
        CardText(
            stringResource(if (setup.micAllowed) R.string.hands_tick_always else R.string.hands_remember_glasses),
            if (setup.micAllowed) null else stringResource(R.string.hands_mic_reason),
        )
        if (setup.usbHintText.isNotEmpty()) Small(setup.usbHintText)
        if (setup.micAllowed) {
            GlassButton(stringResource(R.string.hands_got_it), Modifier.fillMaxWidth(), onClick = onDone)
        } else {
            LitButton(stringResource(R.string.hands_allow_mic), Modifier.fillMaxWidth(), onClick = onAllowMic)
        }
    }
}

/**
 * The pointer service: its state first. What it is and does is always in full before it is on (Google Play asks for it
 * before Accessibility is opened); once it runs, that folds away.
 */
@Composable
private fun PointerServiceCard(setup: HandsSetup, onOpenAccessibility: () -> Unit, onOpenAppInfo: () -> Unit, onGetAddon: () -> Unit) {
    val ok = setup.serviceConnected
    var more by rememberSaveable { mutableStateOf(false) }
    GlassCard(if (ok) Surface.CARD else Surface.ASKS) {
        CardText(stringResource(R.string.hands_pointer_title))
        StatusLine(
            when {
                !setup.addonInstalled -> stringResource(R.string.hands_addon_missing)
                ok && setup.glassesDisplayId != null -> stringResource(R.string.hands_on_display, setup.glassesDisplayId)
                ok -> stringResource(R.string.hands_on_no_display)
                setup.serviceEnabled -> stringResource(R.string.hands_switched_on)
                else -> stringResource(R.string.hands_off)
            },
            ok,
        )
        setup.problem?.let { Small(stringResource(R.string.hands_last_problem, it)) }
        if (!ok || more) {
            CardText(null, stringResource(R.string.hands_pointer_why))
            Small(stringResource(R.string.hands_pointer_does))
        }
        if (!setup.addonInstalled) {
            LitButton(stringResource(R.string.hands_get_addon), Modifier.fillMaxWidth(), onClick = onGetAddon)
        } else if (ok) {
            ButtonPair {
                GlassButton(stringResource(R.string.hands_open_accessibility), Modifier.weight(1f).fillMaxHeight(), onClick = onOpenAccessibility)
                GlassButton(stringResource(if (more) R.string.hands_hide else R.string.hands_show), Modifier.fillMaxHeight()) { more = !more }
            }
        } else {
            LitButton(stringResource(R.string.hands_open_accessibility), Modifier.fillMaxWidth(), onClick = onOpenAccessibility)
            Small(stringResource(R.string.hands_restricted))
            // 1.6.3: the pointer service's own name: the add-on's, or Pocket XR's in the Play build.
            Mono(
                "adb shell settings put secure enabled_accessibility_services ${com.hayeco.flipspaces.platform.AddonLink.POINTER.flattenToShortString()}\n" +
                    "adb shell settings put secure accessibility_enabled 1",
            )
            GlassButton(stringResource(R.string.hands_addon_app_info), Modifier.fillMaxWidth(), onClick = onOpenAppInfo)
        }
    }
}

@Composable
private fun describe(status: ProviderStatus?): String = when (status) {
    null -> stringResource(R.string.hands_checking)
    is ProviderStatus.Unavailable -> stringResource(R.string.hands_not_available, status.reason)
    is ProviderStatus.NeedsPermission -> stringResource(R.string.hands_needs, status.what)
    ProviderStatus.Ready -> stringResource(R.string.hands_ready)
    is ProviderStatus.Running -> stringResource(R.string.hands_running, status.detail)
    is ProviderStatus.Failed -> stringResource(R.string.hands_failed, status.error)
}

@Composable
private fun GlassesCameraCard(
    setup: HandsSetup,
    onAskCamera: () -> Unit,
    onAskUsb: () -> Unit,
    onDownloadModel: () -> Unit,
    onStartHands: () -> Unit,
    onStopHands: () -> Unit,
) {
    val status = setup.statuses[HandProviderKind.GLASSES_CAMERA]
    val running = status is ProviderStatus.Running
    GlassCard {
        CardText(stringResource(R.string.hands_camera_title), stringResource(R.string.hands_camera_explain))
        StatusLine(describe(status), running || status == ProviderStatus.Ready)
        if (setup.sideInUse) {
            Small(stringResource(R.string.hands_camera_in_use, stringResource(CAMERAS.first { it.first == setup.camera }.second)))
        } else {
            Small(stringResource(R.string.hands_usb_camera, setup.usbDevice ?: stringResource(R.string.hands_not_found)))
        }
        // What is missing, in the order it is needed: the first is the one to tap.
        val missing = buildList {
            if (!setup.cameraAllowed) add(Triple(stringResource(R.string.hands_allow_camera), true, onAskCamera))
            if (!setup.sideInUse && setup.usbDevice != null && !setup.usbAllowed) add(Triple(stringResource(R.string.hands_allow_usb), true, onAskUsb))
            if (!setup.modelReady) add(Triple(stringResource(if (setup.downloading) R.string.hands_downloading else R.string.hands_download_model), !setup.downloading, onDownloadModel))
        }
        missing.forEachIndexed { i, (words, can, tap) ->
            if (i == 0) LitButton(words, Modifier.fillMaxWidth(), can, tap) else GlassButton(words, Modifier.fillMaxWidth(), can, tap)
        }
        if (running) {
            GlassButton(stringResource(R.string.hands_stop), Modifier.fillMaxWidth(), onClick = onStopHands)
        } else if (status == ProviderStatus.Ready || status is ProviderStatus.Failed) {
            LitButton(stringResource(R.string.hands_start), Modifier.fillMaxWidth(), onClick = onStartHands)
        } else {
            GlassButton(stringResource(R.string.hands_start), Modifier.fillMaxWidth(), enabled = false, onClick = onStartHands)
        }
        setup.stats?.let { Small(it) }
        setup.preview?.let { CameraPreview(it, setup.mirror) }
    }
}

@Composable
private fun CameraPreview(preview: GlassesCameraProvider.Preview, mirror: Boolean) {
    val bitmap = preview.frame
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).aspectRatio(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1))) {
        Image(bitmap.asImageBitmap(), contentDescription = stringResource(R.string.hands_camera_preview), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            val box = GlassesCameraProvider.airBox
            drawRect(
                Color(0x8800E5FF),
                topLeft = Offset(box.left * size.width, box.top * size.height),
                size = androidx.compose.ui.geometry.Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height),
                style = androidx.compose.ui.graphics.drawscope.Stroke(2f),
            )
            preview.hand?.landmarks?.forEach { p ->
                drawCircle(Color(0xFF5ADCFF), radius = 5f, center = Offset(p.x * size.width, p.y * size.height))
            }
        }
        if (mirror) Text(stringResource(R.string.hands_mirrored), Modifier.align(Alignment.BottomStart).padding(4.dp), style = MaterialTheme.typography.labelSmall)
    }
}

/** 0.5.101: the Space's hand gestures (the DeX era's dock and title bars are gone): the hand's move, then what it does. */
@Composable
private fun GesturesCard() {
    Group(stringResource(R.string.hands_gestures)) {
        for (gesture in GESTURES) row {
            val (move, does) = LabelWords.split(stringResource(gesture))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(move, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(does.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Color(com.hayeco.flipspaces.core.Look.INK_2))
            }
        }
    }
}

private val CAMERAS = listOf(
    HandCamera.NORMAL to R.string.hands_camera_normal,
    HandCamera.LEFT to R.string.hands_camera_left,
    HandCamera.RIGHT to R.string.hands_camera_right,
)

internal val GESTURES = listOf(
    R.string.hands_gesture_point,
    R.string.hands_gesture_click,
    R.string.hands_gesture_move,
    R.string.hands_gesture_resize,
    R.string.hands_gesture_scroll,
    R.string.hands_gesture_menu,
    R.string.hands_gesture_all,
)

/** 0.5.101: what developers check, closed until opened: the input providers, the camera's formats, the shoulder ray. */
@Composable
private fun HandsDeveloperCard(setup: HandsSetup, onRefresh: () -> Unit, onReadFormats: () -> Unit, onShoulderRayChange: (Boolean) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OpenerCard(R.drawable.ic_settings_sliders, stringResource(R.string.hands_developer), open, { open = !open }) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(stringResource(R.string.hands_driven_by, setup.active.label), true)
            HandProviderKind.entries.forEach { kind ->
                Column {
                    Text(kind.label, style = MaterialTheme.typography.bodyLarge)
                    Small(describe(setup.statuses[kind]))
                }
            }
            GlassButton(stringResource(R.string.hands_check_again), Modifier.fillMaxWidth(), onClick = onRefresh)
            if (setup.usbDevice != null && setup.usbAllowed) GlassButton(stringResource(R.string.hands_read_formats), Modifier.fillMaxWidth(), onClick = onReadFormats)
            setup.report?.let {
                Small(stringResource(R.string.hands_camera_offers))
                Mono(it)
            }
        }
        ToggleRow(null, stringResource(R.string.hands_shoulder_ray), null, setup.shoulderRay, onChange = onShoulderRayChange)
    }
}
