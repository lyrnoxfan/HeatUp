package com.lyrnox.heatup;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Orchestrates independent load modules. Each module owns its threads and
 * resources; a failure in one module never prevents the others from running.
 * All lifecycle methods may block briefly and must be called off the main thread.
 */
public final class StressEngine {
    private final Context context;
    private final CpuBurner cpu = new CpuBurner();
    private final GpuBurner gpu = new GpuBurner();
    private final NetworkBurner network = new NetworkBurner();
    private final VibeBurner vibrator;
    private final SpeakerBurner speaker;
    private final TorchBurner torch;
    private final Object lock = new Object();

    private volatile HeatConfig config;
    private volatile LoadSettings appliedSettings;
    // The engine belongs to one run; the network module resets its budget on every start.
    private long previousNetworkBytes;

    public StressEngine(Context context) {
        this.context = context.getApplicationContext();
        this.vibrator = new VibeBurner(this.context);
        this.speaker = new SpeakerBurner(this.context);
        this.torch = new TorchBurner(this.context);
    }

    /**
     * Applies a config, starting/stopping/restarting only modules whose
     * enabled state or load parameters changed.
     */
    public void applyConfig(HeatConfig cfg) {
        synchronized (lock) {
            if (cfg == null) return;
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            LoadSettings next = LoadSettings.from(cfg, cores);
            LoadSettings prev = appliedSettings;

            boolean cpuParamsChanged = prev == null
                    || prev.cpuThreads != next.cpuThreads
                    || prev.cpuDutyPercent != next.cpuDutyPercent;
            if (cfg.cpuEnabled) {
                if (needsRestart(cpu, cpuParamsChanged)) {
                    safeStop(cpu);
                    cpu.configure(next);
                    safeStart(cpu);
                }
            } else if (cpu.isRequested()) {
                safeStop(cpu);
            }

            boolean gpuEnabled = cfg.gpuEnabled && next.gpuSize > 0 && next.gpuLoops > 0;
            boolean gpuParamsChanged = prev == null
                    || prev.gpuSize != next.gpuSize
                    || prev.gpuLoops != next.gpuLoops
                    || prev.gpuFpsLimit != next.gpuFpsLimit;
            if (gpuEnabled) {
                if (needsRestart(gpu, gpuParamsChanged)) {
                    safeStop(gpu);
                    gpu.configure(next);
                    safeStart(gpu);
                }
            } else if (gpu.isRequested()) {
                safeStop(gpu);
            }

            boolean netParamsChanged = prev == null
                    || prev.networkThreads != next.networkThreads
                    || prev.networkRateLimitBps != next.networkRateLimitBps
                    || prev.networkMaxBytes != next.networkMaxBytes;
            if (cfg.network) {
                if (needsRestart(network, netParamsChanged)) {
                    safeStop(network);
                    previousNetworkBytes = getNetworkBytes();
                    network.configure(next);
                    safeStart(network);
                }
            } else if (network.isRequested()) {
                safeStop(network);
            }

            if (cfg.vibrate) {
                if (!vibrator.isRequested()) safeStart(vibrator);
            } else if (vibrator.isRequested()) {
                safeStop(vibrator);
            }

            if (cfg.speaker) {
                if (!speaker.isRequested()) safeStart(speaker);
            } else if (speaker.isRequested()) {
                safeStop(speaker);
            }

            if (cfg.torch) {
                if (!torch.isRequested()) safeStart(torch);
            } else if (torch.isRequested()) {
                safeStop(torch);
            }

            appliedSettings = next;
            config = cfg;
        }
    }

    /** Backwards-compatible alias for applyConfig. */
    public void start(HeatConfig cfg) {
        applyConfig(cfg);
    }

    public void stop() {
        synchronized (lock) {
            safeStop(torch);
            safeStop(speaker);
            safeStop(vibrator);
            safeStop(network);
            safeStop(gpu);
            safeStop(cpu);
            appliedSettings = null;
            config = null;
        }
    }

    private static void safeStart(LoadModule module) {
        try {
            module.start();
        } catch (Throwable t) {
            Log.w("HeatUpEngine", "start " + module.getName() + " failed: "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private static void safeStop(LoadModule module) {
        try {
            module.stop();
        } catch (Throwable t) {
            Log.w("HeatUpEngine", "stop " + module.getName() + " failed: "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private static boolean needsRestart(LoadModule module, boolean paramsChanged) {
        if (!module.isRequested()) return true;
        if (paramsChanged) return true;
        String state = module.getState();
        return LoadModule.STATE_ERROR.equals(state)
                || LoadModule.STATE_UNAVAILABLE.equals(state);
    }

    public HeatConfig getConfig() {
        return config;
    }

    public LoadSettings getAppliedSettings() {
        return appliedSettings;
    }

    public List<ModuleInfo> getModuleInfos() {
        List<ModuleInfo> list = new ArrayList<ModuleInfo>();
        addInfo(list, cpu);
        addInfo(list, gpu);
        addInfo(list, network);
        addInfo(list, vibrator);
        addInfo(list, speaker);
        addInfo(list, torch);
        return list;
    }

    private static void addInfo(List<ModuleInfo> list, LoadModule module) {
        list.add(new ModuleInfo(module.getName(), module.isRequested(), module.isRunning(),
                module.getState(), module.getError(), module.getSummary()));
    }

    public int getCpuThreads() {
        return cpu.isRequested() ? cpu.getThreadCount() : 0;
    }

    public int getCpuDutyPercent() {
        return cpu.getDutyPercent();
    }

    public long getCpuWorkUnits() {
        return cpu.getWorkUnits();
    }

    public boolean isGpuRequested() {
        return gpu.isRequested();
    }

    public boolean isGpuActive() {
        return gpu.isRunning();
    }

    public String getGpuError() {
        return gpu.getError();
    }

    public long getGpuFrameCount() {
        return gpu.getFrameCount();
    }

    public double getGpuFps() {
        return gpu.getFps();
    }

    public long getNetworkBytes() {
        long bytes = network.getBytes();
        return bytes > Long.MAX_VALUE - previousNetworkBytes ? Long.MAX_VALUE : previousNetworkBytes + bytes;
    }

    public long getNetworkMaxBytes() {
        return network.getMaxBytes();
    }

    public long getNetworkSpeedBps() {
        return network.getSpeedBytesPerSec();
    }

    public boolean isNetworkLimitReached() {
        return network.isLimitReached();
    }

    public boolean isVibrateRequested() {
        return vibrator.isRequested();
    }

    public boolean isVibrateActive() {
        return vibrator.isRunning();
    }

    public boolean isSpeakerRequested() {
        return speaker.isRequested();
    }

    public boolean isSpeakerActive() {
        return speaker.isRunning();
    }

    public boolean isTorchRequested() {
        return torch.isRequested();
    }

    public boolean isTorchActive() {
        return torch.isRunning();
    }
}
