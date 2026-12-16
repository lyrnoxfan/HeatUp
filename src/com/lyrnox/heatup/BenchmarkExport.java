package com.lyrnox.heatup;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure JSON/CSV serialization for benchmark results (JVM-testable). */
public final class BenchmarkExport {
    public static final String APP_VERSION = "2.1.1";

    private BenchmarkExport() {
    }

    public static String toJson(List<BenchmarkResult> results, Map<String, String> device,
                                long exportedAtMs) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("{\n  \"app\": \"HeatUp\",\n  \"version\": ").append(str(APP_VERSION)).append(",\n");
        sb.append("  \"exportedAtMs\": ").append(exportedAtMs).append(",\n");
        sb.append("  \"exportedAt\": ").append(str(new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(exportedAtMs)))).append(",\n");
        sb.append("  \"device\": {");
        if (device != null) {
            int i = 0;
            for (Map.Entry<String, String> e : device.entrySet()) {
                if (i++ > 0) sb.append(", ");
                sb.append(str(e.getKey())).append(": ").append(str(e.getValue()));
            }
        }
        sb.append("},\n  \"results\": [\n");
        for (int i = 0; i < results.size(); i++) {
            BenchmarkResult r = results.get(i);
            if (i > 0) sb.append(",\n");
            sb.append("    {\"name\": ").append(str(r.name))
                    .append(", \"category\": ").append(str(r.category))
                    .append(", \"timestampMs\": ").append(r.timestampMs)
                    .append(", \"timestamp\": ").append(str(new SimpleDateFormat(
                            "yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date(r.timestampMs))))
                    .append(", \"success\": ").append(r.success)
                    .append(", \"error\": ").append(str(r.error))
                    .append(", \"rounds\": ").append(r.rounds)
                    .append(", \"initMs\": ").append(r.initMs)
                    .append(", \"testDurationMs\": ").append(r.testDurationMs)
                    .append(", \"median\": ").append(num(r.median))
                    .append(", \"min\": ").append(num(r.min))
                    .append(", \"max\": ").append(num(r.max))
                    .append(", \"variationPercent\": ").append(num(r.variationPercent))
                    .append(", \"conditions\": ").append(str(r.conditions))
                    .append(", \"note\": ").append(str(r.note))
                    .append(", \"params\": {");
            int pi = 0;
            for (Map.Entry<String, String> e : r.params.entrySet()) {
                if (pi++ > 0) sb.append(", ");
                sb.append(str(e.getKey())).append(": ").append(str(e.getValue()));
            }
            sb.append("}, \"metrics\": [");
            for (int mi = 0; mi < r.metrics.size(); mi++) {
                BenchmarkResult.Metric m = r.metrics.get(mi);
                if (mi > 0) sb.append(", ");
                sb.append("{\"label\": ").append(str(m.label))
                        .append(", \"value\": ").append(str(m.value))
                        .append(", \"unit\": ").append(str(m.unit))
                        .append(", \"detail\": ").append(str(m.detail)).append("}");
            }
            sb.append("], \"roundValues\": [");
            for (int vi = 0; vi < r.roundValues.size(); vi++) {
                if (vi > 0) sb.append(", ");
                sb.append(num(r.roundValues.get(vi)));
            }
            sb.append("], \"curve\": [");
            for (int ci = 0; ci < r.curve.size(); ci++) {
                if (ci > 0) sb.append(", ");
                sb.append(num(r.curve.get(ci)));
            }
            sb.append("]}");
        }
        sb.append("\n  ]\n}\n");
        return sb.toString();
    }

    public static String toCsv(List<BenchmarkResult> results, Map<String, String> device,
                               long exportedAtMs) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("timestamp_iso,timestamp_ms,app_version,device,manufacturer,model,android_release,")
                .append("sdk_int,cores,category,name,success,error,rounds,init_ms,test_duration_ms,")
                .append("median,min,max,variation_percent,conditions,note,params,metrics,round_values,curve\r\n");
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        for (BenchmarkResult r : results) {
            StringBuilder metrics = new StringBuilder();
            for (BenchmarkResult.Metric m : r.metrics) {
                if (metrics.length() > 0) metrics.append("; ");
                metrics.append(m.label).append('=').append(m.value);
                if (m.unit.length() > 0) metrics.append(' ').append(m.unit);
                if (m.detail.length() > 0) metrics.append(" [").append(m.detail).append(']');
            }
            StringBuilder params = new StringBuilder();
            for (Map.Entry<String, String> e : r.params.entrySet()) {
                if (params.length() > 0) params.append("; ");
                params.append(e.getKey()).append('=').append(e.getValue());
            }
            StringBuilder rv = new StringBuilder();
            for (int i = 0; i < r.roundValues.size(); i++) {
                if (i > 0) rv.append(';');
                rv.append(numCsv(r.roundValues.get(i)));
            }
            StringBuilder cv = new StringBuilder();
            for (int i = 0; i < r.curve.size(); i++) {
                if (i > 0) cv.append(';');
                cv.append(numCsv(r.curve.get(i)));
            }
            sb.append(csv(iso.format(new Date(r.timestampMs)))).append(',')
                    .append(r.timestampMs).append(',')
                    .append(csv(APP_VERSION)).append(',')
                    .append(csv(device == null ? "" : device.get("summary"))).append(',')
                    .append(csv(device == null ? "" : device.get("manufacturer"))).append(',')
                    .append(csv(device == null ? "" : device.get("model"))).append(',')
                    .append(csv(device == null ? "" : device.get("androidRelease"))).append(',')
                    .append(csv(device == null ? "" : device.get("sdkInt"))).append(',')
                    .append(csv(device == null ? "" : device.get("cores"))).append(',')
                    .append(csv(r.category)).append(',')
                    .append(csv(r.name)).append(',')
                    .append(r.success).append(',')
                    .append(csv(r.error)).append(',')
                    .append(r.rounds).append(',')
                    .append(r.initMs).append(',')
                    .append(r.testDurationMs).append(',')
                    .append(csv(numCsv(r.median))).append(',')
                    .append(csv(numCsv(r.min))).append(',')
                    .append(csv(numCsv(r.max))).append(',')
                    .append(csv(numCsv(r.variationPercent))).append(',')
                    .append(csv(r.conditions)).append(',')
                    .append(csv(r.note)).append(',')
                    .append(csv(params.toString())).append(',')
                    .append(csv(metrics.toString())).append(',')
                    .append(csv(rv.toString())).append(',')
                    .append(csv(cv.toString())).append("\r\n");
        }
        return sb.toString();
    }

    private static String num(double v) {
        return (Double.isNaN(v) || Double.isInfinite(v)) ? "null" : String.format(Locale.US, "%.6g", v);
    }

    private static String numCsv(double v) {
        return (Double.isNaN(v) || Double.isInfinite(v)) ? "" : String.format(Locale.US, "%.6g", v);
    }

    private static String str(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
