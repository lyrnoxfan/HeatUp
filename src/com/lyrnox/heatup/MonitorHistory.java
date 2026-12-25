package com.lyrnox.heatup;

import java.util.Collections;
import java.util.Map;

/** Sample-to-sample baselines, owned by the sampler thread. */
final class MonitorHistory {
    private Map<Integer, long[]> previousCpu = Collections.emptyMap();
    private boolean sampled;
    private long lastSampleNs;
    private float lastPowerW = Float.NaN;
    private long lastPowerNs;
    private double energyWh = Double.NaN;

    // Preserve accumulated energy, but never integrate across a pause or failed sample.
    void breakContinuity() {
        previousCpu = Collections.emptyMap();
        sampled = false;
        lastPowerW = Float.NaN;
    }

    long intervalMs(long nowNs) {
        long interval = sampled ? (nowNs - lastSampleNs) / 1_000_000L : 0L;
        sampled = true;
        lastSampleNs = nowNs;
        return interval;
    }

    Map<Integer, long[]> replaceCpu(Map<Integer, long[]> current) {
        Map<Integer, long[]> previous = previousCpu;
        previousCpu = current;
        return previous;
    }

    static float utilization(long[] current, long[] previous) {
        long total = current[0] - previous[0];
        long idle = current[1] - previous[1];
        if (total <= 0 || idle < 0 || idle > total) return Float.NaN;
        return (total - idle) * 100f / total;
    }

    double accumulate(float powerW, long nowNs) {
        if (Float.isNaN(powerW) || Float.isInfinite(powerW)) {
            lastPowerW = Float.NaN;
            return energyWh;
        }
        if (Double.isNaN(energyWh)) energyWh = 0.0;
        long elapsedNs = nowNs - lastPowerNs;
        if (!Float.isNaN(lastPowerW) && elapsedNs > 0L) {
            energyWh += (lastPowerW + (double) powerW) * 0.5 * elapsedNs / 3_600_000_000_000.0;
        }
        lastPowerW = powerW;
        lastPowerNs = nowNs;
        return energyWh;
    }
}
