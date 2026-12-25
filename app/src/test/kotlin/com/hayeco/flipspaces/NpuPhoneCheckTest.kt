package com.hayeco.flipspaces

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.hands.NpuHandEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/**
 * Hands start by asking whether the phone has the NPU the models are made for. Build.SOC_MODEL is not there on Android 11
 * (the oldest Android Pocket XR runs on), so asking for it ended the app with a NoSuchFieldError when hands started
 * (1.9.0 on a Galaxy S20 FE 5G, 25 December 2026). Each Android version here runs that version's own framework classes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NpuPhoneCheckTest {
    @Test
    @Config(sdk = [30])
    fun android11HasNoNpuAndLeavesHandsToMediaPipe() {
        assertFalse(NpuHandEngine.phoneHasNpu)
        assertNull(NpuHandEngine.create(ApplicationProvider.getApplicationContext()))
    }

    @Test
    @Config(sdk = [31, 35])
    fun anotherChipHasNoNpu() {
        ShadowBuild.setSystemOnChipModel("SM8250")
        assertFalse(NpuHandEngine.phoneHasNpu)
        assertNull(NpuHandEngine.create(ApplicationProvider.getApplicationContext()))
    }

    @Test
    @Config(sdk = [35])
    fun theExynos2500HasTheNpu() {
        ShadowBuild.setSystemOnChipModel("s5e9955")
        assertTrue(NpuHandEngine.phoneHasNpu)
    }
}
