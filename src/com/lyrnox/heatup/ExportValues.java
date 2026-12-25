package com.lyrnox.heatup;

import java.util.Locale;

/** Formatting shared by the monitor and benchmark wire formats. */
final class ExportValues {
    private ExportValues() {}

    static String num(Number value) {
        String text = numCsv(value);
        return text.isEmpty() ? "null" : text;
    }

    // Float/Double.toString preserve precision and never use locale separators.
    static String numCsv(Number value) {
        return value == null || !Double.isFinite(value.doubleValue()) ? "" : value.toString();
    }

    static String str(String s) {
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
        return sb.append('"').toString();
    }

    static String csv(String s) {
        if (s == null) return "";
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
