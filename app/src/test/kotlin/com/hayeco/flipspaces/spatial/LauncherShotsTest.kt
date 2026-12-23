package com.hayeco.flipspaces.spatial

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.spatial.DpRect
import com.hayeco.flipspaces.core.spatial.LauncherButton
import com.hayeco.flipspaces.core.spatial.LauncherGrid
import com.hayeco.flipspaces.core.spatial.LauncherItem
import com.hayeco.flipspaces.core.spatial.PhoneStatus
import com.hayeco.flipspaces.core.spatial.XrLauncher
import com.hayeco.flipspaces.ui.LookType
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Unreleased (launcher redesign): a picture of the launcher put together from the pieces [LauncherArt] paints, each where
 * [XrLauncher] places it, on black. Not the glasses' own renderer: no depth, hover or motion, and stand-in app icons.
 * Written to app/build/outputs/panel-shots.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val px = 2f

    private fun shoot(name: String, names: Map<LauncherButton, String>, page: Int) {
        LookType.init(app)
        val art = LauncherArt()
        val l = XrLauncher().apply {
            buttons = names.keys.toList()
            setApps(listOf("Books", "Calendar", "Camera", "Chrome", "Clock", "Discord", "Drive", "Files", "Gmail", "Kindle", "Maps", "Netflix", "Photos", "Settings", "Spotify", "YouTube", "Zoom").map { AppEntry(it, "app.$it", "Main") })
            setPinned(apps.filter { it.label in setOf("YouTube", "Chrome", "Netflix", "Spotify", "Gmail", "Discord", "Photos") }.map { it.key })
            open(0f, 0f, 0L)
            settleTo(page, 1_000L)
            frame(5_000L)
        }
        val out = Bitmap.createBitmap((LauncherGrid.PANEL_W * px).toInt(), (LauncherGrid.PANEL_H * px).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        fun at(r: DpRect, paint: (Canvas) -> Unit) {
            c.save()
            c.translate(r.x * px, r.y * px)
            paint(c)
            c.restore()
        }
        fun centred(cx: Float, cy: Float, w: Float, h: Float) = DpRect(cx - w / 2f, cy - h / 2f, w, h)
        if (page == 0) {
            at(centred(LauncherGrid.PANEL_W / 2f, LauncherGrid.DATE_Y, LauncherGl.STATUS_W, LauncherGl.STATUS_H)) { art.dateStatus(it, px, LauncherGl.STATUS_W, LauncherGl.STATUS_H, "Wed 23 Dec", PhoneStatus(84, false, 3, 3)) }
            at(centred(LauncherGrid.PANEL_W / 2f, LauncherGrid.CLOCK_Y, LauncherGl.CLOCK_W, LauncherGl.CLOCK_H)) { art.clock(it, px, LauncherGl.CLOCK_W, LauncherGl.CLOCK_H, "10:42") }
            val dock = LauncherGrid.dock(names.size)
            at(dock) { art.dock(it, px, dock, names.values.toList()) }
        }
        val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = LookType.medium
            textSize = LauncherGrid.LABEL_SP * px
            textAlign = Paint.Align.CENTER
            color = LauncherGrid.LABEL_COLOR
        }
        for (p in l.placed()) when (val item = p.item) {
            is LauncherItem.Button -> at(p.rect) { art.button(it, px, LauncherGrid.BUTTON, item.button, item.button == LauncherButton.VIEW, null) }
            is LauncherItem.App -> {
                val size = (p.icon.w * px).toInt()
                val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val shape = Path().apply { addRoundRect(RectF(1f, 1f, size - 1f, size - 1f), size * 0.32f, size * 0.32f, Path.Direction.CW) }
                Canvas(icon).run {
                    clipPath(shape)
                    drawColor(Color.HSVToColor(floatArrayOf((item.app.label.hashCode() and 0xFFFF) % 360f, 0.6f, 0.75f)))
                    art.iconRim(this, shape, size)
                }
                at(p.icon) { it.drawBitmap(icon, 0f, 0f, null) }
                c.drawText(item.app.label, p.label.cx * px, (p.label.y + 16f) * px, label)
            }
        }
        LauncherGrid.dots(l.pageCount()).forEachIndexed { i, r ->
            if (i == page) at(centred(r.cx, r.cy, LauncherGrid.DOT_ACTIVE_W, LauncherGrid.DOT)) { art.pagePill(it, px, LauncherGrid.DOT_ACTIVE_W, LauncherGrid.DOT) }
            else c.drawCircle(r.cx * px, r.cy * px, r.w / 2f * px, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(102, 225, 226, 232) })
        }
        for (next in listOf(false, true)) if (l.turnOffered(next)) at(LauncherGrid.turn(next)) { art.turn(it, px, LauncherGrid.TURN, next) }
        val dir = File("build/outputs/panel-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun drawTheLauncher() {
        shoot("launcher-home", mapOf(LauncherButton.PC_VR to "PC VR", LauncherButton.PC_SCREEN to "PC screen", LauncherButton.RECENTRE to "Recentre", LauncherButton.STEADY to "Steady \u00B7 Off", LauncherButton.VIEW to "3D \u00B7 On", LauncherButton.NOTIFICATIONS to "Notifications", LauncherButton.CONTROLS to "Control panel"), 0)
        shoot("launcher-apps", mapOf(LauncherButton.RECENTRE to "Recentre"), 1)
        shoot("launcher-ru", mapOf(LauncherButton.PC_SCREEN to "Экран PC", LauncherButton.RECENTRE to "Центрировать", LauncherButton.VIEW to "3D \u00B7 Вкл.", LauncherButton.NOTIFICATIONS to "Уведомления", LauncherButton.CONTROLS to "Панель управления"), 0)
    }
}
