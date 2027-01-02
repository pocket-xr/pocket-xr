package com.hayeco.flipspaces.ui.whatsnew

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.whatsnew.WhatsNew
import com.hayeco.flipspaces.ui.tour.Accent
import com.hayeco.flipspaces.ui.tour.EnterEasing
import com.hayeco.flipspaces.ui.tour.ENTER_MS
import com.hayeco.flipspaces.ui.tour.GlassBottom
import com.hayeco.flipspaces.ui.tour.GlassTop
import com.hayeco.flipspaces.ui.tour.Held
import com.hayeco.flipspaces.ui.tour.Ink
import com.hayeco.flipspaces.ui.tour.Ink2
import com.hayeco.flipspaces.ui.tour.Ink3
import com.hayeco.flipspaces.ui.tour.InOutEasing
import com.hayeco.flipspaces.ui.tour.Page
import com.hayeco.flipspaces.ui.tour.Rim
import com.hayeco.flipspaces.ui.tour.RimFocus
import com.hayeco.flipspaces.ui.tour.SineEasing
import com.hayeco.flipspaces.ui.tour.mix
import com.hayeco.flipspaces.ui.tour.rememberSceneSeconds
import com.hayeco.flipspaces.ui.tour.span
import kotlin.math.PI
import kotlin.math.sin

/*
 * Unreleased (Mike, 19 Dec 2026): the What's New screen (docs/WHATS-NEW.md). "Light on glass" like the tour: the page,
 * one accent, smoked glass cards with a hairline rim. A picture of the newest headline at the top, the headline as a
 * big card, then every other change as a row. Everything rises in, one after another, and holds still with Android's
 * "Remove animations" on.
 */

/** The words of one change, looked up from its topic. */
internal class NoteWords(val title: String, val body: String, val tried: String)

