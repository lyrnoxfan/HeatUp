package com.lyrnox.heatup;

import java.util.Locale;

/**
 * Pure classification and unit-normalization rules for thermal sysfs zones.
 * Kept free of Android dependencies so the rules can be unit tested on the JVM.
 */
public final class ThermalClassifier {
    public static final String CAT_CPU = "CPU";
    public static final String CAT_GPU = "GPU";
    public static final String CAT_SOC = "SoC";
    public static final String CAT_SKIN = "Skin";
    public static final String CAT_PMIC = "PMIC";
    public static final String CAT_BATTERY = "Battery";
    public static final String CAT_UNKNOWN = "Unknown";
    public static final String CAT_IGNORED = "Ignored";

    private ThermalClassifier() {
    }

    public static String classify(String typeRaw) {
        String type = typeRaw == null ? "" : typeRaw.trim().toLowerCase(Locale.US);
        if (type.length() == 0) return CAT_UNKNOWN;
        if (isLimitOrControlType(type)) return CAT_IGNORED;
        if (type.contains("battery") || type.contains("batt")) return CAT_BATTERY;
        if (type.contains("gpu") || type.contains("gpuss") || type.contains("adreno")
                || type.contains("mali") || type.contains("kgsl")) {
            return CAT_GPU;
        }
        if (type.contains("cpu") || type.contains("cluster") || type.contains("core")
                || type.contains("little") || type.contains("prime") || type.contains("gold")
                || type.contains("silver")) {
            return CAT_CPU;
        }
        if (type.contains("soc") || type.contains("tsens")) return CAT_SOC;
        if (type.contains("shell") || type.contains("skin") || type.contains("frame")
                || type.contains("back") || type.contains("front") || type.contains("board")
                || type.contains("ntc_usr") || type.contains("sys-therm")
                || type.contains("wlan_ntc") || type.contains("oled_ntc")) {
            return CAT_SKIN;
        }
        if (type.contains("pmic") || type.contains("charger") || type.contains("chg")
                || type.contains("buck") || type.contains("pm8") || type.startsWith("pm")) {
            return CAT_PMIC;
        }
        return CAT_UNKNOWN;
    }

    public static boolean isLimitOrControlType(String typeRaw) {
        String type = typeRaw == null ? "" : typeRaw.trim().toLowerCase(Locale.US);
        return type.contains("trip") || type.contains("threshold") || type.contains("limit")
                || type.contains("bcl") || type.contains("ibat") || type.contains("lvl")
                || type.equals("vbat");
    }

    /**
     * Converts raw thermal_zone temp values in C, 0.1 C or mC into Celsius.
     * Returns NaN for invalid/out-of-range samples.
     */
    public static float normalizeThermalC(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw) || raw == 0f) return Float.NaN;
        double value = raw;
        if (Math.abs(value) > 1000.0) {
            value /= 1000.0;
        } else if (Math.abs(value) > 150.0) {
            value /= 10.0;
        }
        if (value < -20.0 || value > 150.0) return Float.NaN;
        return (float) value;
    }

    /** BatteryManager EXTRA_TEMPERATURE is in 0.1 C. */
    public static float normalizeBatteryTenthsC(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw) || raw == 0f) return Float.NaN;
        double value = raw / 10.0;
        if (value < -20.0 || value > 100.0) return Float.NaN;
        return (float) value;
    }

    /** power_supply/battery/temp is usually 0.1 C, occasionally mC or C. */
    public static float normalizeBatterySysfsC(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw) || raw == 0f) return Float.NaN;
        double value = raw;
        if (Math.abs(value) > 2000.0) {
            value /= 1000.0;
        } else if (Math.abs(value) > 150.0) {
            value /= 10.0;
        }
        if (value < -20.0 || value > 100.0) return Float.NaN;
        return (float) value;
    }

    /**
     * Battery current unit detection. Qualcomm/OPPO drivers in the wild report
     * either mA or uA; large magnitudes (>= 10000) are treated as uA.
     */
    public static boolean currentIsMicroAmps(float raw) {
        return Math.abs(raw) >= 10000f;
    }

    public static float normalizeCurrentA(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw)) return Float.NaN;
        double amps = currentIsMicroAmps(raw) ? raw / 1_000_000.0 : raw / 1_000.0;
        if (Math.abs(amps) > 25.0) return Float.NaN;
        return (float) amps;
    }

    public static String currentUnit(float raw) {
        return currentIsMicroAmps(raw) ? "uA" : "mA";
    }
}
