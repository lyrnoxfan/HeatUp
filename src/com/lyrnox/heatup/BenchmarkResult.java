package com.lyrnox.heatup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Structured benchmark result shared by the engine, UI and exporters. */
public final class BenchmarkResult {
    public static final class Metric {
        public final String label;
        public final String value;
        public final String unit;
        public final String detail;

        public Metric(String label, String value, String unit) {
            this(label, value, unit, "");
        }

        public Metric(String label, String value, String unit, String detail) {
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
            this.unit = unit == null ? "" : unit;
            this.detail = detail == null ? "" : detail;
        }
    }

    public String name = "";
    public String category = "";
    public long timestampMs;
    public String conditions = "";
    public String note = "";
    public String error = "";
    public boolean success;
    public int rounds = 1;
    public long initMs;
    public long testDurationMs;
    public double median = Double.NaN;
    public double min = Double.NaN;
    public double max = Double.NaN;
    public double variationPercent = Double.NaN;
    public final List<Metric> metrics = new ArrayList<Metric>();
    public final List<Float> curve = new ArrayList<Float>();
    public final List<Double> roundValues = new ArrayList<Double>();
    public final Map<String, String> params = new LinkedHashMap<String, String>();

    public void applyStats(List<Double> values) {
        List<Double> samples = BenchmarkStats.clean(values);
        roundValues.clear();
        if (samples.isEmpty()) {
            median = min = max = variationPercent = Double.NaN;
            return;
        }
        roundValues.addAll(samples);
        median = BenchmarkStats.median(roundValues);
        min = Collections.min(roundValues);
        max = Collections.max(roundValues);
        variationPercent = BenchmarkStats.variationPercent(min, median, max);
    }

    public String toText() {
        StringBuilder sb = new StringBuilder();
        sb.append(name).append("\n");
        if (!success && error != null && error.length() > 0) {
            sb.append("错误: ").append(error).append("\n");
        }
        if (rounds > 0) {
            sb.append("  轮数: ").append(rounds).append("\n");
        }
        if (roundValues.size() > 0) {
            sb.append("  每轮值: ");
            for (int i = 0; i < roundValues.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(fmt(roundValues.get(i)));
            }
            sb.append("\n");
            sb.append("  中位数: ").append(fmt(median)).append("\n");
            sb.append("  最小 / 最大: ").append(fmt(min)).append(" / ").append(fmt(max)).append("\n");
            sb.append("  波动: ").append(fmt(variationPercent)).append(" %\n");
        }
        if (initMs > 0L || testDurationMs > 0L) {
            sb.append("  初始化耗时: ").append(formatDurationMs(initMs))
                    .append(" · 正式测试耗时: ")
                    .append(formatDurationMs(testDurationMs)).append("\n");
        }
        for (Metric m : metrics) {
            sb.append("  ").append(m.label).append(": ").append(m.value);
            if (m.unit != null && m.unit.length() > 0) sb.append(" ").append(m.unit);
            if (m.detail != null && m.detail.length() > 0) sb.append("（").append(m.detail).append("）");
            sb.append("\n");
        }
        if (curve.size() >= 2) {
            sb.append("  每秒曲线: ");
            for (int i = 0; i < curve.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(String.format(Locale.US, "%.2f", curve.get(i)));
            }
            sb.append("\n");
        }
        if (note != null && note.length() > 0) sb.append("  说明: ").append(note).append("\n");
        if (conditions != null && conditions.length() > 0) sb.append("  条件: ").append(conditions).append("\n");
        return sb.toString();
    }

    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "N/A";
        return String.format(Locale.US, "%.2f", v);
    }

    private static String formatDurationMs(long ms) {
        if (ms < 1000L) return ms + " ms";
        return String.format(Locale.US, "%.2f s", ms / 1000.0);
    }
}
