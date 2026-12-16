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

    public static void setStopped(String reason) {
        Snapshot old = current;
        Snapshot snapshot = new Snapshot();
        snapshot.running = false;
        snapshot.gpuRequested = false;
        snapshot.gpuActive = false;
        snapshot.speakerRequested = false;
        snapshot.speakerActive = false;
        snapshot.torchRequested = false;
        snapshot.torchActive = false;
        snapshot.vibrateRequested = false;
        snapshot.vibrateActive = false;
        snapshot.batteryTemp = old.batteryTemp;
        snapshot.cpuTemp = old.cpuTemp;
        snapshot.thermalStatus = old.thermalStatus;
        snapshot.thermalLabel = old.thermalLabel;
        snapshot.elapsedMs = old.elapsedMs;
        snapshot.config = old.config;
        snapshot.networkBytes = old.networkBytes;
        snapshot.networkMaxBytes = old.networkMaxBytes;
        snapshot.networkSpeedBps = 0L;
        snapshot.networkLimitReached = old.networkLimitReached;
        snapshot.cpuThreads = 0;
        snapshot.cpuDutyPercent = old.cpuDutyPercent;
        snapshot.gpuFps = 0.0;
        snapshot.gpuFrames = old.gpuFrames;
        snapshot.rootRequested = false;
        snapshot.rootActive = false;
        snapshot.rootError = old.rootError;
        snapshot.rootMessage = old.rootMessage;
        snapshot.modules = new ArrayList<ModuleInfo>();
        snapshot.updatedAt = System.currentTimeMillis();
        lastStopReason = reason == null ? "" : reason;
        update(snapshot);
    }

    public static void addListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }
}
