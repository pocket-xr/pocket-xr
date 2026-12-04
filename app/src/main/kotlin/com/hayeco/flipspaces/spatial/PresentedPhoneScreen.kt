package com.hayeco.flipspaces.spatial

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.hayeco.flipspaces.R

/**
 * Unreleased (Presentation mode, [com.hayeco.flipspaces.core.spatial.PresentedSpace]): the Space's own window on the
 * phone. The trackpad normally covers it; it shows only after the trackpad was closed with Back, and offers it again,
 * or closes the Space.
 */
class PresentedPhoneScreen(
    context: Context,
    openTrackpad: () -> Unit,
    close: () -> Unit,
) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.BLACK)
        val pad = dp(24)
        setPadding(pad, pad, pad, pad)
        addView(text(R.string.presented_phone_title, 22f))
        addView(text(R.string.presented_phone_body, 16f).apply { setPadding(0, dp(12), 0, dp(24)) })
        addView(Button(context).apply {
            setText(R.string.presented_open_trackpad)
            setOnClickListener { openTrackpad() }
        })
        addView(Button(context).apply {
            setText(R.string.presented_close_space)
            setOnClickListener { close() }
        })
        // The whole screen opens the trackpad too, as it is what the phone is for while the Space is up.
        setOnClickListener { openTrackpad() }
    }

    private fun text(res: Int, sp: Float) = TextView(context).apply {
        setText(res)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
