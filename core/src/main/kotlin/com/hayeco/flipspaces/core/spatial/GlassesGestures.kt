package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.64: taps on the frame ([GlassesTaps]) and the head shake ([GlassesShake]) read together from the glasses' motion
 * sensor, as the head reader did itself before. [feed] returns 2 to recenter (two taps or a shake), 3 to open or close
 * the launcher (three taps), else 0.
 *
 * While a shake is under way ([GlassesShake.busy]) its jolts are not taps (bridge test 6), so the taps so far are
 * dropped. Before, the head reader reset the taps there, which also asked half a second of warm-up after it, so a
 * double tap within 1.3 s of any brisk turn was lost.
 */
class GlassesGestures(onLog: ((String) -> Unit)? = null) {
    val taps = GlassesTaps(onLog)
    val shake = GlassesShake(onLog)

    /** The Tap sensitivity slider, 25 to 300 %, for both. */
    var sensitivity: Int
        get() = taps.sensitivity
        set(value) {
            taps.sensitivity = value
            shake.sensitivity = value
        }

    fun reset() {
        taps.reset()
        shake.reset()
    }

    /** One report: [t] seconds, [gyro] rad/s, [accel] m/s2. */
    fun feed(t: Double, gyro: Vec3, accel: Vec3): Int {
        val shook = shake.feed(t, gyro, accel)
        val n = taps.feed(t, gyro, accel)
        if (shook || shake.busy(t)) {
            taps.dropRun(t)
            return if (shook) 2 else 0
        }
        return n
    }
}
