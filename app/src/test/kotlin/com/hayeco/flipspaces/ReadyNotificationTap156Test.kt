package com.hayeco.flipspaces

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 1.5.6 (Mike: tapping "Pocket XR is ready for your glasses" showed the trackpad but closed the Space's apps, each
 * panel then needing Reopen): the tap opens the trackpad in its own task. It used to open [MainActivity]; a
 * notification's start always has NEW_TASK, so Android brought the task with the app's default affinity to the phone,
 * and a Pocket XR screen in a panel (the PC screen proof's, at 19:04:34 on 18 Nov 2026) was moved off its display.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReadyNotificationTap156Test {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `the tap opens the trackpad, brought to the front in its own task`() {
        val intent = GlassesReadyService.openIntent(app)
        assertEquals(ComponentName(app, TrackpadActivity::class.java), intent.component)
        assertTrue("a new task is allowed", intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue("an open trackpad comes to the front, not a second one", intent.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT != 0)
        assertTrue(intent.getBooleanExtra(GlassesReadyService.EXTRA_READY, false))
    }

    @Test
    fun `the trackpad's task is not the one Pocket XR screens share`() {
        val pm = app.packageManager
        val trackpad = pm.getActivityInfo(ComponentName(app, TrackpadActivity::class.java), PackageManager.GET_META_DATA)
        val main = pm.getActivityInfo(ComponentName(app, MainActivity::class.java), PackageManager.GET_META_DATA)
        // The default affinity (the package's) is the one a panel's own Pocket XR screen would have.
        assertEquals(app.packageName, main.taskAffinity)
        assertNotEquals(app.packageName, trackpad.taskAffinity)
        assertNotEquals(main.taskAffinity, trackpad.taskAffinity)
    }
}
