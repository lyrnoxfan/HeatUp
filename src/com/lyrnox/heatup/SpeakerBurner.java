package com.lyrnox.heatup;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.Random;

public final class SpeakerBurner implements LoadModule {
    private static final int SAMPLE_RATE = 44100;

    private final Context context;
    private final Object resourceLock = new Object();
    private volatile boolean requested;
    private volatile boolean running;
    private volatile boolean active;
    private volatile boolean pumpAlive;
    private volatile String error = "";
    private volatile AudioTrack track;
    private Thread thread;
    private AudioManager audioManager;
    private int previousVolume = -1;

    public SpeakerBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public synchronized void start() {
        stop();
        requested = true;
        error = "";
        active = false;
        pumpAlive = false;
        try {
            AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            synchronized (resourceLock) {
                audioManager = manager;
                if (audioManager != null) {
                    try {
                        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                        previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);
                    } catch (Throwable ignored) {
                        previousVolume = -1;
                    }
                }
            }

            int minBuffer = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(minBuffer > 0 ? minBuffer : 4096, 4096);

            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            final AudioTrack audioTrack = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (audioTrack.getState() != AudioTrack.STATE_INITIALIZED) {
                audioTrack.release();
                synchronized (resourceLock) {
                    restoreVolumeLocked();
                }
                error = "AudioTrack 初始化失败";
                return;
            }
            audioTrack.setVolume(1.0f);
            audioTrack.play();
            synchronized (resourceLock) {
                track = audioTrack;
            }
            running = true;
            pumpAlive = true;
            active = true;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    pump(audioTrack);
                }
            }, "HeatAudio");
            t.setDaemon(true);
            thread = t;
            t.start();
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            cleanupTrack();
            synchronized (resourceLock) {
                restoreVolumeLocked();
            }
            running = false;
            active = false;
            pumpAlive = false;
        }
    }

    private void pump(AudioTrack audioTrack) {
        short[] buffer = new short[2048];
        Random random = new Random(20261216L);
        double phase = 0.0;
        double step = 2.0 * Math.PI * 90.0 / SAMPLE_RATE;
        boolean failed = false;
        try {
            while (running) {
                for (int i = 0; i < buffer.length; i++) {
                    double low = Math.sin(phase) * 0.55 + Math.sin(phase * 2.0) * 0.25;
                    double noise = (random.nextDouble() * 2.0 - 1.0) * 0.20;
                    double sample = Math.max(-1.0, Math.min(1.0, (low + noise) * 0.95));
                    buffer[i] = (short) (sample * 32767.0);
                    phase += step;
                    if (phase > Math.PI * 2.0) phase -= Math.PI * 2.0;
                }
                int written = audioTrack.write(buffer, 0, buffer.length);
                if (written < 0) {
                    if (running) {
                        error = "AudioTrack write error " + written;
                        failed = true;
                    }
                    break;
                }
            }
        } catch (Throwable t) {
            if (running) {
                error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                failed = true;
            }
        } finally {
            pumpAlive = false;
            if (failed) {
                running = false;
                active = false;
                cleanupTrack();
                synchronized (resourceLock) {
                    restoreVolumeLocked();
                }
            }
        }
    }

    private void cleanupTrack() {
        AudioTrack current;
        synchronized (resourceLock) {
            current = track;
            track = null;
        }
        if (current != null) {
            try {
                current.pause();
            } catch (Throwable ignored) {
            }
            try {
                current.flush();
            } catch (Throwable ignored) {
            }
            try {
                current.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void restoreVolumeLocked() {
        if (audioManager != null && previousVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0);
            } catch (Throwable ignored) {
            }
        }
        previousVolume = -1;
    }

    @Override
    public synchronized void stop() {
        running = false;
        requested = false;
        cleanupTrack();
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        active = false;
        pumpAlive = false;
        error = "";
        synchronized (resourceLock) {
            restoreVolumeLocked();
        }
    }

    @Override
    public boolean isRequested() {
        return requested;
    }

    @Override
    public boolean isRunning() {
        return running && active && pumpAlive;
    }

    @Override
    public String getName() {
        return "扬声器";
    }

    @Override
    public String getState() {
        if (isRunning()) return STATE_RUNNING;
        if (requested && error != null && error.length() > 0) return STATE_UNAVAILABLE;
        if (requested) return STATE_STARTING;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        if (isRunning()) return "扬声器 90Hz";
        if (error != null && error.length() > 0) return "不可用: " + error;
        if (requested) return "启动中";
        return "停止";
    }

    public boolean isActive() {
        return isRunning();
    }
}
