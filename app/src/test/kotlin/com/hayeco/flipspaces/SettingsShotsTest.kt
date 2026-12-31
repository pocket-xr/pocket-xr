package com.hayeco.flipspaces

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.DisplayCandidate
import com.hayeco.flipspaces.core.GlassesState
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.hands.HandCamera
import com.hayeco.flipspaces.core.hands.HandProviderKind
import com.hayeco.flipspaces.core.hands.ProviderStatus
import com.hayeco.flipspaces.core.spatial.AxisMap
import com.hayeco.flipspaces.core.spatial.HeadTrackingStatus
import com.hayeco.flipspaces.core.spatial.ModeChoice
import com.hayeco.flipspaces.core.spatial.SpatialMode
import com.hayeco.flipspaces.core.spatial.Wallpaper
import com.hayeco.flipspaces.platform.helper.ShellHelperActivity
import com.hayeco.flipspaces.spatial.PanelHost
import com.hayeco.flipspaces.spatial.SpaceSnapshot
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.HandsScreen
import com.hayeco.flipspaces.ui.HandsSetup
import com.hayeco.flipspaces.ui.HeadTrackingFacts
import com.hayeco.flipspaces.ui.HeadTrackingScreen
import com.hayeco.flipspaces.ui.PhoneScreen
import com.hayeco.flipspaces.ui.SpaceSettings
import com.hayeco.flipspaces.ui.SpatialScreen
import com.hayeco.flipspaces.ui.WallpaperScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Unreleased (Mike, 23 Dec 2026: every Settings screen in the redesign's look): pictures of each Pocket XR Settings
 * screen, drawn by Robolectric's native graphics like [WhatsNewShotsTest]. Written to app/build/outputs/settings-shots:
 * each whole page in one tall picture, the list also as a phone shows it, and in the languages with the longest words.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dir = File("build/outputs/settings-shots").apply { mkdirs() }

    private fun save(name: String, activity: ComponentActivity, heightDp: Int, widthDp: Int = 412) {
        shadowOf(Looper.getMainLooper()).idle()
        val view: View = activity.window.decorView
        val d = app.resources.displayMetrics.density
        val w = (widthDp * d).toInt()
        val h = (heightDp * d).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Look.PAGE) }.also { view.draw(it) }
        val file = File(dir, "$name.png")
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 0)
        bmp.recycle()
    }

    private fun shot(name: String, heightDp: Int, widthDp: Int = 412, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { FlipSpacesTheme { content() } }
        save(name, activity, heightDp, widthDp)
    }

    private val glasses = GlassesState.Connected(DisplayCandidate(4, "XREAL Aura", 1920, 1080), emptyList())

    @Composable
    private fun Settings(state: GlassesState) = PhoneScreen(
        glasses = state, hosting = null, settingsTarget = null, apps = emptyList(), query = "", message = null, banner = null,
        onFix = {}, iconLoader = { _, _ -> null }, onQueryChange = {}, onMessageShown = {}, onOpenHome = {}, onOpenSettings = {},
        onRetry = {}, onLaunch = {}, onOpenHands = {}, onOpenTrackpad = {}, onOpenTrackpadSettings = {}, onOpenSpatial = {},
        onOpenHeadTracking = {}, onGlassesReport = {},
    )

    @Composable
    private fun Spatial(ready: Boolean) = SpatialScreen(
        choice = ModeChoice(if (ready) SpatialMode.SPATIAL else SpatialMode.FLAT, emptyList()),
        shizuku = if (ready) ShizukuStatus.READY else ShizukuStatus.NOT_INSTALLED,
        host = PanelHost.State.Off,
        space = SpaceSnapshot(running = ready),
        glassesName = if (ready) "XREAL Aura" else null,
        settings = SpaceSettings(1f, 1f, true),
        message = null, onMessageShown = {}, onOpenSpace = {}, onToggleLauncher = {}, onRemove = {}, onRecentre = {}, onClear = {},
        onSettings = {}, onReset = {}, onAllowShizuku = {}, onGetShizuku = {},
    )

    @Composable
    private fun Hands(ready: Boolean, sideCameras: Boolean = false) = HandsScreen(
        setup = HandsSetup(
            statuses = mapOf(HandProviderKind.GLASSES_CAMERA to if (ready) ProviderStatus.Ready else ProviderStatus.NeedsPermission("camera")),
            active = HandProviderKind.entries.first(),
            serviceEnabled = ready, serviceConnected = ready, glassesDisplayId = if (ready) 4 else null, problem = null,
            usbDevice = if (ready) "XREAL Aura" else null, usbAllowed = ready, cameraAllowed = ready, modelReady = ready,
            downloading = false, report = null, stats = null, preview = null, mirror = false, message = null,
            sideCameras = sideCameras, sideInUse = sideCameras, camera = if (sideCameras) HandCamera.LEFT else HandCamera.NORMAL,
            autoStart = ready, micAllowed = ready, usbHintText = "On the next plug-in, tick Always, then OK.",
        ),
        onMessageShown = {}, onOpenAccessibility = {}, onOpenAppInfo = {}, onAskCamera = {}, onAskUsb = {}, onDownloadModel = {},
        onReadFormats = {}, onStartHands = {}, onStopHands = {}, onRefresh = {},
    )

    @Composable
    private fun Head() = HeadTrackingScreen(
        status = HeadTrackingStatus.Searching, live = null, networks = emptyList(), ethernet = emptyList(), connectResult = null,
        attempts = emptyList(), route = null, answer = null, facts = HeadTrackingFacts("SM8750", emptyList()),
        axes = AxisMap.entries.first(), predictMs = 8, onAxes = {}, onPredict = {}, onRecentre = {}, onRetry = {}, taps = true,
    )

    @Test
    fun theSettingsList() {
        shot("settings", 2600) { Settings(glasses) }
        shot("settings-phone", 915) { Settings(GlassesState.NotConnected()) }
    }

    /** Unreleased: the camera choice only a Luma Ultra's owner sees. */
    @Test
    fun handsWithSideCameras() {
        shot("hands-side-cameras", 2700) { Hands(true, sideCameras = true) }
    }

    @Test
    fun spatialWindows() {
        shot("spatial", 2700) { Spatial(true) }
        shot("spatial-setup", 2700) { Spatial(false) }
    }

    @Test
    fun hands() {
        shot("hands", 2300) { Hands(true) }
        shot("hands-setup", 2700) { Hands(false) }
    }

    @Test
    fun headTracking() = shot("head-tracking", 4200) { Head() }

    @Test
    fun wallpaper() = shot("wallpaper", 1900) {
        WallpaperScreen(
            settings = Wallpaper.Settings(scene = Wallpaper.Scene.entries.first { it.painted }), picture = null, panorama = false,
            message = null, onMessageShown = {}, onChange = {}, onPicture = {},
        )
    }

    @Test
    fun theHelper() = save("helper", Robolectric.buildActivity(ShellHelperActivity::class.java).setup().get(), 915)

    @Test
    fun pcScreens() = save("pc-screens", Robolectric.buildActivity(XrHomeActivity::class.java).setup().get(), 2200)

    @Test
    fun theWakeRelay() {
        val screen = Robolectric.buildActivity(com.hayeco.flipspaces.pcscreen.WakeRelayActivity::class.java).setup()
        save("wake-relay", screen.get(), 915)
        com.hayeco.flipspaces.pcscreen.WakeRelayService.set(app, true)
        screen.pause().resume()
        save("wake-relay-on", screen.get(), 915)
    }

    @Test
    @Config(qualifiers = "+de")
    fun inGerman() {
        shot("settings-de", 2600) { Settings(glasses) }
        shot("spatial-de", 2700) { Spatial(true) }
    }

    @Test
    @Config(qualifiers = "+ru")
    fun inRussian() {
        shot("settings-ru", 2600) { Settings(glasses) }
        shot("spatial-ru", 2700) { Spatial(true) }
    }

    @Test
    @Config(qualifiers = "+ja")
    fun inJapanese() = shot("settings-ja", 2600) { Settings(glasses) }
}
