package com.lyrnox.heatup;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.Random;

public final class SpeakerBurner {
    private static final int SAMPLE_RATE = 44100;

    private final Context context;
    private volatile boolean running;
    private volatile AudioTrack track;
    private Thread thread;
    private AudioManager audioManager;
    private int previousVolume = -1;

    public SpeakerBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean start() {
        stop();
        try {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager != null) {
                try {
                    int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);
                } catch (Throwable ignored) {
                    previousVolume = -1;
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
            AudioTrack audioTrack = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (audioTrack.getState() != AudioTrack.STATE_INITIALIZED) {
                audioTrack.release();
                restoreVolume();
                return false;
            }
            audioTrack.setVolume(1.0f);
            audioTrack.play();
            track = audioTrack;
            running = true;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    pump(audioTrack);
                }
            }, "HeatAudio");
            t.setDaemon(true);
            thread = t;
            t.start();
            return true;
        } catch (Throwable t) {
            stop();
            return false;
        }
    }

    private void pump(AudioTrack audioTrack) {
        short[] buffer = new short[2048];
        Random random = new Random(20261216L);
        double phase = 0.0;
        double step = 2.0 * Math.PI * 90.0 / SAMPLE_RATE;
        while (running) {
            for (int i = 0; i < buffer.length; i++) {
                double low = Math.sin(phase) * 0.55 + Math.sin(phase * 2.0) * 0.25;
                double noise = (random.nextDouble() * 2.0 - 1.0) * 0.20;
                double sample = Math.max(-1.0, Math.min(1.0, (low + noise) * 0.95));
                buffer[i] = (short) (sample * 32767.0);
                phase += step;
                if (phase > Math.PI * 2.0) phase -= Math.PI * 2.0;
            }
            try {
                int written = audioTrack.write(buffer, 0, buffer.length);
                if (written < 0) break;
            } catch (Throwable t) {
                break;
            }
        }
    }

    public void stop() {
        running = false;
        AudioTrack current = track;
        track = null;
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
        Thread t = thread;
        thread = null;
        if (t != null) {
            try {
                t.join(350L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        restoreVolume();
    }

    private void restoreVolume() {
        if (audioManager != null && previousVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previousVolume, 0);
            } catch (Throwable ignored) {
            }
        }
        previousVolume = -1;
    }

    public boolean isActive() {
        return running && track != null;
    }
}
