package com.hayeco.flipspaces

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.spatial.GlassesId
import com.hayeco.flipspaces.core.spatial.GlassesModel
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.spatial.SpaceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unreleased (Vladyslav: VITURE Pro XR 35CA:101D and Luma Ultra 35CA:1104): calibration (gyro biases
 * and level mount) is stored per USB product ID on VITURE glasses so switching between two VITURE
 * models does not load the other pair's bias or tilt, and manual recalibration clears only the active pair.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VitureCalibrationPerProductTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs get() = app.getSharedPreferences("space", Context.MODE_PRIVATE)

    @Before fun clear() {
        prefs.edit().clear().commit()
    }

    private fun selectViture(productId: Int, displayName: String): SpaceStore {
        prefs.edit().putInt("viture_product_1212", productId).commit()
        return SpaceStore(app).also {
            it.glasses = GlassesId(displayName, "")
            assertEquals(GlassesModel.VITURE, it.model)
            assertEquals(productId, it.vitureProduct)
        }
    }

    @Test fun proXrAndLumaUltraKeepIndependentCalibration() {
        val pro = selectViture(0x101D, "VITURE Pro XR")
        val proBias = Vec3(0.01f, -0.02f, 0.03f)
        pro.staticGyroBias = proBias
        pro.wornGyroBias = Vec3(0.011f, -0.021f, 0.031f)
        pro.mountRollDeg = 1.26f
        pro.mountPitchDeg = -7.34f
        assertTrue(pro.levelCalibrated)
        assertTrue(pro.hasGyroCalibration)

        // Switching to Luma Ultra (35CA:1104) starts uncalibrated rather than inheriting Pro XR's bias/tilt.
        val luma = selectViture(0x1104, "VITURE Luma Ultra")
        assertNull(luma.staticGyroBias)
        assertNull(luma.wornGyroBias)
        assertFalse(luma.hasGyroCalibration)
        assertFalse(luma.levelCalibrated)
        assertEquals(0f, luma.mountRollDeg, 1e-4f)
        assertEquals(GlassesModel.VITURE.defaultMountPitchDeg, luma.mountPitchDeg, 1e-4f)

        // Saving Luma Ultra's own calibration does not overwrite Pro XR's.
        val lumaBias = Vec3(-0.04f, 0.05f, -0.06f)
        luma.staticGyroBias = lumaBias
        luma.mountRollDeg = -0.5f
        luma.mountPitchDeg = 2.5f

        val proAgain = selectViture(0x101D, "VITURE Pro XR")
        assertEquals(proBias, proAgain.staticGyroBias)
        assertEquals(1.26f, proAgain.mountRollDeg, 1e-4f)
        assertEquals(-7.34f, proAgain.mountPitchDeg, 1e-4f)
    }

    @Test fun clearCalibrationOnlyAffectsActiveVitureProduct() {
        val pro = selectViture(0x101D, "VITURE Pro XR")
        pro.staticGyroBias = Vec3(0.01f, 0.02f, 0.03f)
        pro.mountRollDeg = 1.0f
        pro.mountPitchDeg = -5.0f

        val luma = selectViture(0x1104, "VITURE Luma Ultra")
        luma.staticGyroBias = Vec3(0.04f, 0.05f, 0.06f)
        luma.settledGyroBias = Vec3(0.04f, 0.05f, 0.06f)
        luma.mountRollDeg = -1.0f
        luma.mountPitchDeg = 3.0f

        luma.clearGyroCalibration()
        luma.clearLevel()

        assertNull(luma.staticGyroBias)
        assertNull(luma.settledGyroBias)
        assertFalse(luma.hasGyroCalibration)
        assertFalse(luma.levelCalibrated)

        // Pro XR's calibration is untouched.
        val proAgain = selectViture(0x101D, "VITURE Pro XR")
        assertEquals(Vec3(0.01f, 0.02f, 0.03f), proAgain.staticGyroBias)
        assertTrue(proAgain.levelCalibrated)
        assertEquals(1.0f, proAgain.mountRollDeg, 1e-4f)
        assertEquals(-5.0f, proAgain.mountPitchDeg, 1e-4f)
    }
}
