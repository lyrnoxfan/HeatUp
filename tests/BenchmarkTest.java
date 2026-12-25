package com.lyrnox.heatup;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** No Android, load generation or disk IO. */
public final class BenchmarkTest {
    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        BenchmarkResult result = new BenchmarkResult();
        result.applyStats(Arrays.asList(4.0, null, 1.0, Double.NaN, 3.0, Double.NEGATIVE_INFINITY));
        result.applyStats(result.roundValues);
        check(result.roundValues.equals(Arrays.asList(4.0, 1.0, 3.0)), "recompute preserves round order");
        check(result.median == 3.0 && result.variationPercent == 100.0, "recomputed statistics");
        double huge = Double.MAX_VALUE;
        check(BenchmarkStats.median(Arrays.asList(huge, huge)) == huge, "finite median overflow");
        check(BenchmarkStats.variationPercent(Arrays.asList(-huge, huge, huge)) == 200.0,
                "finite variation overflow");
        check(BenchmarkStats.variationPercent(null) == 0.0, "empty helper contract");

        List<BenchmarkResult> rows = Collections.singletonList(result);
        result.applyStats(Arrays.asList(Double.NaN, Double.POSITIVE_INFINITY));
        check(result.roundValues.isEmpty() && Double.isNaN(result.median)
                && Double.isNaN(result.variationPercent), "no scores when cancelled before round one");
        String empty = BenchmarkExport.toJson(rows, null, 0L);
        check(empty.contains("\"variationPercent\": null"), "empty data is not zero variation");

        result.applyStats(Arrays.asList(12345678.25, 12345678.75));
        result.curve.addAll(Arrays.asList(1.25f, null, Float.NaN, Float.NEGATIVE_INFINITY, 0.5f));
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.FRANCE);
            String json = BenchmarkExport.toJson(rows, null, 0L);
            String csv = BenchmarkExport.toCsv(rows, null, 0L);
            check(json.contains("\"version\": \"" + AppVersion.NAME + "\""), "JSON version");
            check(csv.contains("," + AppVersion.NAME + ","), "CSV version");
            String first = Double.toString(12345678.25), second = Double.toString(12345678.75);
            check(json.contains("[" + first + ", " + second + "]"), "JSON preserves close samples");
            check(csv.contains("," + first + ";" + second + ","), "CSV preserves close samples");
            check(json.contains("[1.25, null, null, null, 0.5]"), "JSON curve gaps");
            check(csv.endsWith(",1.25;;;;0.5\r\n"), "CSV curve gaps");
        } finally {
            Locale.setDefault(original);
        }
        System.out.println("Benchmark statistics and export tests OK");
    }
}
