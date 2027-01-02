package com.hayeco.flipspaces

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.spatial.AxisMap
import com.hayeco.flipspaces.core.spatial.GlassesId
import com.hayeco.flipspaces.core.spatial.GlassesModel
import com.hayeco.flipspaces.core.spatial.VitureAxes
import com.hayeco.flipspaces.spatial.GlassesBridgeLink
import com.hayeco.flipspaces.spatial.SpaceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** #273: a wrong layout the gravity check saved for a Luma Ultra, and when the store still goes by it. */
@Suppress("DEPRECATION")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LumaUltraLayoutStoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs get() = app.getSharedPreferences("space", Context.MODE_PRIVATE)
    private val wrong = AxisMap.entries.first { it.label == "x right, y front, z up" }

    @Before fun clear() {
        prefs.edit().clear().commit()
    }

    /** The bridge beside this app, both signed with one key and allowed to link. */
    private fun installBridge() {
        val key = arrayOf(Signature("0a"))
        val pm = shadowOf(app.packageManager)
        pm.getInternalMutablePackageInfo(app.packageName).apply {
            signatures = key
            requestedPermissions = arrayOf(LINK)
            requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
        }
        pm.installPackage(PackageInfo().apply { packageName = GlassesBridgeLink.PACKAGE; signatures = key })
        assertTrue(GlassesBridgeLink.installed(app))
    }

    private fun store(product: Int, name: String): SpaceStore {
        prefs.edit().putInt("viture_product_1212", product).commit()
        return SpaceStore(app).also {
            it.glasses = GlassesId(name, "")
            assertEquals(GlassesModel.VITURE, it.model)
        }
    }

    private fun lumaUltra() = store(0x1104, "VITURE Luma Ultra").also { it.setAxesByGravity(wrong, "gravity check (start)") }

    @Test fun `through the bridge the wrong layout is ignored at once and then dropped`() {
        installBridge()
        val s = lumaUltra()
        assertTrue(s.layoutKnown)
        assertEquals(s.modelAxes, s.axisMap)
        assertNotNull(s.dropOldGravityPick())
        assertNull("only once", s.dropOldGravityPick())
    }

    @Test fun `with turn and tilt swapped the gravity check's layout stays`() {
        installBridge()
        val s = lumaUltra()
        s.vitureAxes = VitureAxes(swapTurnTilt = true)
        assertFalse(s.layoutKnown)
        assertEquals(wrong, s.axisMap)
        assertNull(s.dropOldGravityPick())
    }

    @Test fun `without the bridge the gravity check's layout stays`() {
        val s = lumaUltra()
        assertFalse(s.layoutKnown)
        assertEquals(wrong, s.axisMap)
    }

    @Test fun `other VITURE glasses keep the gravity check's layout`() {
        installBridge()
        val s = store(0x1131, "VITURE Luma Pro").also { it.setAxesByGravity(wrong, "gravity check (start)") }
        assertFalse(s.layoutKnown)
        assertEquals(wrong, s.axisMap)
    }

    private companion object {
        const val LINK = "com.hayeco.pocketxr.bridge.permission.LINK"
    }
}
