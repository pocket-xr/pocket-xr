package com.hayeco.flipspaces.platform

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.XrHost
import com.hayeco.flipspaces.core.shell.HelperNextStep
import com.hayeco.flipspaces.core.shell.PairingStep
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.platform.helper.AdbPairing
import com.hayeco.flipspaces.platform.helper.HelperSetup
import com.hayeco.flipspaces.platform.helper.ShellHelperActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The helper's setup on an Android XR device (suggested by Jinx-IV): Settings opens beside Pocket XR, so the pairing code
 * is typed on the setup screen and no notification is needed. A phone keeps its notification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HelperSetupXrTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun developerOptionsOn() {
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
        Settings.Global.putInt(app.contentResolver, HelperSetup.ADB_WIFI_ENABLED, 1)
    }

    @After
    fun stop() = AdbPairing.end(app)

    private fun onXr() = shadowOf(app.packageManager).setSystemFeature(XrHost.FEATURE_SPATIAL, true)

    @Test
    fun aPhoneStillNeedsItsNotification() {
        assertFalse(HelperSetup.codeInApp(app))
        assertTrue(HelperSetup.needsNotifications(app))
        assertEquals(R.string.helper_setup_next_pair, HelperSetup.hintText(HelperNextStep.Hint.PAIR_WITH_CODE, xr = false))
    }

    @Test
    fun androidXrNeedsNoNotification() {
        onXr()
        assertFalse(HelperSetup.needsNotifications(app))
        assertFalse(HelperSetup.notificationsBlocked(app))
        assertEquals(HelperNextStep.Step.PAIR, HelperNextStep.next(HelperSetup.facts(app)))
        assertEquals(R.string.helper_setup_xr_next_pair, HelperSetup.hintText(HelperNextStep.Hint.PAIR_WITH_CODE, xr = true))
    }

    @Test
    fun theTourOpensTheSetupScreenThatAsksForTheCode() {
        onXr()
        HelperSetup.go(app, "tour")
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(ShellHelperActivity::class.java.name, opened.component?.className)
        assertTrue(opened.getBooleanExtra(HelperSetup.EXTRA_GO, false))
        assertEquals(PairingStep.IDLE, AdbPairing.step.value)
    }

    @Test
    fun theSetupScreenOpensSettingsBesideItselfAndAsksForTheCode() {
        onXr()
        val intent = Intent(app, ShellHelperActivity::class.java).putExtra(HelperSetup.EXTRA_GO, true)
        val activity = Robolectric.buildActivity(ShellHelperActivity::class.java, intent).setup().get()
        assertEquals(PairingStep.SEARCHING, AdbPairing.step.value)
        val settings = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, settings.action)
        assertNotEquals(0, settings.flags and Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        shoot(activity.window.decorView)

        // Settings shows no code yet, so there is nothing to pair with: a code sent now changes nothing.
        AdbPairing.reply(app, "123456") {}
        assertEquals(PairingStep.SEARCHING, AdbPairing.step.value)
        AdbPairing.end(app)
        assertEquals(PairingStep.IDLE, AdbPairing.step.value)
    }

    /** A picture of the screen, beside SettingsShotsTest's. */
    private fun shoot(view: View) {
        shadowOf(Looper.getMainLooper()).idle()
        val w = 412 * 3
        val h = 915 * 3
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Look.PAGE) }.also { view.draw(it) }
        val file = File(File("build/outputs/settings-shots").apply { mkdirs() }, "helper-xr-code.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 0)
    }
}
