package com.hayeco.flipspaces.spatial

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.hayeco.flipspaces.core.spatial.AirImuFramer
import com.hayeco.flipspaces.core.spatial.AirImuProtocol
import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.HeadTrackingStatus
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportSource
import java.io.Closeable
import java.io.IOException
import android.os.SystemClock
import android.util.Log

/**
 * 1.1.12: the XREAL Air family's motion sensor over Android's USB host API ([AirImuProtocol]): the IMU's HID interface
 * claimed from the kernel, the start command written to it, and its 64 byte reports read from its interrupt endpoint.
 * Needs the user's USB permission for the glasses (Android's prompt, or the plug-in prompt's OK).
 */
class AirImuLink private constructor(
    private val manager: UsbManager,
    private val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val input: UsbEndpoint,
    readTimeoutMs: Int,
    /** mirrortest2: the XBX's controller, kept awake while the link is open; null on other glasses or when it didn't answer. */
    private val mcu: XbxMcu? = null,
) : ImuReportSource, Closeable {
    private val framer = AirImuFramer()
    private val buf = ByteArray(maxOf(AirImuProtocol.PACKET_BYTES, input.maxPacketSize))
    private val timeoutMs = readTimeoutMs

    /** For the log: the glasses and the interface the reports come from. */
    val label: String = "USB HID interface ${intf.id} of the ${glassesName(device)}"

    override val counts: FramerCounts get() = framer.counts
    override val noReportsHint: String = HeadTrackingStatus.AIR_FAMILY_HINT

    val timestampLine: String get() = framer.timestampLine

    override fun read(out: ArrayList<ImuReport>): Int {
        out.clear()
        val n = connection.bulkTransfer(input, buf, buf.size, timeoutMs)
        if (n < 0) {
            // A timeout and an unplug both read -1: only a device Android no longer lists is the end.
            return if (attached()) 0 else -1
        }
        if (n > 0) framer.append(buf, n, out)
        return n
    }

    private fun attached(): Boolean = runCatching { manager.deviceList.values.any { it.deviceName == device.deviceName } }.getOrDefault(false)

    override fun close() {
        runCatching { send(AirImuProtocol.streamCommand(on = false)) }
        runCatching { mcu?.close() }
        runCatching { connection.releaseInterface(intf) }
        runCatching { connection.close() }
    }

    private fun send(packet: ByteArray) = send(connection, intf, packet, timeoutMs)

    companion object {
        /** The first Air family glasses Android lists, or null. */
        fun find(context: Context): UsbDevice? =
            runCatching { manager(context).deviceList.values.firstOrNull { AirImuProtocol.isAir(it.vendorId, it.productId) } }.getOrNull()

        fun glassesName(device: UsbDevice): String =
            "%s (USB %04X:%04X)".format(java.util.Locale.ROOT, AirImuProtocol.modelName(device.productId) ?: "XREAL glasses", device.vendorId, device.productId)

        fun manager(context: Context): UsbManager = context.getSystemService(UsbManager::class.java)

        /**
         * Opens the IMU interface of [device] and starts its stream. Throws [IOException] with what went wrong, and the
         * interfaces Android lists, so the status and the log show it word for word.
         */
        fun open(context: Context, device: UsbDevice, readTimeoutMs: Int): AirImuLink {
            val manager = manager(context)
            if (!manager.hasPermission(device)) throw IOException("no USB permission for ${glassesName(device)}")
            val wanted = AirImuProtocol.imuInterface(device.productId)
            val intf = (0 until device.interfaceCount).map { device.getInterface(it) }.let { all ->
                all.firstOrNull { it.id == wanted && it.interfaceClass == UsbConstants.USB_CLASS_HID && inEndpoint(it) != null }
                    ?: throw IOException("no HID interface $wanted with an interrupt IN endpoint; Android lists: " + com.hayeco.flipspaces.hands.GlassesUsbAccess.interfaces(device).replace('\n', ';'))
            }
            val input = inEndpoint(intf)!!
            val connection = manager.openDevice(device) ?: throw IOException("Android would not open ${glassesName(device)}")
            if (!connection.claimInterface(intf, true)) {
                connection.close()
                throw IOException("could not claim HID interface ${intf.id} (another app may hold it)")
            }
            // mirrortest2: the XBX's IMU stays silent until its controller gets the handshake and the heartbeat.
            val mcu = if (AirImuProtocol.isXbx(device.productId)) XbxMcu.start(device, connection) else null
            val link = AirImuLink(manager, device, connection, intf, input, readTimeoutMs, mcu)
            val sent = send(connection, intf, AirImuProtocol.streamCommand(on = true), readTimeoutMs)
            if (!sent) {
                link.close()
                throw IOException("the start command to HID interface ${intf.id} was not accepted")
            }
            return link
        }

        internal fun inEndpoint(intf: UsbInterface): UsbEndpoint? = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
            .firstOrNull { it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_INT }

        private fun outEndpoint(intf: UsbInterface): UsbEndpoint? = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
            .firstOrNull { it.direction == UsbConstants.USB_DIR_OUT && it.type == UsbConstants.USB_ENDPOINT_XFER_INT }

        /** Writes [packet] to the interface's interrupt OUT endpoint, or without one as a HID SET_REPORT (output report). */
        internal fun send(connection: UsbDeviceConnection, intf: UsbInterface, packet: ByteArray, timeoutMs: Int): Boolean {
            val out = outEndpoint(intf)
            val n = if (out != null) {
                connection.bulkTransfer(out, packet, packet.size, timeoutMs)
            } else {
                connection.controlTransfer(0x21, 0x09, 0x0200, intf.id, packet, packet.size, timeoutMs)
            }
            return n == packet.size
        }
    }
}

