package com.hayeco.flipspaces.pcscreen

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import com.hayeco.flipspaces.Log
import com.limelight.nvstream.jni.MoonBridge

/**
 * Unreleased (a tester with an Aura, 29 Dec 2026: a voice app on the Mac didn't hear them): the microphone while a PC
 * screen streams from a Mac with Pocket XR. Off by default ([PcScreenStore.microphone]).
 *
 * The voice is recorded here, made into Opus packets of 20 ms (microphone.c) and sent on the stream's own encrypted
 * control connection. Nothing is saved. It is sent only to a computer whose serverinfo says it takes it ([TAG_NAME],
 * Pocket XR for Mac): Sunshine, Apollo and Pocket XR for Windows have no such message.
 *
 * One thread of its own from [start] to [stop]; [stop] must return before the connection stops.
 */
class PcScreenMicrophone(private val context: Context, private val tag: String) {
    @Volatile private var running = true
    private val thread = Thread({ run() }, "PcScreen-mic")

    fun start() = thread.start()

    /** Ends recording now, without waiting. */
    fun quit() {
        running = false
    }

    /** Ends recording and waits for its thread (a read lasts 20 ms). Not on the main thread. */
    fun stop() {
        quit()
        runCatching { thread.join(1000) }
        if (thread.isAlive) Log.w(tag, "microphone: its thread did not end in 1 s")
    }

    private fun run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val handle = MoonBridge.micOpen()
        if (handle == 0L) {
            Log.w(tag, "microphone: no Opus encoder")
            return
        }
        var record: AudioRecord? = null
        var effects = emptyList<android.media.audiofx.AudioEffect>()
        try {
            record = open() ?: return
            effects = clean(record.audioSessionId)
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(tag, "microphone: Android did not start recording")
                return
            }
            send(record, handle)
        } catch (e: RuntimeException) {
            Log.w(tag, "microphone: stopped by $e")
        } finally {
            effects.forEach { runCatching { it.release() } }
            record?.let { runCatching { it.stop() }; it.release() }
            MoonBridge.micClose(handle)
        }
    }

    private fun send(record: AudioRecord, handle: Long) {
        val pcm = ShortArray(FRAME)
        var sent = 0
        var refused = 0
        var peak = 0
        var frames = 0
        val gaps = MicGaps()
        while (running) {
            var n = 0
            while (n < FRAME && running) {
                val r = record.read(pcm, n, FRAME - n)
                if (r < 0) {
                    Log.w(tag, "microphone: reading failed ($r)")
                    return
                }
                n += r
            }
            if (!running) break
            gaps.read(android.os.SystemClock.elapsedRealtimeNanos())
            peak = maxOf(peak, peak(pcm))
            if (MoonBridge.micSend(handle, pcm) == 1) sent++ else refused++
            // A second after the start, then every 10 s: enough for a log to say whether the glasses were heard.
            if (++frames == 50 || frames % 500 == 0) {
                val from = record.routedDevice?.let { describe(it) } ?: "an unknown device"
                // Android gives silence to an app it does not count as in use, or while another app has the microphone.
                val silenced = record.activeRecordingConfiguration?.isClientSilenced == true
                Log.i(tag, "microphone: from $from, $sent sent, $refused not sent, loudest $peak of 32767, ${gaps.line()}" + if (silenced) ", silenced by Android" else "")
                peak = 0
            }
        }
        Log.i(tag, "microphone: off after $sent packets")
    }

    @SuppressLint("MissingPermission") // [start] is only called with it ([decide])
    private fun open(): AudioRecord? {
        val inputs = context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()
        Log.i(tag, "microphone: inputs ${inputs.joinToString { describe(it) }}")
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME * 2 * 4)
        // For calls: the phone takes the sound it is playing (the computer's, out of the glasses) out of the voice.
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)) {
            val r = runCatching { AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
            if (r?.state != AudioRecord.STATE_INITIALIZED) {
                r?.release()
                continue
            }
            // Glasses on a phone's USB port are a USB microphone; on the Aura's puck the glasses are the device's own.
            inputs.getOrNull(preferred(inputs.map { it.type }))?.let { r.preferredDevice = it }
            Log.i(tag, "microphone: on, ${if (source == MediaRecorder.AudioSource.MIC) "plain" else "as for a call"}")
            return r
        }
        Log.w(tag, "microphone: Android opened no microphone")
        return null
    }

    private fun clean(session: Int): List<android.media.audiofx.AudioEffect> {
        val echo = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(session) }.getOrNull() else null
        val noise = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(session) }.getOrNull() else null
        runCatching { echo?.enabled = true }
        runCatching { noise?.enabled = true }
        Log.i(tag, "microphone: echo canceller ${if (echo != null) "on" else "none"}, noise suppressor ${if (noise != null) "on" else "none"}")
        return listOfNotNull(echo, noise)
    }

    private fun describe(d: AudioDeviceInfo) = "${d.productName} (type ${d.type})"

    /** What to do about the microphone as a stream starts. */
    enum class Choice { OFF, SEND, NO_PERMISSION, NO_VIRTUAL_MIC, NOT_THIS_COMPUTER }

    companion object {
        const val RATE = 48_000

        /** 20 ms, PX_MIC_FRAME in microphone.h. */
        const val FRAME = 960

        /** The serverinfo tag of Pocket XR for Mac (MicWire in the Mac app), and its values. */
        const val TAG_NAME = "PocketXrMic"
        const val READY = "ready"
        const val NO_DEVICE = "no-device"

        fun allowed(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** [offer]: the computer's [TAG_NAME], null when it has none. Only [Choice.SEND] records anything. */
        fun decide(wanted: Boolean, offer: String?, allowed: Boolean): Choice = when {
            !wanted -> Choice.OFF
            offer == NO_DEVICE -> Choice.NO_VIRTUAL_MIC
            offer != READY -> Choice.NOT_THIS_COMPUTER
            !allowed -> Choice.NO_PERMISSION
            else -> Choice.SEND
        }

        /** Whether to ask before connecting: only where the voice would be taken ([READY]), and only until it is [chosen]. */
        fun ask(chosen: Boolean, offer: String?): Boolean = !chosen && offer == READY

        /** Which of the inputs' types to ask for: a USB one, else none (-1, Android's own choice). */
        fun preferred(types: List<Int>): Int =
            types.indexOfFirst { it == AudioDeviceInfo.TYPE_USB_HEADSET || it == AudioDeviceInfo.TYPE_USB_DEVICE }

        fun peak(pcm: ShortArray): Int = pcm.maxOf { kotlin.math.abs(it.toInt()) }
    }
}

