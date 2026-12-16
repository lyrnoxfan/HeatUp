package com.lyrnox.heatup;

import android.content.Context;

public final class StressEngine {
    private final Context context;
    private final CpuBurner cpu = new CpuBurner();
    private final GpuBurner gpu = new GpuBurner();
    private final NetworkBurner network = new NetworkBurner();
    private final VibeBurner vibrator;
    private final SpeakerBurner speaker;
    private final TorchBurner torch;

    private volatile HeatConfig config;
    private volatile int cpuThreads;
    private volatile boolean gpuRequested;
    private volatile boolean speakerRequested;
    private volatile boolean torchRequested;

    public StressEngine(Context context) {
        this.context = context.getApplicationContext();
        this.vibrator = new VibeBurner(this.context);
        this.speaker = new SpeakerBurner(this.context);
        this.torch = new TorchBurner(this.context);
    }

    public void start(HeatConfig cfg) {
        stop();
        config = cfg;
        int cores = Runtime.getRuntime().availableProcessors();
        int threads = HeatConfig.threadsForMode(cfg.mode, cores);
        cpuThreads = threads;
        cpu.start(threads);

        if (cfg.mode == HeatConfig.MODE_FAST) {
            gpuRequested = true;
            gpu.start(64, 96);
        } else if (cfg.mode == HeatConfig.MODE_EXTREME) {
            gpuRequested = true;
            gpu.start(128, 256);
        } else {
            gpuRequested = false;
        }

        if (cfg.network) {
            network.start(cfg.mode == HeatConfig.MODE_EXTREME ? 3 : 2);
        }
        if (cfg.vibrate) {
            vibrator.start();
        }
        if (cfg.speaker) {
            speakerRequested = true;
            speaker.start();
        } else {
            speakerRequested = false;
        }
        if (cfg.torch) {
            torchRequested = true;
            torch.start();
        } else {
            torchRequested = false;
        }
    }

    public void stop() {
        cpu.stop();
        gpu.stop();
        network.stop();
        vibrator.stop();
        speaker.stop();
        torch.stop();
        cpuThreads = 0;
        gpuRequested = false;
        speakerRequested = false;
        torchRequested = false;
    }

    public HeatConfig getConfig() {
        return config;
    }

    public int getCpuThreads() {
        return cpuThreads;
    }

    public boolean isGpuRequested() {
        return gpuRequested;
    }

    public boolean isGpuActive() {
        return gpu.isActive();
    }

    public String getGpuError() {
        return gpu.getError();
    }

    public long getNetworkBytes() {
        return network.getBytes();
    }

    public boolean isSpeakerRequested() {
        return speakerRequested;
    }

    public boolean isSpeakerActive() {
        return speaker.isActive();
    }

    public boolean isTorchRequested() {
        return torchRequested;
    }

    public boolean isTorchActive() {
        return torch.isActive();
    }
}