/**
 * mirrortest2: the XBX A01 / A01+ controller on HID interface 0 ([AirImuProtocol.MCU_BOOTSTRAP]). The handshake, each
 * command waiting up to 2 s for any 0xFD frame back, then one heartbeat exactly every 100 ms on its own thread, reading
 * what the controller says in between so nothing piles up. It runs until [close] or a failed write. While it runs the
 * glasses' own buttons may not work (seen on the Steam Deck app). Not yet run on XBX glasses with Android.
 */
class XbxMcu private constructor(
    private val connection: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val input: UsbEndpoint,
) : Closeable {
    @Volatile private var running = true
    private val buf = ByteArray(maxOf(AirImuProtocol.PACKET_BYTES, input.maxPacketSize))
    private var beats = 0L
    private var answers = 0L

    private val thread = Thread({ beat() }, "xbx-heartbeat").apply { isDaemon = true }

    private fun beat() {
        var next = SystemClock.uptimeMillis()
        var since = next
        var counted = 0
        while (running) {
            val now = SystemClock.uptimeMillis()
            if (now >= next) {
                if (!AirImuLink.send(connection, intf, AirImuProtocol.mcuHeartbeat(SystemClock.elapsedRealtimeNanos()), WRITE_MS)) {
                    if (running) Log.w(TAG, "XBX controller: a heartbeat write failed after $beats; the heartbeat stops")
                    running = false
                    return
                }
                beats++
                counted++
                next += AirImuProtocol.MCU_HEARTBEAT_MS
                // Late (a slow write): no burst to catch up. A flood hung the Steam Deck tester's controller.
                if (next <= now) next = now + AirImuProtocol.MCU_HEARTBEAT_MS
            }
            if (now - since >= RATE_LOG_MS) {
                Log.i(TAG, "XBX controller: %.1f heartbeats a second, %d answers so far".format(java.util.Locale.ROOT, counted * 1000.0 / (now - since), answers))
                since = now
                counted = 0
            }
            val wait = (next - SystemClock.uptimeMillis()).coerceIn(1L, AirImuProtocol.MCU_HEARTBEAT_MS).toInt()
            val n = connection.bulkTransfer(input, buf, buf.size, wait)
            if (n > 0 && AirImuProtocol.isMcuFrame(buf, n)) answers++
        }
    }

    override fun close() {
        if (!running && !thread.isAlive) return
        running = false
        runCatching { thread.join(500) }
        runCatching { connection.releaseInterface(intf) }
        Log.i(TAG, "XBX controller: heartbeat stopped after $beats")
    }

    companion object {
        private const val TAG = "FlipSpaces/Head"
        private const val WRITE_MS = 200
        private const val RATE_LOG_MS = 60_000L

        /**
         * Claims interface 0 on [connection], sends the handshake and starts the heartbeat. Null, with the reason in the
         * log, when the interface is missing or the controller does not answer; the IMU is then asked without it.
         */
        fun start(device: UsbDevice, connection: UsbDeviceConnection): XbxMcu? {
            val name = AirImuLink.glassesName(device)
            val intf = (0 until device.interfaceCount).map { device.getInterface(it) }
                .firstOrNull { it.id == AirImuProtocol.XBX_MCU_INTERFACE && it.interfaceClass == UsbConstants.USB_CLASS_HID }
            val input = intf?.let { AirImuLink.inEndpoint(it) }
            if (intf == null || input == null) {
                Log.w(TAG, "XBX controller: $name has no HID interface ${AirImuProtocol.XBX_MCU_INTERFACE} with an IN endpoint; the IMU is asked without the heartbeat")
                return null
            }
            if (!connection.claimInterface(intf, true)) {
                Log.w(TAG, "XBX controller: could not claim interface ${intf.id} of $name; the IMU is asked without the heartbeat")
                return null
            }
            val buf = ByteArray(maxOf(AirImuProtocol.PACKET_BYTES, input.maxPacketSize))
            // Whatever was waiting from before.
            val drainEnd = SystemClock.uptimeMillis() + 200
            while (SystemClock.uptimeMillis() < drainEnd && connection.bulkTransfer(input, buf, buf.size, 50) > 0) Unit
            fun ask(frame: ByteArray): Boolean {
                if (!AirImuLink.send(connection, intf, frame, WRITE_MS)) return false
                val end = SystemClock.uptimeMillis() + AirImuProtocol.MCU_ANSWER_MS
                while (SystemClock.uptimeMillis() < end) {
                    val n = connection.bulkTransfer(input, buf, buf.size, 200)
                    if (n > 0 && AirImuProtocol.isMcuFrame(buf, n)) return true
                }
                return false
            }
            for ((id, data) in AirImuProtocol.MCU_BOOTSTRAP) {
                val ok = ask(AirImuProtocol.mcuCommand(id, data))
                Log.i(TAG, "XBX controller: command 0x%02x on interface %d: %s".format(java.util.Locale.ROOT, id, intf.id, if (ok) "answered" else "no answer"))
                if (!ok) {
                    runCatching { connection.releaseInterface(intf) }
                    Log.w(TAG, "XBX controller: $name did not answer the handshake; the IMU is asked without the heartbeat")
                    return null
                }
            }
            repeat(2) { ask(AirImuProtocol.mcuHeartbeat(SystemClock.elapsedRealtimeNanos())) }
            val mcu = XbxMcu(connection, intf, input)
            mcu.thread.start()
            Log.i(TAG, "XBX controller: handshake answered; heartbeat every ${AirImuProtocol.MCU_HEARTBEAT_MS} ms on interface ${intf.id} of $name (the glasses' own buttons may not work while it runs)")
            return mcu
        }
    }
}
