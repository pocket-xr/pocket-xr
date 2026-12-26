package com.hayeco.flipspaces.platform.helper

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.hayeco.flipspaces.AppExit
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.shell.HelperRestart
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.spatial.SpaceActivity

/**
 * Unreleased (a tester, 25 Dec 2026): starts Pocket XR's own helper again by itself when it stops, and when Pocket XR is
 * opened or the glasses are plugged in with it stopped ([HelperRestart] decides). Where it can't, a notification says so
 * and the trackpad offers Start helper; before, the trackpad only looked as it opened, so a helper lost while it was open
 * went unsaid. Phones only: [GlassesAutoOpen] calls it, which never runs on Android XR. Main thread only.
 */
@SuppressLint("StaticFieldLeak") // the application context
object HelperAutoStart {
    private const val TAG = "FlipSpaces/ShellHelper"

    /** The Setup channel, as [GlassesAutoOpen]'s mirror-only notice uses it. */
    private const val CHANNEL = "accessibility_prompt"
    private const val NOTIFICATION_ID = 64

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var failures = 0
    private var upSinceMs = 0L
    private var scheduled = false

    /** Waiting for the unlock: the receiver goes on then. */
    private var waiting = false

    /** Goes up each time it gave up, so the open trackpad offers Start helper then. */
    var asked = 0
        private set

    /** A start is on its way, so nothing needs to be asked of the user yet. */
    val pending: Boolean get() = scheduled || waiting

    private val attempt = Runnable {
        scheduled = false
        step()
    }

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (waiting) schedule("the phone is awake")
        }
    }

    /** Once per process, from [GlassesAutoOpen.start]. */
    fun start(context: Context) {
        if (app != null) return
        app = context.applicationContext
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) }
        androidx.core.content.ContextCompat.registerReceiver(context.applicationContext, unlocked, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** The built-in helper's process ended. */
    fun lost() {
        val ran = if (upSinceMs == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - upSinceMs
        upSinceMs = 0L
        failures = HelperRestart.failuresAfterLoss(failures, ran)
        schedule("the helper stopped")
    }

    /** The built-in helper is up, whoever started it. [failures] stays until it has run a while ([lost]). */
    fun back() {
        upSinceMs = SystemClock.elapsedRealtime()
        cancel()
        runCatching { app?.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }

    /** Pocket XR was opened, the glasses were plugged in or the Space started: a stopped helper is worth a fresh try. */
    fun wanted(why: String) {
        val context = app ?: return
        if (pending || !ShellAccess.builtIn(context) || !BuiltInShell.paired(context) || BuiltInShell.alive()) return
        // Stopped by hand: the trackpad offers it as before, and nothing starts it.
        if (BuiltInShell.stoppedByUser(context)) return
        failures = 0
        schedule(why)
    }

    /** The Space came up or runs again: one waiting for the unlock is needed now. */
    fun spaceStarted() {
        if (waiting) schedule("the Space runs") else wanted("the Space runs")
    }

    private fun cancel() {
        main.removeCallbacks(attempt)
        scheduled = false
        waiting = false
    }

    private fun schedule(why: String) {
        val context = app ?: return
        if (!ShellAccess.builtIn(context) || !BuiltInShell.paired(context)) return
        cancel()
        scheduled = true
        val delay = HelperRestart.delayMs(failures)
        Log.i(TAG, "auto start: $why; looking again in $delay ms (failures in a row $failures)")
        main.postDelayed(attempt, delay)
    }

    private fun step() {
        val context = app ?: return
        val facts = HelperRestart.Facts(
            paired = ShellAccess.builtIn(context) && BuiltInShell.paired(context),
            status = BuiltInShell.helperStatus(context),
            stoppedByUser = BuiltInShell.stoppedByUser(context),
            exited = AppExit.exited,
            wirelessDebugging = HelperSetup.globalFlag(context, HelperSetup.ADB_WIFI_ENABLED),
            screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive != false,
            phoneLocked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true,
            spaceRuns = SpaceActivity.alive()?.running == true,
        )
        val step = HelperRestart.decide(facts, failures)
        Log.i(TAG, "auto start: $step ($facts, failures in a row $failures)")
        when (step) {
            HelperRestart.Step.NOTHING -> Unit
            HelperRestart.Step.WAIT_FOR_UNLOCK -> waiting = true
            HelperRestart.Step.START -> BuiltInShell.start(context, automatic = true) { up ->
                main.post {
                    if (!up && !BuiltInShell.alive()) {
                        failures++
                        schedule("the start failed")
                    }
                }
            }
            HelperRestart.Step.ASK -> {
                asked++
                // Away from the glasses nothing needs the helper; the next plug-in tries again and asks then.
                if (GlassesAutoOpen.glassesDisplayId() != null) notify(context) else Log.i(TAG, "auto start: no glasses plugged in; nobody is asked")
            }
        }
    }

    /** Its tap does what Start helper does: opens Wireless debugging if it is off and starts the helper once it is on. */
    private fun notify(context: Context) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.sys_notif_channel_setup), NotificationManager.IMPORTANCE_DEFAULT))
            val go = Intent(context, ShellHelperActivity::class.java).putExtra(HelperSetup.EXTRA_GO, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val tap = PendingIntent.getActivity(context, NOTIFICATION_ID, go, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = context.getString(R.string.pad_shizuku_start_helper)
            manager.notify(
                NOTIFICATION_ID,
                Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.core_shizuku_not_running_helper))
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(tap)
                    .addAction(Notification.Action.Builder(null, context.getString(R.string.spatial_fix_open_shizuku_helper), tap).build())
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .build(),
            )
        }.onFailure { Log.w(TAG, "auto start: notification not shown: ${it.javaClass.simpleName}: ${it.message}") }
    }
}
