package com.hayeco.flipspaces

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.UiText
import com.hayeco.flipspaces.core.pointer.CoverButton
import com.hayeco.flipspaces.core.pointer.PadMode
import com.hayeco.flipspaces.core.pointer.TrackpadSettings
import com.hayeco.flipspaces.core.pointer.WindowAction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * Unreleased (panel redesign): pictures of the trackpad, open, sideways and on the cover, and of its Menu over it, drawn
 * by the app's own views. Written to app/build/outputs/pad-shots. Each picture's layout is checked too: every button on
 * the page is at least 48 dp and clear of the others.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrackpadShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val density get() = app.resources.displayMetrics.density
    private val dir = File("build/outputs/pad-shots").apply { mkdirs() }

    /** Words from core in the phone's language, as the app gives them ([FlipSpacesApp]). */
    @Before
    fun words() {
        FlipSpacesApp::class.java.getDeclaredField("started").apply { isAccessible = true }.set(null, null)
        val res = app.resources
        UiText.lookup = { key -> res.getIdentifier(key, "string", app.packageName).takeIf { it != 0 }?.let(res::getString) }
    }

    @After
    fun noWords() {
        UiText.lookup = null
        app.getSharedPreferences("trackpad", android.content.Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun host(answers: Map<String, Any?>): PadHost =
        Proxy.newProxyInstance(PadHost::class.java.classLoader, arrayOf(PadHost::class.java)) { proxy, m, args ->
            val t = m.returnType
            when {
                m.name == "equals" -> proxy === args?.get(0)
                m.name == "hashCode" -> System.identityHashCode(proxy)
                m.name == "toString" -> "shots host"
                m.name in answers -> answers[m.name]
                t == java.lang.Boolean.TYPE -> false
                t == Integer.TYPE -> 0
                t == java.lang.Float.TYPE -> 0f
                t == java.lang.Long.TYPE -> 0L
                t == java.lang.Double.TYPE -> 0.0
                t == List::class.java -> emptyList<Any>()
                t == String::class.java -> ""
                t == Pair::class.java -> null
                t.isEnum -> t.enumConstants!![0]
                else -> null
            }
        } as PadHost

    private val session = mapOf<String, Any?>(
        "spaceActive" to true,
        "glassesConnected" to true,
        "windowCount" to 3,
        "focusedTextSize" to Pair("Chrome", 100),
        "focusedSideBySide" to Pair("Chrome", false),
        "glassesCheckAvailable" to true,
        "windowsLockedOn" to true,
    )

    private fun lay(screen: PadScreen, wDp: Int, hDp: Int) {
        val w = (wDp * density).toInt()
        val h = (hDp * density).toInt()
        // Twice, as the Menu's place waits for its content.
        repeat(2) {
            screen.requestLayout()
            screen.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            screen.layout(0, 0, w, h)
        }
    }

    /** On a window, so what the views post after a layout (a label made smaller, the guide's labels) happens too. */
    private fun onWindow(screen: PadScreen, wDp: Int, hDp: Int) {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        activity.setContentView(screen, android.view.ViewGroup.LayoutParams((wDp * density).toInt(), (hDp * density).toInt()))
        repeat(3) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            lay(screen, wDp, hDp)
        }
    }

    private fun save(name: String, screen: PadScreen) {
        val bmp = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        screen.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Every button showing on the page itself: big enough for a thumb, on the screen and clear of the others. */
    private fun checkButtons(name: String, screen: PadScreen) {
        val buttons = (0 until screen.childCount).map { screen.getChildAt(it) }
            .filter { it.visibility == View.VISIBLE && (it is CoverKey || it is LockKey || (it.contentDescription != null && it.isClickable)) && it.width > 0 }
        assertTrue("$name has buttons", buttons.size >= 6)
        for (b in buttons) {
            val what = "$name ${b.contentDescription}"
            assertTrue("$what is ${b.width / density} x ${b.height / density} dp", b.width >= 47.5f * density && b.height >= 47.5f * density)
            assertTrue("$what is on the screen", b.left >= 0 && b.top >= 0 && b.right <= screen.width && b.bottom <= screen.height)
        }
        for ((i, a) in buttons.withIndex()) for (b in buttons.drop(i + 1)) {
            assertTrue("$name ${a.contentDescription} over ${b.contentDescription}", a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
        }
    }

    private fun touch(screen: PadScreen, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        screen.pad.onTouchEvent(e)
        e.recycle()
        ShadowSystemClock.advanceBy(Duration.ofMillis(200))
    }

    @Test
    fun drawTheOpenPhone() {
        val screen = PadScreen(app, host(session + ("windowHold" to WindowAction.MOVE))).apply { configure(TrackpadSettings(), false) }
        lay(screen, 412, 915)
        checkButtons("portrait", screen)
        save("pad-portrait", screen)
        touch(screen, screen.pad.width * 0.55f, screen.pad.height * 0.4f)
        save("pad-touched", screen)
        // The strip: its groove lights under the finger instead.
        val strip = PadScreen(app, host(session + ("steadyOffered" to true) + ("steadyOn" to true))).apply { configure(TrackpadSettings(), false) }
        lay(strip, 412, 915)
        checkButtons("steady", strip)
        touch(strip, strip.pad.width - 28 * density, strip.pad.height * 0.4f)
        save("pad-strip", strip)
    }

    @Test
    fun drawASmallPhone() {
        val screen = PadScreen(app, host(session + ("steadyOffered" to true))).apply { configure(TrackpadSettings(), false) }
        lay(screen, 360, 640)
        checkButtons("small", screen)
        save("pad-small", screen)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun drawItSideways() {
        val screen = PadScreen(app, host(session + ("steadyOffered" to true))).apply { configure(TrackpadSettings(mode = PadMode.HORIZONTAL), false) }
        lay(screen, 915, 412)
        checkButtons("landscape", screen)
        save("pad-landscape", screen)
        screen.openDrawer()
        slideIn(screen)
        lay(screen, 915, 412)
        save("menu-landscape", screen)
    }

    @Test
    fun drawTheCover() {
        val l = com.hayeco.flipspaces.core.pointer.CoverLayoutMath.flip7(TrackpadSettings().coverControls, false)
        val screen = PadScreen(app, host(session + ("windowHold" to WindowAction.RESIZE) + ("coverSpatialMouseAvailable" to true))).apply { configure(TrackpadSettings(), true, l) }
        lay(screen, l.widthDp.toInt(), l.heightDp.toInt())
        save("pad-cover", screen)
        screen.openDrawer()
        slideIn(screen)
        lay(screen, l.widthDp.toInt(), l.heightDp.toInt())
        save("menu-cover", screen)
    }

    private fun slideIn(screen: PadScreen) {
        val drawer = PadScreen::class.java.getDeclaredField("drawer").apply { isAccessible = true }.get(screen) as View
        val scrim = PadScreen::class.java.getDeclaredField("drawerScrim").apply { isAccessible = true }.get(screen) as View
        drawer.translationX = 0f
        scrim.alpha = 1f
    }

    @Test
    fun drawTheMenuOverIt() {
        for ((name, answers) in listOf(
            "menu-session" to session,
            "menu-open-space" to mapOf<String, Any?>("glassesConnected" to true, "spacePrompt" to com.hayeco.flipspaces.core.pointer.SpacePrompt.OPEN),
        )) {
            val screen = PadScreen(app, host(answers)).apply { configure(TrackpadSettings(), false) }
            lay(screen, 412, 915)
            save(name.replace("menu", "pad"), screen)
            screen.openDrawer()
            slideIn(screen)
            lay(screen, 412, 915)
            slideIn(screen)
            save(name, screen)
        }
    }

    /** The longest words on a small phone: the page, then the Menu top to bottom. */
    private fun language(code: String) {
        val screen = PadScreen(app, host(session + ("steadyOffered" to true))).apply { configure(TrackpadSettings(), false) }
        lay(screen, 360, 740)
        checkButtons(code, screen)
        save("pad-$code", screen)
        screen.openDrawer()
        onWindow(screen, 360, 2400)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        slideIn(screen)
        save("menu-$code", screen)
    }

    @Test
    @Config(qualifiers = "de-w360dp-h740dp-xxhdpi")
    fun german() = language("de")

    @Test
    @Config(qualifiers = "ru-w360dp-h740dp-xxhdpi")
    fun russian() = language("ru")

    @Test
    @Config(qualifiers = "ja-w360dp-h740dp-xxhdpi")
    fun japanese() = language("ja")

    @Test
    fun drawTheButtonGuide() {
        val screen = PadScreen(app, host(session)).apply { configure(TrackpadSettings(), false) }
        lay(screen, 412, 915)
        assertTrue(screen.showButtonGuide())
        onWindow(screen, 412, 915)
        save("pad-guide", screen)
    }

    @Test
    fun drawTheModePopup() {
        val screen = PadScreen(app, host(session + ("modeAvailable" to true))).apply { configure(TrackpadSettings(), false) }
        screen.openPopup()
        lay(screen, 412, 915)
        save("pad-popup", screen)
    }

    @Test
    fun theWindowKeysKeepTheirOrderInTheDock() {
        val screen = PadScreen(app, host(session)).apply { configure(TrackpadSettings(), false) }
        lay(screen, 412, 915)
        val keys = (0 until screen.childCount).map { screen.getChildAt(it) }.filterIsInstance<CoverKey>()
            .filter { it.visibility == View.VISIBLE && it.width > 0 && it.button != CoverButton.KEYBOARD }.sortedBy { it.left }
        assertEquals(listOf(CoverButton.MOVE, CoverButton.RESIZE, CoverButton.FURTHER, CoverButton.CLOSER, CoverButton.CURVE), keys.map { it.button })
        assertEquals("one row", 1, keys.map { it.top }.toSet().size)
    }
}
