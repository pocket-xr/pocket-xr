package com.limelight.binding.audio;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.os.Build;

import com.limelight.LimeLog;
import com.limelight.nvstream.av.audio.AudioRenderer;
import com.limelight.nvstream.jni.MoonBridge;

public class AndroidAudioRenderer implements AudioRenderer {

    private final Context context;
    private final boolean enableAudioFx;

    private AudioTrack track;

    // Pocket XR (PC screens, 18 Nov 2026): on a Galaxy Z Flip7 with XREAL Aura glasses, a low-latency (FAST) track on
    // the glasses' USB audio was created and started but played nothing: writes backed up ("Too much pending audio
    // data") and no sound came. If a low-latency track's play position has not moved half a second after the first
    // write, it is replaced by a standard one with the larger buffer. A peak level is logged every 5 s, so silence from
    // the host can be told from a track that does not play.
    private int channelConfigUsed, sampleRateUsed, largeBufferSize;
    private boolean lowLatencyUsed;
    private long firstWriteMs;
    private int lastHead = -1;
    private boolean fellBack;
    private int peak;
    private long peakSinceMs;
    // Pocket XR (an Aura tester, 31 Dec 2026: choppy at times, clear with the head still; which sound, and why, isn't
    // known): with the peak, how often the track ran out of sound and the longest wait for more of it to come in.
    private int underrunsLogged;
    private long lastSoundMs, longestWaitMs;

    public AndroidAudioRenderer(Context context, boolean enableAudioFx) {
        this.context = context;
        this.enableAudioFx = enableAudioFx;
    }

