package com.hayeco.flipspaces.spatial

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.hayeco.flipspaces.AppExit
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.hands.GlassesUsb

/**
 * Says on the phone what to do when XREAL glasses are on USB but the phone never gets a screen from them: the glasses show
 * only "No video signal" (Mike's Aura and Flip 7, 8 of 24 plug-ins on 28 and 29 December 2026, cause not known). A replug
 * within 10 s brought the picture 5 times of 5. In a good plug-in the screen is there about 1 s before USB.
 */
internal object GlassesNoPicture {
    private const val TAG = "FlipSpaces/Mode"
    private const val WAIT_MS = 6_000L
    private const val AGAIN_MS = 2_000L
    private const val ID = 64
    private const val CHANNEL = "accessibility_prompt"

    private val main = Handler(Looper.getMainLooper())
    private var check: Runnable? = null

    /** The glasses came up on USB. Any thread. */
    fun attached(context: Context) {
        val app = context.applicationContext
        main.post {
            stop()
            look(app, WAIT_MS, last = false)
        }
    }

    /** Their screen came up, or they were unplugged: nothing to say any more. Any thread. */
    fun over(context: Context) {
        val app = context.applicationContext
        main.post {
            stop()
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(ID) }
        }
    }

    private fun stop() {
        check?.let { main.removeCallbacks(it) }
        check = null
    }

    private fun look(app: Context, inMs: Long, last: Boolean) {
        val r = Runnable {
            check = null
            if (AppExit.exited || !onUsb(app) || GlassesAutoOpen.glassesScreen() != false) return@Runnable
            if (last) say(app) else look(app, AGAIN_MS, last = true)
        }
        check = r
        main.postDelayed(r, inMs)
    }

    private fun onUsb(app: Context): Boolean =
        runCatching { app.getSystemService(UsbManager::class.java)?.deviceList?.values?.any { GlassesUsb.isXreal(it.vendorId) } }.getOrNull() == true

    private fun say(app: Context) {
        Log.w(TAG, "the glasses are on USB but the phone has no screen from them: asking for a replug")
        Toast.makeText(app, R.string.glasses_no_picture_toast, Toast.LENGTH_LONG).show()
        runCatching {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.sys_notif_channel_setup), NotificationManager.IMPORTANCE_DEFAULT))
            val text = app.getString(R.string.glasses_no_picture_text)
            manager.notify(
                ID,
                Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(app.getString(R.string.glasses_no_picture_title)).setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build(),
            )
        }.onFailure { Log.w(TAG, "no picture notification not shown: ${it.message}") }
    }
}
