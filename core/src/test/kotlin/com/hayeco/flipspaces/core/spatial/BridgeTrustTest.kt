package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.BridgeTrust.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeTrustTest {
    @Test fun `a bridge of the same key with the link is used`() =
        assertEquals(Verdict.USABLE, BridgeTrust.verdict(sameKey = true, releaseKey = false, linkGranted = true))

    @Test fun `the released app uses the released bridge`() =
        assertEquals(Verdict.USABLE, BridgeTrust.verdict(sameKey = true, releaseKey = true, linkGranted = true))

    @Test fun `a test copy beside the released bridge leaves it alone`() =
        assertEquals(Verdict.NO_LINK, BridgeTrust.verdict(sameKey = false, releaseKey = true, linkGranted = false))

    @Test fun `an app that only took the name is never used`() {
        for (link in listOf(true, false)) {
            assertEquals(Verdict.UNKNOWN_SIGNER, BridgeTrust.verdict(sameKey = false, releaseKey = false, linkGranted = link))
        }
    }

    @Test fun `a test copy beside the released bridge is not told to install it`() {
        assertFalse(BridgeTrust.installingHelps(Verdict.NO_LINK))
        assertTrue(BridgeTrust.installingHelps(null))
    }
}
