package com.hayeco.flipspaces.spatial

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.UiText
import com.hayeco.flipspaces.core.spatial.BtDevice
import com.hayeco.flipspaces.core.spatial.BtState
import com.hayeco.flipspaces.core.spatial.ControlCenterLayout
import com.hayeco.flipspaces.core.spatial.ControlCenterState
import com.hayeco.flipspaces.core.spatial.ControlPage
import com.hayeco.flipspaces.core.spatial.FollowMode
import com.hayeco.flipspaces.core.spatial.NoteRow
import com.hayeco.flipspaces.core.spatial.WifiNet
import com.hayeco.flipspaces.core.spatial.WifiState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Unreleased (panel redesign): pictures of the Control Center card as [ControlCenterPainter] paints it, on black as the
 * glasses show it. Written to app/build/outputs/panel-shots, to look at; the test itself only checks something was drawn.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControlCenterShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private val state = ControlCenterState(
        follow = FollowMode.BODY_ANCHOR, windows = 3, hands = true, cursorFollowsHead = false, cursorSpeed = 62,
        presets = listOf("Work", "Film night", "Coding"),
        wifi = WifiState(true, true, "Home 5G", 4, "Connected, 1200 Mbps", listOf(WifiNet(1, "Home 5G"), WifiNet(2, "Cafe Guest"), WifiNet(3, "Office"))),
        bt = BtState(true, true, listOf(BtDevice("1", "Pixel Buds", true), BtDevice("2", "Keyboard K380", true), BtDevice("3", "Car", false))),
        clock = "10:42", date = "Wed 23 Dec", batteryPct = 84,
    )

    private fun shoot(name: String, s: ControlCenterState) {
        com.hayeco.flipspaces.ui.LookType.init(app)
        // Each test has its own app and language: the one kept by the test before is let go.
        com.hayeco.flipspaces.FlipSpacesApp::class.java.getDeclaredField("started").apply { isAccessible = true }.set(null, null)
        val res = app.resources
        UiText.lookup = { key -> res.getIdentifier(key, "string", app.packageName).takeIf { it != 0 }?.let(res::getString) }
        val l = ControlCenterLayout.layout(s)
        val bmp = Bitmap.createBitmap(ControlCenterLayout.WIDTH_PX.toInt(), l.heightPx.toInt(), Bitmap.Config.ARGB_8888)
        ControlCenterPainter.paint(Canvas(bmp), l, s, null)
        UiText.lookup = null
        assertTrue(bmp.getPixel(bmp.width / 2, 12) ushr 24 > 200)
        val dir = File("build/outputs/panel-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun drawTheCard() {
        shoot("cc-main", state)
        shoot("cc-one-window", state.copy(windows = 1, cursorSpeed = 5, presets = emptyList(), spatialMouse = true, recording = true, update = "1.8.0", handsAvailable = false))
        shoot("cc-six-windows", state.copy(windows = 6, cursorSpeed = 100, wifi = WifiState(), bt = BtState()))
        shoot("cc-wifi", state.copy(page = ControlPage.WIFI))
        shoot("cc-bluetooth", state.copy(page = ControlPage.BLUETOOTH))
        val now = System.currentTimeMillis()
        shoot("cc-notes", state.copy(page = ControlPage.NOTIFICATIONS, noteAccess = true, notes = listOf(
            NoteRow("a", "Messages", "a", "Sam", "Are we still on for tonight?", now - 120_000, true),
            NoteRow("b", "Calendar", "b", "Stand up in 10 minutes", "10:50 to 11:05", now - 60_000, true),
            NoteRow("c", "Android System", "c", "USB connected", "Charging this device", now - 3_600_000, false),
        )))
    }

    @Test
    @Config(qualifiers = "de-w412dp-h915dp-xxhdpi")
    fun german() = shoot("cc-de", state)

    @Test
    @Config(qualifiers = "ru-w412dp-h915dp-xxhdpi")
    fun russian() = shoot("cc-ru", state.copy(windows = 6))
}
