package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * mirrortest2 (the Flip 6 tester, 11 Dec 2026: the side by side rows "look like checkboxes"): half or full side by side as
 * one choice of two in the trackpad Menu, in place of a "Full side by side" tick. English until translated.
 */
object SideBySideFormatRow {
    val TITLE: String get() = UiText.get("spatial_sbs_format_title", "Side by side video")
    val HALF: String get() = UiText.get("spatial_sbs_format_half", "Half")
    val HALF_SMALL: String get() = UiText.get("spatial_sbs_format_half_small", "Squeezed halves")
    val FULL: String get() = UiText.get("spatial_sbs_format_full", "Full")
    val FULL_SMALL: String get() = UiText.get("spatial_sbs_format_full_small", "Keeps its shape")
}