    private AudioTrack createAudioTrack(int channelConfig, int sampleRate, int bufferSize, boolean lowLatency) {
        AudioAttributes.Builder attributesBuilder = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME);
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(channelConfig)
                .build();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            // Use FLAG_LOW_LATENCY on L through N
            if (lowLatency) {
                attributesBuilder.setFlags(AudioAttributes.FLAG_LOW_LATENCY);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioTrack.Builder trackBuilder = new AudioTrack.Builder()
                    .setAudioFormat(format)
                    .setAudioAttributes(attributesBuilder.build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufferSize);

            // Use PERFORMANCE_MODE_LOW_LATENCY on O and later
            if (lowLatency) {
                trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            }

            return trackBuilder.build();
        }
        else {
            return new AudioTrack(attributesBuilder.build(),
                    format,
                    bufferSize,
                    AudioTrack.MODE_STREAM,
                    AudioManager.AUDIO_SESSION_ID_GENERATE);
        }
    }

    @Override
    public int setup(MoonBridge.AudioConfiguration audioConfiguration, int sampleRate, int samplesPerFrame) {
        int channelConfig;
        int bytesPerFrame;

        switch (audioConfiguration.channelCount)
        {
            case 2:
                channelConfig = AudioFormat.CHANNEL_OUT_STEREO;
                break;
            case 4:
                channelConfig = AudioFormat.CHANNEL_OUT_QUAD;
                break;
            case 6:
                channelConfig = AudioFormat.CHANNEL_OUT_5POINT1;
                break;
            case 8:
                // AudioFormat.CHANNEL_OUT_7POINT1_SURROUND isn't available until Android 6.0,
                // yet the CHANNEL_OUT_SIDE_LEFT and CHANNEL_OUT_SIDE_RIGHT constants were added
                // in 5.0, so just hardcode the constant so we can work on Lollipop.
                channelConfig = 0x000018fc; // AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
                break;
            default:
                LimeLog.severe("Decoder returned unhandled channel count");
                return -1;
        }

        LimeLog.info("Audio channel config: "+String.format("0x%X", channelConfig));

        bytesPerFrame = audioConfiguration.channelCount * samplesPerFrame * 2;

        // We're not supposed to request less than the minimum
        // buffer size for our buffer, but it appears that we can
        // do this on many devices and it lowers audio latency.
        // We'll try the small buffer size first and if it fails,
        // use the recommended larger buffer size.

        // Pocket XR: the low-latency tries (0 and 1) are skipped. On the Flip7 with the XREAL Aura, a low-latency track
        // went to the glasses' USB audio through the fast mixer at full volume and its play position moved, yet the
        // glasses gave no sound (18 Nov 2026). Standard tracks are what other apps play through the glasses.
        for (int i = 2; i < 4; i++) {
            boolean lowLatency;
            int bufferSize;

            // We will try:
            // 1) Small buffer, low latency mode
            // 2) Large buffer, low latency mode
            // 3) Small buffer, standard mode
            // 4) Large buffer, standard mode

            switch (i) {
                case 0:
                case 1:
                    lowLatency = true;
                    break;
                case 2:
                case 3:
                    lowLatency = false;
                    break;
                default:
                    // Unreachable
                    throw new IllegalStateException();
            }

            switch (i) {
                case 0:
                case 2:
                    bufferSize = bytesPerFrame * 2;
                    break;

                case 1:
                case 3:
                    // Try the larger buffer size
                    bufferSize = Math.max(AudioTrack.getMinBufferSize(sampleRate,
                            channelConfig,
                            AudioFormat.ENCODING_PCM_16BIT),
                            bytesPerFrame * 2);

                    // Round to next frame
                    bufferSize = (((bufferSize + (bytesPerFrame - 1)) / bytesPerFrame) * bytesPerFrame);
                    break;
                default:
                    // Unreachable
                    throw new IllegalStateException();
            }

            // Skip low latency options if hardware sample rate doesn't match the content
            if (AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC) != sampleRate && lowLatency) {
                continue;
            }

            // Skip low latency options when using audio effects, since low latency mode
            // precludes the use of the audio effect pipeline (as of Android 13).
            if (enableAudioFx && lowLatency) {
                continue;
            }

            try {
                track = createAudioTrack(channelConfig, sampleRate, bufferSize, lowLatency);
                track.play();
                channelConfigUsed = channelConfig;
                sampleRateUsed = sampleRate;
                lowLatencyUsed = lowLatency;
                int minSize = Math.max(AudioTrack.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT), bytesPerFrame * 2);
                largeBufferSize = ((minSize + (bytesPerFrame - 1)) / bytesPerFrame) * bytesPerFrame;

                // Successfully created working AudioTrack. We're done here.
                LimeLog.info("Audio track configuration: "+bufferSize+" "+lowLatency);
                break;
            } catch (Exception e) {
                // Try to release the AudioTrack if we got far enough
                e.printStackTrace();
                try {
                    if (track != null) {
                        track.release();
                        track = null;
                    }
                } catch (Exception ignored) {}
            }
        }

        if (track == null) {
            // Couldn't create any audio track for playback
            return -2;
        }

        return 0;
    }

    @Override
    public void playDecodedAudio(short[] audioData) {
        // Pocket XR: sound came with no track to play it on (Play crash report, 1.9.0, XREAL Aura). It is dropped.
        AudioTrack track = this.track;
        if (track == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        for (short v : audioData) { int a = Math.abs((int) v); if (a > peak) peak = a; }
        if (peakSinceMs == 0) peakSinceMs = now;
        if (lastSoundMs != 0) longestWaitMs = Math.max(longestWaitMs, now - lastSoundMs);
        lastSoundMs = now;
        if (now - peakSinceMs >= 5000) {
            int underruns = track.getUnderrunCount();
            LimeLog.info("Audio peak over 5 s: " + peak + " of 32767, play position " + track.getPlaybackHeadPosition() + (lowLatencyUsed ? " (low latency)" : " (standard)")
                    + ", ran out " + Math.max(0, underruns - underrunsLogged) + " times, longest wait for sound " + longestWaitMs + " ms");
            underrunsLogged = underruns;
            longestWaitMs = 0;
            peak = 0;
            peakSinceMs = now;
        }
        if (lowLatencyUsed && !fellBack) {
            int head = track.getPlaybackHeadPosition();
            if (firstWriteMs == 0) firstWriteMs = now;
            if (head != lastHead && lastHead != -1 && head > 0) {
                fellBack = true; // it plays: keep it
            } else if (now - firstWriteMs > 500 && head == 0) {
                fellBack = true;
                LimeLog.warning("Low-latency audio track is not playing after 500 ms; using a standard track");
                try {
                    AudioTrack old = track;
                    track = createAudioTrack(channelConfigUsed, sampleRateUsed, largeBufferSize, false);
                    this.track = track;
                    track.play();
                    lowLatencyUsed = false;
                    underrunsLogged = 0; // the new track counts from 0
                    old.pause();
                    old.flush();
                    old.release();
                } catch (Exception e) {
                    LimeLog.warning("Standard audio track failed: " + e);
                }
            }
            lastHead = head;
        }
        // Only queue up to 40 ms of pending audio data in addition to what AudioTrack is buffering for us.
        if (MoonBridge.getPendingAudioDuration() < 40) {
            // This will block until the write is completed. That can cause a backlog
            // of pending audio data, so we do the above check to be able to bound
            // latency at 40 ms in that situation.
            track.write(audioData, 0, audioData.length);
        }
        else {
            LimeLog.info("Too much pending audio data: " + MoonBridge.getPendingAudioDuration() +" ms");
        }
    }

    @Override
    public void start() {
        if (enableAudioFx) {
            // Open an audio effect control session to allow equalizers to apply audio effects
            Intent i = new Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
            i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, track.getAudioSessionId());
            i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.getPackageName());
            i.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_GAME);
            context.sendBroadcast(i);
        }
    }

    @Override
    public void stop() {
        if (enableAudioFx) {
            // Close our audio effect control session when we're stopping
            Intent i = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
            i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, track.getAudioSessionId());
            i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.getPackageName());
            context.sendBroadcast(i);
        }
    }

    @Override
    public void cleanup() {
        if (track == null) return;
        // Immediately drop all pending data
        track.pause();
        track.flush();

        track.release();
    }
}
