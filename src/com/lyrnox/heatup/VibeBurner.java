package com.lyrnox.heatup;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

public final class VibeBurner {
    private static final long[] PATTERN = new long[]{0L, 320L, 120L, 320L, 120L, 480L, 160L};

    private final Context context;
    private Vibrator vibrator;
    private boolean active;

    public VibeBurner(Context context) {
        this.context = context.getApplicationContext();
    }

    private Vibrator resolveVibrator() {
        if (vibrator == null) {
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    VibratorManager manager = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                    if (manager != null) vibrator = manager.getDefaultVibrator();
                } catch (Throwable ignored) {
                }
            }
            if (vibrator == null) {
                try {
                    vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
                } catch (Throwable ignored) {
                }
            }
        }
        return vibrator;
    }

    public boolean start() {
        stop();
        Vibrator v = resolveVibrator();
        if (v == null || !v.hasVibrator()) return false;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                VibrationEffect effect = VibrationEffect.createWaveform(PATTERN, 0);
                v.vibrate(effect);
            } else {
                v.vibrate(PATTERN, 0);
            }
            active = true;
        } catch (Throwable t) {
            active = false;
        }
        return active;
    }

    public void stop() {
        Vibrator v = vibrator;
        if (v != null) {
            try {
                v.cancel();
            } catch (Throwable ignored) {
            }
        }
        active = false;
    }

    public boolean isActive() {
        return active;
    }
}
