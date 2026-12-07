package com.touchbridge;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;

public final class SoundRescueListener {
    public interface Listener {
        void onRescue();

        void onError(String message);
    }

    private final Context context;
    private final String pin;
    private final Listener listener;
    private volatile boolean running;
    private Thread thread;
    private AudioRecord record;

    public SoundRescueListener(Context context, String pin, Listener listener) {
        this.context = context.getApplicationContext();
        this.pin = pin;
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    public void start() {
        if (running) {
            return;
        }
        if (!Permissions.hasMicrophone(context)) {
            listener.onError(context.getString(R.string.rescue_mic_permission));
            return;
        }
        int minBuffer = AudioRecord.getMinBufferSize(
                DtmfDetector.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            listener.onError("Audio input is not available");
            return;
        }
        int bufferSize = Math.max(minBuffer, DtmfDetector.BLOCK_SIZE * 4);
        try {
            record = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    DtmfDetector.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize);
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioRecord failed to initialize");
            }
            record.startRecording();
        } catch (Throwable error) {
            releaseRecord();
            listener.onError(error.getMessage() == null ? "Microphone unavailable" : error.getMessage());
            return;
        }

        running = true;
        thread = new Thread(this::readLoop, "TouchBridge-SoundRescue");
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        releaseRecord();
    }

    private void readLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        DtmfDetector detector = new DtmfDetector();
        StringBuilder history = new StringBuilder();
        String expected = "*#" + pin + "#";
        short[] buffer = new short[DtmfDetector.BLOCK_SIZE];
        long lastTrigger = 0L;
        try {
            while (running) {
                int read = record.read(buffer, 0, buffer.length);
                if (read < 0) {
                    throw new IllegalStateException("Microphone error " + read);
                }
                if (read == 0) {
                    continue;
                }
                String digits = detector.process(buffer, read);
                if (digits.isEmpty()) {
                    continue;
                }
                history.append(digits);
                if (history.length() > 32) {
                    history.delete(0, history.length() - 32);
                }
                if (history.toString().endsWith(expected)
                        && SystemClock.elapsedRealtime() - lastTrigger > 2500) {
                    lastTrigger = SystemClock.elapsedRealtime();
                    history.setLength(0);
                    listener.onRescue();
                }
            }
        } catch (Throwable error) {
            if (running) {
                listener.onError(error.getMessage() == null ? "Microphone stopped" : error.getMessage());
            }
        } finally {
            running = false;
            releaseRecord();
        }
    }

    private void releaseRecord() {
        AudioRecord local = record;
        record = null;
        if (local != null) {
            try {
                local.stop();
            } catch (Throwable ignored) {
            }
            try {
                local.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
