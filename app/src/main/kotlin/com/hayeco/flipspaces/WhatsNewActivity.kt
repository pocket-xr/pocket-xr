package com.hayeco.flipspaces

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.hayeco.flipspaces.core.UpdateCheck
import com.hayeco.flipspaces.core.tutorial.Tour
import com.hayeco.flipspaces.core.whatsnew.WhatsNew
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.whatsnew.WhatsNewScreen

/**
 * Unreleased (Mike, 19 Dec 2026: "a What's New pop-up that appears after a user updates, so when they open Pocket XR
 * after it updates they know what was added"): what changed, full screen on the phone over the trackpad
 * (docs/WHATS-NEW.md). The trackpad opens it once after an update ([offer]); Settings and the Menu open it at any time.
 * What it lists comes from core's [WhatsNew].
 */
class WhatsNewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A dark page whatever the phone's theme: light icons in the status bar.
        val bars = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        val version = BuildConfig.VERSION_NAME
        val since = intent?.getStringExtra(EXTRA_SINCE)
        val releases = WhatsNew.between(since, version).ifEmpty { WhatsNew.latest(version) }
        if (releases.isEmpty()) {
            Log.i(TAG, "nothing to show for $version")
            finish()
            return
        }
        if (savedInstanceState == null) Log.i(TAG, "opened for $version: ${releases.joinToString { it.version }}")
        setContent {
            FlipSpacesTheme {
                WhatsNewScreen(
                    version = version,
                    releases = releases,
                    reducedMotion = TourActivity.animationsRemoved(this),
                    onDone = { finish() },
                    onAllNotes = { openReleaseNotes() },
                )
            }
        }
    }

    private fun openReleaseNotes() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateCheck.RELEASES_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "no browser for the release notes: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "FlipSpaces/WhatsNew"
        private const val PREFS = "whats_new"
        private const val KEY_LAST_SEEN = "lastSeenVersion"

        /** The version whose notes were last seen; the screen lists the releases after it. */
        const val EXTRA_SINCE = "com.hayeco.flipspaces.extra.WHATS_NEW_SINCE"

        /** Settings' and the Menu's "What's new": the newest releases, whatever was seen before. */
        fun open(context: Context) {
            context.startActivity(Intent(context, WhatsNewActivity::class.java).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }

        /**
         * From the trackpad as it opens. Opens the screen once after an update ([WhatsNew.decide]); a new install only
         * remembers its version. [tourBefore] is the tour's memory as the trackpad found it, before this open changed
         * it. [canShow] is false when the trackpad opened by itself, on the cover screen, or with the tour to show.
         * True when the screen was opened.
         */
        fun offer(activity: Activity, tourBefore: Tour.Memory, canShow: Boolean): Boolean {
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSeen = prefs.getString(KEY_LAST_SEEN, null)
            val current = BuildConfig.VERSION_NAME
            val updated = runCatching {
                val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
                info.lastUpdateTime > info.firstInstallTime
            }.getOrDefault(false)
            val usedBefore = updated || tourBefore.gestureCardsShown || tourBefore.arrival == Tour.Arrival.UPDATE
            val decision = WhatsNew.decide(lastSeen, current, usedBefore, canShow)
            when (decision) {
                is WhatsNew.Decision.Quiet -> {
                    decision.remember?.let { prefs.edit().putString(KEY_LAST_SEEN, it).apply() }
                    if (lastSeen != current) Log.i(TAG, "at the trackpad's open: nothing shown (last seen $lastSeen, now $current, used before $usedBefore, can show $canShow)")
                    return false
                }
                is WhatsNew.Decision.Show -> {
                    val started = runCatching {
                        activity.startActivity(Intent(activity, WhatsNewActivity::class.java).putExtra(EXTRA_SINCE, lastSeen))
                    }.onFailure { Log.w(TAG, "could not open What's new: ${it.message}") }.isSuccess
                    // Seen once it is up; if Android refused it, the next ordinary open tries again.
                    if (started) prefs.edit().putString(KEY_LAST_SEEN, decision.current).apply()
                    Log.i(TAG, "at the trackpad's open: ${if (started) "shown" else "not shown"} for $current since $lastSeen (${decision.releases.joinToString { it.version }})")
                    return started
                }
            }
        }
    }
}
