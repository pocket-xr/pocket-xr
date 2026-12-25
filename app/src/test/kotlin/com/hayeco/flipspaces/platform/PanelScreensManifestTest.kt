package com.hayeco.flipspaces.platform

import android.app.Application
import android.content.ComponentName
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The screens the panel host opens are for it (the shell) and Pocket XR itself, as SpaceActivity is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PanelScreensManifestTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun onlyTheShellAndPocketXrOpenThem() {
        val pcScreens = listOf("", "2", "3", "4", "5", "6").map { "com.hayeco.flipspaces.pcscreen.PcScreen${it}Activity" }
        for (name in pcScreens + "com.hayeco.flipspaces.phonescreen.PhoneScreenActivity") {
            val info = app.packageManager.getActivityInfo(ComponentName(app, name), 0)
            assertEquals(name, "android.permission.INTERACT_ACROSS_USERS_FULL", info.permission)
        }
    }
}
