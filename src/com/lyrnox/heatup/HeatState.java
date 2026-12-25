package com.lyrnox.heatup;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.ArrayList;
import java.util.List;

public final class HeatState {
    public interface Listener {
        void onHeatState(Snapshot snapshot);
    }

    public static final class Snapshot {
        public boolean running;
        public boolean starting;
        public boolean stopping;
        public boolean gpuRequested;
        public boolean gpuActive;
        public String gpuError = "";
        public boolean speakerRequested;
        public boolean speakerActive;
        public boolean torchRequested;
        public boolean torchActive;
        public boolean vibrateRequested;
        public boolean vibrateActive;
        public float batteryTemp = -1f;
        public float cpuTemp = -1f;
        public float gpuTemp = -1f;
        public int thermalStatus = -1;
        public String thermalLabel = "未知";
        public long elapsedMs;
        public HeatConfig config;
        public long networkBytes;
        public long networkMaxBytes;
        public long networkSpeedBps;
        public boolean networkLimitReached;
        public int cpuThreads;
        public int cpuDutyPercent;
        public double gpuFps;
        public long gpuFrames;
        public boolean rootRequested;
        public boolean rootActive;
        public String rootError = "";
        public String rootMessage = "";
        public List<ModuleInfo> modules = new ArrayList<ModuleInfo>();
        public long updatedAt;
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    public static volatile Snapshot current = new Snapshot();
    public static volatile String lastStopReason = "";

    private HeatState() {
    }

    public static void update(Snapshot snapshot) {
        if (snapshot == null) return;
        current = snapshot;
        for (Listener listener : LISTENERS) {
            try {
                listener.onHeatState(snapshot);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void setStarting(HeatConfig config) {
        lastStopReason = "";
        publishStarting(new Snapshot(), config);
    }

    static void setReconfiguring(HeatConfig config) {
        publishStarting(summary(), config);
    }

    private static void publishStarting(Snapshot snapshot, HeatConfig config) {
        snapshot.running = true;
        snapshot.starting = true;
        snapshot.config = config;
        snapshot.rootRequested = config.rootBoost;
        snapshot.rootError = "";
        snapshot.rootMessage = "";
        update(snapshot);
    }

    public static void setStopping() {
        Snapshot snapshot = summary();
        snapshot.running = true;
        snapshot.stopping = true;
        update(snapshot);
    }

    public static void setStopped(String reason) {
        setStopped(reason, current.networkBytes);
    }

    static void setStopped(String reason, long totalBytes) {
        lastStopReason = reason == null ? "" : reason;
        Snapshot snapshot = summary();
        snapshot.networkBytes = totalBytes;
        update(snapshot);
    }

    private static Snapshot summary() {
        Snapshot old = current;
        Snapshot snapshot = new Snapshot();
        snapshot.batteryTemp = old.batteryTemp;
        snapshot.cpuTemp = old.cpuTemp;
        snapshot.gpuTemp = old.gpuTemp;
        snapshot.thermalStatus = old.thermalStatus;
        snapshot.thermalLabel = old.thermalLabel;
        snapshot.elapsedMs = old.elapsedMs;
        snapshot.config = old.config;
        snapshot.networkBytes = old.networkBytes;
        snapshot.networkMaxBytes = old.networkMaxBytes;
        snapshot.networkLimitReached = old.networkLimitReached;
        snapshot.cpuDutyPercent = old.cpuDutyPercent;
        snapshot.gpuFrames = old.gpuFrames;
        snapshot.rootError = old.rootError;
        snapshot.rootMessage = old.rootMessage;
        snapshot.updatedAt = System.currentTimeMillis();
        return snapshot;
    }

    public static void addListener(Listener listener) {
        if (listener != null) LISTENERS.addIfAbsent(listener);
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }
}
