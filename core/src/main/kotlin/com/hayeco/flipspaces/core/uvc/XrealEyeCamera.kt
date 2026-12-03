package com.hayeco.flipspaces.core.uvc

import com.hayeco.flipspaces.core.spatial.GlassesSetup

/**
 * The XREAL Eye, the camera that clips onto the XREAL One and One Pro, as the glasses' hand camera. What is known comes
 * from the standalone Eye camera test on MrPopkorn's One with the Eye (Galaxy S23 Ultra, eye-camera-test 0.5,
 * 30 November 2026):
 *
 * - From cold the glasses list no camera on USB (GetUsbConfigAll reads uvc0 2). XRCam's SetUsbConfigAll with "enable"
 *   ([com.hayeco.flipspaces.core.spatial.XrealHidControl.eyeCamera]) takes them off USB; they came back 3.2 s later
 *   with a UVC 1.0 camera: control interface #9, streaming interface #10, bulk endpoint 0x89 with 512 B packets.
 * - It offers HEVC 2048x1512 and 1920x1080 up to 60 fps, and MJPEG. HEVC 1920x1080 at 30 fps gave the first picture
 *   0.7 s after reading started, and 439 of 452 frames were shown in 14 s with c2.qti.hevc.decoder. MJPEG was not tried.
 * - It streamed only with the streaming interface's alternate setting 0 selected before the probe and commit
 *   ([selectsAltBeforeProbe]). Selecting it after the commit, as Pocket XR does for the Aura, stopped the stream.
 *
 * Hand tracking with the Eye is untested: the project has no One, and the test above showed pictures, not hands.
 */
object XrealEyeCamera {
    const val XREAL_VENDOR = 0x3318
    const val AURA_PRODUCT = 0x043A

    /** The mode the Eye camera test proved: HEVC 1920x1080 at 30 fps. */
    const val WIDTH = 1920
    const val HEIGHT = 1080
    const val FPS = 30.0

    /** The glasses came back with the camera 3.2 s after the set; this leaves room for a slower phone or hub. */
    const val REENUMERATE_TIMEOUT_MS = 12_000L

    /** How often one hand tracking session may send the camera-on set (a replug turns the camera off again). */
    const val MAX_TURN_ONS = 3

    private val HEVC = setOf("HEVC", "H265", "HVC1")

    /** An XREAL One series product (One, One Pro, 1S, One Pro+), which can carry the Eye. Never the Aura. */
    fun isOneSeries(vendorId: Int, productId: Int): Boolean =
        vendorId == XREAL_VENDOR && productId != AURA_PRODUCT && productId in GlassesSetup.ONE_SERIES_PRODUCTS

    /**
     * Whether the camera set with "enable" may go to these glasses: only the One series. A set with "enable" took
     * Mike's Aura off USB until a replug (15 November 2026), so the Aura (0x043A) never gets it.
     */
    fun mayEnable(vendorId: Int, productId: Int): Boolean = isOneSeries(vendorId, productId)

    /** The Eye needs alternate setting 0 before the probe; other cameras keep the order proven on the Aura. */
    fun selectsAltBeforeProbe(vendorId: Int, productId: Int): Boolean = isOneSeries(vendorId, productId)

    /**
     * What to stream from the Eye: HEVC 1920x1080 at the rate nearest 30 fps; else the HEVC landscape size nearest
     * 1920 wide; else what [UvcFormatChooser] picks for any camera.
     */
    fun choose(formats: List<UvcFormat>): UvcChoice? {
        val hevc = formats.filter { it.fourcc.uppercase() in HEVC }
        for (format in hevc) {
            val frame = format.frames.firstOrNull { it.width == WIDTH && it.height == HEIGHT } ?: continue
            return UvcChoice(format, frame, intervalNear(frame, FPS))
        }
        for (format in hevc) {
            val frame = format.frames.filter { it.width >= it.height }.minByOrNull { kotlin.math.abs(it.width - WIDTH) } ?: continue
            return UvcChoice(format, frame, intervalNear(frame, FPS))
        }
        return UvcFormatChooser.choose(formats)
    }

    /** The frame interval (100 ns units) nearest [fps] that the frame offers. */
    fun intervalNear(frame: UvcFrame, fps: Double): Long {
        val want = (1e7 / fps).toLong()
        if (frame.continuous && frame.intervalUnits.size == 3) {
            val (min, max, step) = frame.intervalUnits
            val s = step.coerceAtLeast(1)
            val clamped = want.coerceIn(min, max)
            return (min + ((clamped - min + s / 2) / s) * s).coerceIn(min, max)
        }
        val offered = (frame.intervalUnits + frame.defaultIntervalUnits).filter { it > 0 }
        return offered.minByOrNull { kotlin.math.abs(it - want) } ?: want
    }

