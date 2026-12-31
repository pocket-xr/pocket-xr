package com.hayeco.flipspaces.spatial

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.hayeco.flipspaces.core.spatial.SoundHold

/**
 * Pauses what plays through the glasses while they change their view ([SoundHold]), by taking Android's audio focus for a
 * moment: apps pause for it, and most go on by themselves when it is given back.
 */
internal object GlassesSoundHold {
    private const val TAG = "GlassesDisplay"
    private const val BEAT_MS = 250L
    private const val BACK_MS = 2_000L

    private val hold = SoundHold()
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
    private val pause = request(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
    private var watching = false
    private var app: Context? = null

    private fun request(gain: Int) = AudioFocusRequest.Builder(gain).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener({ Log.i(TAG, "sound hold: audio focus changed to $it") }, main).build()

    /** Whether a change of view may be sent to the glasses now; asked each beat while one is wanted. Any thread. */
    @Synchronized
    fun mayChange(context: Context): Boolean {
        app = context.applicationContext
        val audio = context.getSystemService(AudioManager::class.java) ?: return true
        val before = hold.phase
        val may = hold.mayChange(SystemClock.elapsedRealtime(), hold.phase != SoundHold.Phase.HELD && audio.isMusicActive && throughGlasses(audio))
        if (hold.act == SoundHold.Act.PAUSE) {
            val taken = runCatching { audio.requestAudioFocus(pause) }.getOrNull()
            Log.i(TAG, "sound hold: sound is playing, so it is paused before the glasses change their view (audio focus ${if (taken == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "taken" else "refused: $taken"})")
            GlassesNotice.post(context.getString(com.hayeco.flipspaces.R.string.glasses_sound_pause), 3_000L)
        }
        if (before == SoundHold.Phase.STOPPING && may) Log.i(TAG, "sound hold: ${if (audio.isMusicActive) "sound still plays, the view changes anyway" else "sound has stopped"}, the view changes now")
        if (!watching) {
            watching = true
            main.postDelayed(::beat, BEAT_MS)
        }
        return may
    }

    @Synchronized
    private fun beat() {
        val c = app
        val audio = c?.getSystemService(AudioManager::class.java)
        if (audio == null) {
            watching = false
            return
        }
        if (!GlassesDisplayControl.viewWanted) {
            val before = hold.phase
            val act = hold.after(SystemClock.elapsedRealtime(), GlassesDisplayControl.backFor(BACK_MS) && (HeadTracker.fresh || !SpaceStore(c).headTracking), GlassesUsbList.read(c).any { com.hayeco.flipspaces.core.spatial.GlassesVendors.name(it.vendorId) != null })
            if (act == SoundHold.Act.DROP) {
                // Taken for good first, so the paused app does not go on out of the phone's own speaker.
                val forGood = request(AudioManager.AUDIOFOCUS_GAIN)
                runCatching { audio.requestAudioFocus(forGood) }
                runCatching { audio.abandonAudioFocusRequest(forGood) }
            }
            if (act != SoundHold.Act.NONE) {
                runCatching { audio.abandonAudioFocusRequest(pause) }
                Log.i(TAG, "sound hold: ${if (act == SoundHold.Act.RESUME) "the view is back, so sound may go on" else "the glasses are gone, so sound stays paused"} (head movement ${if (HeadTracker.fresh) "comes in" else "does not"})")
            }
            if (before == SoundHold.Phase.IDLE && hold.idle || act != SoundHold.Act.NONE) {
                watching = false
                return
            }
        }
        main.postDelayed(::beat, BEAT_MS)
    }

    /** Sound known to go to the phone's speaker or to headphones is left alone. */
    private fun throughGlasses(audio: AudioManager): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        val to = runCatching { audio.getAudioDevicesForAttributes(attributes) }.getOrNull().orEmpty()
        return to.isEmpty() || to.any { it.type !in elsewhere }
    }

    private val elsewhere = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
    )
}