@Composable
internal fun words(topic: WhatsNew.Topic): NoteWords {
    val (t, b, r) = when (topic) {
        WhatsNew.Topic.MAC_MICROPHONE -> Triple(R.string.whats_new_mac_microphone_title, R.string.whats_new_mac_microphone_body, R.string.whats_new_mac_microphone_tried)
        WhatsNew.Topic.LUMA_ULTRA_TURN -> Triple(R.string.whats_new_luma_ultra_turn_title, R.string.whats_new_luma_ultra_turn_body, R.string.whats_new_luma_ultra_turn_tried)
        WhatsNew.Topic.WALLPAPER_STILL -> Triple(R.string.whats_new_wallpaper_still_title, R.string.whats_new_wallpaper_still_body, R.string.whats_new_wallpaper_still_tried)
        WhatsNew.Topic.RESIZE_LOCK_OPEN -> Triple(R.string.whats_new_resize_lock_open_title, R.string.whats_new_resize_lock_open_body, R.string.whats_new_resize_lock_open_tried)
        WhatsNew.Topic.SHIZUKU_GONE -> Triple(R.string.whats_new_shizuku_gone_title, R.string.whats_new_shizuku_gone_body, R.string.whats_new_shizuku_gone_tried)
        WhatsNew.Topic.PICTURE_RETURNS -> Triple(R.string.whats_new_picture_returns_title, R.string.whats_new_picture_returns_body, R.string.whats_new_picture_returns_tried)
        WhatsNew.Topic.SNAPDRAGON_CLOSE -> Triple(R.string.whats_new_snapdragon_close_title, R.string.whats_new_snapdragon_close_body, R.string.whats_new_snapdragon_close_tried)
        WhatsNew.Topic.NETFLIX_AURA -> Triple(R.string.whats_new_netflix_aura_title, R.string.whats_new_netflix_aura_body, R.string.whats_new_netflix_aura_tried)
        WhatsNew.Topic.WALLPAPER_SAVED -> Triple(R.string.whats_new_wallpaper_saved_title, R.string.whats_new_wallpaper_saved_body, R.string.whats_new_wallpaper_saved_tried)
        WhatsNew.Topic.LAUNCHER_JUMP -> Triple(R.string.whats_new_launcher_jump_title, R.string.whats_new_launcher_jump_body, R.string.whats_new_launcher_jump_tried)
        WhatsNew.Topic.PLUG_IN_STICK -> Triple(R.string.whats_new_plug_in_stick_title, R.string.whats_new_plug_in_stick_body, R.string.whats_new_plug_in_stick_tried)
        WhatsNew.Topic.STEADY_SOUND -> Triple(R.string.whats_new_steady_sound_title, R.string.whats_new_steady_sound_body, R.string.whats_new_steady_sound_tried)
        WhatsNew.Topic.REPLUG_SHAKE -> Triple(R.string.whats_new_replug_shake_title, R.string.whats_new_replug_shake_body, R.string.whats_new_replug_shake_tried)
        WhatsNew.Topic.SIDE_CAMERAS -> Triple(R.string.whats_new_side_cameras_title, R.string.whats_new_side_cameras_body, R.string.whats_new_side_cameras_tried)
        WhatsNew.Topic.HAND_SCROLL -> Triple(R.string.whats_new_hand_scroll_title, R.string.whats_new_hand_scroll_body, R.string.whats_new_hand_scroll_tried)
        WhatsNew.Topic.WALLPAPER_KEPT -> Triple(R.string.whats_new_wallpaper_kept_title, R.string.whats_new_wallpaper_kept_body, R.string.whats_new_wallpaper_kept_tried)
        WhatsNew.Topic.PC_SCREEN_STAYS -> Triple(R.string.whats_new_pc_screen_stays_title, R.string.whats_new_pc_screen_stays_body, R.string.whats_new_pc_screen_stays_tried)
        WhatsNew.Topic.WALLPAPER_FIRST_LOOK -> Triple(R.string.whats_new_wallpaper_first_look_title, R.string.whats_new_wallpaper_first_look_body, R.string.whats_new_wallpaper_first_look_tried)
        WhatsNew.Topic.PAIRING_CODE_CLOSED -> Triple(R.string.whats_new_pairing_code_closed_title, R.string.whats_new_pairing_code_closed_body, R.string.whats_new_pairing_code_closed_tried)
        WhatsNew.Topic.PROTECTED_VIDEO_DEX -> Triple(R.string.whats_new_protected_video_dex_title, R.string.whats_new_protected_video_dex_body, R.string.whats_new_protected_video_dex_tried)
        WhatsNew.Topic.ONE_USB_NETWORK -> Triple(R.string.whats_new_one_usb_network_title, R.string.whats_new_one_usb_network_body, R.string.whats_new_one_usb_network_tried)
        WhatsNew.Topic.NEW_PHONE_HELPER -> Triple(R.string.whats_new_new_phone_helper_title, R.string.whats_new_new_phone_helper_body, R.string.whats_new_new_phone_helper_tried)
        WhatsNew.Topic.XBX_3D -> Triple(R.string.whats_new_xbx_3d_title, R.string.whats_new_xbx_3d_body, R.string.whats_new_xbx_3d_tried)
        WhatsNew.Topic.MENU_TEXT -> Triple(R.string.whats_new_menu_text_title, R.string.whats_new_menu_text_body, R.string.whats_new_menu_text_tried)
        WhatsNew.Topic.SAVE_LOGS -> Triple(R.string.whats_new_save_logs_title, R.string.whats_new_save_logs_body, R.string.whats_new_save_logs_tried)
        WhatsNew.Topic.BACK_CHOICES -> Triple(R.string.whats_new_back_choices_title, R.string.whats_new_back_choices_body, R.string.whats_new_back_choices_tried)
        WhatsNew.Topic.WIDE_VIEW_TEXT -> Triple(R.string.whats_new_wide_view_text_title, R.string.whats_new_wide_view_text_body, R.string.whats_new_wide_view_text_tried)
        WhatsNew.Topic.FEWER_CRASHES -> Triple(R.string.whats_new_fewer_crashes_title, R.string.whats_new_fewer_crashes_body, R.string.whats_new_fewer_crashes_tried)
        WhatsNew.Topic.RESIZE_LOCK -> Triple(R.string.whats_new_resize_lock_title, R.string.whats_new_resize_lock_body, R.string.whats_new_resize_lock_tried)
        WhatsNew.Topic.HELPER_RESTART -> Triple(R.string.whats_new_helper_restart_title, R.string.whats_new_helper_restart_body, R.string.whats_new_helper_restart_tried)
        WhatsNew.Topic.UNLOCK_FROM_TRACKPAD -> Triple(R.string.whats_new_unlock_from_trackpad_title, R.string.whats_new_unlock_from_trackpad_body, R.string.whats_new_unlock_from_trackpad_tried)
        WhatsNew.Topic.HOT_PHONE_HANDS -> Triple(R.string.whats_new_hot_phone_hands_title, R.string.whats_new_hot_phone_hands_body, R.string.whats_new_hot_phone_hands_tried)
        WhatsNew.Topic.HOLD_RIGHT_CLICK -> Triple(R.string.whats_new_hold_right_click_title, R.string.whats_new_hold_right_click_body, R.string.whats_new_hold_right_click_tried)
        WhatsNew.Topic.ANDROID_11_HANDS -> Triple(R.string.whats_new_android_11_hands_title, R.string.whats_new_android_11_hands_body, R.string.whats_new_android_11_hands_tried)
        WhatsNew.Topic.CONTROLLER_WAKE -> Triple(R.string.whats_new_controller_wake_title, R.string.whats_new_controller_wake_body, R.string.whats_new_controller_wake_tried)
        WhatsNew.Topic.AURA_HELPER_CODE -> Triple(R.string.whats_new_aura_helper_code_title, R.string.whats_new_aura_helper_code_body, R.string.whats_new_aura_helper_code_tried)
        WhatsNew.Topic.KEYBOARD_UNDER_WINDOW -> Triple(R.string.whats_new_keyboard_under_window_title, R.string.whats_new_keyboard_under_window_body, R.string.whats_new_keyboard_under_window_tried)
        WhatsNew.Topic.SEND_LOGS_EMAIL -> Triple(R.string.whats_new_send_logs_email_title, R.string.whats_new_send_logs_email_body, R.string.whats_new_send_logs_email_tried)
        WhatsNew.Topic.SPATIAL_KEYBOARD -> Triple(R.string.whats_new_spatial_keyboard_title, R.string.whats_new_spatial_keyboard_body, R.string.whats_new_spatial_keyboard_tried)
        WhatsNew.Topic.AI_3D -> Triple(R.string.whats_new_ai_3d_title, R.string.whats_new_ai_3d_body, R.string.whats_new_ai_3d_tried)
        WhatsNew.Topic.IMMERSIVE_FLAT -> Triple(R.string.whats_new_immersive_flat_title, R.string.whats_new_immersive_flat_body, R.string.whats_new_immersive_flat_tried)
        WhatsNew.Topic.SETTINGS_LOOK -> Triple(R.string.whats_new_settings_look_title, R.string.whats_new_settings_look_body, R.string.whats_new_settings_look_tried)
        WhatsNew.Topic.WALLPAPER_LOAD -> Triple(R.string.whats_new_wallpaper_load_title, R.string.whats_new_wallpaper_load_body, R.string.whats_new_wallpaper_load_tried)
        WhatsNew.Topic.MIRROR_FULL_SCREEN -> Triple(R.string.whats_new_mirror_full_screen_title, R.string.whats_new_mirror_full_screen_body, R.string.whats_new_mirror_full_screen_tried)
        WhatsNew.Topic.FOLDED_FLIP -> Triple(R.string.whats_new_folded_flip_title, R.string.whats_new_folded_flip_body, R.string.whats_new_folded_flip_tried)
        WhatsNew.Topic.LIVING_WALLPAPERS -> Triple(R.string.whats_new_living_wallpapers_title, R.string.whats_new_living_wallpapers_body, R.string.whats_new_living_wallpapers_tried)
        WhatsNew.Topic.NEW_LOOK -> Triple(R.string.whats_new_new_look_title, R.string.whats_new_new_look_body, R.string.whats_new_new_look_tried)
        WhatsNew.Topic.RECALIBRATE_GLASSES -> Triple(R.string.whats_new_recalibrate_glasses_title, R.string.whats_new_recalibrate_glasses_body, R.string.whats_new_recalibrate_glasses_tried)
        WhatsNew.Topic.DEX_MOUSE_CAPTURE -> Triple(R.string.whats_new_dex_mouse_capture_title, R.string.whats_new_dex_mouse_capture_body, R.string.whats_new_dex_mouse_capture_tried)
        WhatsNew.Topic.PEACE_TILT_SCROLL -> Triple(R.string.whats_new_peace_tilt_scroll_title, R.string.whats_new_peace_tilt_scroll_body, R.string.whats_new_peace_tilt_scroll_tried)
        WhatsNew.Topic.HAND_SCROLL_WINDOWS -> Triple(R.string.whats_new_hand_scroll_windows_title, R.string.whats_new_hand_scroll_windows_body, R.string.whats_new_hand_scroll_windows_tried)
        WhatsNew.Topic.MIRROR_PHONES -> Triple(R.string.whats_new_mirror_phones_title, R.string.whats_new_mirror_phones_body, R.string.whats_new_mirror_phones_tried)
        WhatsNew.Topic.LUMA_ULTRA_6DOF -> Triple(R.string.whats_new_luma_ultra_6dof_title, R.string.whats_new_luma_ultra_6dof_body, R.string.whats_new_luma_ultra_6dof_tried)
        WhatsNew.Topic.IMMERSIVE_RECENTER -> Triple(R.string.whats_new_immersive_recenter_title, R.string.whats_new_immersive_recenter_body, R.string.whats_new_immersive_recenter_tried)
        WhatsNew.Topic.STEADY_VIDEO -> Triple(R.string.whats_new_steady_video_title, R.string.whats_new_steady_video_body, R.string.whats_new_steady_video_tried)
        WhatsNew.Topic.SPATIAL_MOUSE_FULL_SCREEN -> Triple(R.string.whats_new_spatial_mouse_full_screen_title, R.string.whats_new_spatial_mouse_full_screen_body, R.string.whats_new_spatial_mouse_full_screen_tried)
        WhatsNew.Topic.AURA_ANCHOR_BUTTON -> Triple(R.string.whats_new_aura_anchor_button_title, R.string.whats_new_aura_anchor_button_body, R.string.whats_new_aura_anchor_button_tried)
        WhatsNew.Topic.ONE_ANCHOR_BUTTON -> Triple(R.string.whats_new_one_anchor_button_title, R.string.whats_new_one_anchor_button_body, R.string.whats_new_one_anchor_button_tried)
        WhatsNew.Topic.XBX_HEAD_TRACKING -> Triple(R.string.whats_new_xbx_head_tracking_title, R.string.whats_new_xbx_head_tracking_body, R.string.whats_new_xbx_head_tracking_tried)
        WhatsNew.Topic.SMOOTHER_SCROLLING -> Triple(R.string.whats_new_smoother_scrolling_title, R.string.whats_new_smoother_scrolling_body, R.string.whats_new_smoother_scrolling_tried)
        WhatsNew.Topic.RECENTER_DOT -> Triple(R.string.whats_new_recenter_dot_title, R.string.whats_new_recenter_dot_body, R.string.whats_new_recenter_dot_tried)
        WhatsNew.Topic.AIR_USB_PROMPT -> Triple(R.string.whats_new_air_usb_prompt_title, R.string.whats_new_air_usb_prompt_body, R.string.whats_new_air_usb_prompt_tried)
        WhatsNew.Topic.OPENS_ON_MORE_PHONES -> Triple(R.string.whats_new_opens_on_more_phones_title, R.string.whats_new_opens_on_more_phones_body, R.string.whats_new_opens_on_more_phones_tried)
    }
    return NoteWords(stringResource(t), stringResource(b), stringResource(r))
}

