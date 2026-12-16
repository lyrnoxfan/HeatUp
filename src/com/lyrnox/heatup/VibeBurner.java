package com.lyrnox.heatup;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

public final class VibeBurner implements LoadModule {
    private static final long[] PATTERN = new long[]{0L, 320L, 120L, 320L, 120L, 480L, 160L};

    private final Context context;
    private volatile boolean requested;
    private volatile boolean active;
    private volatile String error = "";
    private Vibrator vibrator;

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

    @Override
    public void start() {
        stop();
        requested = true;
        error = "";
        Vibrator v = resolveVibrator();
        if (v == null || !v.hasVibrator()) {
            error = "设备无振动马达";
            active = false;
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                VibrationEffect effect = VibrationEffect.createWaveform(PATTERN, 0);
                v.vibrate(effect);
            } else {
                v.vibrate(PATTERN, 0);
            }
            active = true;
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            active = false;
        }
    }

    @Override
    public void stop() {
        Vibrator v = vibrator;
        if (v != null) {
            try {
                v.cancel();
            } catch (Throwable ignored) {
            }
        }
        active = false;
        requested = false;
        error = "";
    }

    @Override
    public boolean isRequested() {
        return requested;
    }

    @Override
    public boolean isRunning() {
        return active;
    }

    @Override
    public String getName() {
        return "振动";
    }

    @Override
    public String getState() {
        if (active) return STATE_RUNNING;
        if (requested && error != null && error.length() > 0) return STATE_UNAVAILABLE;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        if (active) return "振动";
        if (error != null && error.length() > 0) return "不可用: " + error;
        if (requested) return "启动中";
        return "停止";
    }

    public boolean isActive() {
        return active;
    }
}
