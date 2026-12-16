package com.lyrnox.heatup;

/**
 * Derived, validated per-module load parameters. No Android dependencies.
 */
public final class LoadSettings {
    public final int cpuThreads;
    public final int cpuDutyPercent;
    public final int gpuSize;
    public final int gpuLoops;
    public final int gpuFpsLimit;
    public final int networkThreads;
    public final long networkRateLimitBps;
    public final long networkMaxBytes;

    public LoadSettings(int cpuThreads, int cpuDutyPercent, int gpuSize, int gpuLoops,
                        int gpuFpsLimit, int networkThreads, long networkRateLimitBps,
                        long networkMaxBytes) {
        this.cpuThreads = Math.max(1, cpuThreads);
        this.cpuDutyPercent = Math.max(5, Math.min(100, cpuDutyPercent));
        this.gpuSize = Math.max(0, gpuSize);
        this.gpuLoops = Math.max(0, gpuLoops);
        this.gpuFpsLimit = Math.max(0, gpuFpsLimit);
        this.networkThreads = Math.max(1, networkThreads);
        this.networkRateLimitBps = Math.max(0L, networkRateLimitBps);
        this.networkMaxBytes = Math.max(0L, networkMaxBytes);
    }

    public static LoadSettings from(HeatConfig cfg, int cores) {
        int intensity = Math.max(10, Math.min(100, cfg.intensityPercent));
        int threads = HeatConfig.threadsForMode(cfg.mode, cores);
        int baseDuty;
        if (cfg.mode == HeatConfig.MODE_GENTLE) {
            baseDuty = 50;
        } else if (cfg.mode == HeatConfig.MODE_EXTREME) {
            baseDuty = 100;
        } else {
            baseDuty = 85;
        }
        int duty = Math.max(5, baseDuty * intensity / 100);

        int gpuSize = 0;
        int baseLoops = 0;
        if (cfg.mode == HeatConfig.MODE_FAST) {
            gpuSize = 64;
            baseLoops = 96;
        } else if (cfg.mode == HeatConfig.MODE_EXTREME) {
            gpuSize = 128;
            baseLoops = 256;
        }
        int gpuLoops = baseLoops > 0 ? Math.max(16, baseLoops * intensity / 100) : 0;
        int netThreads = cfg.mode == HeatConfig.MODE_EXTREME ? 3 : 2;
        return new LoadSettings(threads, duty, gpuSize, gpuLoops, 0,
                netThreads, 0L, NetworkBurner.UNLIMITED_BYTES);
    }
}