    /**
     * Whether to send the camera-on set now (Mike, 30 November 2026: only on a tap). [tapped] is a start the user
     * tapped (Start on the Hands screen or the trackpad gesture button), not the plug-in auto start or PC VR, so
     * plugging in never takes the glasses off USB. [hasVideo]: the glasses already list a camera, so there is nothing
     * to turn on.
     */
    fun shouldTurnOn(tapped: Boolean, vendorId: Int, productId: Int, hasVideo: Boolean, turnOnsSoFar: Int): Boolean =
        tapped && !hasVideo && mayEnable(vendorId, productId) && turnOnsSoFar < MAX_TURN_ONS

    /**
     * Whether to send the camera-off set when hands stop (Mike, 30 November 2026: off only if Pocket XR turned it on).
     * [turnedOnByUs] is true only after Pocket XR sent the on set to glasses that listed no camera.
     */
    fun shouldTurnOff(turnedOnByUs: Boolean, vendorId: Int, productId: Int): Boolean =
        turnedOnByUs && mayEnable(vendorId, productId)

    /**
     * How long the Eye's camera needs on USB before its stream is started (XREAL Eye test 4, MrPopkorn's One, 1 December
     * 2026). Every stream started 0.4 to 2.2 s after the camera appeared gave 3 frames of 322 bytes and stalled, and the
     * camera stayed that way until it was turned off; every stream started 13 s or more after it appeared ran (13, 13.4,
     * 16 and 19 s in his logs). 13 s is the shortest wait seen to work; a shorter one is untested.
     */
    const val SETTLE_MS = 13_000L

    /** How long to wait now before the first stream, the camera having appeared on USB at [cameraUpAtMs] (null: unknown). */
    fun settleWaitMs(cameraUpAtMs: Long?, nowMs: Long): Long =
        if (cameraUpAtMs == null) 0L else (cameraUpAtMs + SETTLE_MS - nowMs).coerceIn(0L, SETTLE_MS)

    /**
     * XREAL Eye test 6 (MrPopkorn's log, 2 December 2026): the Eye stopped sending pictures after streams of 1.7 and
     * 2.3 minutes, and in every log so far (5 stops) each new stream started 250 ms after a stop got 3 frames and
     * stalled (15 of 15), as streams started right after the camera appeared did. So the settle wait also counts from
     * the last stop: the later of the two. Untested whether a rest brings the picture back.
     */
    /**
     * XREAL Eye test 6 (MrPopkorn: "when we toggle on the hand tracking ... we could see through the glasses a small
     * loading bar until the hand tracking is ready"): the whole seconds left of a settle wait of [waitMs], for the line
     * said on the glasses; at least 1 while any wait is left.
     */
    fun secondsLeft(waitMs: Long): Int = if (waitMs <= 0L) 0 else ((waitMs + 999L) / 1000L).toInt()

    fun settleFromMs(cameraUpAtMs: Long?, stoppedAtMs: Long?): Long? = when {
        cameraUpAtMs == null -> stoppedAtMs
        stoppedAtMs == null -> cameraUpAtMs
        else -> maxOf(cameraUpAtMs, stoppedAtMs)
    }

    /** A stream that ended with fewer frames than this counts as short (MrPopkorn's stalled Eye: 3 frames a try). */
    const val SHORT_STREAM_FRAMES = 30

    /**
     * Short streams in a row before the camera is turned off and on again. 2 from Eye test 7: each try now waits
     * [SETTLE_MS] first, so two short ones are about half a minute.
     */
    const val SHORT_STREAMS_BEFORE_RESTART = 2

    /** Camera restarts a hands session may make. */
    const val MAX_RESTARTS = 2

    /**
     * Whether to turn the Eye's camera off and on again (XREAL Eye test build, MrPopkorn's One, 1 December 2026: after
     * 5.7 minutes and 17,506 frames the Eye stopped, and every reconnect after that got 3 frames of 322 bytes and
     * stalled, 2.4 s a try, until hands were stopped). Only in a session the user tapped, which may turn it on again,
     * after [SHORT_STREAMS_BEFORE_RESTART] short streams in a row, at most [MAX_RESTARTS] times. Whether a restart
     * brings the picture back is untested.
     */
    fun shouldRestartCamera(tapped: Boolean, vendorId: Int, productId: Int, shortStreamsInARow: Int, restartsSoFar: Int): Boolean =
        tapped && mayEnable(vendorId, productId) && shortStreamsInARow >= SHORT_STREAMS_BEFORE_RESTART && restartsSoFar < MAX_RESTARTS

    /** Counts short streams in a row: [frames] from the stream that just ended, [before] the count so far. */
    fun shortStreams(before: Int, frames: Long): Int = if (frames < SHORT_STREAM_FRAMES) before + 1 else 0
}
