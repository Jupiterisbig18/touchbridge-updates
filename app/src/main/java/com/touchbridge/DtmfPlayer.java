package com.touchbridge;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Plays the DTMF rescue beacon. This is intentionally blocking, so call it
 * from a worker thread.
 */
public final class DtmfPlayer {
    private static final int SAMPLE_RATE = DtmfDetector.SAMPLE_RATE;
    private static final double TONE_SECONDS = 0.16;
    private static final double GAP_SECONDS = 0.20;
    private static final double LEAD_SECONDS = 0.30;
    private static final double REPEAT_GAP_SECONDS = 0.45;

    private DtmfPlayer() {
    }

    public static void play(String sequence, Runnable onDone) {
        Thread thread = new Thread(() -> {
            try {
                playBlocking(sequence);
            } catch (Throwable ignored) {
                // The UI already reports that the tone was attempted.
            } finally {
                if (onDone != null) {
                    onDone.run();
                }
            }
        }, "TouchBridge-DTMF");
        thread.start();
    }

    private static void playBlocking(String sequence) throws InterruptedException {
        short[] samples = synthesize(sequence);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.length * 2)
                .build();
        try {
            track.write(samples, 0, samples.length);
            track.play();
            long millis = (long) (samples.length * 1000.0 / SAMPLE_RATE) + 250;
            Thread.sleep(millis);
        } finally {
            try {
                track.stop();
            } catch (IllegalStateException ignored) {
            }
            track.release();
        }
    }

    private static short[] synthesize(String sequence) {
        int lead = (int) (SAMPLE_RATE * LEAD_SECONDS);
        int tone = (int) (SAMPLE_RATE * TONE_SECONDS);
        int gap = (int) (SAMPLE_RATE * GAP_SECONDS);
        int repeatGap = (int) (SAMPLE_RATE * REPEAT_GAP_SECONDS);
        int oneRepeat = lead + sequence.length() * (tone + gap);
        int repeats = 3;
        short[] out = new short[oneRepeat * repeats + repeatGap * (repeats - 1)];
        int cursor = lead;
        for (int r = 0; r < repeats; r++) {
            for (int d = 0; d < sequence.length(); d++) {
                double[] f = DtmfTone.frequencies(sequence.charAt(d));
                if (f == null) {
                    cursor += tone + gap;
                    continue;
                }
                for (int i = 0; i < tone; i++) {
                    double t = i / (double) SAMPLE_RATE;
                    double fade = 1.0;
                    int fadeSamples = 100;
                    if (i < fadeSamples) {
                        fade = i / (double) fadeSamples;
                    } else if (i > tone - fadeSamples) {
                        fade = Math.max(0.0, (tone - i) / (double) fadeSamples);
                    }
                    double value = 0.32 * fade
                            * (Math.sin(2.0 * Math.PI * f[0] * t)
                            + Math.sin(2.0 * Math.PI * f[1] * t));
                    value = Math.max(-1.0, Math.min(1.0, value));
                    out[cursor + i] = (short) (value * 32767.0);
                }
                cursor += tone + gap;
            }
            cursor += repeatGap;
        }
        return out;
    }
}