/**
 * Unreleased (a tester with an Aura, 31 Dec 2026: choppy at times, clear with the head still; which sound, and why, isn't
 * known): whether the voice was read in time, for the log. A packet is [PcScreenMicrophone.FRAME] samples, 20 ms.
 *
 * A long wait alone loses nothing, because Android keeps a few packets. Sound that was lost leaves the packets read
 * behind the clock for good, so "behind" that stays up after a long wait is a gap in the voice.
 */
internal class MicGaps {
    private var startNs = 0L
    private var lastNs = 0L
    private var packets = 0L
    private var longestNs = 0L
    private var late = 0

    /** A whole packet was read at [nowNs]. */
    fun read(nowNs: Long) {
        if (packets++ == 0L) startNs = nowNs
        else {
            val wait = nowNs - lastNs
            longestNs = maxOf(longestNs, wait)
            if (wait > LATE_NS) late++
        }
        lastNs = nowNs
    }

    /** The waits since the last call, and how far the packets are behind the clock since the first one. */
    fun line(): String {
        val behindNs = if (packets == 0L) 0L else lastNs - startNs - (packets - 1) * PACKET_NS
        val text = "longest wait ${longestNs / MS} ms, $late over ${LATE_NS / MS} ms, ${behindNs / MS} ms behind the clock"
        longestNs = 0
        late = 0
        return text
    }

    private companion object {
        const val MS = 1_000_000L
        const val PACKET_NS = 1_000_000_000L * PcScreenMicrophone.FRAME / PcScreenMicrophone.RATE

        /** Three packets: what the Mac keeps in hand is 60 ms too. */
        const val LATE_NS = 60 * MS
    }
}
