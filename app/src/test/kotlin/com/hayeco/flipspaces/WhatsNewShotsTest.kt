package com.hayeco.flipspaces

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.Look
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
 * Unreleased: pictures of the What's New screen, drawn by Robolectric's native graphics like [FindShotsTest], with
 * Android's "Remove animations" on so every part is in place (the picture shows its held moment). Written to
 * app/build/outputs/whats-new-shots: the phone's screen as it opens, and the whole page in one tall picture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WhatsNewShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dir = File("build/outputs/whats-new-shots").apply { mkdirs() }

    private fun shot(name: String, heightDp: Int) {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val activity = Robolectric.buildActivity(WhatsNewActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val view: View = activity.window.decorView
        val d = app.resources.displayMetrics.density
        val w = (412 * d).toInt()
        val h = (heightDp * d).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Look.PAGE) }.also { view.draw(it) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(dir, "$name.png").length() > 0)
    }

    @Test
    fun drawTheScreen() {
        shot("whats-new-phone", 915)
        shot("whats-new-whole-page", 2300)
    }

    @Test
    @Config(qualifiers = "+de")
    fun drawItInGerman() = shot("whats-new-phone-de", 915)

    @Test
    @Config(qualifiers = "+ja")
    fun drawItInJapanese() = shot("whats-new-phone-ja", 915)
}
