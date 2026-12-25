package com.lyrnox.heatup;

public final class HeatConfig {
    public static final int MODE_GENTLE = 0;
    public static final int MODE_FAST = 1;
    public static final int MODE_EXTREME = 2;

    public final int mode;
    public final boolean network;
    public final boolean vibrate;
    public final boolean maxBrightness;
    public final boolean speaker;
    public final boolean torch;
    public final boolean cpuEnabled;
    public final boolean gpuEnabled;
    public final int intensityPercent;
    public final boolean rootBoost;
    public final int durationMin;
    public final float tempLimit;

    public HeatConfig(int mode, boolean network, boolean vibrate, boolean maxBrightness,
                      boolean speaker, boolean torch, int durationMin, float tempLimit) {
        this(mode, true, clampMode(mode) != MODE_GENTLE, network, vibrate, maxBrightness,
                speaker, torch, 100, false, durationMin, tempLimit);
    }

    public HeatConfig(int mode, boolean cpuEnabled, boolean gpuEnabled, boolean network,
                      boolean vibrate, boolean maxBrightness, boolean speaker, boolean torch,
                      int intensityPercent, boolean rootBoost, int durationMin, float tempLimit) {
        this.mode = clampMode(mode);
        this.cpuEnabled = cpuEnabled;
        this.gpuEnabled = gpuEnabled;
        this.network = network;
        this.vibrate = vibrate;
        this.maxBrightness = maxBrightness;
        this.speaker = speaker;
        this.torch = torch;
        this.intensityPercent = Math.max(10, Math.min(100, intensityPercent));
        this.rootBoost = rootBoost;
        this.durationMin = Math.max(0, durationMin);
        this.tempLimit = !Float.isFinite(tempLimit) ? 45f
                : tempLimit <= 0f ? 0f : Math.max(35f, Math.min(60f, tempLimit));
    }

    public boolean hasLoad() {
        return cpuEnabled || (gpuEnabled && mode != MODE_GENTLE) || network
                || vibrate || maxBrightness || speaker || torch;
    }

    public static int clampMode(int mode) {
        if (mode < MODE_GENTLE) return MODE_GENTLE;
        if (mode > MODE_EXTREME) return MODE_EXTREME;
        return mode;
    }

    public static String modeName(int mode) {
        switch (clampMode(mode)) {
            case MODE_GENTLE:
                return "温和";
            case MODE_EXTREME:
                return "烤机";
            default:
                return "极速";
        }
    }

    public static int threadsForMode(int mode, int cores) {
        int c = Math.max(1, cores);
        switch (clampMode(mode)) {
            case MODE_GENTLE:
                return Math.max(2, c / 2);
            case MODE_EXTREME:
                return c * 2;
            default:
                return c;
        }
    }
}
