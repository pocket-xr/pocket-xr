package com.hayeco.flipspaces

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unreleased (C. R.'s S20, 2 January 2027): Exit with the glasses left in, and the next start did not open the Space. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExitOpensAgainTest {
    @Test fun afterExitTheSameGlassesCountAsNewlyPluggedIn() {
        assertTrue(GlassesAutoOpen.claim("76/SPACE"))
        assertFalse(GlassesAutoOpen.claim("76/SPACE"))
        GlassesAutoOpen.exited()
        assertTrue(GlassesAutoOpen.claim("76/SPACE"))
    }
}
