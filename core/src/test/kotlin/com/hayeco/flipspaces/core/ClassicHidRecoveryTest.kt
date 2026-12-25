package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.ClassicHidRecovery.COOLDOWN_MS
import com.hayeco.flipspaces.core.ClassicHidRecovery.DEVICE_TYPE_CLASSIC
import com.hayeco.flipspaces.core.ClassicHidRecovery.DEVICE_TYPE_DUAL
import com.hayeco.flipspaces.core.ClassicHidRecovery.DEVICE_TYPE_LE
import com.hayeco.flipspaces.core.ClassicHidRecovery.DISCONNECT_SETTLE_MS
import com.hayeco.flipspaces.core.ClassicHidRecovery.Decision
import com.hayeco.flipspaces.core.ClassicHidRecovery.DeviceReading
import com.hayeco.flipspaces.core.ClassicHidRecovery.MAJOR_CLASS_PERIPHERAL
import com.hayeco.flipspaces.core.ClassicHidRecovery.MAX_ZOMBIE_ATTEMPTS
import com.hayeco.flipspaces.core.ClassicHidRecovery.Snapshot
import com.hayeco.flipspaces.core.ClassicHidRecovery.Tracker
import com.hayeco.flipspaces.core.ClassicHidRecovery.Trigger
import com.hayeco.flipspaces.core.ClassicHidRecovery.UUID_CLASSIC_HID
import com.hayeco.flipspaces.core.ClassicHidRecovery.UUID_LE_HOGP
import com.hayeco.flipspaces.core.ClassicHidRecovery.ZOMBIE_ACL_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicHidRecoveryTest {
    private val controllerMac = "ca:a7:e7:e2:eb:88"
    private val expectedMac = "CA:A7:E7:E2:EB:88"
    private val secondMac = "11:22:33:44:55:66"

    @Test
    fun classifiesClassicAndDualHidButExcludesBleAndAudio() {
        // Flydigi Vader 5 Pro in Xbox mode on Aura puck: Classic type=1, UUID 0x1124, peripheral 0x0500.
        assertTrue(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_CLASSIC, MAJOR_CLASS_PERIPHERAL, listOf(UUID_CLASSIC_HID)))
        assertTrue(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_CLASSIC, 0x0400, listOf(UUID_CLASSIC_HID.uppercase())))
        assertTrue(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_DUAL, 0x0100, listOf(UUID_CLASSIC_HID)))
        // Fallback when UUID cache hasn't populated yet on a Classic peripheral without LE HOGP.
        assertTrue(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_CLASSIC, MAJOR_CLASS_PERIPHERAL, emptyList()))
        assertTrue(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_DUAL, MAJOR_CLASS_PERIPHERAL, emptyList()))

        // Dual-mode peripheral whose only HID UUID is BLE HOGP (0x1812) is BLE HID, not Classic BR/EDR HID.
        assertFalse(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_DUAL, MAJOR_CLASS_PERIPHERAL, listOf(UUID_LE_HOGP.uppercase())))
        assertFalse(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_CLASSIC, 0x0400, emptyList()))

        // ProtoArc XK04 & Nulea M506: pure BLE type=2 must never count as Classic HID even if UUID/class say peripheral.
        assertFalse(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_LE, MAJOR_CLASS_PERIPHERAL, listOf(UUID_LE_HOGP)))
        assertFalse(ClassicHidRecovery.isClassicHid(DEVICE_TYPE_LE, MAJOR_CLASS_PERIPHERAL, listOf(UUID_CLASSIC_HID)))
        assertFalse(ClassicHidRecovery.isClassicHid(0, MAJOR_CLASS_PERIPHERAL, listOf(UUID_CLASSIC_HID)))
    }

    @Test
    fun reloadsOnceAfterConnectedControllerDisconnectSettles() {
        val tracker = Tracker()
        val connected = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = true)))
        val disconnected = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = false, hidConnected = false)))

        assertEquals(Decision.None, tracker.step(1_000L, connected))
        // Disconnect starts at t=2000; before 1500 ms settle it waits.
        assertEquals(Decision.None, tracker.step(2_000L, disconnected))
        assertEquals(Decision.None, tracker.step(2_000L + DISCONNECT_SETTLE_MS - 1L, disconnected))
        // Exact boundary triggers reload once and clears sawHidConnected so staying off does not reload again.
        assertEquals(
            Decision.ReloadBrEdr(Trigger.AFTER_DISCONNECT, expectedMac),
            tracker.step(2_000L + DISCONNECT_SETTLE_MS, disconnected),
        )
        assertEquals(Decision.None, tracker.step(2_000L + DISCONNECT_SETTLE_MS + COOLDOWN_MS + 5_000L, disconnected))
    }

    @Test
    fun transientAclBlipBeforeSettleResetsDisconnectTimer() {
        val tracker = Tracker()
        val connected = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = true)))
        val disconnected = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = false, hidConnected = false)))

        assertEquals(Decision.None, tracker.step(0L, connected))
        assertEquals(Decision.None, tracker.step(1_000L, disconnected))
        // Reconnects before 1500 ms settle -> timer must reset.
        assertEquals(Decision.None, tracker.step(2_000L, connected))
        assertEquals(Decision.None, tracker.step(3_000L, disconnected))
        assertEquals(Decision.None, tracker.step(3_000L + DISCONNECT_SETTLE_MS - 1L, disconnected))
        assertEquals(
            Decision.ReloadBrEdr(Trigger.AFTER_DISCONNECT, expectedMac),
            tracker.step(3_000L + DISCONNECT_SETTLE_MS, disconnected),
        )
    }

    @Test
    fun rescuesZombieAclAndCapsConsecutiveAttemptsUntilHealthyConnect() {
        val tracker = Tracker()
        val zombie = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = false)))
        val idle = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = false, hidConnected = false)))
        val healthy = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = true)))

        // Never saw hidConnected before, so plain idle never reloads.
        assertEquals(Decision.None, tracker.step(0L, idle))
        assertEquals(Decision.None, tracker.step(10_000L, idle))

        // Zombie ACL starts at t=20_000; waits until ZOMBIE_ACL_MS (3500 ms).
        assertEquals(Decision.None, tracker.step(20_000L, zombie))
        assertEquals(Decision.None, tracker.step(20_000L + ZOMBIE_ACL_MS - 1L, zombie))
        assertEquals(
            Decision.ReloadBrEdr(Trigger.ZOMBIE_ACL, expectedMac),
            tracker.step(20_000L + ZOMBIE_ACL_MS, zombie),
        )

        // Cooldown blocks a second reload at COOLDOWN_MS - 1 after t=23_500.
        val firstReloadAt = 20_000L + ZOMBIE_ACL_MS
        assertEquals(Decision.None, tracker.step(firstReloadAt + 1_000L, zombie))
        assertEquals(Decision.None, tracker.step(firstReloadAt + COOLDOWN_MS - 1L, zombie))

        // Attempt #2 succeeds at exact cooldown boundary because zombie persisted >= ZOMBIE_ACL_MS since t=24_500.
        assertEquals(
            Decision.ReloadBrEdr(Trigger.ZOMBIE_ACL, expectedMac),
            tracker.step(firstReloadAt + COOLDOWN_MS, zombie),
        )
        assertEquals(2, MAX_ZOMBIE_ATTEMPTS)

        // Attempt #3 is suppressed because MAX_ZOMBIE_ATTEMPTS (2) was reached without hidConnected.
        val secondReloadAt = firstReloadAt + COOLDOWN_MS
        assertEquals(Decision.None, tracker.step(secondReloadAt + 1_000L, zombie))
        assertEquals(Decision.None, tracker.step(secondReloadAt + COOLDOWN_MS + ZOMBIE_ACL_MS, zombie))

        // Once the controller connects cleanly, zombieAttempts resets to 0.
        val tHealthy = secondReloadAt + COOLDOWN_MS + ZOMBIE_ACL_MS + 1_000L
        assertEquals(Decision.None, tracker.step(tHealthy, healthy))
        assertEquals(Decision.None, tracker.step(tHealthy + 1_000L, zombie))
        assertEquals(
            Decision.ReloadBrEdr(Trigger.ZOMBIE_ACL, expectedMac),
            tracker.step(tHealthy + 1_000L + ZOMBIE_ACL_MS, zombie),
        )
    }

    @Test
    fun zombieAclClearsSawHidConnectedAndResetsWhenAclDrops() {
        val tracker = Tracker()
        val healthy = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = true)))
        val zombie = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = false)))
        val idle = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = false, hidConnected = false)))

        assertEquals(Decision.None, tracker.step(0L, healthy))
        // Brief zombie ACL < 3500 ms that drops back to idle resets zombie timer, while sawHidConnected triggers disconnect settle.
        assertEquals(Decision.None, tracker.step(1_000L, zombie))
        assertEquals(Decision.None, tracker.step(2_000L, idle))
        assertEquals(
            Decision.ReloadBrEdr(Trigger.AFTER_DISCONNECT, expectedMac),
            tracker.step(2_000L + DISCONNECT_SETTLE_MS, idle),
        )
    }

    @Test
    fun suppressesReloadWhileAudioActiveOrAnotherClassicHidConnectedOrAdapterOff() {
        val tracker = Tracker()
        val bothConnected = Snapshot(
            adapterOn = true,
            audioOrCallActive = false,
            devices = listOf(
                DeviceReading(controllerMac, isClassicHid = true, aclConnected = true, hidConnected = true),
                DeviceReading(secondMac, isClassicHid = true, aclConnected = true, hidConnected = true),
                DeviceReading("C5:71:65:C6:98:5C", isClassicHid = false, aclConnected = true, hidConnected = true),
            ),
        )
        assertEquals(Decision.None, tracker.step(0L, bothConnected))

        // Controller 1 disconnects, but Controller 2 (Classic HID) is still hidConnected -> must not disrupt Controller 2.
        val secondStillOn = Snapshot(
            adapterOn = true,
            audioOrCallActive = false,
            devices = listOf(
                DeviceReading(controllerMac, isClassicHid = true, aclConnected = false, hidConnected = false),
                DeviceReading(secondMac, isClassicHid = true, aclConnected = true, hidConnected = true),
                DeviceReading("C5:71:65:C6:98:5C", isClassicHid = false, aclConnected = true, hidConnected = true),
            ),
        )
        assertEquals(Decision.None, tracker.step(1_000L, secondStillOn))
        assertEquals(Decision.None, tracker.step(5_000L, secondStillOn))

        // Controller 2 also disconnects, while BLE keyboard ("isClassicHid = false") stays connected, EXCEPT audio is active.
        val audioBusy = Snapshot(
            adapterOn = true,
            audioOrCallActive = true,
            devices = listOf(
                DeviceReading(controllerMac, isClassicHid = true, aclConnected = false, hidConnected = false),
                DeviceReading(secondMac, isClassicHid = true, aclConnected = false, hidConnected = false),
                DeviceReading("C5:71:65:C6:98:5C", isClassicHid = false, aclConnected = true, hidConnected = true),
            ),
        )
        assertEquals(Decision.None, tracker.step(6_000L, audioBusy))
        assertEquals(Decision.None, tracker.step(10_000L, audioBusy))

        // Audio ends while BLE keyboard remains connected -> reloads once immediately (disconnect already settled).
        val quietWithBleOnly = audioBusy.copy(audioOrCallActive = false)
        assertEquals(Decision.ReloadBrEdr(Trigger.AFTER_DISCONNECT, expectedMac), tracker.step(11_000L, quietWithBleOnly))

        // Adapter turning off clears armed disconnect/zombie state so turning Bluetooth back on does not immediately re-bounce.
        assertEquals(Decision.None, tracker.step(40_000L, Snapshot(true, false, listOf(DeviceReading(controllerMac, true, true, true)))))
        assertEquals(Decision.None, tracker.step(41_000L, Snapshot(false, false, listOf(DeviceReading(controllerMac, true, false, false)))))
        assertEquals(Decision.None, tracker.step(45_000L, Snapshot(true, false, listOf(DeviceReading(controllerMac, true, false, false)))))
    }

    @Test
    fun forgetsUnbondedDeviceState() {
        val tracker = Tracker()
        val connected = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = true, hidConnected = true)))
        val unbonded = Snapshot(true, false, emptyList())
        val rebondedIdle = Snapshot(true, false, listOf(DeviceReading(controllerMac, true, aclConnected = false, hidConnected = false)))

        assertEquals(Decision.None, tracker.step(0L, connected))
        assertEquals(Decision.None, tracker.step(1_000L, unbonded))
        assertEquals(Decision.None, tracker.step(2_000L, rebondedIdle))
        assertEquals(Decision.None, tracker.step(10_000L, rebondedIdle))
    }
}