/** Whether the picture at the top shows a glasses button press: the anchor button changes. */
internal fun showsButton(topic: WhatsNew.Topic?): Boolean =
    topic == WhatsNew.Topic.AURA_ANCHOR_BUTTON || topic == WhatsNew.Topic.ONE_ANCHOR_BUTTON

@Composable
fun WhatsNewScreen(
    version: String,
    releases: List<WhatsNew.Release>,
    reducedMotion: Boolean,
    onDone: () -> Unit,
    onAllNotes: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val headline = remember(releases) { WhatsNew.headline(releases) }
    val rest = remember(releases) { WhatsNew.rest(releases) }
    val scroll = rememberScrollState()
    Box(
        Modifier.fillMaxSize().background(Page).drawBehind {
            // A faint pool of the accent behind the picture: light, never a shadow.
            drawRect(Brush.radialGradient(listOf(Accent.copy(alpha = 0.16f), Color.Transparent), Offset(size.width / 2f, 120.dp.toPx()), size.width * 0.75f))
        },
    ) {
        Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val wide = maxWidth > 600.dp
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp).padding(bottom = 24.dp),
                ) {
                    val picture = stringResource(R.string.whats_new_picture)
                    HeroPicture(
                        button = showsButton(headline?.second?.topic),
                        reduced = reducedMotion,
                        modifier = Modifier.arrive(0, reducedMotion).fillMaxWidth().height(if (wide) 240.dp else 208.dp)
                            .clearAndSetSemantics { contentDescription = picture; role = Role.Image },
                    )
                    Text(
                        stringResource(R.string.whats_new_eyebrow, version),
                        color = Accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.arrive(1, reducedMotion).padding(top = 4.dp, start = 4.dp),
                    )
                    Text(
                        stringResource(R.string.whats_new_title),
                        color = Ink,
                        fontSize = 34.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.arrive(1, reducedMotion).padding(top = 2.dp, start = 4.dp).semantics { heading() },
                    )
                    headline?.let { (v, note) -> HeadlineCard(v, note, Modifier.arrive(2, reducedMotion).padding(top = 20.dp)) }
                    if (rest.isNotEmpty()) {
                        Text(
                            stringResource(R.string.whats_new_more),
                            color = Ink3,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.arrive(3, reducedMotion).padding(top = 28.dp, bottom = 4.dp, start = 4.dp).semantics { heading() },
                        )
                        rest.forEachIndexed { i, (v, note) ->
                            if (i > 0) Box(Modifier.padding(start = 60.dp).fillMaxWidth().height(1.dp).background(Rim))
                            NoteRow(v, note, Modifier.arrive(4 + minOf(i, 5), reducedMotion))
                        }
                    }
                }
                // More below: the list fades into the page above the buttons until it is scrolled to its end.
                if (scroll.canScrollForward) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Page))))
                }
            }
            Row(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp).arrive(3, reducedMotion),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onAllNotes() }) {
                    Text(stringResource(R.string.whats_new_all_notes), color = Ink2, fontSize = 15.sp)
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDone() },
                    modifier = Modifier.height(52.dp).defaultMinSize(minWidth = 140.dp),
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                ) {
                    Text(stringResource(R.string.whats_new_done), fontWeight = FontWeight.Medium, fontSize = 16.sp)
                }
            }
        }
    }
}

