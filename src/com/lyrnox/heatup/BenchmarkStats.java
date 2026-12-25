package com.lyrnox.heatup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pure statistical helpers for benchmark rounds (JVM-testable). */
public final class BenchmarkStats {
    private BenchmarkStats() {
    }

    static List<Double> clean(List<Double> values) {
        List<Double> out = new ArrayList<Double>();
        if (values == null) return out;
        for (Double v : values) {
            if (v != null && !Double.isNaN(v) && !Double.isInfinite(v)) out.add(v);
        }
        return out;
    }

    public static double median(List<Double> values) {
        List<Double> clean = clean(values);
        if (clean.isEmpty()) return Double.NaN;
        Collections.sort(clean);
        int n = clean.size();
        if ((n & 1) == 1) return clean.get(n / 2);
        double a = clean.get(n / 2 - 1), b = clean.get(n / 2);
        double sum = a + b;
        return Double.isInfinite(sum) ? a / 2.0 + b / 2.0 : sum / 2.0;
    }

    public static double min(List<Double> values) {
        List<Double> clean = clean(values);
        if (clean.isEmpty()) return Double.NaN;
        double min = clean.get(0);
        for (Double v : clean) if (v < min) min = v;
        return min;
    }

    public static double max(List<Double> values) {
        List<Double> clean = clean(values);
        if (clean.isEmpty()) return Double.NaN;
        double max = clean.get(0);
        for (Double v : clean) if (v > max) max = v;
        return max;
    }

    /** (max - min) / median * 100; 0 for fewer than 2 samples or non-positive median. */
    public static double variationPercent(List<Double> values) {
        List<Double> clean = clean(values);
        if (clean.size() < 2) return 0.0;
        return variationPercent(Collections.min(clean), median(clean), Collections.max(clean));
    }

    static double variationPercent(double min, double median, double max) {
        if (!(median > 0.0)) return 0.0;
        double range = max - min;
        return (Double.isInfinite(range) ? max / median - min / median : range / median) * 100.0;
    }
}
