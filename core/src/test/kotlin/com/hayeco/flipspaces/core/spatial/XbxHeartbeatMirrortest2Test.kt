package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mirrortest2: the XBX's MCU frames, byte for byte as Pocket XR for Steam Deck's mcu_command (hidimu.py) builds them,
 * the version its tester's A01+ streams with.
 */
class XbxHeartbeatMirrortest2Test {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    @Test fun framesMatchTheSteamDeckApp() {
        assertEquals("fd25af75f51100000000000000000026000000000000", hex(AirImuProtocol.mcuCommand(0x26)))
        assertEquals("fda047bf251600000000000000000031000000000000332e312e31", hex(AirImuProtocol.mcuCommand(0x31, "3.1.1".toByteArray())))
        assertEquals("fd212dcd56190000000000000000001a00000000000015cd5b0700000000", hex(AirImuProtocol.mcuHeartbeat(123456789L)))
    }

    @Test fun theHandshakeIsTheKnownSequence() {
        assertEquals(listOf(0x26, 0x57, 0x12, 0x02, 0x34, 0x35, 0x31), AirImuProtocol.MCU_BOOTSTRAP.map { it.first })
        assertEquals("3.1.1", String(AirImuProtocol.MCU_BOOTSTRAP.last().second))
    }

    @Test fun onlyTheXbxGetsIt() {
        assertTrue(AirImuProtocol.isXbx(0x0442))
        assertTrue(AirImuProtocol.isXbx(0x0440))
        assertFalse(AirImuProtocol.isXbx(0x0424))
        assertFalse(AirImuProtocol.isXbx(0x0432))
    }

    @Test fun mcuFramesAreToldApart() {
        assertTrue(AirImuProtocol.isMcuFrame(AirImuProtocol.mcuCommand(0x26)))
        assertFalse(AirImuProtocol.isMcuFrame(byteArrayOf(0x01, 0x02)))
        assertFalse(AirImuProtocol.isMcuFrame(ByteArray(0)))
    }
}
