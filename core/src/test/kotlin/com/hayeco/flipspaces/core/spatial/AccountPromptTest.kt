package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPromptTest {
    private val prompt = "com.google.android.gms.octarine.ui.OctarineActivity"

    @Test fun googlesOwnQuestion() {
        assertTrue(AccountPrompt.isOne(prompt, prompt))
        assertTrue(AccountPrompt.isOne(prompt, null))
    }

    @Test fun notOneInsideAnotherApp() = assertFalse(AccountPrompt.isOne("com.netflix.mediaclient.ui.login.LoginActivity", prompt))

    @Test fun notOtherScreens() {
        assertFalse(AccountPrompt.isOne("com.google.android.gms.app.settings.GoogleSettingsActivity", null))
        assertFalse(AccountPrompt.isOne(null, null))
        assertFalse(AccountPrompt.isOne(prompt, "com.netflix.mediaclient.ui.launch.UIWebViewActivity"))
    }
}