/** Fades in and rises 12 dp, [order] times 70 ms after the screen came up, as the tour's steps do. */
@Composable
private fun Modifier.arrive(order: Int, reduced: Boolean): Modifier {
    val a = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(ENTER_MS + 80, delayMillis = 70 * order, easing = EnterEasing)) }
    return graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 12.dp.toPx()
    }
}

@Composable
private fun HeadlineCard(version: String, note: WhatsNew.Note, modifier: Modifier = Modifier) {
    val w = words(note.topic)
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(GlassTop, GlassBottom)))
            .drawBehind {
                // The accent's light along the top edge of the card.
                drawRect(Brush.verticalGradient(listOf(Accent.copy(alpha = 0.14f), Color.Transparent), 0f, size.height * 0.6f))
            }
            .border(BorderStroke(1.dp, RimFocus), shape)
            .padding(20.dp),
    ) {
        KindLine(note.kind, version)
        Text(w.title, color = Ink, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
        Text(w.body, color = Ink2, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 8.dp))
        TriedLine(note.tried, w.tried, Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun NoteRow(version: String, note: WhatsNew.Note, modifier: Modifier = Modifier) {
    val w = words(note.topic)
    Row(modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        KindIcon(note.kind, Modifier.size(44.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            KindLine(note.kind, version, small = true)
            Text(w.title, color = Ink, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
            Text(w.body, color = Ink2, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp))
            TriedLine(note.tried, w.tried, Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun kindLabel(kind: WhatsNew.Kind): String = stringResource(
    when (kind) {
        WhatsNew.Kind.NEW -> R.string.whats_new_kind_new
        WhatsNew.Kind.BETTER -> R.string.whats_new_kind_better
        WhatsNew.Kind.FIXED -> R.string.whats_new_kind_fixed
    },
)

/** The change's label as a small pill, and the version it came in. */
@Composable
private fun KindLine(kind: WhatsNew.Kind, version: String, small: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val filled = kind == WhatsNew.Kind.NEW
        Box(
            Modifier.clip(CircleShape)
                .background(if (filled) Accent else Accent.copy(alpha = 0.14f))
                .padding(horizontal = if (small) 8.dp else 10.dp, vertical = if (small) 2.dp else 4.dp),
        ) {
            Text(kindLabel(kind), color = if (filled) Color.White else Held, fontSize = if (small) 11.sp else 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
        }
        Text(stringResource(R.string.whats_new_in_version, version), color = Ink3, fontSize = if (small) 12.sp else 13.sp)
    }
}

/** How it was tried: a small pair of glasses in the accent when it ran on real glasses, a hollow ring when not yet. */
@Composable
private fun TriedLine(tried: WhatsNew.Tried, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Canvas(Modifier.padding(top = 2.dp).size(width = 18.dp, height = 14.dp)) {
            if (tried == WhatsNew.Tried.ON_GLASSES) {
                glassesGlyph(Accent, size.width, Offset(size.width / 2f, size.height / 2f))
            } else {
                drawCircle(Ink3, radius = 4.dp.toPx(), center = Offset(size.width / 2f, size.height / 2f), style = Stroke(1.5.dp.toPx()))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text, color = if (tried == WhatsNew.Tried.ON_GLASSES) Ink2 else Ink3, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** A tiny pair of glasses, [width] wide, centred on [c]. */
private fun DrawScope.glassesGlyph(color: Color, width: Float, c: Offset) {
    val lens = width * 0.36f
    val h = lens * 0.72f
    val stroke = Stroke(width * 0.09f, cap = StrokeCap.Round)
    val left = Offset(c.x - width * 0.27f - lens / 2f, c.y - h / 2f)
    val right = Offset(c.x + width * 0.27f - lens / 2f, c.y - h / 2f)
    drawRoundRect(color, left, Size(lens, h), CornerRadius(h * 0.45f), style = stroke)
    drawRoundRect(color, right, Size(lens, h), CornerRadius(h * 0.45f), style = stroke)
    drawLine(color, Offset(left.x + lens, c.y - h * 0.15f), Offset(right.x, c.y - h * 0.15f), stroke.width, StrokeCap.Round)
}

/** A glass tile with the kind's sign: a spark for new, a rising arrow for better, a tick for fixed. */
@Composable
private fun KindIcon(kind: WhatsNew.Kind, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Canvas(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(GlassTop, GlassBottom))).border(BorderStroke(1.dp, Rim), shape),
    ) {
        val c = center
        val s = size.minDimension
        val line = Stroke(s * 0.065f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            WhatsNew.Kind.NEW -> {
                // A four pointed spark with a small one beside it.
                fun spark(at: Offset, r: Float) = Path().apply {
                    moveTo(at.x, at.y - r)
                    quadraticTo(at.x + r * 0.16f, at.y - r * 0.16f, at.x + r, at.y)
                    quadraticTo(at.x + r * 0.16f, at.y + r * 0.16f, at.x, at.y + r)
                    quadraticTo(at.x - r * 0.16f, at.y + r * 0.16f, at.x - r, at.y)
                    quadraticTo(at.x - r * 0.16f, at.y - r * 0.16f, at.x, at.y - r)
                    close()
                }
                drawPath(spark(Offset(c.x - s * 0.05f, c.y + s * 0.04f), s * 0.24f), Accent)
                drawPath(spark(Offset(c.x + s * 0.2f, c.y - s * 0.2f), s * 0.1f), Held)
            }
            WhatsNew.Kind.BETTER -> {
                val p = Path().apply {
                    moveTo(c.x - s * 0.22f, c.y + s * 0.14f)
                    lineTo(c.x - s * 0.04f, c.y - s * 0.04f)
                    lineTo(c.x + s * 0.06f, c.y + s * 0.06f)
                    lineTo(c.x + s * 0.22f, c.y - s * 0.12f)
                }
                drawPath(p, Accent, style = line)
                val head = Path().apply {
                    moveTo(c.x + s * 0.1f, c.y - s * 0.13f)
                    lineTo(c.x + s * 0.23f, c.y - s * 0.13f)
                    lineTo(c.x + s * 0.23f, c.y)
                }
                drawPath(head, Accent, style = line)
            }
            WhatsNew.Kind.FIXED -> {
                drawCircle(Accent.copy(alpha = 0.16f), radius = s * 0.26f, center = c)
                val tick = Path().apply {
                    moveTo(c.x - s * 0.12f, c.y + s * 0.01f)
                    lineTo(c.x - s * 0.03f, c.y + s * 0.1f)
                    lineTo(c.x + s * 0.14f, c.y - s * 0.09f)
                }
                drawPath(tick, Accent, style = line)
            }
        }
    }
}

// ---- the picture: the anchor button press ----

/** One loop of the picture, in seconds. */
private const val LOOP_S = 5.2f

/** When the button is pressed in the loop, and when the windows let go again. */
private const val PRESS_S = 1.7f
private const val RELEASE_S = 4.6f

/**
 * Three floating windows over XREAL glasses seen from their right side, as XREAL's own guides draw them: the arm, the
 * metal hinge, the front with its lens, and under the arm just behind the hinge the +/- rocker and the orange X button
 * (where it is on the Aura and the One series). With [button], a fingertip presses the X button: a ring of light goes
 * out from it, the windows' rims take the "held" colour and they stop drifting with the head. Without, the windows
 * simply float. With [reduced], a still of the press: the finger on the button, the ring and the held rims.
 */
@Composable
private fun HeroPicture(button: Boolean, reduced: Boolean, modifier: Modifier = Modifier) {
    val seconds = rememberSceneSeconds("whats new", reduced, poster = PRESS_S + 0.3f)
    Canvas(modifier.clipToBounds()) {
        val t = seconds.floatValue % LOOP_S
        val w = size.width
        val h = size.height
        // The head's turn, a slow sway either way.
        val turn = sin(2f * PI.toFloat() * t / LOOP_S * 2f)
        val held = if (button) span(t, PRESS_S, PRESS_S + 0.35f) * (1f - span(t, RELEASE_S, RELEASE_S + 0.5f, InOutEasing)) else 0f
        // Unheld, the windows follow the head a little (the drift people saw before); held, they stay put.
        val drift = turn * 0.05f * w * (1f - held)

        // The windows: one in front, one each side turned towards you.
        val mid = Offset(w / 2f + drift, h * 0.27f)
        val winW = minOf(w * 0.32f, h * 0.62f)
        val winH = winW * 0.62f
        val float = { phase: Float -> sin(2f * PI.toFloat() * (t / LOOP_S + phase)) * 3.dp.toPx() * (1f - held) }
        sideWindow(Offset(mid.x - winW * 0.98f, mid.y + float(0.3f)), winW * 0.62f, winH * 0.86f, left = true, held = held)
        sideWindow(Offset(mid.x + winW * 0.98f, mid.y + float(0.6f)), winW * 0.62f, winH * 0.86f, left = false, held = held)
        frontWindow(Offset(mid.x, mid.y + float(0f)), winW, winH, held)

        // The glasses along the bottom.
        val gw = minOf(w * 0.78f, h * 1.9f)
        val gh = h * 0.42f
        val origin = Offset((w - gw) / 2f, h * 0.56f)
        // The fingertip comes up from below, presses, and goes again.
        val press = if (button) span(t, PRESS_S - 0.15f, PRESS_S, SineEasing) * (1f - span(t, PRESS_S + 0.25f, PRESS_S + 0.45f)) else 0f
        val xButton = xrealGlasses(origin, gw, gh, press)
        if (button) {
            val reach = span(t, PRESS_S - 0.7f, PRESS_S - 0.1f) * (1f - span(t, PRESS_S + 0.35f, PRESS_S + 1.0f, InOutEasing))
            if (reach > 0.01f) fingertip(xButton, gh, reach, h)
            // The ring of light from the press.
            val ring = ((t - PRESS_S) / 0.9f).takeIf { it in 0f..1f }
            if (ring != null) {
                drawCircle(mix(XButtonOrange, Accent, ring).copy(alpha = 0.7f * (1f - ring)), radius = 8.dp.toPx() + ring * gh * 0.9f, center = xButton, style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** The X button's own colour on XREAL glasses. */
private val XButtonOrange = Color(0xFFFF5A1F)

private val FrameTop = Color(0xFF3A4566)
private val FrameMid = Color(0xFF232B42)
private val FrameLow = Color(0xFF141927)

/**
 * XREAL glasses from their right side, [w] by [h] from [o], the front to the right. [press] (0 to 1) pushes the X button
 * up into the arm. Returns the middle of the X button's lower face, where the finger touches.
 */
private fun DrawScope.xrealGlasses(o: Offset, w: Float, h: Float, press: Float): Offset {
    fun p(u: Float, v: Float) = Offset(o.x + u * w, o.y + v * h)
    fun Path.to(u: Float, v: Float) = p(u, v).let { lineTo(it.x, it.y) }
    fun Path.cubic(u1: Float, v1: Float, u2: Float, v2: Float, u3: Float, v3: Float) {
        val a = p(u1, v1); val b = p(u2, v2); val c = p(u3, v3)
        cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
    }
    fun Path.quad(u1: Float, v1: Float, u2: Float, v2: Float) {
        val a = p(u1, v1); val b = p(u2, v2)
        quadraticTo(a.x, a.y, b.x, b.y)
    }
    val hairline = 1.2.dp.toPx()

    // The arm: straight back from the hinge, ending in a rounded tip that curves down behind the ear.
    val arm = Path().apply {
        p(0.80f, 0.30f).let { moveTo(it.x, it.y) }
        to(0.12f, 0.33f)
        cubic(0.05f, 0.335f, 0.015f, 0.36f, 0.01f, 0.44f)
        cubic(0.008f, 0.54f, 0.03f, 0.62f, 0.06f, 0.62f)
        cubic(0.09f, 0.62f, 0.10f, 0.56f, 0.12f, 0.50f)
        to(0.80f, 0.50f)
        close()
    }
    drawPath(arm, Brush.verticalGradient(listOf(FrameTop, FrameMid, FrameLow), o.y + 0.30f * h, o.y + 0.60f * h))
    drawLine(Color.White.copy(alpha = 0.22f), p(0.12f, 0.345f), p(0.79f, 0.315f), hairline, StrokeCap.Round)

    // The front, its lower part tilted back towards the face, and the lens inside it.
    val front = Path().apply {
        p(0.855f, 0.23f).let { moveTo(it.x, it.y) }
        to(0.945f, 0.23f)
        quad(0.962f, 0.23f, 0.96f, 0.28f)
        to(0.935f, 0.78f)
        quad(0.93f, 0.84f, 0.91f, 0.84f)
        to(0.855f, 0.84f)
        quad(0.835f, 0.84f, 0.838f, 0.78f)
        to(0.845f, 0.28f)
        quad(0.845f, 0.23f, 0.855f, 0.23f)
        close()
    }
    drawPath(front, Brush.verticalGradient(listOf(FrameTop, FrameMid, Color(0xFF121725)), o.y + 0.23f * h, o.y + 0.84f * h))
    drawPath(front, Color.White.copy(alpha = 0.10f), style = Stroke(1.dp.toPx()))
    val lens = Path().apply {
        p(0.862f, 0.50f).let { moveTo(it.x, it.y) }
        to(0.94f, 0.50f)
        to(0.925f, 0.79f)
        to(0.855f, 0.79f)
        close()
    }
    drawPath(lens, Brush.verticalGradient(listOf(Accent.copy(alpha = 0.45f), Color(0xF2141A28)), o.y + 0.50f * h, o.y + 0.79f * h))
    drawLine(Color.White.copy(alpha = 0.35f), p(0.875f, 0.56f), p(0.89f, 0.53f), 1.5.dp.toPx(), StrokeCap.Round)

    // The nose pad on its stalk.
    drawLine(Color(0xFF5D6372), p(0.85f, 0.66f), p(0.825f, 0.74f), 1.5.dp.toPx(), StrokeCap.Round)
    val pad = p(0.82f, 0.78f)
    rotate(20f, pad) {
        drawOval(Color(0x8CA0A8B8), Offset(pad.x - 0.010f * w, pad.y - 0.065f * h), Size(0.020f * w, 0.13f * h))
    }

    // The metal hinge between the arm and the front.
    val hinge = p(0.79f, 0.295f)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFFE6E9EF), Color(0xFF9AA1AE), Color(0xFF5D6372)), hinge.y, hinge.y + 0.205f * h),
        hinge, Size(0.06f * w, 0.205f * h), CornerRadius(2.dp.toPx()),
    )
    drawLine(Color.White.copy(alpha = 0.22f), p(0.86f, 0.245f), p(0.945f, 0.245f), hairline, StrokeCap.Round)

    // The buttons: one on top of the arm, the +/- rocker and the orange X button underneath it, behind the hinge.
    drawRoundRect(Color(0xFF4A5470), p(0.69f, 0.29f), Size(0.04f * w, 0.025f * h), CornerRadius(1.5f.dp.toPx()))
    drawRoundRect(Color(0xFF2A3247), p(0.58f, 0.475f), Size(0.08f * w, 0.035f * h), CornerRadius(2.dp.toPx()))
    val bTop = 0.485f - 0.012f * press
    drawRoundRect(XButtonOrange, p(0.70f, bTop), Size(0.045f * w, 0.045f * h), CornerRadius(2.dp.toPx()))
    return p(0.7225f, bTop + 0.045f)
}

/** A fingertip coming up from below to [at], [reach] of the way (0 out of sight, 1 touching), fading into the bottom. */
private fun DrawScope.fingertip(at: Offset, glassesHeight: Float, reach: Float, bottom: Float) {
    val width = 15.dp.toPx()
    val travel = bottom - at.y + 4.dp.toPx()
    val top = at.y + 1.dp.toPx() + (1f - reach) * travel
    val length = bottom - top + width
    if (length <= 0f) return
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0x8CDCE2EE), Color(0x00DCE2EE)), top, top + glassesHeight * 0.7f),
        Offset(at.x - width / 2f, top), Size(width, length), CornerRadius(width / 2f),
    )
    // The nail.
    drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(at.x - width * 0.3f, top + width * 0.2f), Size(width * 0.6f, width * 0.5f), CornerRadius(width * 0.2f))
}

private fun DrawScope.glass(path: Path, top: Float, bottom: Float, held: Float) {
    if (held > 0.01f) {
        drawPath(path, Held.copy(alpha = 0.22f * held), style = Stroke(8.dp.toPx(), join = StrokeJoin.Round))
    }
    drawPath(path, Brush.verticalGradient(listOf(GlassTop, GlassBottom), top, bottom))
    drawPath(path, mix(RimFocus, Held, held), style = Stroke(1.5.dp.toPx()))
}

private fun DrawScope.frontWindow(c: Offset, w: Float, h: Float, held: Float) {
    val r = 10.dp.toPx()
    val p = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f, CornerRadius(r)))
    }
    glass(p, c.y - h / 2f, c.y + h / 2f, held)
    // A video and a few lines of text, a sketch of an app.
    val pad = w * 0.08f
    drawRoundRect(Accent.copy(alpha = 0.35f), Offset(c.x - w / 2f + pad, c.y - h / 2f + pad), Size(w * 0.48f, h - pad * 2f), CornerRadius(6.dp.toPx()))
    val play = Offset(c.x - w / 2f + pad + w * 0.24f, c.y)
    drawPath(Path().apply { moveTo(play.x - 5.dp.toPx(), play.y - 7.dp.toPx()); lineTo(play.x + 8.dp.toPx(), play.y); lineTo(play.x - 5.dp.toPx(), play.y + 7.dp.toPx()); close() }, Color.White.copy(alpha = 0.85f))
    val x0 = c.x + w * 0.04f
    for (i in 0 until 4) {
        val y = c.y - h / 2f + pad + 6.dp.toPx() + i * (h - pad * 2f) / 4.2f
        drawLine(Ink3, Offset(x0, y), Offset(x0 + w * (if (i == 0) 0.32f else 0.36f - 0.06f * (i % 2)), y), 3.dp.toPx(), StrokeCap.Round)
    }
}

/** A window off to one side, turned towards you: narrower at its far edge. */
private fun DrawScope.sideWindow(c: Offset, w: Float, h: Float, left: Boolean, held: Float) {
    val near = h / 2f
    val far = h / 2f * 0.8f
    val (xFar, xNear) = if (left) (c.x - w / 2f) to (c.x + w / 2f) else (c.x + w / 2f) to (c.x - w / 2f)
    val p = Path().apply {
        moveTo(xNear, c.y - near)
        lineTo(xFar, c.y - far)
        lineTo(xFar, c.y + far)
        lineTo(xNear, c.y + near)
        close()
    }
    glass(p, c.y - near, c.y + near, held)
    for (i in 0 until 3) {
        val k = 0.25f + i * 0.2f
        val y0 = c.y - near + h * k
        val y1 = c.y - far + (2f * far) * k
        val a = Offset(mix(xNear, xFar, 0.18f), mix(y0, y1, 0.18f))
        val b = Offset(mix(xNear, xFar, 0.78f - 0.12f * (i % 2)), mix(y0, y1, 0.78f - 0.12f * (i % 2)))
        drawLine(Ink3, a, b, 3.dp.toPx(), StrokeCap.Round)
    }
}
